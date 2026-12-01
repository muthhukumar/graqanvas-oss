package com.muthukumar.graqanvas.canvas

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChange
import kotlin.math.abs
import kotlin.math.ln

/**
 * Gestures on empty canvas. Cards sit on top and consume their own touches first (children get
 * the Main pass before parents), so here a consumed first-down means "this started on a card".
 *
 *  - one finger drag → pan            - pinch (2+ fingers) → zoom + pan, even over cards
 *  - tap → deselect / select an arrow - double-tap → new card
 *  - long-press then drag → selection box
 *  - two-finger tap → undo            - three-finger tap → redo
 */
interface CanvasGestureCallbacks {
    fun tap(screen: Offset)
    fun doubleTap(screen: Offset)
    fun pan(by: Offset)
    fun zoom(focus: Offset, factor: Float, pan: Offset)
    fun settled()
    fun marqueeStart(screen: Offset)
    fun marqueeMove(screen: Offset)
    fun marqueeEnd()
    fun undo()
    fun redo()
}

private enum class Mode { Pending, Child, Pan, Transform, Marquee }

suspend fun PointerInputScope.canvasGestures(cb: CanvasGestureCallbacks) {
    var lastTapTime = 0L
    var lastTapPos = Offset.Zero
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val onChild = down.isConsumed
        var mode = if (onChild) Mode.Child else Mode.Pending
        var maxPointers = 1
        var total = Offset.Zero
        var transformTravel = 0f
        var lastTime = down.uptimeMillis
        val slop = viewConfiguration.touchSlop
        val longPress = viewConfiguration.longPressTimeoutMillis

        while (true) {
            val event = if (mode == Mode.Pending) {
                val remaining = longPress - (lastTime - down.uptimeMillis)
                withTimeoutOrNull(remaining.coerceAtLeast(1)) { awaitPointerEvent() }
            } else awaitPointerEvent()

            if (event == null) { // held still past the long-press timeout on empty canvas
                mode = Mode.Marquee
                cb.marqueeStart(down.position)
                continue
            }
            lastTime = event.changes.maxOf { it.uptimeMillis }
            val pressed = event.changes.filter { it.pressed }
            maxPointers = maxOf(maxPointers, pressed.size)
            if (pressed.isEmpty()) break

            if (pressed.size >= 2 && mode != Mode.Marquee) {
                mode = Mode.Transform
                val zoom = event.calculateZoom()
                val pan = event.calculatePan()
                transformTravel += pan.getDistance() + abs(ln(zoom.coerceAtLeast(0.01f))) * 200f
                cb.zoom(event.calculateCentroid(useCurrent = true), zoom, pan)
                event.changes.forEach { if (it.positionChange() != Offset.Zero) it.consume() }
                continue
            }

            val ch = pressed.first()
            when (mode) {
                Mode.Pending -> {
                    total += ch.positionChange()
                    if (total.getDistance() > slop) { mode = Mode.Pan; cb.pan(total); ch.consume() }
                }
                Mode.Pan -> { cb.pan(ch.positionChange()); ch.consume() }
                Mode.Transform -> if (!ch.isConsumed) { cb.pan(ch.positionChange()); ch.consume() } // one finger left after a pinch
                Mode.Marquee -> { cb.marqueeMove(ch.position); ch.consume() }
                Mode.Child -> {}
            }
        }

        val quick = lastTime - down.uptimeMillis < 350
        when {
            mode == Mode.Marquee -> cb.marqueeEnd()
            maxPointers >= 2 && quick && transformTravel < slop * 2 -> if (maxPointers == 2) cb.undo() else cb.redo()
            mode == Mode.Pending && !onChild -> {
                val isDouble = down.uptimeMillis - lastTapTime < viewConfiguration.doubleTapTimeoutMillis &&
                    (down.position - lastTapPos).getDistance() < 48f * density
                if (isDouble) { lastTapTime = 0L; cb.doubleTap(down.position) }
                else { lastTapTime = down.uptimeMillis; lastTapPos = down.position; cb.tap(down.position) }
            }
        }
        if (mode == Mode.Pan || mode == Mode.Transform) cb.settled()
    }
}

/**
 * Gestures on a card: tap selects, double-tap edits, long-press adds to the selection, drag moves
 * (the whole selection if this card is part of it). A second finger hands over to the canvas pinch.
 */
suspend fun PointerInputScope.cardGestures(
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onLongPress: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
) {
    var lastTap = 0L
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        var dragging = false
        var longPressed = false
        var total = Offset.Zero
        val slop = viewConfiguration.touchSlop
        val longPress = viewConfiguration.longPressTimeoutMillis
        while (true) {
            val event = if (!dragging && !longPressed) {
                val elapsed = (currentEvent.changes.firstOrNull()?.uptimeMillis ?: down.uptimeMillis) - down.uptimeMillis
                withTimeoutOrNull((longPress - elapsed).coerceAtLeast(1)) { awaitPointerEvent() }
            } else awaitPointerEvent()
            if (event == null) { longPressed = true; onLongPress(); continue }
            if (event.changes.count { it.pressed } > 1) { if (dragging) onDragEnd(); return@awaitEachGesture }
            val ch = event.changes.firstOrNull { it.id == down.id } ?: run { if (dragging) onDragEnd(); return@awaitEachGesture }
            if (!ch.pressed) {
                ch.consume()
                when {
                    dragging -> onDragEnd()
                    longPressed -> {}
                    ch.uptimeMillis - lastTap < viewConfiguration.doubleTapTimeoutMillis -> { lastTap = 0L; onDoubleTap() }
                    else -> { lastTap = ch.uptimeMillis; onTap() }
                }
                return@awaitEachGesture
            }
            val delta = ch.positionChange()
            if (!dragging) {
                total += delta
                if (total.getDistance() > slop) { dragging = true; onDragStart(); onDrag(total) }
            } else onDrag(delta)
            ch.consume()
        }
    }
}

/** Gestures on the connect handle: drag reports positions relative to where the finger went down. */
suspend fun PointerInputScope.handleGestures(onStart: (Offset) -> Unit, onMove: (Offset) -> Unit, onEnd: () -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        val start = down.position - Offset(size.width / 2f, size.height / 2f)
        var acc = start
        onStart(acc)
        while (true) {
            val event = awaitPointerEvent()
            val ch = event.changes.firstOrNull { it.id == down.id }
            if (ch == null || !ch.pressed || event.changes.count { it.pressed } > 1) { ch?.consume(); onEnd(); return@awaitEachGesture }
            acc += ch.positionChange()
            onMove(acc)
            ch.consume()
        }
    }
}
