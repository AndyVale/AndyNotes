package com.andyvale.notetaking.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun PageEntryDialog(index: Int, count: Int, onDismiss: () -> Unit, onJump: (Int) -> Unit) {
    val focus = remember { FocusRequester() }
    var input by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        val number = (index + 1).toString()
        mutableStateOf(TextFieldValue(number, TextRange(0, number.length)))
    }
    val page = input.text.takeIf { it.all(Char::isDigit) }?.toIntOrNull()?.takeIf { it in 1..count }
    val invalid = page == null && input.text.isNotEmpty()
    fun submit() { page?.let { onJump(it - 1) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.editor_history_go_to_page)) },
        text = {
            OutlinedTextField(
                value = input, onValueChange = { input = it },
                modifier = Modifier.focusRequester(focus).testTag("page_number"),
                label = { Text(stringResource(R.string.editor_page_range, count)) },
                isError = invalid,
                supportingText = { if (invalid) Text(stringResource(R.string.editor_page_invalid, count)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { submit() }),
            )
            LaunchedEffect(focus) { focus.requestFocus() }
        },
        confirmButton = {
            TextButton(onClick = ::submit, enabled = page != null, modifier = Modifier.testTag("page_go")) {
                Text(stringResource(R.string.editor_page_go))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.editor_cancel_action)) }
        },
    )
}

@Composable
internal fun PageScrollbar(
    index: Int,
    count: Int,
    modifier: Modifier,
    position: State<Float?>,
    canDrag: () -> Boolean,
    previewIndex: (Float) -> Int,
    onScroll: (Float) -> Unit,
    onJump: (Int) -> Unit,
) {
    val fraction = position.value ?: return
    val scroll by rememberUpdatedState(onScroll)
    val allowed by rememberUpdatedState(canDrag)
    val jump by rememberUpdatedState(onJump)
    val label = stringResource(R.string.editor_page_scroll)
    BoxWithConstraints(modifier.fillMaxHeight().width(48.dp)) {
        val thumbHeight = 56.dp
        val travel = constraints.maxHeight - with(androidx.compose.ui.platform.LocalDensity.current) { thumbHeight.roundToPx() }
        if (travel <= 0) return@BoxWithConstraints
        val last = count - 1
        var preview by remember(count, travel) { mutableStateOf<Float?>(null) }
        val top = (preview ?: fraction) * travel
        val status = stringResource(R.string.editor_page_status, (preview?.let(previewIndex) ?: index) + 1, count)
        // Only the thumb participates in hit testing. The rest of the edge belongs to the canvas.
        Box(Modifier.offset { IntOffset(0, top.roundToInt()) }.size(48.dp, thumbHeight)
            .testTag("page_thumb")
            .semantics {
                contentDescription = label
                stateDescription = status
                progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..last.toFloat())
                setProgress { jump(it.roundToInt().coerceIn(0, last)); true }
            }
            .pointerInput(position, count, travel) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    if (!allowed()) return@awaitEachGesture
                    val start = position.value ?: return@awaitEachGesture
                    var speed = ScrollSpeed(down.uptimeMillis, start, count)
                    var dy = 0f
                    try {
                        while (true) {
                            val event = if (speed.deferred) {
                                withTimeoutOrNull(ScrollSpeed.WINDOW_MS) { awaitPointerEvent() }
                            } else awaitPointerEvent()
                            if (event == null) {
                                // A stationary pointer sends no more move events.
                                if (!allowed()) break
                                preview?.let { target ->
                                    scroll(target)
                                    speed = ScrollSpeed(android.os.SystemClock.uptimeMillis(), target, count)
                                }
                                continue
                            }
                            val change = event.changes.singleOrNull() ?: break
                            if (!allowed() || change.id != down.id || change.isConsumed) break
                            dy += change.positionChange().y
                            change.consume()
                            if (abs(dy) > viewConfiguration.touchSlop || preview != null) {
                                val target = (start + dy / travel).coerceIn(0f, 1f)
                                preview = target
                                if (!change.pressed || !speed.defer(change.uptimeMillis, target)) scroll(target)
                            }
                            if (!change.pressed) break
                        }
                    } finally {
                        preview = null
                    }
                }
            },
            contentAlignment = Alignment.CenterEnd,
        ) {
            val colors = MaterialTheme.colorScheme
            Column(Modifier.padding(end = 4.dp).size(24.dp, thumbHeight)
                .background(colors.primary, RoundedCornerShape(12.dp)),
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally) {
                repeat(3) { Spacer(Modifier.size(12.dp, 2.dp).background(colors.onPrimary)) }
            }
            if (preview != null) {
                Text(status, Modifier.wrapContentWidth(Alignment.End, unbounded = true).offset(x = (-40).dp)
                    .background(colors.inverseSurface, RoundedCornerShape(12.dp)).padding(10.dp)
                    .testTag("page_preview"), color = colors.inverseOnSurface)
            }
        }
    }
}

// Sample locally so a single gesture can alternate between sweeping and reading.
internal class ScrollSpeed(private var time: Long, private var origin: Float, private val count: Int) {
    var deferred = false
        private set

    fun defer(now: Long, fraction: Float): Boolean {
        val elapsed = (now - time).coerceAtLeast(1)
        val distance = abs(fraction - origin)
        val fast = distance * count >= 2 && distance * 1000 >= elapsed * 0.4f
        if (fast || elapsed >= WINDOW_MS) {
            deferred = fast
            time = now
            origin = fraction
        }
        return deferred
    }

    companion object {
        const val WINDOW_MS = 100L
    }
}
