package com.williamsfyi.keyboardmouse.ui

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.williamsfyi.keyboardmouse.Link
import com.williamsfyi.keyboardmouse.Protocol

/**
 * Sends what the phone's keyboard types. Each character goes as the server's single-character command (or as
 * text, for anything outside plain ASCII), Enter as Return, and Backspace as Backspace. Held modifiers (the
 * chips under the touchpad) turn the next key into a shortcut.
 */
class KeyCatcher(context: Context, private val mods: () -> List<String>, private val used: () -> Unit) : View(context) {
    init { isFocusable = true; isFocusableInTouchMode = true }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(out: EditorInfo): InputConnection {
        // No suggestions or composing: every key arrives as it's pressed.
        out.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        out.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_ACTION_NONE
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean { type(text.toString()); return true }
            override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean = true
            override fun finishComposingText(): Boolean = true
            override fun deleteSurroundingText(before: Int, after: Int): Boolean {
                repeat(before.coerceIn(1, 50)) { Link.send(Protocol.key("BAS")) }
                return true
            }
            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action != KeyEvent.ACTION_DOWN) return true
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DEL -> Link.send(Protocol.key("BAS"))
                    KeyEvent.KEYCODE_FORWARD_DEL -> Link.send(Protocol.key("delete"))
                    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> keyOrCombo("RTN")
                    KeyEvent.KEYCODE_TAB -> keyOrCombo("tab")
                    else -> event.unicodeChar.takeIf { it > 0 }?.let { type(it.toChar().toString()) }
                }
                return true
            }
            override fun performEditorAction(actionCode: Int): Boolean { Link.send(Protocol.key("RTN")); return true }
        }
    }

    private fun keyOrCombo(name: String) {
        val m = mods()
        if (m.isEmpty()) Link.send(Protocol.key(name)) else { Link.send(Protocol.combo(name, m)); used() }
    }

    private fun type(s: String) {
        if (s.isEmpty()) return
        val m = mods()
        if (m.isNotEmpty() && s.length == 1) { Link.send(Protocol.combo(s.lowercase(), m)); used(); return }
        if (s == "\n") { Link.send(Protocol.key("RTN")); return }
        if (s.all { it.code in 32..126 }) s.forEach { Link.send(Protocol.typeChar(it)) }
        else Link.sendAll(Protocol.text(s))
    }

    fun show() {
        requestFocus()
        context.getSystemService(InputMethodManager::class.java).showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }

    fun hide() {
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        clearFocus()
    }
}

/** The modifier names the server takes, with the labels this computer uses. */
fun modifierKeys(mac: Boolean) = if (mac) listOf("ctrl" to "Control", "option" to "Option", "shift" to "Shift", "cmd" to "⌘ Command")
else listOf("ctrl" to "Ctrl", "alt" to "Alt", "shift" to "Shift", "cmd" to "Win")

/** Sends a key, or a shortcut when modifiers are held (then lets them go). */
fun press(key: String, mods: SnapshotStateList<String>) {
    if (mods.isEmpty()) Link.send(Protocol.key(key)) else { Link.send(Protocol.combo(key, mods.toList())); mods.clear() }
}

/** Keys the phone's keyboard doesn't have, and everyday shortcuts for this kind of computer. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KeysPanel(mac: Boolean, mods: SnapshotStateList<String>, modifier: Modifier = Modifier) {
    val cmd = if (mac) "cmd" else "ctrl"
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("esc" to "Esc", "tab" to "Tab", "RTN" to "Enter", "BAS" to "⌫", "delete" to "Del").forEach { (k, l) -> KeyButton(l) { press(k, mods) } }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("home" to "Home", "end" to "End", "pageup" to "PgUp", "pagedown" to "PgDn").forEach { (k, l) -> KeyButton(l) { press(k, mods) } }
                }
            }
            // Arrow keys.
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                FilledTonalIconButton(onClick = { press("UP", mods) }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.KeyboardArrowUp, "Up") }
                Row {
                    FilledTonalIconButton(onClick = { press("LF", mods) }, modifier = Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Left") }
                    FilledTonalIconButton(onClick = { press("DW", mods) }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.KeyboardArrowDown, "Down") }
                    FilledTonalIconButton(onClick = { press("RT", mods) }, modifier = Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Right") }
                }
            }
        }
        Text("Function keys", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            (1..12).forEach { n -> KeyButton("F$n") { press("F$n", mods) } }
        }
        Text("Shortcuts", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val shortcuts = buildList {
                add("Copy" to Protocol.combo("c", listOf(cmd)))
                add("Paste" to Protocol.combo("v", listOf(cmd)))
                add("Cut" to Protocol.combo("x", listOf(cmd)))
                add("Undo" to Protocol.combo("z", listOf(cmd)))
                add("Select all" to Protocol.combo("a", listOf(cmd)))
                add("Find" to Protocol.combo("f", listOf(cmd)))
                if (mac) {
                    add("Switch app" to Protocol.combo("tab", listOf("cmd")))
                    add("Close window" to Protocol.combo("w", listOf("cmd")))
                    add("Quit app" to Protocol.combo("q", listOf("cmd")))
                    add("Spotlight" to Protocol.combo(" ", listOf("cmd")))
                    add("Mission Control" to Protocol.key("F3"))
                } else {
                    add("Switch app" to Protocol.combo("tab", listOf("alt")))
                    add("Close window" to Protocol.combo("F4", listOf("alt")))
                    add("Task view" to Protocol.combo("tab", listOf("cmd")))
                    add("Show desktop" to Protocol.combo("d", listOf("cmd")))
                    add("Start" to Protocol.key("cmd"))
                }
            }
            shortcuts.forEach { (label, c) -> OutlinedButton(onClick = { Link.send(c) }) { Text(label) } }
        }
    }
}

/** The held modifiers, shown over the keyboard and the keys: tap to hold one for the next key. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModifierChips(mac: Boolean, mods: SnapshotStateList<String>, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        modifierKeys(mac).forEach { (k, label) ->
            FilterChip(selected = k in mods, onClick = { if (k in mods) mods.remove(k) else mods.add(k) }, label = { Text(label) })
        }
    }
}

@Composable
private fun KeyButton(label: String, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
        Text(label, modifier = Modifier.padding(0.dp))
    }
}
