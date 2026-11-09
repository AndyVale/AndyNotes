package com.andyvale.notetaking.core.document

import org.junit.Assert.*
import org.junit.Test

class TextFormattingTest {
    private val draft=TextDraft("doc","page","text","abcdefghij",TextStyle(sizePoints=12.5f),20f,30f,widthPoints=100f,minimumHeightPoints=40f,heightPoints=40f)
    @Test fun absoluteSizeOnlyChangesSelectedCharactersAndWholeFieldEntryClearsOverrides() {
        val changed=draft.changeFontSize(20f,start=2,end=5)
        assertEquals(draft.text,changed.text);assertEquals(12.5f,changed.style.sizePoints,0f)
        assertEquals(listOf(TextSizeRange(2,5,20f)),changed.fontSizes)
        val whole=changed.changeFontSize(18.25f,start=4,end=4)
        assertEquals(18.25f,whole.style.sizePoints,0f);assertTrue(whole.fontSizes.isEmpty())
    }
    @Test fun stepsRetainMixedSizesAndBothFractionalStepRules() {
        val value=draft.copy(fontSizes=listOf(TextSizeRange(2,4,20f)))
        val selected=value.changeFontSize(start=1,end=5)
        assertEquals(listOf(TextSizeRange(1,2,13.5f),TextSizeRange(2,4,21f),TextSizeRange(4,5,13.5f)),selected.fontSizes)
        val percent=value.changeFontSize(proportional=true,start=2,end=4)
        assertEquals(21f,percent.fontSizes.single().sizePoints,0f)
        assertEquals(13.13f,draft.changeFontSize(proportional=true).style.sizePoints,0f)
    }
    @Test fun selectedFormulaSourceExpandsToItsWholeAtomicToken() {
        val value=draft.changeFontSize(24f,start=4,end=5,atomic=listOf(TextSourceRange(2,8)))
        assertEquals(listOf(TextSizeRange(2,8,24f)),value.fontSizes)
    }
    @Test fun overlappingSizeEntrySplitsAndMergesWithoutChangingSourceOrCursor() {
        val old=draft.copy(fontSizes=listOf(TextSizeRange(1,9,20f)),selectionStart=2,selectionEnd=6)
        val next=old.changeFontSize(18f,start=3,end=7)
        assertEquals(listOf(TextSizeRange(1,3,20f),TextSizeRange(3,7,18f),TextSizeRange(7,9,20f)),next.fontSizes)
        assertEquals(old.selectionStart,next.selectionStart);assertEquals(old.selectionEnd,next.selectionEnd);assertEquals(old.text,next.text)
    }
    @Test fun formulaOverflowUsesPaintedBoundsWithoutChangingItsFrame() {
        val page=DocumentFactory.blankA4("doc","page","layer",0).pages.single()
        val text=DocumentElement.TextElement("text","$"+"x"+"$",TextStyle(),20f,20f,100f,40f,2,40f,0,
            TextContentType.MARKDOWN,1,emptyList(),TextPaintedBounds(-40f,0f,900f,40f))
        assertTrue(text.overflows(page));assertEquals(100f,text.widthPoints,0f)
    }
    @Test fun mixedLassoScalingScalesCharacterSizesAndPaintedExtents() {
        val text=DocumentElement.TextElement("text","abc",TextStyle(),10f,20f,100f,40f,2,40f,0,
            TextContentType.MARKDOWN,1,listOf(TextSizeRange(1,2,20f)),TextPaintedBounds(0f,0f,300f,40f))
        val scaled=StrokeTransform(scale=2f).applyElement(text) as DocumentElement.TextElement
        assertEquals(40f,scaled.fontSizes.single().sizePoints,0f);assertEquals(600f,scaled.paintedBounds!!.right,0f)
        assertEquals(text.contentType,scaled.contentType)
    }
    @Test fun menuSelectionRebasesAcrossImeChangesIncludingUnicodeReplacement() {
        assertEquals(5 to 8,rebaseTextSelection("abc def","XXabc def",3,6))
        assertEquals(1 to 4,rebaseTextSelection("abc def","aXYZ def",1,3))
        assertEquals(0 to 2,rebaseTextSelection("\uD83D\uDE00x","\uD83D\uDE01x",0,2))
        assertEquals(3 to 3,rebaseTextSelection("abc","Xabc",2,2))
    }
    @Test fun invalidRangesCannotSplitUnicodeScalarsOrOverlap() {
        for(ranges in listOf(listOf(TextSizeRange(1,3,12f)),listOf(TextSizeRange(0,2,12f),TextSizeRange(1,3,20f)))) {
            try { validateTextSizes("\uD83D\uDE00x",ranges);fail("Malformed formatting accepted") } catch(_:IllegalArgumentException) { }
        }
    }
}
