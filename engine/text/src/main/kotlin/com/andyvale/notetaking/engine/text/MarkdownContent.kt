package com.andyvale.notetaking.engine.text

import com.andyvale.notetaking.core.document.TextSourceRange
import org.commonmark.node.*
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser
import org.commonmark.parser.beta.*

/** Application-owned text tree. Destinations and HTML never become executable or loadable objects. */
internal data class MarkdownRun(val text:String, val source:Int, val bold:Boolean=false,
    val italic:Boolean=false, val mono:Boolean=false, val scale:Float=1f, val link:Boolean=false,
    val formula:Boolean=false, val display:Boolean=false, val offsets:List<Int> = emptyList())
internal data class MarkdownContent(val runs:List<MarkdownRun>,val formulas:List<TextSourceRange>)
internal class MathNode(val source:String,val display:Boolean):CustomNode()

internal object MarkdownReader {
    const val MAX_SOURCE=131072
    const val MAX_NODES=32768
    private val parser=Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
        .maxOpenBlockParsers(64).maxInlineNesting(64)
        .customInlineContentParserFactory(object:InlineContentParserFactory {
            override fun getTriggerCharacters()=setOf('$')
            override fun create()=InlineContentParser { state ->
                val scanner=state.scanner();val start=scanner.position()
                scanner.next();val display=scanner.next('$');val contentStart=scanner.position()
                var escaped=false;var count=0;var result:ParsedInline?=ParsedInline.none();var accepted=false
                while(scanner.hasNext() && count++<=8192) {
                    val character=scanner.peek()
                    if(character=='$' && !escaped) {
                        val end=scanner.position();scanner.next()
                        if(!display || scanner.next('$')) {
                            val source=scanner.getSource(contentStart,end).content
                            if(source.isNotBlank()) { result=ParsedInline.of(MathNode(source,display),scanner.position());accepted=true }
                            break
                        }
                    } else { scanner.next();escaped=character=='\\' && !escaped;if(character!='\\')escaped=false }
                }
                if(!accepted)scanner.setPosition(start)
                result
            }
        }).build()
    fun read(source:String):MarkdownContent {
        require(source.length<=MAX_SOURCE) { "Markdown is too long. Split this field into smaller fields." }
        val root=parser.parse(source);val runs=ArrayList<MarkdownRun>();val formulas=ArrayList<TextSourceRange>();var nodes=0
        val orderedNumbers=java.util.IdentityHashMap<OrderedList,Int>()
        fun offset(node:Node)=node.sourceSpans.firstOrNull()?.inputIndex ?: 0
        fun end(node:Node)=node.sourceSpans.lastOrNull()?.let { it.inputIndex+it.length } ?: offset(node)
        fun append(text:String,node:Node,style:MarkdownRun) {
            var start=offset(node);val stop=end(node).coerceAtMost(source.length)
            if(node is FencedCodeBlock)start=source.indexOf('\n',start).takeIf { it in start until stop }?.plus(1) ?: start
            if(node is Code)while(start<stop && source[start]=='`')start++
            val raw=source.substring(start.coerceAtMost(stop),stop)
            val offsets=ArrayList<Int>(text.length);var at=0;var output=0
            while(output<text.length) {
                if(at<raw.length && raw[at]=='&') {
                    val semi=raw.indexOf(';',at+1)
                    if(semi in (at+1)..minOf(raw.lastIndex,at+32)) {
                        val token=raw.substring(at,semi+1)
                        val decoded=(parser.parse(token).firstChild?.firstChild as? Text)?.literal
                        if(decoded!=null && text.startsWith(decoded,output)) {
                            repeat(decoded.length) { offsets+=start+at };output+=decoded.length;at=semi+1;continue
                        }
                    }
                }
                if(at+1<raw.length && raw[at]=='\\' && raw[at+1]==text[output])at++
                val match=raw.indexOf(text[output],at)
                if(match>=0)at=match
                offsets+=start+at.coerceAtMost((raw.length-1).coerceAtLeast(0));if(at<raw.length)at++;output++
            }
            runs.add(style.copy(text=text,source=start,offsets=offsets))
        }
        fun newline(node:Node,style:MarkdownRun) { if(runs.lastOrNull()?.text?.endsWith('\n')!=true)append("\n",node,style) }
        fun visit(node:Node,style:MarkdownRun,depth:Int) {
            require(++nodes<=MAX_NODES && depth<=64) { "Markdown is too complex. Simplify its nesting." }
            var nextStyle=style
            when(node) {
                is MathNode -> { require(formulas.size<64) { "Use at most 64 formulas per field." };formulas+=TextSourceRange(offset(node),end(node));append(node.source,node,style.copy(formula=true,display=node.display));return }
                is Text -> { append(node.literal,node,style);return }
                is Code -> { append(node.literal,node,style.copy(mono=true));return }
                is HtmlInline -> { append(node.literal,node,style);return }
                is HtmlBlock -> { append(node.literal,node,style);newline(node,style);return }
                is FencedCodeBlock -> { append(node.literal,node,style.copy(mono=true));newline(node,style);return }
                is IndentedCodeBlock -> { append(node.literal,node,style.copy(mono=true));newline(node,style);return }
                is SoftLineBreak, is HardLineBreak -> { append("\n",node,style);return }
                is StrongEmphasis -> nextStyle=style.copy(bold=true)
                is Emphasis -> nextStyle=style.copy(italic=true)
                is Link -> nextStyle=style.copy(link=true)
                is Image -> { // Retain unsupported image markup literally; never consult its destination.
                    append(source.substring(offset(node).coerceIn(0,source.length),end(node).coerceIn(0,source.length)),node,style);return
                }
                is Heading -> nextStyle=style.copy(bold=true,scale=when(node.level) { 1->2f;2->1.5f;3->1.25f;4->1.1f;5->1f;else->.9f })
                is BlockQuote -> append("│ ",node,style)
                is ListItem -> {
                    val parent=node.parent as? OrderedList
                    val marker=if(parent!=null) {
                        val number=orderedNumbers[parent] ?: parent.markerStartNumber ?: 1
                        orderedNumbers[parent]=number+1;"$number. "
                    } else "• "
                    append(marker,node,style)
                }
                is ThematicBreak -> { append("—",node,style);newline(node,style);return }
            }
            var child=node.firstChild
            while(child!=null) { val next=child.next;visit(child,nextStyle,depth+1);child=next }
            if(node is Paragraph || node is Heading || node is ListItem || node is BlockQuote)newline(node,style)
        }
        visit(root,MarkdownRun("",0),0)
        if(runs.lastOrNull()?.text=="\n")runs.removeAt(runs.lastIndex)
        return MarkdownContent(runs.toList(),formulas.toList())
    }
}
