package com.andyvale.notetaking.feature.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.core.document.PaperSettings
import java.util.Locale

/** Representative pattern; physical proportions stay accurate even for custom paper sizes. */
@Composable
internal fun PaperPreview(paper: PaperSettings, modifier: Modifier = Modifier) {
    val border = MaterialTheme.colorScheme.outline
    Box(modifier.drawWithCache {
        val scale = minOf((size.width-2.dp.toPx()).coerceAtLeast(0f)/paper.widthPoints,
            (size.height-2.dp.toPx()).coerceAtLeast(0f)/paper.heightPoints)
        val sheet = Size(paper.widthPoints*scale,paper.heightPoints*scale)
        val origin = Offset((size.width-sheet.width)/2f,(size.height-sheet.height)/2f)
        val lineColor = Color(0xFF9CA9BA)
        val strokeWidth = 0.65.dp.toPx()
        onDrawBehind {
            drawRect(Color.White,origin,sheet)
            if (paper.background != PageBackground.Blank) {
                for (i in 1..6) {
                    val squareSpacing=maxOf(sheet.width,sheet.height)/7f
                    val grid=paper.background is PageBackground.SquareGrid
                    val y=origin.y+if(grid) squareSpacing*i else sheet.height*i/7f
                    if(y<origin.y+sheet.height) drawLine(lineColor,Offset(origin.x,y),Offset(origin.x+sheet.width,y),strokeWidth)
                    if (grid) {
                        val x=origin.x+squareSpacing*i
                        if(x<origin.x+sheet.width) drawLine(lineColor,Offset(x,origin.y),Offset(x,origin.y+sheet.height),strokeWidth)
                    }
                }
            }
            drawRect(border,origin,sheet,style=Stroke(0.8.dp.toPx()))
        }
    })
}

@Composable
internal fun NextPageButton(paper: PaperSettings?, onClick: () -> Unit) {
    val pattern=stringResource(when(paper?.background) {
        is PageBackground.Ruled -> R.string.editor_background_ruled
        is PageBackground.SquareGrid -> R.string.editor_background_grid
        else -> R.string.editor_background_blank
    })
    val label=if(paper==null) stringResource(R.string.editor_paper_settings) else
        stringResource(R.string.editor_next_paper_description,pattern,
            paperDimensionText(paper.widthPoints),paperDimensionText(paper.heightPoints))
    IconButton(onClick,enabled=paper!=null,modifier=Modifier.size(48.dp).testTag("paper_settings")
        .semantics { contentDescription=label }) {
        Box(Modifier.size(28.dp)) {
            if(paper!=null) PaperPreview(paper,Modifier.size(28.dp).testTag("next_page_preview"))
            Icon(painterResource(R.drawable.ic_paper_settings),contentDescription=null,
                modifier=Modifier.size(10.dp).align(Alignment.TopEnd))
        }
    }
}

internal fun paperDimensionText(points: Float): String =
    String.format(Locale.ROOT,"%.2f",points.toDouble()*25.4/72).trimEnd('0').trimEnd('.')
