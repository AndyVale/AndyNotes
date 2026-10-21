package com.andyvale.notetaking.data.library

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.LibraryFolder
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FileDocumentStoreDeviceTest {
    @Test
    fun privateRevision_survivesStoreRecreation() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val root = File(context.filesDir, "store-test-${UUID.randomUUID()}")
        try {
            val document = DocumentFactory.blankA4(
                documentId = "document",
                pageId = "page",
                layerId = "layer",
                createdAtEpochMillis = 1,
            )
            FileDocumentStore(root, Dispatchers.IO).write(document)

            val reopened = FileDocumentStore(root, Dispatchers.IO).load(document.id)

            assertEquals(document, reopened)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun nestedLibraryIndex_survivesStoreRecreation() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val root = File(context.filesDir, "index-test-${UUID.randomUUID()}")
        try {
            val index = LibraryIndex(
                revision = 1,
                folders = listOf(
                    LibraryFolder("courses", "Courses", null, 1),
                    LibraryFolder("physics", "Physics", "courses", 2),
                ),
                placements = listOf(DocumentPlacement("document", "physics")),
            )
            FileLibraryIndexStore(root, Dispatchers.IO).write(index)

            val reopened = FileLibraryIndexStore(root, Dispatchers.IO).load()

            assertEquals(index, reopened)
        } finally {
            root.deleteRecursively()
        }
    }
}
