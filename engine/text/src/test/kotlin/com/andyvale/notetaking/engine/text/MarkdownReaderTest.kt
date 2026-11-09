package com.andyvale.notetaking.engine.text

import org.junit.Assert.*
import org.junit.Test

class MarkdownReaderTest {
    @Test fun nativeTreeHasStylesListsQuotesAndInertLinks() {
        val content=MarkdownReader.read("# Title\n\n**bold** *italic* [label](javascript:alert%281%29)\n\n- item\n\n> quote")
        assertTrue(content.runs.any { it.text=="Title" && it.bold && it.scale==2f })
        assertTrue(content.runs.any { it.text=="bold" && it.bold })
        assertTrue(content.runs.any { it.text=="italic" && it.italic })
        assertTrue(content.runs.any { it.text=="label" && it.link })
        assertFalse(content.runs.joinToString("") { it.text }.contains("javascript"))
        assertTrue(content.runs.any { it.text=="• " });assertTrue(content.runs.any { it.text=="│ " })
    }
    @Test fun mathIsAtomicAndEscapesAndCodeStayLiteral() {
        val source="a \$x+1\$ and \$\$\\frac{a}{b}\$\$; \\There's no escaping."
        val content=MarkdownReader.read(source)
        assertEquals(2,content.formulas.size)
        assertEquals(listOf("x+1","\\frac{a}{b}"),content.runs.filter { it.formula }.map { it.text })
        assertEquals(listOf("\$x+1\$","\$\$\\frac{a}{b}\$\$"),content.formulas.map { source.substring(it.start,it.end) })
        val literal=MarkdownReader.read("`\$x\$` \\\$y\\\$\n\n```\n\$z\$\n```\n")
        assertTrue(literal.formulas.isEmpty())
        assertTrue(literal.runs.any { it.mono && it.text=="\$x\$" })
    }
    @Test fun sourceOffsetsRetainCharacterSizeTargetsAndEntities() {
        val source="**abc** &amp; xyz"
        val content=MarkdownReader.read(source)
        val bold=content.runs.first { it.text=="abc" }
        assertEquals(listOf(2,3,4),bold.offsets)
        val rest=content.runs.first { it.text.contains("&") }
        assertEquals(source.indexOf('&'),rest.offsets[rest.text.indexOf('&')])
        assertEquals(source.indexOf('x'),rest.offsets[rest.text.indexOf('x')])
    }
    @Test fun codeSizeTargetsReferToContentRatherThanFenceLanguage() {
        val source="```kotlin\nkotlin\n```"
        val code=MarkdownReader.read(source).runs.first { it.mono }
        assertEquals(source.lastIndexOf("kotlin"),code.offsets.first())
    }
    @Test fun dangerousAndUnsupportedMarkupRemainsData() {
        val payload="<script>fetch('file:///private')</script>\n\n![tracking](https://evil.invalid/pixel)\n\n[click](data:text/html,boom)"
        val runs=MarkdownReader.read(payload).runs
        assertTrue(runs.any { it.text.contains("<script>") })
        assertTrue(runs.any { it.text.contains("![tracking]") })
        assertTrue(runs.any { it.text=="click" && it.link })
        assertTrue(runs.none { it.formula })
    }
    @Test fun oversizedSourceIsRejectedBeforeParsing() {
        assertThrows(IllegalArgumentException::class.java) { MarkdownReader.read("a".repeat(MarkdownReader.MAX_SOURCE+1)) }
    }
}
