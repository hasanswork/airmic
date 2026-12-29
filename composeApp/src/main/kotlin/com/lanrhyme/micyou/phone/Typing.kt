/*
 * AirMic — a private build based on MicYou.
 * MicYou: Copyright (C) 2026 LanRhyme <https://github.com/MicYou-Dev/MicYou>
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 */
package com.lanrhyme.micyou.phone

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import androidx.annotation.RequiresApi
import com.lanrhyme.micyou.network.PhoneCommand

/** The PC's keyboard, in the text field that is in use on the phone. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class Typing(private val service: AccessibilityService) {
    private val main = Handler(Looper.getMainLooper())

    // Null while no text field is in use.
    private val line get() = service.inputMethod?.takeIf { it.currentInputStarted }?.currentInputConnection
    private val about: EditorInfo? get() = service.inputMethod?.currentInputEditorInfo

    val hasField: Boolean get() = line != null

    fun handle(command: PhoneCommand) {
        when (command.action) {
            "text" -> line?.commitText(command.text, 1, null)
            "paste" -> {
                PhoneClipboard.put(service, command.text)
                line?.commitText(command.text, 1, null)
            }
            "key" -> if (command.value == KeyEvent.KEYCODE_ENTER) enter(command.meta) else press(command.value, command.meta)
            "edit" -> edit(command.text)
        }
    }

    /** Enter does what the phone keyboard's own key would: send, search, next, or a new line. */
    private fun enter(meta: Int) {
        val options = about?.imeOptions ?: 0
        val action = options and EditorInfo.IME_MASK_ACTION
        val hasAction = options and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0 &&
            action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED
        when {
            meta and SHIFT != 0 -> line?.commitText("\n", 1, null)
            hasAction && meta == 0 -> line?.performEditorAction(action)
            else -> press(KeyEvent.KEYCODE_ENTER, meta)
        }
    }

    private fun press(code: Int, meta: Int) {
        val to = line ?: return
        var held = 0
        if (meta and SHIFT != 0) held = held or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        if (meta and CTRL != 0) held = held or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        val now = SystemClock.uptimeMillis()
        fun send(action: Int, key: Int, state: Int) = to.sendKeyEvent(
            KeyEvent(
                now, now, action, key, 0, state, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
            )
        )
        // Text fields only select while they saw the Shift key itself go down.
        val shift = meta and SHIFT != 0
        if (shift) send(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, held)
        send(KeyEvent.ACTION_DOWN, code, held)
        send(KeyEvent.ACTION_UP, code, held)
        if (shift) send(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0)
    }

    private fun edit(what: String) {
        val to = line
        when (what) {
            "all" -> to?.performContextMenuAction(android.R.id.selectAll)
            "undo" -> to?.performContextMenuAction(android.R.id.undo)
            "redo" -> to?.performContextMenuAction(android.R.id.redo)
            // A password stays where it is.
            "copy", "cut" -> if (!isSecret()) {
                val chosen = selected()
                to?.performContextMenuAction(if (what == "cut") android.R.id.cut else android.R.id.copy)
                if (!chosen.isNullOrEmpty()) PhoneClipboard.send(chosen)
                // Nothing selected in a field: whatever was copied on the phone last.
                else main.postDelayed({ PhoneClipboard.fetch(service, always = true, hadField = hasField) }, 200)
            }
        }
    }

    private fun isSecret(): Boolean {
        val type = about?.takeIf { hasField }?.inputType ?: return false
        val kind = type and InputType.TYPE_MASK_VARIATION
        return when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> kind == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                kind == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || kind == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> kind == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    private fun selected(): String? {
        val around = line?.getSurroundingText(0, 0, 0) ?: return null
        val from = minOf(around.selectionStart, around.selectionEnd)
        val to = maxOf(around.selectionStart, around.selectionEnd)
        if (from < 0 || to > around.text.length) return null
        return around.text.substring(from, to)
    }

    private companion object {
        const val SHIFT = 1
        const val CTRL = 2
    }
}
