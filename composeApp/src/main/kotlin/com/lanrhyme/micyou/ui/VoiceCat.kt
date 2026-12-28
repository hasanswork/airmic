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
package com.lanrhyme.micyou.ui

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.lanrhyme.micyou.R
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The pictures are 640 by 680; every position in this file is in those pixels. */
internal const val CAT_WIDTH = 640f
internal const val CAT_HEIGHT = 680f
private const val COLS = 64
private const val ROWS = 68

/** Asleep after this long without a voice, so a pause between two sentences does not count. */
private const val SLEEP_AFTER = 4f

private enum class Mood { Sleep, Search, Awake }

/** What the cat is doing at one moment. 0 everywhere is the picture as it was drawn. */
private class Pose {
    val v = FloatArray(10)
    var blink by Slot(0); var tilt by Slot(1); var nod by Slot(2); var earL by Slot(3); var earR by Slot(4)
    var tail by Slot(5); var breath by Slot(6); var paw by Slot(7); var lap by Slot(8); var hop by Slot(9)

    private class Slot(private val i: Int) {
        operator fun getValue(p: Pose, k: Any?) = p.v[i]
        operator fun setValue(p: Pose, k: Any?, x: Float) { p.v[i] = x }
    }
}

private fun smooth(from: Float, to: Float, x: Float): Float {
    val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}

/** Up and down once every [period] seconds, from 0 to 1. */
private fun wave(t: Float, period: Float) = (1 - cos(t / period * 2 * PI.toFloat())) / 2

/** Closes the eyes for a moment at [at]. */
private fun blinkAt(t: Float, at: Float) = smooth(at, at + 0.08f, t) - smooth(at + 0.11f, at + 0.26f, t)

/** A quick flick of an ear, [times] times from [at]. */
private fun flick(t: Float, at: Float, times: Int) = if (t in at..at + times * 0.22f) wave(t - at, 0.22f) else 0f

/** Decides whether somebody is speaking. The bar rises with a steady noise, such as a fan. */
private class Ear {
    private var floor = 0f
    private var heard = -100f
    fun hear(loud: Float, t: Float, dt: Float) {
        floor = if (loud < floor) loud else min(0.3f, floor + dt * 0.02f)
        if (loud > floor + 0.1f) heard = t
    }
    fun reset(t: Float) { floor = 0f; heard = t }
    fun awake(t: Float) = t - heard < SLEEP_AFTER
}

private class CatMotion {
    val pose = Pose()
    private val from = FloatArray(10)
    private var since = 0f
    private var poked = -100f
    private var beat = 0f
    private var loudness = 0f
    private val ear = Ear()
    private var wasLive = false
    private var now = 0f
    var mood: Mood? = null
        private set

    val poking get() = now - poked < POKE
    val sleepAge get() = if (mood == Mood.Sleep && !poking) now - since else -1f

    fun poke() { if (!poking) { poked = now; hold() } }

    private fun hold() { pose.v.copyInto(from) }

    fun step(t: Float, dt: Float, live: Boolean, searching: Boolean, loud: Float) {
        val poke = poking
        now = t
        if (live && !wasLive) ear.reset(t)
        wasLive = live
        if (live) ear.hear(loud, t, dt)
        val next = when {
            searching -> Mood.Search
            live && ear.awake(t) -> Mood.Awake
            else -> Mood.Sleep
        }
        if (next != mood || (poke && !poking)) { mood = next; since = t; hold() }

        val a = t - since
        pose.v.fill(0f)
        if (poking) poked(t - poked) else when (next) {
            Mood.Sleep -> asleep(a)
            Mood.Search -> searching(a % 3.8f, a)
            Mood.Awake -> awake(a, dt, loud)
        }
        // Every change of mood starts from where the cat was.
        val mix = if (poking) smooth(0f, 0.12f, t - poked) else smooth(0f, if (next == Mood.Sleep) 1.1f else 0.35f, a)
        for (i in pose.v.indices) pose.v[i] = from[i] + (pose.v[i] - from[i]) * mix
    }

    private fun asleep(a: Float) = with(pose) {
        val b = wave(a, 3.6f)
        blink = 1f; tilt = -6f; earL = 0.5f; earR = 0.5f; tail = -0.4f
        breath = 1.7f * b; nod = 17f - 2.5f * b
    }

    private fun searching(t: Float, a: Float) = with(pose) {
        tilt = -7f * (smooth(0f, 0.6f, t) - smooth(1.5f, 2f, t)) + 7f * (smooth(1.9f, 2.4f, t) - smooth(3.2f, 3.8f, t))
        nod = -3f * (smooth(0f, 0.6f, t) - smooth(3.2f, 3.8f, t))
        earL = flick(t, 0.7f, 2); earR = flick(t, 2.5f, 2)
        blink = blinkAt(t, 1.7f) + blinkAt(t, 3.4f)
        tail = wave(a, 0.8f)
    }

    private fun awake(a: Float, dt: Float, loud: Float) = with(pose) {
        val t = a % 8f
        blink = blinkAt(t, 1.4f) + blinkAt(t, 4.6f) + blinkAt(t, 5f)
        earL = flick(t, 3f, 2); earR = flick(t, 6.2f, 1)
        tail = wave(a, 1.6f); breath = wave(a, 2f)
        // The paw, the laptop and a part of the head follow the voice.
        loudness += (loud - loudness) * min(1f, dt / 0.09f)
        val strong = min(1f, loudness * 1.5f)
        val typing = smooth(0.05f, 0.16f, loudness)
        beat += dt * (5f + loudness * 3.5f) * typing
        val up = max(0f, sin(beat * 2 * PI.toFloat()))
        paw = up * min(1.25f, 0.7f + loudness * 0.7f) * typing
        lap = if (up < 0.05f) 0.9f * typing else 0f
        nod = (5f + sin(beat * 1.57f) * 4f * strong) * typing - 4f * (1 - typing)
        tilt = sin(beat * 0.8f) * 3.4f * strong * typing + sin(a * 1.1f) * 5f * (1 - typing)
    }

    private fun poked(a: Float) = with(pose) {
        hop = 22f * if (a < 0.16f) sin(a / 0.16f * PI.toFloat() / 2) else max(0f, 1 - ((a - 0.16f) / 0.18f).let { it * it })
        blink = 1 - smooth(1.15f, 1.35f, a)
        tilt = 7f * (smooth(0.1f, 0.3f, a) - smooth(1.05f, POKE, a))
        earL = if (a in 0.15f..0.87f) wave(a - 0.15f, 0.18f) else 0f; earR = earL
        tail = if (a < 1.38f) 1.3f * wave(a - 0.1f, 0.32f) else 0f
    }

    /** With the phone's animations turned off. */
    fun still(asleep: Boolean) {
        pose.v.fill(0f)
        if (asleep) with(pose) { blink = 1f; nod = 15f; tilt = -5f }
    }

    private companion object { const val POKE = 1.4f }
}

/** Bends the picture: each corner of a fine net is moved, and Android stretches the picture between them. */
private class CatNet {
    val body = FloatArray((COLS + 1) * (ROWS + 1) * 2)
    val laptop = FloatArray(8)

    fun bend(p: Pose, scale: Float) {
        val turn = p.tilt * 0.0175f
        var n = 0
        for (row in 0..ROWS) for (col in 0..COLS) {
            val x = col * CAT_WIDTH / COLS
            val y = row * CAT_HEIGHT / ROWS
            var nx = x
            var ny = y
            // the eyes
            if (p.blink > 0f && y in 200f..330f) {
                val ex = if (x < 317f) 244f else 390f
                val ey = if (x < 317f) 266f else 263f
                val dx = (x - ex) / 54f
                val dy = (y - ey) / 62f
                val r = dx * dx + dy * dy
                if (r < 1f) {
                    val w = (1 - r) * (1 - r)
                    ny += -(y - ey) * p.blink * 0.93f * min(1f, 1.9f * w) + p.blink * 7f * w
                }
            }
            // the ears
            if (y < 180f) {
                val l = smooth(95f, 20f, hypot(x - 165f, y - 80f)) * p.earL
                val r = smooth(120f, 25f, hypot(x - 522f, y - 55f)) * p.earR
                nx += r * 13f - l * 13f
                ny += r * 11f + l * 9f
            }
            // the tail
            val tail = smooth(488f, 540f, x) * smooth(415f, 440f, y) * smooth(540f, 500f, y) * p.tail
            nx += tail * 9f
            ny -= tail * 15f
            // the paw on the keys
            ny -= smooth(46f, 8f, hypot(x - 428f, (y - 535f) * 0.8f)) * p.paw * 7f
            // the head turns around the neck
            val head = smooth(440f, 345f, y)
            if (head > 0f) {
                val c = cos(turn * head)
                val s = sin(turn * head)
                val qx = nx - 325f
                val qy = ny - 400f
                nx = 325f + qx * c - qy * s
                ny = 400f + qx * s + qy * c + p.nod * head
            }
            val chest = smooth(600f, 330f, y)
            ny -= p.breath * 3f * chest
            nx += (nx - 330f) * p.breath * 0.006f * chest
            body[n++] = nx * scale
            body[n++] = (ny - p.hop) * scale
        }
        val dy = p.lap - p.hop
        val right = CAT_WIDTH * scale
        floatArrayOf(0f, dy * scale, right, dy * scale, 0f, (CAT_HEIGHT + dy) * scale, right, (CAT_HEIGHT + dy) * scale).copyInto(laptop)
    }
}

private class CatPictures(val body: Bitmap, val laptop: Bitmap)

/**
 * The cat beside the orange line. It types while there is a voice, sleeps while there is none, and looks
 * around while the PC is being searched for. A tap makes it hop. It is not redrawn while the app is hidden.
 */
@Composable
internal fun VoiceCat(live: Boolean, searching: Boolean, muted: Boolean, level: () -> Float, modifier: Modifier = Modifier) {
    val c = LocalAirMicColors.current
    val resources = LocalContext.current.resources
    val pictures = remember {
        val o = BitmapFactory.Options().apply { inScaled = false }
        CatPictures(
            BitmapFactory.decodeResource(resources, R.drawable.cat_body, o),
            BitmapFactory.decodeResource(resources, R.drawable.cat_laptop, o)
        )
    }
    val motion = remember { CatMotion() }
    val net = remember { CatNet() }
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG) }
    val currentLevel by rememberUpdatedState(level)
    val currentLive by rememberUpdatedState(live && !muted)
    val currentSearching by rememberUpdatedState(searching)
    var frame by remember { mutableLongStateOf(0L) }
    val moves = remember { Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled() }

    if (moves) LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        var last = start
        while (true) {
            withFrameNanos { now ->
                val dt = ((now - last) / 1e9f).coerceAtMost(0.2f)
                last = now
                val sending = currentLive
                motion.step((now - start) / 1e9f, dt, sending, currentSearching, if (sending) loudness(currentLevel()) else 0f)
                frame++
            }
            // Slow breathing needs few pictures; typing about 30 a second.
            delay(if (motion.sleepAge > 1.5f) 70L else 24L)
        }
    }
    else LaunchedEffect(live, searching, muted) {
        motion.still(asleep = !searching && (!live || muted))
        frame++
    }

    Canvas(modifier.pointerInput(Unit) { detectTapGestures { if (moves) motion.poke() } }) {
        frame // redraw on every step
        val scale = size.width / CAT_WIDTH
        net.bend(motion.pose, scale)
        val canvas = drawContext.canvas.nativeCanvas
        canvas.drawBitmapMesh(pictures.body, COLS, ROWS, net.body, 0, null, 0, paint)
        canvas.drawBitmapMesh(pictures.laptop, 1, 1, net.laptop, 0, null, 0, paint)
        if (motion.sleepAge > 1f) snore(motion.sleepAge - 1f, scale, c.dim)
    }
}

/** Three small z, one after the other. */
private fun DrawScope.snore(t: Float, scale: Float, color: androidx.compose.ui.graphics.Color) {
    for (i in 0..2) {
        val a = (t - i * 0.7f) % 3.8f
        if (t < i * 0.7f || a > 2.4f) continue
        val s = (17f + 6f * a) * scale
        val at = Offset((530f + 6f * i + 10f * a) * scale, (92f - 58f * a) * scale)
        val z = Path().apply { moveTo(at.x, at.y); lineTo(at.x + s, at.y); lineTo(at.x, at.y + s * 1.1f); lineTo(at.x + s, at.y + s * 1.1f) }
        val alpha = 0.8f * smooth(0f, 0.5f, a) * smooth(2.4f, 1.7f, a)
        drawPath(z, color.copy(alpha = alpha), style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
