package com.andyvale.notetaking.core.document

enum class HistoryDirection { UNDO, REDO }

/** Page-local edits require visibility; structure and document settings require confirmation. */
data class HistoryScope(val pageIds: Set<String> = emptySet(), val requiresConfirmation: Boolean = false)

/** Token stays stable until the history cursor changes, including Undo/Redo traversal. */
data class HistorySummary(val token: Long, val scope: HistoryScope)

data class HistoryEntry(val summary: HistorySummary, val before: NoteDocument, val after: NoteDocument)

/** Session-only history. Snapshots share immutable pages/samples; the total entry bound includes Redo. */
class DocumentHistory {
    private val undo = ArrayDeque<HistoryEntry>()
    private val redo = ArrayDeque<HistoryEntry>()
    private var nextToken = 0L
    /** Resolve pages that were unavailable when a startup edit was recorded. */
    fun resolvePendingPages(resolve:(NoteDocument)->NoteDocument) {
        for(stack in listOf(undo,redo)) for(index in stack.indices) {
            val entry=stack[index]
            stack[index]=entry.copy(before=resolve(entry.before),after=resolve(entry.after))
        }
    }

    fun peek(direction: HistoryDirection): HistoryEntry? = stack(direction).lastOrNull()
    /** A late fit belongs immediately after its source creation in logical undo order. */
    fun canRecordRecognition(command:DocumentCommand.RecognizeStroke):Boolean {
        val index=creationIndex(command.expected)
        return index>=0 && !(index==0 && undo.size>=100)
    }
    private fun creationIndex(source:DocumentElement)=undo.indexOfLast { entry ->
        entry.before.pages.none { page -> page.layers.any { layer -> layer.elements.any { it.id==source.id } } } &&
            entry.after.pages.any { page -> page.layers.any { layer -> layer.elements.any { it===source } } }
    }
    private fun replace(document:NoteDocument,source:DocumentElement,result:DocumentElement):NoteDocument = document.copy(pages=document.pages.map { page ->
        if(page.layers.none { layer -> layer.elements.any { it===source } })page else page.copy(layers=page.layers.map { layer ->
            layer.copy(elements=layer.elements.map { if(it===source)result else it })
        })
    })
    fun record(command: DocumentCommand, before: NoteDocument, after: NoteDocument) {
        if(command is DocumentCommand.RecognizeStroke) {
            check(canRecordRecognition(command))
            redo.clear()
            val index=creationIndex(command.expected)
            val entries=undo.toMutableList()
            val original=entries[index].after
            val fitted=replace(original,command.expected,command.replacement)
            for(i in index+1 until entries.size) {
                val entry=entries[i]
                entries[i]=entry.copy(before=replace(entry.before,command.expected,command.replacement),
                    after=replace(entry.after,command.expected,command.replacement))
            }
            entries.add(index+1,HistoryEntry(HistorySummary(++nextToken,command.historyScope()),original,fitted))
            if(index+1<entries.lastIndex)entries[entries.lastIndex]=entries.last().let { it.copy(summary=it.summary.copy(token=++nextToken)) }
            if(entries.size>100)entries.removeAt(0)
            undo.clear();entries.forEach(undo::addLast)
            return
        }
        redo.clear()
        if (undo.size == 100) undo.removeFirst()
        undo.addLast(HistoryEntry(HistorySummary(++nextToken, command.historyScope()), before, after))
    }
    /** Only call after the replacement revision was accepted for saving. */
    fun commit(direction: HistoryDirection) {
        val entry = stack(direction).removeLast()
        stack(if (direction == HistoryDirection.UNDO) HistoryDirection.REDO else HistoryDirection.UNDO)
            .addLast(entry.copy(summary = entry.summary.copy(token = ++nextToken)))
    }
    private fun stack(direction: HistoryDirection) = if (direction == HistoryDirection.UNDO) undo else redo
}

fun DocumentCommand.historyScope(): HistoryScope = when (this) {
    is DocumentCommand.RecognizeStroke -> HistoryScope(setOf(pageId))
    is DocumentCommand.ConvertFormula -> HistoryScope(setOf(pageId))
    is DocumentCommand.EraseElementParts -> HistoryScope(setOf(pageId))
    is DocumentCommand.MoveElementsToPage -> HistoryScope(setOf(sourcePage.id, destinationPage.id))
    is DocumentCommand.EditElements -> HistoryScope(setOf(pageId))
    is DocumentCommand.AddStroke -> HistoryScope(setOf(pageId))
    is DocumentCommand.EraseStrokes -> HistoryScope(setOf(pageId))
    is DocumentCommand.EraseStrokeParts -> HistoryScope(setOf(pageId))
    is DocumentCommand.EditStrokes -> HistoryScope(setOf(pageId))
    is DocumentCommand.ChangePageBackground -> HistoryScope(setOf(pageId))
    is DocumentCommand.ChangePaperSettings -> if (target == PaperSettingsTarget.CURRENT_PAGE)
        HistoryScope(setOf(pageId)) else HistoryScope(requiresConfirmation = true)
    is DocumentCommand.AddPage, is DocumentCommand.DeletePage, is DocumentCommand.RenameDocument ->
        HistoryScope(requiresConfirmation = true)
}
