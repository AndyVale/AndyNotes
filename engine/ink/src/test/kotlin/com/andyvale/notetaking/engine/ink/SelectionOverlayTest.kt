package com.andyvale.notetaking.engine.ink

import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class SelectionOverlayTest {
    @Test fun crowdedSelectionCornersChooseTheDotUnderThePen() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val dp=context.resources.displayMetrics.density
        val overlay=SelectionOverlay(context) {}
        overlay.layout(0,0,(600*dp).toInt(),(600*dp).toInt())
        val frame=RectF(200*dp,200*dp,218*dp,217*dp)
        overlay.update(frame,Matrix(),frame)
        for(action in listOf(SelectionAction.SCALE_TL,SelectionAction.SCALE_TR,SelectionAction.SCALE_BL,SelectionAction.SCALE_BR)) {
            val dot=overlay.actionBounds(action)
            assertEquals(action,overlay.actionAt(dot.centerX(),dot.centerY()))
        }
    }
    @Test fun bottomActionsUseDuplicateCopyCutDeleteOrder() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val density=context.resources.displayMetrics.density
        val overlay=SelectionOverlay(context) { }
        overlay.layout(0,0,(600*density).toInt(),(600*density).toInt())
        overlay.update(RectF(250*density,250*density,260*density,260*density),Matrix())
        val actions=listOf(SelectionAction.DUPLICATE,SelectionAction.COPY,SelectionAction.CUT,SelectionAction.DELETE)
        val positions=actions.map { overlay.actionBounds(it) }
        assertEquals(positions.map { it.left }.sorted(),positions.map { it.left })
        assertTrue(positions.all { it.top==positions.first().top })
    }

    @Test fun textShowsEditAndHidesIncompatibleTransformTargets() {
        val context=ApplicationProvider.getApplicationContext<Context>();val density=context.resources.displayMetrics.density
        val overlay=SelectionOverlay(context) {};overlay.compatibleOnly=true;overlay.canEditText=true
        overlay.layout(0,0,(600*density).toInt(),(600*density).toInt());overlay.update(RectF(200f,200f,260f,230f),Matrix())
        assertEquals(48*density,overlay.actionBounds(SelectionAction.EDIT).width(),.01f)
        for(action in listOf(SelectionAction.ROTATE,SelectionAction.MIRROR_H,SelectionAction.MIRROR_V,SelectionAction.RESIZE_L,SelectionAction.RESIZE_R,SelectionAction.RESIZE_T,SelectionAction.RESIZE_B))assertTrue(overlay.actionBounds(action).isEmpty)
        assertTrue(overlay.actionBounds(SelectionAction.SCALE_BR).width()>0)
    }

    @Test fun narrowAndOffPageControlsKeepTargetsSeparateAndCentralGrabClear() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val density=context.resources.displayMetrics.density
        for(width in listOf(180,240,288,600)) for(offPage in listOf(false,true)) {
            val overlay=SelectionOverlay(context) { }
            overlay.layout(0,0,(width*density).toInt(),(600*density).toInt())
            val x=if(offPage) -1000f else width*density/2
            overlay.update(RectF(x,200*density,x+2*density,202*density),Matrix())
            val rectangles=SelectionAction.entries.filter { it !in listOf(SelectionAction.PASTE,SelectionAction.EDIT,SelectionAction.CONVERT_FORMULA) }.map { overlay.actionBounds(it) }
            rectangles.forEach { rect ->
                assertEquals(48*density,rect.width(),0.01f);assertEquals(48*density,rect.height(),0.01f)
                assertTrue(rect.left>=0 && rect.top>=0 && rect.right<=overlay.width && rect.bottom<=overlay.height)
                assertFalse("Grab overlaps $rect at width $width",RectF.intersects(rect,overlay.grabBounds))
            }
            rectangles.forEachIndexed { i,a -> rectangles.drop(i+1).forEach { b ->
                assertFalse("Controls overlap at width $width",RectF.intersects(a,b))
            } }
        }
    }
    @Test fun formulaConversionIsExplicitAndDoesNotExposeTextOrUnsupportedTransforms() {
        val context=ApplicationProvider.getApplicationContext<Context>();val density=context.resources.displayMetrics.density
        val overlay=SelectionOverlay(context) {};overlay.compatibleOnly=true;overlay.canConvertFormula=true
        overlay.layout(0,0,(600*density).toInt(),(600*density).toInt());overlay.update(RectF(200f,200f,260f,230f),Matrix())
        assertEquals(48*density,overlay.actionBounds(SelectionAction.CONVERT_FORMULA).width(),.01f)
        assertTrue(overlay.actionBounds(SelectionAction.EDIT).isEmpty)
        assertTrue(overlay.actionBounds(SelectionAction.ROTATE).isEmpty)
    }
}
