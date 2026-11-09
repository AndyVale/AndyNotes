package com.andyvale.notetaking.feature.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Coordinates are queried during placement, without publishing geometry into screen state. */
internal class ToolMenuAnchor { var coordinates:LayoutCoordinates?=null }

/** Same anchor/shape/spacing as tool popups, in the editor window for native numeric IME input. */
@Composable
internal fun AnchoredWritingMenu(anchor:ToolMenuAnchor,content:@Composable ()->Unit) {
    val host=remember { ToolMenuAnchor() }
    val density=LocalDensity.current
    val direction=LocalLayoutDirection.current
    val window=LocalWindowInfo.current.containerSize
    val margin=with(density) { 24.dp.roundToPx() }
    val maximumWidth=with(density) { 320.dp.roundToPx() }
    Layout(modifier=Modifier.fillMaxSize().onPlaced { host.coordinates=it },content={
        Surface(modifier=Modifier.testTag("tool_menu"),shape=MaterialTheme.shapes.medium,tonalElevation=4.dp,shadowElevation=6.dp) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { content() }
        }
    }) { children,constraints ->
        val menuWidth=minOf(maximumWidth,(constraints.maxWidth-margin*2).coerceAtLeast(1))
        val menu=children.single().measure(Constraints(minWidth=menuWidth,maxWidth=menuWidth,maxHeight=constraints.maxHeight))
        layout(constraints.maxWidth,constraints.maxHeight) {
            val origin=host.coordinates?.takeIf { it.isAttached }?.positionInRoot() ?: androidx.compose.ui.geometry.Offset.Zero
            val button=anchor.coordinates?.takeIf { it.isAttached }
            val point=button?.positionInRoot() ?: origin
            val size=button?.size ?: IntSize.Zero
            val bounds=IntRect(point.x.roundToInt(),point.y.roundToInt(),point.x.roundToInt()+size.width,point.y.roundToInt()+size.height)
            val preferred=ToolPopupPosition(margin).calculatePosition(bounds,window,direction,IntSize(menu.width,menu.height))
            menu.place((preferred.x-origin.x.roundToInt()).coerceIn(0,(constraints.maxWidth-menu.width).coerceAtLeast(0)),
                (preferred.y-origin.y.roundToInt()).coerceIn(0,(constraints.maxHeight-menu.height).coerceAtLeast(0)))
        }
    }
}
