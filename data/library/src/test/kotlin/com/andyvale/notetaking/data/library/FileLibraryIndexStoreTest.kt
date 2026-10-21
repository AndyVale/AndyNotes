package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.LibraryFolder
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FileLibraryIndexStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun writeAndLoad_retainsNewestThreeVerifiedIndexes() = runTest {
        val root = temporaryFolder.newFolder("index")
        val store = store(root)
        repeat(5) { revision ->
            store.write(index(revision.toLong(), "folder-$revision"))
        }

        assertEquals(index(4, "folder-4"), store.load())
        assertEquals(
            3,
            root.resolve(".library-index/revisions").listFiles()
                .orEmpty()
                .count { it.extension == "json" },
        )
    }

    @Test
    fun load_corruptNewestIndexFallsBackToPreviousRevision() = runTest {
        val root = temporaryFolder.newFolder("fallback")
        val store = store(root)
        val valid = index(1, "valid")
        store.write(valid)
        root.resolve(".library-index/revisions/00000000000000000002.json")
            .writeText("truncated")

        assertEquals(valid, store.load())
    }

    @Test
    fun load_newerUnsupportedSchemaDoesNotFallBack() = runTest {
        val root = temporaryFolder.newFolder("unsupported-index")
        val store = store(root)
        store.write(index(1, "valid"))
        root.resolve(".library-index/revisions/00000000000000000002.json")
            .writeText("""{"schemaVersion":2,"index":{}}""")

        val failure = runCatching { store.load() }.exceptionOrNull()

        assertTrue(failure is UnsupportedLibraryIndexVersionException)
    }

    private fun TestScope.store(root: java.io.File) = FileLibraryIndexStore(
        rootDirectory = root,
        ioDispatcher = StandardTestDispatcher(testScheduler),
        directorySync = {},
    )

    private fun index(revision: Long, folderId: String) = LibraryIndex(
        revision = revision,
        folders = listOf(
            LibraryFolder(
                id = folderId,
                name = folderId,
                parentId = null,
                createdAtEpochMillis = 0,
            ),
        ),
    )
}
