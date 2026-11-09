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
    fun peek(direction: HistoryDirection): HistoryEntry? = stack(direction).lastOrNull()
    fun record(command: DocumentCommand, before: NoteDocument, after: NoteDocument) {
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

private fun DocumentCommand.historyScope(): HistoryScope = when (this) {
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
