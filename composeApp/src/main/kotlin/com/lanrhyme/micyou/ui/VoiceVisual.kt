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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow

private const val HISTORY = 96
private const val STEP_NANOS = 70_000_000L
private const val VISIBLE = 0.04f
private val Pitch = 12.dp
private val HeadHeight = 30.dp

/** Loudness as the ear hears it: a quiet room is 0, a close voice nears 1. */
internal fun loudness(rms: Float): Float {
    if (rms <= 0.0001f) return 0f
    val db = 20f * log10(rms)
    return ((db + 52f) / 40f).coerceIn(0f, 1f).pow(1.5f)
}

/** The last few seconds of the voice, newest first; [column] counts up so each slice keeps its own pattern. */
private class VoiceHistory {
    val values = FloatArray(HISTORY)
    var column = 0

    fun push(loud: Float) {
        values.copyInto(values, 1, 0, HISTORY - 1)
        values[0] = loud
        column++
    }

    val silent get() = values.none { it > VISIBLE }
}

/** A fixed scatter from 0 to 1 for one dot. */
private fun scatter(column: Int, row: Int): Float {
    var h = column * 374761393 + row * 668265263
    h = (h xor (h ushr 13)) * 1274126177
    return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
}

/**
 * The real level of the microphone on a board of dots. New sound is written at the orange line and moves left;
 * the louder it is, the more dots light up. While connecting, one column wanders over the board.
 * Nothing is redrawn while it is silent.
 */
@Composable
internal fun VoiceDots(
    live: Boolean,
    searching: Boolean,
    muted: Boolean,
    level: () -> Float,
    modifier: Modifier = Modifier,
    time: @Composable () -> Unit
) {
    val c = LocalAirMicColors.current
    val history = remember { VoiceHistory() }
    val currentLevel by rememberUpdatedState(level)
    var frame by remember { mutableLongStateOf(0L) }
    var sweep by remember { mutableIntStateOf(0) }
    val sending = live && !muted

    LaunchedEffect(sending) {
        var last = withFrameNanos { it }
        var loudest = 0f
        while (sending || !history.silent) {
            withFrameNanos { now ->
                if (sending) loudest = maxOf(loudest, loudness(currentLevel()))
                if (now - last >= STEP_NANOS) {
                    last = now
                    val wasSilent = history.silent
                    history.push(loudest)
                    loudest = 0f
                    if (!wasSilent || !history.silent) frame++
                }
            }
        }
    }
    LaunchedEffect(searching) {
        var last = 0L
        while (searching) withFrameNanos { now ->
            if (now - last >= STEP_NANOS) {
                last = now
                sweep++
            }
        }
    }

    BoxWithConstraints(modifier) {
        val columns = (maxWidth / Pitch).toInt().coerceAtLeast(1)
        // An odd number of rows, so that there is a middle one.
        val rows = (((maxHeight - HeadHeight) / Pitch).toInt().coerceIn(3, 11) - 1) / 2 * 2 + 1
        val written = (columns * 0.6f).toInt()
        val left = (maxWidth - Pitch * columns) / 2
        val board = Pitch * rows
        val top = (maxHeight - board - HeadHeight) / 2 + HeadHeight

        // The cat stands on the lowest row, in the part of the board that the voice never reaches.
        // Its picture has room around it: the cat fills 79 % of the width and ends at 92.5 % of the height.
        val lineEnd = left + Pitch * written
        val room = maxWidth - lineEnd - 10.dp
        val catWidth = minOf((board + 2.dp) / 0.86f * (CAT_WIDTH / CAT_HEIGHT), room / 0.79f)
        val catHeight = catWidth * (CAT_HEIGHT / CAT_WIDTH)
        val catX = lineEnd + 6.dp + (room - catWidth * 0.79f) / 2 - catWidth * 0.105f
        val catY = top + board - catHeight * 0.925f
        val showCat = catHeight >= 60.dp
        val dotsEnd = if (showCat) catX + catWidth * 0.06f else maxWidth

        Canvas(Modifier.fillMaxSize()) {
            frame // redraw on every step
            val pitch = Pitch.toPx()
            val dot = pitch * 0.33f
            val x0 = left.toPx() + pitch / 2
            val y0 = top.toPx() + pitch / 2
            val middle = (rows - 1) / 2
            // the searching light turns round where the dots end
            val span = ((if (showCat) ((dotsEnd.toPx() - x0) / pitch).toInt() else columns - 1)).coerceAtLeast(1)
            val wander = if (searching) span - abs(sweep % (2 * span) - span) else -9

            for (col in 0 until columns) {
                if (col >= written && x0 + col * pitch > dotsEnd.toPx()) break
                val age = written - 1 - col
                val loud = if (live && age in 0 until HISTORY) history.values[age] else 0f
                // The board fades out towards both ends.
                val fade = (minOf(col, columns - 1 - col) / 5f + 0.25f).coerceAtMost(1f)
                val near = 1f - abs(col - wander) / 3f
                for (row in 0 until rows) {
                    val far = abs(row - middle) / (middle + 1f)
                    val lit = loud > VISIBLE && loud * 1.05f > far * 0.5f + scatter(history.column - age, row) * 0.9f
                    val color = when {
                        lit -> c.text.copy(alpha = fade)
                        near > 0f -> c.accent.copy(alpha = fade * near)
                        else -> c.text.copy(alpha = 0.16f * fade)
                    }
                    drawCircle(color, dot, Offset(x0 + col * pitch, y0 + row * pitch))
                }
            }
        }
        if (showCat) VoiceCat(live, searching, muted, level, Modifier.offset(catX, catY).size(catWidth, catHeight))
        if (live) {
            val lineX = left + Pitch * written - 1.dp
            Box(Modifier.offset(lineX, top - HeadHeight).width(2.dp).height(board + HeadHeight).background(c.accent))
            Box(Modifier.offset(lineX + 10.dp, top - HeadHeight)) { time() }
        }
    }
}
