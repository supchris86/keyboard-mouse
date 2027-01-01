package com.williamsfyi.keyboardmouse.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.williamsfyi.keyboardmouse.Link
import com.williamsfyi.keyboardmouse.Protocol
import com.williamsfyi.keyboardmouse.Settings
import kotlin.math.abs
import kotlin.math.max

/** How far two fingers move (dp) for one scroll step. */
private const val SCROLL_STEP = 12f

/**
 * The touchpad: one finger moves the pointer, a tap clicks, tap then hold-and-move drags, two fingers scroll
 * (and a two-finger tap right-clicks), a three-finger tap is a middle click. Movement is sent as the distance
 * in dp, as the original app did, with fractions kept for the next move instead of being thrown away.
 */
@Composable
fun Touchpad(settings: Settings, precise: Boolean, mac: Boolean, modifier: Modifier = Modifier) {
    val view = LocalView.current
    fun tick() { if (settings.haptics) view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK) }
    var hint by remember { mutableStateOf(true) }
    Box(
        modifier
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .pointerInput(settings, precise, mac) {
                val d = density
                var lastTapUp = 0L
                var remX = 0f; var remY = 0f
                fun move(dx: Float, dy: Float) {
                    if (dx == 0f && dy == 0f) return
                    if (precise) { Link.send(Protocol.movePrecise(dx, dy)); return }
                    remX += dx; remY += dy
                    val ix = remX.toInt(); val iy = remY.toInt()
                    if (ix != 0 || iy != 0) { Link.send(Protocol.move(ix, iy)); remX -= ix; remY -= iy }
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    hint = false
                    val start = down.uptimeMillis
                    val secondTap = settings.tapToClick && start - lastTapUp < 280
                    var fingers = 1
                    var travelled = 0f
                    var dragging = false
                    var sx = 0f; var sy = 0f
                    var end = start
                    while (true) {
                        val ev = awaitPointerEvent()
                        val pressed = ev.changes.filter { it.pressed }
                        end = ev.changes.maxOf { it.uptimeMillis }
                        if (pressed.isEmpty()) break
                        fingers = max(fingers, pressed.size)
                        if (pressed.size == 1 && fingers == 1) {
                            val c = pressed[0]
                            val delta = c.positionChange() / d
                            travelled += delta.getDistance()
                            if (secondTap && !dragging && travelled > 3f) { Link.send(Protocol.LEFT_DOWN); dragging = true; tick() }
                            move(delta.x, delta.y)
                            c.consume()
                        } else if (pressed.size >= 2) {
                            val now = pressed.fold(Offset.Zero) { a, c -> a + c.position } / pressed.size.toFloat()
                            val before = pressed.fold(Offset.Zero) { a, c -> a + c.previousPosition } / pressed.size.toFloat()
                            val delta = (now - before) / d
                            travelled += delta.getDistance()
                            sy += delta.y; sx += delta.x
                            while (abs(sy) >= SCROLL_STEP) {
                                val fingersUp = sy < 0
                                Link.send(Protocol.scroll(up = fingersUp != settings.naturalScroll))
                                sy += if (fingersUp) SCROLL_STEP else -SCROLL_STEP
                            }
                            while (abs(sx) >= SCROLL_STEP * 1.5f) {
                                val left = sx < 0
                                Link.send(Protocol.scrollSideways(left = left != settings.naturalScroll, mac = mac))
                                sx += if (left) SCROLL_STEP * 1.5f else -SCROLL_STEP * 1.5f
                            }
                            pressed.forEach { it.consume() }
                        }
                    }
                    val quick = end - start < 300 && travelled < 8f
                    when {
                        dragging -> { Link.send(Protocol.LEFT_UP); lastTapUp = 0 }
                        fingers == 1 && quick && settings.tapToClick -> { Link.send(Protocol.CLICK); tick(); lastTapUp = if (secondTap) 0 else end }
                        fingers == 2 && quick -> { Link.send(Protocol.RIGHT_CLICK); tick() }
                        fingers >= 3 && quick -> { Link.send(Protocol.MIDDLE_DOWN); Link.send(Protocol.MIDDLE_UP); tick() }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (hint) Text(
            "Move with one finger · tap to click\nTwo fingers to scroll · two-finger tap to right-click",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp),
        )
        // A scroll strip along the right edge, for one-handed scrolling.
        Box(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(36.dp).padding(vertical = 20.dp, horizontal = 6.dp)
                .clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .pointerInput(settings) {
                    var acc = 0f
                    detectVerticalDragGestures(onDragEnd = { acc = 0f }) { c, dy ->
                        c.consume()
                        acc += dy / density
                        while (abs(acc) >= SCROLL_STEP) {
                            val fingersUp = acc < 0
                            Link.send(Protocol.scroll(up = fingersUp != settings.naturalScroll))
                            acc += if (fingersUp) SCROLL_STEP else -SCROLL_STEP
                        }
                    }
                },
        )
    }
}

/** Left, middle and right buttons: held down for as long as you hold them, so they drag too. */
@Composable
fun MouseButtons(settings: Settings, modifier: Modifier = Modifier) {
    val view = LocalView.current
    Row(modifier.fillMaxWidth().height(64.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            Triple("Left", Protocol.LEFT_DOWN, Protocol.LEFT_UP),
            Triple("Middle", Protocol.MIDDLE_DOWN, Protocol.MIDDLE_UP),
            Triple("Right", Protocol.RIGHT_DOWN, Protocol.RIGHT_UP),
        ).forEach { (label, downCmd, upCmd) ->
            var held by remember { mutableStateOf(false) }
            Box(
                Modifier.weight(if (label == "Middle") 0.6f else 1f).fillMaxHeight()
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (held) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
                    .pointerInput(Unit) {
                        detectTapGestures(onPress = {
                            held = true
                            if (settings.haptics) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            Link.send(downCmd)
                            tryAwaitRelease()
                            Link.send(upCmd)
                            held = false
                        })
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge,
                    color = if (held) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
