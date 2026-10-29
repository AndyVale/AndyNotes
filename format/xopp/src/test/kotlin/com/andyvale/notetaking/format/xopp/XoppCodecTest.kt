package com.andyvale.notetaking.format.xopp

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CancellationException
import java.util.zip.GZIPOutputStream
import org.junit.Assert.*
import org.junit.Test

class XoppCodecTest {
    @Test fun onePointStrokesAreRefusedLikeTheDesktopBaseline() {
        val xml=document("<stroke tool=\"pen\" color=\"#112233ff\" width=\"2.75\">1 2</stroke>")
        reject(xml,XoppRejected.Reason.INVALID)
    }
    private fun gzip(xml: String): ByteArray = ByteArrayOutputStream().also { bytes -> GZIPOutputStream(bytes).use { it.write(xml.toByteArray()) } }.toByteArray()
    private fun document(objects: String = "", background: String = "<background type=\"solid\" color=\"#ffffffff\" style=\"plain\"/>") =
        "<xournal fileversion=\"4\"><page width=\"595.25\" height=\"842\">$background<layer name=\"First\">$objects</layer></page></xournal>"
    private fun reject(xml: String, reason: XoppRejected.Reason, limits: XoppLimits = XoppLimits()) {
        try { XoppCodec(limits).read(ByteArrayInputStream(gzip(xml))); fail("Unsafe input accepted") }
        catch (failure: XoppRejected) { assertEquals(reason,failure.reason) }
    }
    private fun fixture(name: String) = File("../../testing/xopp/fixtures/$name.xopp").inputStream()
    @Test fun desktopNativeFixturesKeepOrderPhysicalWidthsFontsAndExactFormulaSource() {
        val note = XoppCodec().read(fixture("native-authored"))
        assertEquals(6,note.pages.size); assertEquals(2,note.pages.first().layers.size)
        assertEquals("Lower ink",note.pages.first().layers.first().name)
        val stroke = note.pages.first().layers.first().elements[2] as XoppElement.Stroke
        assertEquals(listOf(1.25f,3.5f,7.75f),stroke.segmentWidths)
        assertEquals(4,stroke.points.size);assertFalse(stroke.highlighter)
        assertTrue(note.pages.first().layers.first().elements[3] is XoppElement.Stroke)
        assertEquals(12,note.pages[1].layers.first().elements.size)
        val formula = XoppCodec().read(fixture("formula-authored")).pages.first().layers.first().elements.single() as XoppElement.Formula
        assertEquals("\\frac{1}{2}+x^2",formula.source)
        assertTrue(formula.encoded.decodeToString().startsWith("%PDF-"))
    }
    @Test fun dependenciesRemainExplicitRequestsWithInheritedOneBasedPageReferences() {
        val note = XoppCodec().read(fixture("attached"))
        assertEquals((0..4).toList(),note.pages.map { (it.background as XoppBackground.Pdf).page })
        assertEquals(setOf("background-source.pdf"),note.pages.map { (it.background as XoppBackground.Pdf).filename }.toSet())
        assertTrue((XoppCodec().read(fixture("attachment-candidate")).pages.first().background as XoppBackground.Pdf).attached)
    }
    @Test fun unknownContentAndNonNativeOpacityAreRefusedInsteadOfDropped() {
        try { XoppCodec().read(fixture("unsupported-probe")); fail() } catch (failure: XoppRejected) { assertEquals(XoppRejected.Reason.UNSUPPORTED,failure.reason) }
        reject(document("<stroke tool=\"pen\" color=\"#11223340\" width=\"2\">1 2 3 4</stroke>"),XoppRejected.Reason.UNSUPPORTED)
        reject(document("<stroke tool=\"pen\" color=\"#112233ff\" width=\"2\" fill=\"255\">1 2 3 4</stroke>"),XoppRejected.Reason.UNSUPPORTED)
        reject(document("<audio/>"),XoppRejected.Reason.UNSUPPORTED)
    }
    @Test fun dtdEntitiesNamespacesAndInstructionsAreRefused() {
        val declarations = listOf("<!DOCTYPE xournal>","<!DOCTYPE xournal [<!ENTITY e SYSTEM 'file:///private-sentinel'>]>","<!DOCTYPE xournal SYSTEM 'https://attacker.invalid/data'>")
        declarations.forEach { reject(it+document(),XoppRejected.Reason.UNSUPPORTED) }
        reject("<?fetch href='https://attacker.invalid'?>"+document(),XoppRejected.Reason.UNSUPPORTED)
        reject(document("<text xmlns=\"urn:other\"/>"),XoppRejected.Reason.UNSUPPORTED)
        reject(document().replace("<xournal ","<xournal xmlns:unused=\"urn:unknown\" "),XoppRejected.Reason.UNSUPPORTED)
    }
    @Test fun unsafeDependencyReferencesCannotBecomeFilesystemAuthority() {
        listOf("../secret.pdf","/private/secret.pdf","file:secret.pdf","https://host/a.pdf","a\\b.pdf").forEach { name ->
            reject(document(background="<background type=\"pdf\" domain=\"absolute\" filename=\"$name\" pageno=\"1\"/>"),XoppRejected.Reason.REFERENCE)
        }
        reject(document(background="<background type=\"pdf\" pageno=\"1\"/>"),XoppRejected.Reason.REFERENCE)
    }
    @Test fun nonFiniteGeometryInvalidWidthCountsAndUnsupportedFontsAreRefused() {
        for (value in listOf("NaN","Infinity","-1","0","100001")) reject(document().replace("595.25",value),XoppRejected.Reason.INVALID)
        reject(document("<stroke tool=\"pen\" color=\"#112233ff\" width=\"2 1\">1 2 3 4 5 6</stroke>"),XoppRejected.Reason.INVALID)
        reject(document("<text font=\"Helvetica\" size=\"12\" x=\"1\" y=\"2\" color=\"#112233ff\">x</text>"),XoppRejected.Reason.FONT)
    }
    @Test fun compressedDecompressedObjectAndSampleLimitsAreEnforced() {
        reject(document(),XoppRejected.Reason.LIMIT,XoppLimits(compressedBytes=8))
        reject(document(),XoppRejected.Reason.LIMIT,XoppLimits(decompressedBytes=32))
        reject(document("<text font=\"DejaVu Sans\" size=\"12\" x=\"1\" y=\"2\" color=\"#112233ff\">"+"x".repeat(10000)+"</text>"),XoppRejected.Reason.LIMIT,XoppLimits(objectCharacters=100))
        reject(document(),XoppRejected.Reason.LIMIT,XoppLimits(pages=0))
        reject(document("<stroke tool=\"pen\" color=\"#112233ff\" width=\"2\">1 2 3 4 5 6</stroke>"),XoppRejected.Reason.LIMIT,XoppLimits(samples=2))
    }
    @Test fun malformedBase64AndOversizedAssetsAreRefusedBeforeDecoding() {
        val img="<image left=\"0\" top=\"0\" right=\"10\" bottom=\"10\">@@@@</image>"
        reject(document(img),XoppRejected.Reason.INVALID)
        reject(document(img.replace("@@@@","A".repeat(1000))),XoppRejected.Reason.LIMIT,XoppLimits(decodedAssetBytes=100))
    }
    @Test fun cancellationAndDeadlineCloseInputWithoutReturningPartialDocument() {
        var closed=false
        val input=object: ByteArrayInputStream(gzip(document())) { override fun close() { closed=true;super.close() } }
        try { XoppCodec().read(input) { throw CancellationException() }; fail() } catch (_: CancellationException) { }
        assertTrue(closed)
        var now=0L
        try { XoppCodec(XoppLimits(milliseconds=1)) { now+=2000000; now }.read(ByteArrayInputStream(gzip(document())));fail() }
        catch (failure: XoppRejected) { assertEquals(XoppRejected.Reason.LIMIT,failure.reason) }
    }
    @Test fun renamedZipTruncationAndDamagedGzipAreRefused() {
        try { XoppCodec().read(ByteArrayInputStream(byteArrayOf(80,75,3,4))); fail() }
        catch (failure: XoppRejected) { assertEquals(XoppRejected.Reason.FORMAT,failure.reason) }
        val bytes=gzip(document());bytes[bytes.lastIndex]=(bytes.last()+1).toByte()
        try { XoppCodec().read(ByteArrayInputStream(bytes));fail() } catch (_: XoppRejected) { }
        reject(document().dropLast(8),XoppRejected.Reason.INVALID)
    }
}
