package com.andyvale.notetaking.data.library

import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

/** Only synthetic notes under the isolated test package. Includes directory sync and recovery checks. */
class SessionPersistenceDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun report(message: String) {
        instrumentation.sendStatus(0, Bundle().apply { putString("stream", "$message\n") })
    }

    private fun memory(label: String) {
        Runtime.getRuntime().gc()
        System.runFinalization()
        Runtime.getRuntime().gc()
        val runtime = Runtime.getRuntime()
        val pss = Debug.MemoryInfo().also(Debug::getMemoryInfo).totalPss
        report("$label heapKiB=${(runtime.totalMemory() - runtime.freeMemory()) / 1024} pssKiB=$pss")
    }

    private fun note(n: Int): NoteDocument {
        val template = DocumentFactory.blankA4("note-$n","first","layer",0)
        val points = List(67) { StrokeSample(it.toFloat(), it / 2f, it.toLong(), .5f) }
        val brush = InkBrush(InkBrushFamily.PRESSURE_PEN, 0xff123456, 2f, .1f)
        return template.copy(pages = List(8) { p ->
            val ink = List(500) { DocumentElement.InkStroke("s-$p-$it", brush, points, it.toLong()) }
            template.pages.single().copy(id = "p-$p", layers = listOf(NoteLayer("l-$p", ink)))
        })
    }

    @Test fun switchNotesThenEditAndRecover(): Unit = runBlocking {
        val context = instrumentation.targetContext
        check(context.packageName.endsWith(".test"))
        val root = File(context.filesDir, "session-${UUID.randomUUID()}")
        val job = SupervisorJob()
        try {
            val store = FileDocumentStore(root, Dispatchers.IO)
            repeat(10) { store.write(note(it)) }
            val repo = DefaultDocumentRepository(store, FileLibraryIndexStore(root, Dispatchers.IO),
                CoroutineScope(job + Dispatchers.Default), CurrentTime { 10 }, IdentityGenerator { UUID.randomUUID().toString() })
            repo.refresh()
            suspend fun open(n: Int): DocumentSession {
                val session = (repo.openDocument("note-$n") as OpenDocumentOutcome.Opened).session
                withTimeout(30000) { session.state.first { !it.verificationPending } }
                return session
            }
            val first = java.lang.ref.WeakReference(open(0))
            suspend fun edit(order: Long, label: String) {
                val stroke = DocumentElement.InkStroke("added-$order",
                    InkBrush(InkBrushFamily.PRESSURE_PEN, 0xff123456, 2f, .1f),
                    listOf(StrokeSample(1f, 2f, 0, .5f)), order)
                val session = open(0)
                val start = SystemClock.elapsedRealtimeNanos()
                val accepted = session.submit(DocumentCommand.AddStroke("cmd-$order", "p-0", "l-0", stroke))
                    as CommandSubmission.Accepted
                val submitted = SystemClock.elapsedRealtimeNanos()
                val saved = checkNotNull(repo.durableSnapshot("note-0"))
                assertEquals(accepted.visibleRevision, saved.revision)
                report("$label submitMs=${(submitted-start)/1e6} durableMs=${(SystemClock.elapsedRealtimeNanos()-start)/1e6}")
            }
            edit(500, "warmup")
            edit(501, "sameNote")
            memory("one")
            val readers = (1..9).map { java.lang.ref.WeakReference(open(it)) }
            memory("ten")
            report("readOnlySessionsAlive=${readers.count { it.get() != null }}")
            val returned = open(0)
            assertSame(first.get(), returned)
            assertTrue(returned.state.value.canUndo)
            edit(502, "afterSwitch")
            assertTrue(returned.undo() is CommandSubmission.Accepted)
            val durable = checkNotNull(repo.durableSnapshot("note-0"))
            assertEquals(502, durable.pages.first().layers.single().elements.size)
            // Collection timing belongs to ART. Exercise the reload path when it ran.
            val reclaimed = readers.indexOfFirst { it.get() == null }
            if (reclaimed >= 0) {
                val restored = open(reclaimed + 1).state.value
                assertFalse(restored.canUndo)
                assertEquals(note(reclaimed + 1), restored.document)
            }
            job.cancelAndJoin()
            val reopened = checkNotNull(FileDocumentStore(root, Dispatchers.IO).load("note-0"))
            assertEquals(durable, reopened)
        } finally {
            job.cancelAndJoin()
            root.deleteRecursively()
        }
    }
}
