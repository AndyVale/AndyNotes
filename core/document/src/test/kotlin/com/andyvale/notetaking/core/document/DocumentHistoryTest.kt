package com.andyvale.notetaking.core.document

import org.junit.Assert.*
import org.junit.Test

class DocumentHistoryTest {
    @Test fun boundedCombinedHistoryAndNewEditsDiscardRedo() {
        val history=DocumentHistory()
        var doc=DocumentFactory.blankA4("doc","page","layer",1)
        repeat(125) { n ->
            val command=DocumentCommand.RenameDocument("command-$n","Title $n")
            val next=(doc.applyCommand(command,2) as CommandResult.Applied).document
            history.record(command,doc,next);doc=next
        }
        repeat(100) { assertNotNull(history.peek(HistoryDirection.UNDO));history.commit(HistoryDirection.UNDO) }
        assertNull(history.peek(HistoryDirection.UNDO))
        repeat(50) { history.commit(HistoryDirection.REDO) }
        repeat(50) { history.commit(HistoryDirection.UNDO) }
        assertNull(history.peek(HistoryDirection.UNDO))
        assertNotNull(history.peek(HistoryDirection.REDO))
        val command=DocumentCommand.RenameDocument("new","New title")
        history.record(command,doc,doc.copy(title="New title"))
        assertNull(history.peek(HistoryDirection.REDO))
        history.commit(HistoryDirection.UNDO)
        assertNull(history.peek(HistoryDirection.UNDO))
    }
    @Test fun cursorTokensCannotAuthorizeResurrectedEntries() {
        val doc=DocumentFactory.blankA4("doc","page","layer",1)
        val history=DocumentHistory()
        history.record(DocumentCommand.AddPage("add","page",doc.pages.single().copy(id="second")),doc,doc)
        val token=history.peek(HistoryDirection.UNDO)!!.summary.token
        assertTrue(history.peek(HistoryDirection.UNDO)!!.summary.scope.requiresConfirmation)
        history.commit(HistoryDirection.UNDO);history.commit(HistoryDirection.REDO)
        assertNotEquals(token,history.peek(HistoryDirection.UNDO)!!.summary.token)
    }
}
