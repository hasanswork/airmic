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
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.lanrhyme.micyou.util.Logger

/** Copied text, between the phone and the PC. The text itself is never logged. */
internal object PhoneClipboard {
    private const val TAG = "PhoneClipboard"

    /** Longer texts do not fit through Android's own clipboard safely. */
    private const val MOST = 100_000
    private val main = Handler(Looper.getMainLooper())

    /** Set while a PC is connected. */
    var toPc: ((String) -> Unit)? = null

    /** When the last known copy was made; older ones are not the PC's business. */
    private var known = 0L
    private var reading = false
    private var fieldBackBy = 0L

    /** Being read, or the text field that was in use has not come back yet. */
    fun isBusy(fieldIsBack: () -> Boolean) =
        reading || (SystemClock.uptimeMillis() < fieldBackBy && !fieldIsBack())

    fun begin() {
        known = System.currentTimeMillis()
    }

    fun put(context: Context, text: String) {
        val board = context.getSystemService(ClipboardManager::class.java) ?: return
        runCatching { board.setPrimaryClip(ClipData.newPlainText("AirMic", text)) }
            .onFailure { Logger.w(TAG, "The phone's clipboard was not set: ${it.message}") }
        known = System.currentTimeMillis()
    }

    fun send(text: String) {
        if (text.length > MOST) {
            Logger.w(TAG, "Copied text is too long for the PC")
            return
        }
        known = System.currentTimeMillis()
        toPc?.invoke(text)
    }

    /**
     * Sends what was copied on the phone. Android shows the clipboard only to the app in
     * use, so an invisible window of one pixel takes that place for a moment.
     * Without [always], only a copy made since the last look, while the screen is shown.
     */
    fun fetch(service: AccessibilityService, always: Boolean, hadField: Boolean) {
        if (reading || toPc == null) return
        val windows = service.getSystemService(WindowManager::class.java) ?: return
        reading = true
        var done = false
        lateinit var view: View
        val finish = { read: Boolean ->
            if (!done) {
                done = true
                if (read) runCatching { look(service, always) }.onFailure { Logger.w(TAG, "Not read: ${it.message}") }
                runCatching { windows.removeViewImmediate(view) }
                reading = false
                if (hadField) fieldBackBy = SystemClock.uptimeMillis() + 500
            }
        }
        view = object : View(service) {
            override fun onWindowFocusChanged(focused: Boolean) {
                // Posted: the clipboard learns of the change a moment after the window does.
                if (focused) main.postDelayed({ finish(true) }, 50)
            }
        }
        val place = WindowManager.LayoutParams(
            1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        try {
            windows.addView(view, place)
        } catch (e: Exception) {
            Logger.w(TAG, "The clipboard could not be opened: ${e.message}")
            done = true
            reading = false
            return
        }
        main.postDelayed({ finish(false) }, 800)
    }

    private fun look(context: Context, always: Boolean) {
        val board = context.getSystemService(ClipboardManager::class.java) ?: return
        val about = board.primaryClipDescription ?: return
        if (!always) {
            // Before Android 8 a copy has no time, so only Ctrl+C brings it.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || about.timestamp <= known) return
            if (about.extras?.getBoolean(SENSITIVE) == true) return
        }
        if (!about.hasMimeType("text/*")) return
        val text = board.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
        if (!text.isNullOrEmpty()) send(text)
    }

    /** What password apps mark their copies with; the name is the same before Android 13. */
    private val SENSITIVE =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ClipDescription.EXTRA_IS_SENSITIVE
        else "android.content.extra.IS_SENSITIVE"
}
