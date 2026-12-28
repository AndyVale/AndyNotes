package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.CommandResult
import com.andyvale.notetaking.core.document.DocumentCommand
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.DocumentFactory
import com.andyvale.notetaking.core.document.InkBrush
import com.andyvale.notetaking.core.document.InkBrushFamily
import com.andyvale.notetaking.core.document.NoteDocument
import com.andyvale.notetaking.core.document.NoteLayer
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.core.document.PaperSettings
import com.andyvale.notetaking.core.document.StrokeSample
import com.andyvale.notetaking.core.document.StrokeTransform
import com.andyvale.notetaking.core.document.applyCommand
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FileDocumentStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()
    @Test fun switchingAmongSmallNotesDoesNotEncodeUnchangedInkAgain() = runTest {
        val store = FileDocumentStore(temporaryFolder.newFolder(), StandardTestDispatcher(testScheduler), {})
        val source = addStroke(blankDocument(), "ink", 0)
        val page = source.pages.single()
        val stroke = page.layers.single().elements.single() as DocumentElement.InkStroke
        var reads = 0
        val samples = object : AbstractList<StrokeSample>() {
            override val size = stroke.samples.size
            override fun get(index: Int): StrokeSample {
                reads++
                return stroke.samples[index]
            }
        }
        val ink = page.copy(layers = listOf(NoteLayer("layer", listOf(stroke.copy(samples = samples)))))
        val note = source.copy(pages = listOf(ink))
        store.write(note)
        assertTrue(reads > 0)
        repeat(9) { store.write(blankDocument().copy(id = "other-$it")) }
        reads = 0
        store.write(note.copy(revision = note.revision + 1, title = "Renamed"))
        assertEquals(0, reads)
    }

    @Test fun repeatedMovesFromPackedSamplesPersistFinalCoordinates() = runTest {
        val store = FileDocumentStore(temporaryFolder.newFolder(), StandardTestDispatcher(testScheduler), {})
        val first = addStroke(blankDocument(), "ink", 0)
        store.write(first)
        val reopened = checkNotNull(store.load(first.id))
        fun NoteDocument.ink() = pages.single().layers.single().elements.single() as DocumentElement.InkStroke
        val original = reopened.ink()
        val moved = StrokeTransform(dx = 8f, dy = -3f).apply(StrokeTransform(dx = -1f, dy = 4f).apply(original))
        val command = DocumentCommand.EditStrokes("move", "page", mapOf("ink" to original), mapOf("ink" to moved))
        val result = reopened.applyCommand(command, updatedAtEpochMillis = 3) as CommandResult.Applied
        store.write(result.document)
        assertEquals(StrokeSample(17f, 11f, 0, pressure = 0.5f), checkNotNull(store.load(first.id)).ink().samples.single())
        assertEquals(10f, original.samples.single().xPoints)
    }

    @Test fun previewIdentityFollowsVerifiedBytesAndDropsOnEdit()=runTest {
        val store=FileDocumentStore(temporaryFolder.newFolder(),StandardTestDispatcher(testScheduler),{})
        val first=addStroke(blankDocument(),"first",0)
        store.write(first)
        val digest=checkNotNull(first.pages.single().verifiedRecord)
        val reopened=checkNotNull(store.load(first.id))
        assertEquals(digest,reopened.pages.single().verifiedRecord)
        val changed=addStroke(reopened,"second",1)
        assertEquals(null,changed.pages.single().verifiedRecord)
        store.write(changed)
        assertTrue(checkNotNull(changed.pages.single().verifiedRecord)!=digest)
        assertEquals(digest,reopened.pages.single().verifiedRecord)
    }

    @Test fun checksumFailureOnLaterPageDoesNotPermitPartialWrite()=runTest {
        val root=temporaryFolder.newFolder()
        val store=FileDocumentStore(root,StandardTestDispatcher(testScheduler),{})
        val blank=blankDocument()
        store.write(blank)
        val ink=addStroke(blank,"stroke",0).pages.single()
        val second=ink.copy(id="second",layers=listOf(ink.layers.single().copy(id="other")))
        val latest=blank.copy(pages=blank.pages+second,revision=1,updatedAtEpochMillis=2)
        store.write(latest)
        val record=root.resolve("document/pages").listFiles().orEmpty().single()
        record.writeBytes(record.readBytes().apply { this[lastIndex]=(last()+1).toByte() })
        val opening=checkNotNull(store.open(blank.id))
        assertTrue(opening.initial.pages.last().pendingContent)
        assertTrue(runCatching { store.write(opening.initial) }.isFailure)
        assertTrue(runCatching { opening.verify({ null }) {} }.isFailure)
        assertEquals(blank,store.load(blank.id))
    }

    @Test
    fun schemaFiveRetainsExactPdfGeometryAndSchemaThreeStillOpens() = runTest {
        val root=temporaryFolder.newFolder("pdf-schema")
        val store=FileDocumentStore(root,StandardTestDispatcher(testScheduler),directorySync={})
        val base=blankDocument()
        val geometry=com.andyvale.notetaking.core.document.PdfPageGeometry(
            com.andyvale.notetaking.core.document.PdfBox(0.0,0.0,420.123456,595.987654),
            com.andyvale.notetaking.core.document.PdfBox(0.0,0.0,420.123456,595.987654),0,1.0,420.123456,595.987654,
            com.andyvale.notetaking.core.document.PdfTransform(1.0,0.0,0.0,-1.0,0.0,595.987654))
        val background=PageBackground.Pdf(com.andyvale.notetaking.core.document.PdfAssetReference(base.id,"original","a".repeat(64)),0,geometry)
        val pdf=base.copy(pages=listOf(base.pages.single().copy(widthPoints=geometry.widthPoints.toFloat(),heightPoints=geometry.heightPoints.toFloat(),background=background)))
        store.stageImport(pdf)
        assertTrue(store.scan().summaries.isEmpty())
        store.publishImport(pdf.id)
        assertEquals(pdf,store.load(pdf.id))
        store.stageImport(base.copy(id="interrupted"))
        store.discardInterruptedImports()
        assertEquals(null,store.load("interrupted"))
        assertEquals(pdf,store.load(pdf.id))
        val legacy=base.copy(id="legacy")
        store.write(legacy)
        val snapshot=java.io.File(root,"legacy/revisions").listFiles()!!.single { it.extension=="json" }
        snapshot.writeText(snapshot.readText().replace("\"schemaVersion\":15","\"schemaVersion\":3"))
        assertEquals(legacy,store.load(legacy.id))
    }

    @Test
    fun scaledRotatedAndMirroredInkReopensWithBrushAndMetadata() = runTest {
        val root=temporaryFolder.newFolder("transformed-strokes")
        val store=FileDocumentStore(root,StandardTestDispatcher(testScheduler),directorySync={})
        val original=addStroke(blankDocument(),"source",0)
        val source=original.pages.single().layers.single().elements.single() as DocumentElement.InkStroke
        val changed=com.andyvale.notetaking.core.document.StrokeTransform(20f,30f,1.7f,0.8f,mirrorX=true).apply(source)
        val edited=(original.applyCommand(DocumentCommand.EditStrokes("transform","page",mapOf(source.id to source),mapOf(source.id to changed)),30) as CommandResult.Applied).document
        store.write(edited)
        assertEquals(edited,FileDocumentStore(root,StandardTestDispatcher(testScheduler),directorySync={}).load(edited.id))
    }

    @Test
    fun sideStretchedAndFlippedPathsReopenWithOriginalPenThickness() = runTest {
        val root=temporaryFolder.newFolder("stretched-strokes")
        val store=FileDocumentStore(root,StandardTestDispatcher(testScheduler),directorySync={})
        val original=addStroke(blankDocument(),"source",0)
        val source=original.pages.single().layers.single().elements.single() as DocumentElement.InkStroke
        val stretched=com.andyvale.notetaking.core.document.StrokeTransform(20f,30f,stretchX=-2f,stretchY=0.5f).apply(source)
        val changed=(original.applyCommand(DocumentCommand.EditStrokes("stretch","page",mapOf(source.id to source),mapOf(source.id to stretched)),30) as CommandResult.Applied).document
        store.write(changed)
        assertEquals(changed,FileDocumentStore(root,StandardTestDispatcher(testScheduler),directorySync={}).load(changed.id))
        assertEquals(source.brush,stretched.brush)
    }

    @Test
    fun insertedAndRecoloredCopiesReopenWithoutMigrationOrClipboardState() = runTest {
        val root=temporaryFolder.newFolder("clipboard-strokes")
        val store=FileDocumentStore(root,StandardTestDispatcher(testScheduler),directorySync={})
        val original=addStroke(blankDocument(),"source",0)
        val source=original.pages.single().layers.single().elements.single() as DocumentElement.InkStroke
        val copy=source.copy(id="copy",captureOrder=1,brush=source.brush.copy(colorArgb=0xFF7A23BE),
            samples=source.samples.map { it.copy(xPoints=it.xPoints-1000,isInterpolated=true) })
        val inserted=(original.applyCommand(DocumentCommand.EditStrokes("paste","page",emptyMap(),emptyMap(),mapOf("layer" to listOf(copy))),30) as CommandResult.Applied).document
        store.write(inserted)
        val reopened=FileDocumentStore(root,StandardTestDispatcher(testScheduler),directorySync={}).load(original.id)
        assertEquals(inserted,reopened)
        assertEquals(listOf(source,copy),reopened!!.pages.single().layers.single().elements)
    }

    @Test
    fun movedOffPageStrokesReopenWithAllInputMetadataAndDeletionRetainsLayers() = runTest {
        val root=temporaryFolder.newFolder("selected-strokes")
        val store=FileDocumentStore(root,StandardTestDispatcher(testScheduler),directorySync={})
        val original=addStroke(blankDocument(),"source",0)
        val source=original.pages.single().layers.single().elements.single() as DocumentElement.InkStroke
        val moved=source.copy(samples=source.samples.map { it.copy(xPoints=it.xPoints-1000,yPoints=it.yPoints+1000,
            tiltRadians=0.2f,orientationRadians=0.4f,isInterpolated=true) })
        val edited=(original.applyCommand(DocumentCommand.EditStrokes("move","page",mapOf(source.id to source),mapOf(source.id to moved)),30) as CommandResult.Applied).document
        store.write(edited)
        val reopened=FileDocumentStore(root,StandardTestDispatcher(testScheduler),directorySync={}).load(original.id)
        assertEquals(edited,reopened)
        val deleted=(edited.applyCommand(DocumentCommand.EditStrokes("delete","page",mapOf(moved.id to moved),mapOf(moved.id to null)),40) as CommandResult.Applied).document
        store.write(deleted)
        assertEquals(deleted,store.load(deleted.id))
        assertEquals(1,store.load(deleted.id)!!.pages.single().layers.size)
    }

    @Test
    fun versionThreeRetainsPaperPresetAndVersionTwoDefaultsToInheritance() = runTest {
        val root = temporaryFolder.newFolder("paper-preset")
        val store = FileDocumentStore(root, StandardTestDispatcher(testScheduler), directorySync = {})
        val initial = blankDocument().copy(newPagePreset = PaperSettings(300f, 400f, PageBackground.Ruled()))
        store.write(initial)
        assertEquals(initial, store.load(initial.id))
        val snapshot = root.resolve("document/revisions/00000000000000000000.json")
        // A hand-authored v2 fixture intentionally omits the new optional field.
        snapshot.writeText("""{"schemaVersion":2,"document":{"id":"document","title":"Untitled note","revision":0,"createdAtEpochMillis":1,"updatedAtEpochMillis":1,"pages":[{"id":"page","widthPoints":595.2756,"heightPoints":841.8898,"background":{"type":"blank"},"layers":[{"id":"layer","elements":[]}]}]}}""")
        assertEquals(blankDocument(), store.load("document"))
    }

    @Test
    fun writeAndLoad_retainsCutPiecesAndInterpolatedProvenance() = runTest {
        val store = FileDocumentStore(temporaryFolder.newFolder("cut-pieces"),
            StandardTestDispatcher(testScheduler), directorySync = {})
        val original = addStroke(blankDocument(), "source", 0)
        val source = original.pages.single().layers.single().elements.single() as DocumentElement.InkStroke
        val piece = source.copy(id = "piece", samples = source.samples.map { it.copy(isInterpolated = true) })
        val cut = (original.applyCommand(DocumentCommand.EraseStrokeParts("cut", "page", mapOf(source.id to listOf(piece))), 30) as CommandResult.Applied).document
        store.write(cut)
        assertEquals(cut, store.load(cut.id))
    }

    @Test
    fun writeAndLoad_retainsNewestThreeVerifiedRevisions() = runTest {
        val root = temporaryFolder.newFolder("library")
        val store = FileDocumentStore(
            root,
            StandardTestDispatcher(testScheduler),
            directorySync = {},
        )
        var document = blankDocument()
        store.write(document)
        repeat(5) { index ->
            document = addStroke(document, "stroke-$index", index.toLong())
            store.write(document)
        }

        assertEquals(document, store.load(document.id))
        val revisionFiles = root.resolve("document/revisions").listFiles()
            .orEmpty()
            .filter { it.extension == "json" }
        assertEquals(3, revisionFiles.size)
    }

    @Test
    fun load_corruptNewestRevisionFallsBackToPreviousValidRevision() = runTest {
        val root = temporaryFolder.newFolder("recovery")
        val store = FileDocumentStore(
            root,
            StandardTestDispatcher(testScheduler),
            directorySync = {},
        )
        val revisionOne = addStroke(blankDocument(), "stroke", 0)
        store.write(revisionOne)
        root.resolve("document/revisions/00000000000000000002.json")
            .writeText("truncated")

        assertEquals(revisionOne, store.load(revisionOne.id))
        assertNotNull(store.scan().summaries.singleOrNull())
    }

    @Test
    fun write_corruptMatchingRevisionIsQuarantinedAndReplaced() = runTest {
        val root = temporaryFolder.newFolder("replacement")
        val store = FileDocumentStore(
            root,
            StandardTestDispatcher(testScheduler),
            directorySync = {},
        )
        val document = addStroke(blankDocument(), "stroke", 0)
        val revisionsDirectory = root.resolve("document/revisions")
        val revisionFile = revisionsDirectory.resolve("00000000000000000001.json")
        revisionsDirectory.mkdirs()
        revisionFile.writeText("truncated")

        store.write(document)

        assertEquals(document, store.load(document.id))
        assertEquals(
            1,
            revisionsDirectory.listFiles()
                .orEmpty()
                .count { it.name.endsWith(".corrupt") },
        )
    }

    @Test
    fun load_newerUnsupportedSchemaDoesNotFallBackAndRiskOverwrite() = runTest {
        val root = temporaryFolder.newFolder("unsupported")
        val store = FileDocumentStore(
            root,
            StandardTestDispatcher(testScheduler),
            directorySync = {},
        )
        val document = addStroke(blankDocument(), "stroke", 0)
        store.write(document)
        root.resolve("document/revisions/00000000000000000002.json")
            .writeText("""{"schemaVersion":99,"document":{}}""")

        val failure = runCatching { store.load(document.id) }.exceptionOrNull()

        assertTrue(failure is UnsupportedStorageVersionException)
    }

    @Test
    fun writeAndLoad_retainsMultiplePagesAndPaperBackgrounds() = runTest {
        val root = temporaryFolder.newFolder("paper-backgrounds")
        val store = FileDocumentStore(
            root,
            StandardTestDispatcher(testScheduler),
            directorySync = {},
        )
        val initial = blankDocument()
        val document = initial.copy(
            revision = 1,
            pages = listOf(
                initial.pages.single().copy(background = PageBackground.Ruled()),
                NotePage(
                    id = "page-2",
                    widthPoints = initial.pages.single().widthPoints,
                    heightPoints = initial.pages.single().heightPoints,
                    background = PageBackground.SquareGrid(),
                    layers = listOf(NoteLayer("layer-2", emptyList())),
                ),
            ),
        )

        store.write(document)

        assertEquals(document, store.load(document.id))
        val encoded = root.resolve("document/revisions/00000000000000000001.json").readText()
        assertTrue(encoded.contains("\"schemaVersion\":15"))
    }

    @Test
    fun load_acceptsLegacyVersionOneBlankDocument() = runTest {
        val root = temporaryFolder.newFolder("legacy-v1")
        val revisions = root.resolve("document/revisions")
        assertTrue(revisions.mkdirs())
        revisions.resolve("00000000000000000000.json").writeText(
            """{"schemaVersion":1,"document":{"id":"document","title":"Untitled note","revision":0,"createdAtEpochMillis":1,"updatedAtEpochMillis":1,"pages":[{"id":"page","widthPoints":595.2756,"heightPoints":841.8898,"background":{"type":"blank"},"layers":[{"id":"layer","elements":[]}]}]}}""",
        )
        val store = FileDocumentStore(
            root,
            StandardTestDispatcher(testScheduler),
            directorySync = {},
        )

        assertEquals(blankDocument(), store.load("document"))
    }

    @Test
    fun delete_removesThePrivateDocumentDirectory() = runTest {
        val root = temporaryFolder.newFolder("delete")
        val store = FileDocumentStore(
            root,
            StandardTestDispatcher(testScheduler),
            directorySync = {},
        )
        val document = blankDocument()
        store.write(document)

        store.delete(document.id)

        assertEquals(null, store.load(document.id))
        assertTrue(!root.resolve(document.id).exists())
        assertTrue(root.resolve(".trash").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun delete_retriesCleanupOfPreviouslyStagedDocument() = runTest {
        val root = temporaryFolder.newFolder("retry-delete")
        val stagedDeletion = root.resolve(".trash/document-interrupted/revisions")
        assertTrue(stagedDeletion.mkdirs())
        stagedDeletion.resolve("revision.json").writeText("staged")
        val store = FileDocumentStore(
            root,
            StandardTestDispatcher(testScheduler),
            directorySync = {},
        )

        store.delete("document")

        assertTrue(root.resolve(".trash").listFiles().orEmpty().isEmpty())
    }

    private fun blankDocument(): NoteDocument = DocumentFactory.blankA4(
        documentId = "document",
        pageId = "page",
        layerId = "layer",
        createdAtEpochMillis = 1,
    )

    private fun addStroke(
        document: NoteDocument,
        id: String,
        captureOrder: Long,
    ): NoteDocument = (document.applyCommand(
        command = DocumentCommand.AddStroke(
            commandId = "command-$id",
            pageId = "page",
            layerId = "layer",
            stroke = DocumentElement.InkStroke(
                id = id,
                brush = InkBrush(
                    InkBrushFamily.PRESSURE_PEN,
                    colorArgb = 0xFF000000,
                    sizePoints = 2.4f,
                    epsilonPoints = 0.1f,
                ),
                samples = listOf(StrokeSample(10f, 10f, 0, pressure = 0.5f)),
                captureOrder = captureOrder,
            ),
        ),
        updatedAtEpochMillis = 2 + captureOrder,
    ) as CommandResult.Applied).document
}
