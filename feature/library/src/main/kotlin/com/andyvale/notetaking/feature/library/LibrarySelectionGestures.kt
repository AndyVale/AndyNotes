package com.andyvale.notetaking.feature.library

import android.view.MotionEvent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job

/** A hold selects immediately; continuing that initiating contact can still start a native move. */
@Composable
internal fun Modifier.libraryItemGesture(
    enabled: Boolean, identity: LibraryItemKey?, selecting: Boolean, selected: Boolean,
    onClick: () -> Unit, onSelect: () -> Unit, onDrag: () -> Unit, selectLabel: String,
): Modifier {
    val click by rememberUpdatedState(onClick)
    val select by rememberUpdatedState(onSelect)
    val drag by rememberUpdatedState(onDrag)
    val currentlySelecting by rememberUpdatedState(selecting)
    val haptic = LocalHapticFeedback.current
    return semantics {
        role = if (selecting) Role.Checkbox else Role.Button
        if (!enabled) disabled()
        if (selecting) this.selected = selected
        onClick { if (enabled) { click(); true } else false }
        if (identity != null && !selecting) onLongClick(selectLabel) { if (enabled) { select(); true } else false }
    }.onKeyEvent {
        if (enabled && it.type == KeyEventType.KeyUp && (it.key == Key.Enter || it.key == Key.Spacebar)) {
            click(); true
        } else false
    }.focusable(enabled).pointerInput(enabled, identity) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown()
            if (currentlySelecting) return@awaitEachGesture
            val downPosition = currentEvent.screenPosition(down)
            var heldPosition: Offset? = null
            var released: PointerInputChange? = null
            var heldChange: PointerInputChange? = null
            var held = false
            val endedEarly = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (event.changes.count { it.pressed } > 1 || change.isConsumed || event.isCanceledContact()) break
                    // Event timestamps also cover delayed dispatch (and deterministic injected input).
                    if (change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) {
                        held = true
                        heldChange = change
                        heldPosition = event.screenPosition(change)
                        break
                    }
                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop ||
                        change.position.x < 0f || change.position.y < 0f ||
                        change.position.x >= size.width || change.position.y >= size.height) break
                    if (!change.pressed) { released = change; break }
                    val final = awaitPointerEvent(PointerEventPass.Final)
                    if (final.changes.any { it.isConsumed }) break
                }
                true
            } == true
            if (held || !endedEarly) {
                if (identity == null) return@awaitEachGesture
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                select()
                while (true) {
                    val pending = heldChange
                    heldChange = null
                    val change: PointerInputChange
                    val position: Offset
                    if (pending != null) {
                        change = pending
                        position = heldPosition ?: change.position
                    } else {
                        val event = awaitPointerEvent()
                        if (event.changes.count { it.pressed } > 1 || event.isCanceledContact()) break
                        change = event.changes.firstOrNull { it.id == down.id } ?: break
                        position = event.screenPosition(change)
                    }
                    if (change.isConsumed) break
                    val moved = (position - downPosition).getDistance() > viewConfiguration.touchSlop
                    change.consume()
                    if (moved && change.pressed) { drag(); break }
                    if (!change.pressed) break
                }
            } else released?.let { it.consume(); click() }
        }
    }
}

/** Grid-level capture lets swipes cross cells and gutters without triggering tile actions. */
@Composable
internal fun Modifier.libraryRangeGesture(
    state: LibraryUiState, grid: LazyGridState,
    onToggle: (LibraryItemKey) -> Unit,
    onRange: (LibraryItemKey, LibraryItemKey?, Set<LibraryItemKey>) -> Unit,
    onDrag: (LibraryItemKey) -> Unit,
): Modifier {
    val latest by rememberUpdatedState(state)
    val toggle by rememberUpdatedState(onToggle)
    val range by rememberUpdatedState(onRange)
    val drag by rememberUpdatedState(onDrag)
    val haptic = LocalHapticFeedback.current
    return pointerInput(state.isSelecting, state.isWorking, state.currentFolderId, grid) {
        if (!state.isSelecting || state.isWorking) return@pointerInput
        val edge = 48.dp.toPx()
        val speed = 700.dp.toPx() // Maximum edge-scroll speed, pixels/second.
        fun itemAt(position: Offset, nearest: Boolean = false): LibraryItemKey? {
            val info = grid.layoutInfo.visibleItemsInfo
            val item = info.firstOrNull {
                position.x >= it.offset.x && position.x < it.offset.x + it.size.width &&
                    position.y >= it.offset.y && position.y < it.offset.y + it.size.height
            } ?: if (nearest) info.minByOrNull {
                (Offset(it.offset.x + it.size.width / 2f, it.offset.y + it.size.height / 2f) - position).getDistanceSquared()
            } else null
            // Parent entries have their own key and never enter the selectable order.
            val key = item?.key as? String ?: return null
            return when {
                key.startsWith("folder-") -> LibraryItemKey(key.removePrefix("folder-"), true)
                key.startsWith("note-") -> LibraryItemKey(key.removePrefix("note-"), false)
                else -> null
            }
        }
        coroutineScope {
            var position = Offset.Zero
            var baseline = emptySet<LibraryItemKey>()
            var dragging = false
            var lastEnd: LibraryItemKey? = null
            fun updateRange(start: LibraryItemKey) {
                val end = itemAt(position, nearest = true) ?: return
                if (lastEnd != end) { lastEnd = end; range(start, end, baseline) }
            }
            var autoScroll: Job? = null
            fun startAutoScroll(start: LibraryItemKey) {
                if (autoScroll != null) return
                autoScroll = launch {
                    while (isActive) {
                        delay(16)
                        val factor = when {
                            position.y < edge -> -((edge - position.y) / edge).coerceIn(0f, 1f)
                            position.y > size.height - edge -> ((position.y - size.height + edge) / edge).coerceIn(0f, 1f)
                            else -> 0f
                        }
                        if (factor != 0f && grid.scrollBy(factor * speed * 0.016f) != 0f) updateRange(start)
                    }
                }
            }
            try {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val start = itemAt(down.position) ?: return@awaitEachGesture
                    position = down.position
                    baseline = latest.selectedItems
                    dragging = false
                    lastEnd = null
                    down.consume()
                    var completed = false
                    var held = false
                    val mayMove = start in baseline
                    val holdDeadline = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
                    try {
                        while (true) {
                            val event = if (mayMove && !dragging && !held) {
                                withTimeoutOrNull((holdDeadline - currentEvent.changes.first().uptimeMillis).coerceAtLeast(1)) {
                                    awaitPointerEvent(PointerEventPass.Initial)
                                }
                            } else awaitPointerEvent(PointerEventPass.Initial)
                            if (event == null) {
                                held = true
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                continue
                            }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (event.changes.count { it.pressed } > 1 || change.isConsumed ||
                                event.isCanceledContact()) break
                            position = change.position
                            if (mayMove && !dragging && !held && change.uptimeMillis >= holdDeadline) {
                                held = true
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            val moved = (position - down.position).getDistance() > viewConfiguration.touchSlop
                            if (held && moved && change.pressed) {
                                change.consume()
                                drag(start)
                                completed = true
                                break
                            }
                            if (moved && !held) dragging = true
                            event.changes.forEach { it.consume() }
                            if (dragging) { updateRange(start); startAutoScroll(start) }
                            if (!change.pressed) {
                                if (!dragging && !held) toggle(start)
                                completed = true
                                break
                            }
                        }
                    } finally {
                        autoScroll?.cancel(); autoScroll = null
                        if (!completed && dragging) range(start, null, baseline)
                    }
                }
            } finally { autoScroll?.cancel() }
        }
    }
}

private fun PointerEvent.isCanceledContact(): Boolean = motionEvent?.let {
    it.actionMasked == MotionEvent.ACTION_CANCEL || it.flags and MotionEvent.FLAG_CANCELED != 0
} ?: false

// Selection can reflow the header while the initiating contact is still held. Raw
// coordinates keep that layout change from looking like intentional drag movement.
private fun PointerEvent.screenPosition(change: PointerInputChange): Offset =
    motionEvent?.let { Offset(it.rawX, it.rawY) } ?: change.position
