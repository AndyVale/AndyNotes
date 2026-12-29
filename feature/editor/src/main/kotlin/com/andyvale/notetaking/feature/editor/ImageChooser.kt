package com.andyvale.notetaking.feature.editor

import android.graphics.RectF
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.andyvale.notetaking.core.contracts.ImageImportResult.Failure
import kotlin.math.roundToInt

/** Keep registration stable through recreation. A late result belongs to its original frame. */
@Composable
internal fun rememberImagePicker(onResult: (String, String?) -> Unit, onFailure: (String) -> Unit): (String, Boolean) -> Unit {
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val complete: (android.net.Uri?) -> Unit = { uri ->
        pending?.let { onResult(it, uri?.toString()) }
        pending = null
    }
    val gallery = rememberLauncherForActivityResult(PickVisualMedia(), complete)
    val files = rememberLauncherForActivityResult(OpenDocument(), complete)
    val unavailable = stringResource(R.string.editor_image_unavailable)
    return { operation, fromFiles ->
        if (pending == null) {
            pending = operation
            try {
                if (fromFiles) files.launch(arrayOf("image/*"))
                else gallery.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
            } catch (_: android.content.ActivityNotFoundException) {
                pending = null
                onFailure(unavailable)
            }
        }
    }
}

@Composable
internal fun ImageChooser(
    frame: ImageFrame,
    projected: State<RectF?>,
    choose: (String, Boolean) -> Unit,
    cancel: () -> Unit,
) {
    val rect = projected.value ?: return
    val accent = MaterialTheme.colorScheme.primary
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val visible = RectF(rect)
        if (!visible.intersect(0f, 0f, w.toFloat(), h.toFloat())) return@BoxWithConstraints
        Canvas(Modifier.fillMaxSize()) {
            val origin = Offset(rect.left, rect.top)
            val extent = Size(rect.width(), rect.height())
            drawRect(accent.copy(alpha = .08f), origin, extent)
            drawRect(accent, origin, extent, style = Stroke(2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))))
        }
        Surface(
            modifier = Modifier.offset {
                val width = (if (frame.loading) 96.dp else 144.dp).roundToPx()
                val height = 48.dp.roundToPx()
                IntOffset((visible.centerX() - width / 2).roundToInt().coerceIn(0, (w - width).coerceAtLeast(0)),
                    (visible.centerY() - height / 2).roundToInt().coerceIn(0, (h - height).coerceAtLeast(0)))
            },
            shape = RoundedCornerShape(24.dp), tonalElevation = 4.dp, shadowElevation = 4.dp,
        ) {
            Row {
                if (frame.loading) CircularProgressIndicator(Modifier.size(48.dp).padding(12.dp))
                else {
                    IconButton({ choose(frame.operationId, false) }, Modifier.testTag("image_gallery")) {
                        Icon(painterResource(R.drawable.ic_image), stringResource(R.string.editor_image_gallery))
                    }
                    IconButton({ choose(frame.operationId, true) }, Modifier.testTag("image_files")) {
                        Icon(painterResource(R.drawable.ic_image_files), stringResource(R.string.editor_image_files))
                    }
                }
                IconButton(cancel, Modifier.testTag("image_cancel")) {
                    Icon(painterResource(R.drawable.ic_image_cancel), stringResource(R.string.editor_image_cancel))
                }
            }
        }
        frame.failure?.let {
            val edge = if (visible.centerY() < h / 2f) androidx.compose.ui.Alignment.BottomCenter
                else androidx.compose.ui.Alignment.TopCenter
            Surface(Modifier.align(edge), color = MaterialTheme.colorScheme.errorContainer) {
                Text(stringResource(when (it) {
                    Failure.TOO_LARGE -> R.string.editor_image_large
                    Failure.INVALID -> R.string.editor_image_invalid
                    Failure.UNAVAILABLE -> R.string.editor_image_unavailable
                }), Modifier.padding(8.dp))
            }
        }
    }
}
