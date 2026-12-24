package com.andyvale.notetaking.data.transfer

import com.andyvale.notetaking.format.xopp.XoppRejected
import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class ImportFailureTest {
    @Test fun providerAndParserDetailsNeverReachFeedback() {
        val privateDetail = "content://test/private/notes"
        for (error in listOf(IllegalStateException(privateDetail), IllegalArgumentException(privateDetail),
            IOException(privateDetail), SecurityException(privateDetail))) {
            assertFalse(importFailure(error).message.contains(privateDetail))
        }
    }

    @Test fun knownReasonsKeepSpecificInstructions() {
        assertTrue(importFailure(ImportRejected(ImportProblem.MISSING_PDF)).message.contains("matching PDF"))
        val reason = XoppRejected.Reason.FONT
        assertEquals(reason.description, importFailure(XoppRejected(reason)).message)
    }

    @Test fun cancellationPropagatesUnchanged() {
        val canceled = CancellationException()
        assertSame(canceled, assertThrows(CancellationException::class.java) { importFailure(canceled) })
    }
}
