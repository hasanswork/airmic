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

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** AirMic's own colours, white on black with one orange accent. */
class AirMicColors(
    val bg: Color, val side: Color, val key: Color, val keyTop: Color, val edge: Color,
    val text: Color, val dim: Color, val accent: Color,
    val green: Color, val amber: Color, val red: Color, val line: Color, val well: Color
)

/** Made for AMOLED screens: the background is true black, so those pixels are switched off. */
private val Black = AirMicColors(
    bg = Color(0xFF000000), side = Color(0xFF1A1D23), key = Color(0xFF0B0D10), keyTop = Color(0xFF13161B),
    edge = Color(0x1FFFFFFF), text = Color(0xFFF1F3F7), dim = Color(0xFFA0A7B4), accent = Color(0xFFF2924E),
    green = Color(0xFF3CCB84), amber = Color(0xFFF2924E), red = Color(0xFFFF6B5C),
    line = Color(0x12FFFFFF), well = Color(0xFF000000)
)

val LocalAirMicColors = staticCompositionLocalOf { Black }

/** Always black, whatever the phone's light or dark setting; dialogs and fields take the same colours. */
@Composable
fun AirMicTheme(content: @Composable () -> Unit) {
    val c = Black
    val scheme = darkColorScheme().copy(
        primary = c.accent, onPrimary = Color.Black, primaryContainer = c.accent, onPrimaryContainer = Color.Black,
        secondary = c.text, tertiary = c.green,
        background = c.bg, onBackground = c.text, surface = c.bg, onSurface = c.text,
        surfaceVariant = c.side, onSurfaceVariant = c.dim, surfaceTint = c.key,
        surfaceContainerLowest = c.well, surfaceContainerLow = c.side, surfaceContainer = c.keyTop,
        surfaceContainerHigh = c.keyTop, surfaceContainerHighest = c.side,
        outline = c.dim, outlineVariant = c.dim.copy(alpha = 0.4f),
        error = c.red, onError = Color.White
    )
    CompositionLocalProvider(LocalAirMicColors provides c) {
        MaterialTheme(colorScheme = scheme, shapes = MaterialTheme.shapes, typography = MaterialTheme.typography, content = content)
    }
}
