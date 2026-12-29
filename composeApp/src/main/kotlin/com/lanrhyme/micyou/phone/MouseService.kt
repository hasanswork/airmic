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
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.PointF
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.lanrhyme.micyou.network.PhoneCommand
import com.lanrhyme.micyou.util.Logger

/**
 * Turns the PC's mouse into touches and its keys into typing. The user turns it on in the
 * phone's Accessibility settings. It cannot read the screen; it does see the text field in
 * use, to type in it and to copy what is selected there.
 */
class MouseService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        current = this
        Logger.i(TAG, "The PC's mouse may be used")
        ScreenShare.updateDark()
    }

    override fun onDestroy() {
        main.removeCallbacks(goOn)
        if (current === this) {
            current = null
            ScreenShare.updateDark()
        }
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    // ---- Everything in the order it was done on the PC ----

    private val orders = ArrayDeque<PhoneCommand>()
    private var keysDoneAt = 0L
    private val goOn = Runnable { work() }

    private fun take(command: PhoneCommand) {
        orders.add(command)
        work()
    }

    /**
     * An app takes text at once but keys a moment later, so what follows a key waits a little.
     * While the clipboard is being read the text field is not there, so everything waits.
     */
    private fun work() {
        main.removeCallbacks(goOn)
        while (orders.isNotEmpty()) {
            val now = SystemClock.uptimeMillis()
            val isKey = orders.first().action == "key"
            val wait = when {
                PhoneClipboard.isBusy { !canType || typing.hasField } -> 30L
                !isKey && now < keysDoneAt -> keysDoneAt - now
                else -> 0L
            }
            if (wait > 0) {
                main.postDelayed(goOn, wait)
                return
            }
            val next = orders.removeFirst()
            handle(next)
            if (isKey) keysDoneAt = SystemClock.uptimeMillis() + 40
        }
    }

    private fun handle(command: PhoneCommand) {
        when (command.action) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "down" -> { endWheel(); press(place(command)) }
            "move" -> move(place(command))
            "up" -> lift(place(command))
            "wheel" -> wheel(place(command), command.value)
            "text", "key", "edit", "paste" -> if (canType) typing.handle(command)
            else if (command.action == "paste") PhoneClipboard.put(this, command.text)
            "clip" -> PhoneClipboard.fetch(this, always = false, hadField = canType && typing.hasField)
        }
    }

    private val typing by lazy { Typing(this) }

    @Suppress("DEPRECATION")
    private fun screen(): DisplayMetrics = DisplayMetrics().also {
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
    }

    /** The PC gives places as parts of the picture, so its size does not matter. */
    private fun place(command: PhoneCommand): PointF = screen().let {
        PointF(
            (command.x * it.widthPixels).coerceIn(0f, it.widthPixels - 1f),
            (command.y * it.heightPixels).coerceIn(0f, it.heightPixels - 1f)
        )
    }

    // ---- One finger, followed while it moves ----

    private var finger = false
    private var lifted = false
    private var busy = false
    private var startedAt = 0L
    private var last = PointF()
    private val waiting = ArrayList<PointF>()
    private var stroke: GestureDescription.StrokeDescription? = null

    private fun press(at: PointF) {
        if (finger) reset()
        finger = true
        lifted = false
        startedAt = SystemClock.uptimeMillis()
        last = at
        waiting.clear()
        // Before Android 8 a touch can only be sent whole, once the finger is lifted.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            waiting.add(at)
            return
        }
        val path = Path().apply { moveTo(at.x, at.y) }
        send(GestureDescription.StrokeDescription(path, 0, 1, true))
    }

    private fun move(to: PointF) {
        if (!finger || lifted) return
        waiting.add(to)
        next()
    }

    private fun lift(at: PointF) {
        if (!finger || lifted) return
        waiting.add(at)
        lifted = true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            val path = Path().apply {
                moveTo(waiting[0].x, waiting[0].y)
                waiting.drop(1).forEach { lineTo(it.x, it.y) }
            }
            val took = (SystemClock.uptimeMillis() - startedAt).coerceIn(1, 5000)
            reset()
            dispatchGesture(
                GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, took)).build(),
                null, null
            )
            return
        }
        next()
    }

    /** Continues the touch with everything the mouse did since the last piece was sent. */
    private fun next() {
        if (busy || waiting.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val before = stroke ?: return
        val path = Path().apply {
            moveTo(last.x, last.y)
            waiting.forEach { if (it != last) lineTo(it.x, it.y) }
        }
        val moved = waiting.any { it != last }
        last = waiting.last()
        waiting.clear()
        send(before.continueStroke(path, 0, if (moved) 24 else 1, !lifted))
    }

    private fun send(piece: GestureDescription.StrokeDescription) {
        stroke = piece
        busy = true
        val mine = piece
        val sent = dispatchGesture(
            GestureDescription.Builder().addStroke(piece).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gesture: GestureDescription?) {
                    if (stroke !== mine) return
                    busy = false
                    if (lifted && waiting.isEmpty()) reset() else next()
                }

                // A real finger touched the phone, and that one wins.
                override fun onCancelled(gesture: GestureDescription?) {
                    if (stroke === mine) reset()
                }
            },
            main
        )
        if (!sent) reset()
    }

    private fun reset() {
        finger = false
        lifted = false
        busy = false
        stroke = null
        waiting.clear()
    }

    // ---- The wheel: a finger that drags as far as the wheel turned ----

    private var wheelAt: PointF? = null
    private val wheelEnds = Runnable { endWheel() }

    private fun wheel(at: PointF, thousandths: Int) {
        val height = screen().heightPixels
        val step = thousandths / 1000f * height
        val from = wheelAt
        if (from == null) {
            if (finger) return
            press(at)
            wheelAt = at
        } else if (from.y + step < height * 0.06f || from.y + step > height * 0.94f) {
            // At the edge: lift, and the next turn starts where the mouse is.
            endWheel()
            return
        }
        val to = PointF(wheelAt!!.x, (wheelAt!!.y + step).coerceIn(0f, height - 1f))
        wheelAt = to
        move(to)
        main.removeCallbacks(wheelEnds)
        main.postDelayed(wheelEnds, 140)
    }

    private fun endWheel() {
        main.removeCallbacks(wheelEnds)
        val at = wheelAt ?: return
        wheelAt = null
        lift(at)
    }

    companion object {
        private const val TAG = "MouseService"

        @Volatile
        private var current: MouseService? = null

        val isOn: Boolean get() = current != null

        /** Typing from outside the phone's keyboard came with Android 13. */
        val canType: Boolean get() = isOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

        internal fun blackout(): Blackout? =
            current?.let { Blackout(it, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY) }

        fun act(command: PhoneCommand) {
            current?.take(command)
        }
    }
}
