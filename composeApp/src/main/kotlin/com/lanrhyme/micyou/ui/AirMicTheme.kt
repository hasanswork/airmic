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

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** AirMic's own colours, the same as in the Windows app: graphite keys and blue. */
class AirMicColors(
    val bg: Color, val side: Color, val key: Color, val keyTop: Color, val edge: Color,
    val text: Color, val dim: Color, val blue: Color, val blueText: Color,
    val green: Color, val amber: Color, val red: Color, val line: Color, val well: Color
)

private val Dark = AirMicColors(
    bg = Color(0xFF16181D), side = Color(0xFF1C1F25), key = Color(0xFF272B33), keyTop = Color(0xFF2F343D),
    edge = Color(0x14FFFFFF), text = Color(0xFFF1F3F7), dim = Color(0xFFA0A7B4), blue = Color(0xFF3B7CFF),
    blueText = Color(0xFF8DB4FF), green = Color(0xFF3CCB84), amber = Color(0xFFF2AC3C), red = Color(0xFFFF6B5C),
    line = Color(0x12FFFFFF), well = Color(0xFF101216)
)

private val Light = AirMicColors(
    bg = Color(0xFFF6F8FB), side = Color(0xFFEAEEF4), key = Color(0xFFFFFFFF), keyTop = Color(0xFFF3F6FA),
    edge = Color(0x1A14233C), text = Color(0xFF18202E), dim = Color(0xFF566072), blue = Color(0xFF1F63EE),
    blueText = Color(0xFF1B56CF), green = Color(0xFF0E8A52), amber = Color(0xFFA86500), red = Color(0xFFC8372A),
    line = Color(0x1A14233C), well = Color(0xFFE3E8EF)
)

val LocalAirMicColors = staticCompositionLocalOf { Dark }

/** Follows the phone's light or dark setting; dialogs and fields take the same colours. */
@Composable
fun AirMicTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val c = if (dark) Dark else Light
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = c.blue, onPrimary = Color.White, primaryContainer = c.blue, onPrimaryContainer = Color.White,
        secondary = c.blueText, tertiary = c.green,
        background = c.bg, onBackground = c.text, surface = c.bg, onSurface = c.text,
        surfaceVariant = c.side, onSurfaceVariant = c.dim, surfaceTint = c.key,
        surfaceContainerLowest = c.well, surfaceContainerLow = c.side, surfaceContainer = c.key,
        surfaceContainerHigh = c.key, surfaceContainerHighest = c.side,
        outline = c.dim, outlineVariant = c.dim.copy(alpha = 0.4f),
        error = c.red, onError = Color.White
    )
    CompositionLocalProvider(LocalAirMicColors provides c) {
        MaterialTheme(colorScheme = scheme, shapes = MaterialTheme.shapes, typography = MaterialTheme.typography, content = content)
    }
}
