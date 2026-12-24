package com.andyvale.notetaking.data.transfer

import com.andyvale.notetaking.format.xopp.XoppRejected
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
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

    @Test fun providerTimeoutIsDistinctFromCallerCancellation() {
        val timeout = assertThrows(ImportRejected::class.java) {
            runBlocking { providerOperation<Unit>(timeoutMillis = 10) { awaitCancellation() } }
        }
        assertEquals(ImportProblem.PROVIDER_TIMEOUT, timeout.problem)
        assertThrows(TimeoutCancellationException::class.java) {
            runBlocking {
                withTimeout(50) { providerOperation<Unit> { awaitCancellation() } }
            }
        }
    }

    @Test fun cancellationPropagatesUnchanged() {
        val canceled = CancellationException()
        assertSame(canceled, assertThrows(CancellationException::class.java) { importFailure(canceled) })
    }
}
