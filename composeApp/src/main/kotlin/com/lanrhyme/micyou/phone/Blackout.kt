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

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.SurfaceControl
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.FrameLayout
import com.lanrhyme.micyou.util.Logger
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * Makes the phone's own screen black while the PC shows it. The screen itself has to stay
 * on, or there is no picture; so a black layer covers it that only the phone's own display
 * draws, and the light goes to its lowest. Where Android does not allow such a layer, only
 * the light goes down. Touches go through, because the PC's mouse is a touch too.
 */
class Blackout(private val context: Context, private val windowType: Int) {
    private var view: View? = null

    /** [BLACK], or [DIM] where only the light can be turned down. */
    var level = NONE
        private set

    @SuppressLint("RtlHardcoded")
    fun show(cover: Boolean, landscape: Boolean) {
        hide()
        val black = cover && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && onlyHere != null
        val content = FrameLayout(context)
        if (black) content.addView(Cover(context))
        val size = if (black) WindowManager.LayoutParams.MATCH_PARENT else 1
        val place = WindowManager.LayoutParams(
            size, size, windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            screenBrightness = 0f
            screenOrientation = orientation(landscape)
            title = "AirMic black screen"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        try {
            context.getSystemService(WindowManager::class.java).addView(content, place)
            view = content
            level = if (black) BLACK else DIM
        } catch (e: Exception) {
            Logger.w(TAG, "The screen stays on: ${e.message}")
        }
    }

    /** The window on top decides how the screen is turned, for every app below it. */
    fun turn(landscape: Boolean) {
        val now = view ?: return
        val place = now.layoutParams as WindowManager.LayoutParams
        place.screenOrientation = orientation(landscape)
        runCatching { context.getSystemService(WindowManager::class.java).updateViewLayout(now, place) }
    }

    private fun orientation(landscape: Boolean) =
        if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    fun hide() {
        val old = view ?: return
        view = null
        level = NONE
        runCatching { context.getSystemService(WindowManager::class.java).removeViewImmediate(old) }
    }

    /**
     * Black, but marked first, so the PC's picture never contains it. It is the window's own
     * surface that is marked: Android trusts that one, while a second surface on top of it
     * would make Android drop every touch meant for the app below.
     */
    private inner class Cover(context: Context) : View(context), ViewTreeObserver.OnPreDrawListener {
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            viewTreeObserver.addOnPreDrawListener(this)
        }

        override fun onDetachedFromWindow() {
            viewTreeObserver.removeOnPreDrawListener(this)
            super.onDetachedFromWindow()
        }

        /** Before every drawing, because turning the phone may bring a new surface. */
        override fun onPreDraw(): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
            try {
                val window = rootView.parent
                val surface = HiddenApiBypass.getDeclaredMethod(window.javaClass, "getSurfaceControl").invoke(window) as SurfaceControl
                check(surface.isValid) { "no surface" }
                SurfaceControl.Transaction().use {
                    checkNotNull(onlyHere).invoke(it, surface, true)
                    it.apply()
                }
                setBackgroundColor(Color.BLACK)
            } catch (e: Exception) {
                Logger.w(TAG, "The screen cannot be covered: ${e.message}")
                background = null
                level = DIM
            }
            return true
        }
    }

    companion object {
        const val NONE = 0
        const val DIM = 1
        const val BLACK = 2
        private const val TAG = "Blackout"

        /** Leaves a layer out of every picture of the screen. Not part of Android's public functions. */
        private val onlyHere by lazy {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@lazy null
            runCatching {
                HiddenApiBypass.getDeclaredMethod(
                    SurfaceControl.Transaction::class.java, "setSkipScreenshot",
                    SurfaceControl::class.java, Boolean::class.javaPrimitiveType
                )
            }.onFailure { Logger.i(TAG, "This Android has no layer for the phone alone") }.getOrNull()
        }
    }
}
