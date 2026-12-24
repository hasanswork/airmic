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

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Headset
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lanrhyme.micyou.audio.AndroidAudioSource
import com.lanrhyme.micyou.settings.SavedPc
import com.lanrhyme.micyou.settings.SavedPcStore
import com.lanrhyme.micyou.viewmodel.AppUiState
import com.lanrhyme.micyou.viewmodel.MainViewModel
import com.lanrhyme.micyou.viewmodel.StreamState
import com.lanrhyme.micyou.util.Logger
import com.lanrhyme.micyou.util.copyToClipboard
import com.lanrhyme.micyou.util.getAppVersion
import java.io.File

private enum class Phase { Off, Searching, Retrying, Live }

private fun phaseOf(state: AppUiState): Phase = when (state.streamState) {
    StreamState.Idle -> Phase.Off
    StreamState.Connecting -> Phase.Searching
    StreamState.Error -> Phase.Retrying
    StreamState.Streaming -> Phase.Live
}

/** The whole phone app: one status, one button, three controls. */
@Composable
fun AirMicHome(viewModel: MainViewModel) {
    val state by viewModel.uiState.collectAsState()
    val level by viewModel.audioLevels.collectAsState(initial = 0f)
    val snackbar = remember { SnackbarHostState() }
    var showSettings by remember { mutableStateOf(false) }
    var showPcDialog by remember { mutableStateOf(false) }
    val savedPcs by SavedPcStore.pcs.collectAsState()
    val currentPc = savedPcs.firstOrNull { it.ip == state.ipAddress && it.port == state.port }

    BackHandler(enabled = showSettings) { showSettings = false }
    LaunchedEffect(state.snackbarMessage) {
        state.snackbarMessage?.let {
            snackbar.showSnackbar(it)
            viewModel.clearSnackbar()
        }
    }

    if (showSettings) {
        AirMicSettings(state = state, viewModel = viewModel, onClose = { showSettings = false })
        return
    }

    val phase = phaseOf(state)
    val c = LocalAirMicColors.current
    val tone by animateColorAsState(
        when (phase) {
            Phase.Off -> c.dim
            Phase.Live -> c.green
            else -> c.amber
        },
        label = "tone"
    )
    val pcName = currentPc?.label ?: state.ipAddress
    val pcOnline = phase == Phase.Live ||
        state.discoveredDevices.any { it.hostAddress == state.ipAddress && it.port.toString() == state.port }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = c.bg
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 18.dp)
        ) {
            // Top bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp)
            ) {
                Box(
                    modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(c.blue),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Mic, contentDescription = null, tint = Color.White, modifier = Modifier.size(19.dp))
                }
                Spacer(Modifier.width(10.dp))
                Text("AirMic", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = c.text)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { showSettings = true }) {
                    Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = c.dim)
                }
            }

            // Status
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(tone))
                Spacer(Modifier.width(8.dp))
                Text(
                    when (phase) {
                        Phase.Off -> "Off"
                        Phase.Searching -> "Connecting"
                        Phase.Retrying -> "Trying again"
                        Phase.Live -> "Live"
                    },
                    color = tone,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                when (phase) {
                    Phase.Off -> "Tap to connect"
                    Phase.Searching, Phase.Retrying -> "Looking for your PC"
                    Phase.Live -> if (state.isMuted) "Connected, muted" else "You are live"
                },
                fontSize = 24.sp,
                lineHeight = 29.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp,
                color = c.text
            )
            Spacer(Modifier.height(4.dp))
            Text(
                when (phase) {
                    Phase.Off -> "Sends this phone's microphone to your PC."
                    Phase.Searching -> "Trying $pcName on this Wi-Fi."
                    Phase.Retrying -> "No answer from $pcName yet. Press Start in AirMic on the PC."
                    Phase.Live -> if (state.isMuted) "Nothing is being sent to $pcName." else "Your voice is going to $pcName."
                },
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = c.dim
            )

            // The well: the one big thing to press, with the level under it
            Column(
                modifier = Modifier
                    .padding(top = 16.dp, bottom = 12.dp)
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(c.well),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)
            ) {
                PowerButton(
                    phase = phase,
                    onClick = { if (phase == Phase.Off) viewModel.startStream() else viewModel.stopStream() }
                )
                LevelMeter(level = if (phase == Phase.Live && !state.isMuted) level else 0f)
            }

            // Which PC
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .key(c)
                    .clickable(role = Role.Button, onClickLabel = "Change the PC") { showPcDialog = true }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Computer, contentDescription = null, tint = c.dim, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        currentPc?.label ?: "${state.ipAddress} : ${state.port}",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(if (pcOnline) c.green else c.dim))
                        Spacer(Modifier.width(6.dp))
                        Text(if (pcOnline) "On this Wi-Fi" else "Not seen on this Wi-Fi", fontSize = 13.sp, color = c.dim)
                    }
                }
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = c.dim, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.height(10.dp))

            // Keys
            val usesHeadset = state.androidAudioSourceName == AndroidAudioSource.BluetoothHeadset.name
            val canSwitchMic = state.streamState != StreamState.Connecting
            Column(
                modifier = Modifier.fillMaxWidth().key(c).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Microphone", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.dim)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(c.side)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    SegmentButton("Music", Icons.Rounded.MusicNote, !usesHeadset, canSwitchMic, Modifier.weight(1f)) {
                        viewModel.usePhoneMic()
                    }
                    SegmentButton("Headphone", Icons.Rounded.Headset, usesHeadset, canSwitchMic, Modifier.weight(1f)) {
                        viewModel.useHeadsetMic()
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
            ) {
                ToggleKey(
                    label = "PC sound",
                    value = if (state.pcSoundEnabled) "On" else "Off",
                    icon = Icons.AutoMirrored.Rounded.VolumeUp,
                    on = state.pcSoundEnabled,
                    onColor = c.blueText,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.togglePcSound() }
                )
                ToggleKey(
                    label = "Mute",
                    value = if (state.isMuted) "Muted" else "Mic on",
                    icon = if (state.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                    on = state.isMuted,
                    onColor = c.red,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.toggleMute() }
                )
            }
        }
    }

    if (showPcDialog) {
        PcDialog(state = state, viewModel = viewModel, onClose = { showPcDialog = false })
    }
}

/** A raised graphite key. */
private fun Modifier.key(c: AirMicColors, radius: Int = 14): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    return this
        .clip(shape)
        .background(Brush.verticalGradient(listOf(c.keyTop, c.key)))
        .border(1.dp, c.edge, shape)
}

@Composable
private fun PowerButton(phase: Phase, onClick: () -> Unit) {
    val c = LocalAirMicColors.current
    val on = phase != Phase.Off
    val content = if (on) c.text else Color.White
    Box(contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .size(128.dp)
                .clip(CircleShape)
                .background(if (on) Brush.verticalGradient(listOf(c.keyTop, c.key)) else SolidColor(c.blue))
                .border(1.dp, if (on) c.edge else Color.White.copy(alpha = 0.18f), CircleShape)
                .clickable(role = Role.Button, onClick = onClick),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
        ) {
            Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, tint = content, modifier = Modifier.size(42.dp))
            Text(if (on) "Stop" else "Start", color = content, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        if (phase == Phase.Searching || phase == Phase.Retrying) {
            CircularProgressIndicator(
                modifier = Modifier.size(140.dp),
                color = c.amber,
                trackColor = Color.Transparent,
                strokeWidth = 2.dp
            )
        }
    }
}

@Composable
private fun LevelMeter(level: Float) {
    val c = LocalAirMicColors.current
    val bars = 30
    // Speech sits low on a linear scale; lift it so normal talking fills most of the meter.
    val shown by animateFloatAsState(
        targetValue = kotlin.math.sqrt(level.coerceIn(0f, 1f)).coerceIn(0f, 1f),
        animationSpec = tween(90),
        label = "level"
    )
    val lit = (shown * bars * 1.6f).toInt().coerceIn(0, bars)
    Row(
        modifier = Modifier.height(26.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        repeat(bars) { i ->
            val on = i < lit
            val tall = 6 + (kotlin.math.abs(kotlin.math.sin(i * 1.7)) * 20).toInt()
            Box(
                Modifier
                    .width(5.dp)
                    .height(if (on) tall.dp else 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (on) c.green else c.dim.copy(alpha = 0.32f))
            )
        }
    }
}

@Composable
private fun SegmentButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val c = LocalAirMicColors.current
    val fg = if (selected) Color.White else c.dim
    Row(
        modifier = modifier
            .height(44.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) c.blue else Color.Transparent)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(7.dp))
        Text(label, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
}

@Composable
private fun ToggleKey(
    label: String,
    value: String,
    icon: ImageVector,
    on: Boolean,
    onColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val c = LocalAirMicColors.current
    val fg = if (on) onColor else c.text
    Column(
        modifier = modifier
            .height(70.dp)
            .key(c)
            .toggleable(value = on, role = Role.Switch, onValueChange = { onClick() })
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
    ) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.dim)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(value, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = fg)
        }
    }
}

/** Pick a saved PC, one found on the Wi-Fi, or type an address. */
@Composable
private fun PcDialog(state: AppUiState, viewModel: MainViewModel, onClose: () -> Unit) {
    val saved by SavedPcStore.pcs.collectAsState()
    var ip by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(state.port) }
    var editing by remember { mutableStateOf<SavedPc?>(null) }
    val found = state.discoveredDevices.filter { ':' !in it.hostAddress }
    val newlyFound = found.filter { device -> saved.none { it.host == device.name } }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Choose the PC") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (saved.isNotEmpty()) {
                    Text(
                        "Saved PCs",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    saved.forEach { pc ->
                        val live = if (pc.host.isBlank()) null else found.firstOrNull { it.name == pc.host }
                        val shownIp = live?.hostAddress ?: pc.ip
                        val shownPort = live?.port?.toString() ?: pc.port
                        val selected = state.ipAddress == shownIp && state.port == shownPort
                        PcRow(
                            title = pc.label,
                            detail = "$shownIp : $shownPort" + if (live != null) "  ·  on this Wi-Fi" else "",
                            selected = selected,
                            online = live != null,
                            onClick = {
                                viewModel.selectSavedPc(pc)
                                onClose()
                            },
                            onEdit = { editing = pc }
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            newlyFound.isNotEmpty() -> "New on this Wi-Fi"
                            found.isEmpty() -> "Searching this Wi-Fi…"
                            else -> "No other PC on this Wi-Fi"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { viewModel.restartDiscovery() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Search again")
                    }
                }
                newlyFound.forEach { device ->
                    PcRow(
                        title = device.name,
                        detail = "${device.hostAddress} : ${device.port}",
                        selected = false,
                        online = true,
                        onClick = {
                            viewModel.selectDiscoveredDevice(device)
                            onClose()
                        },
                        onEdit = null
                    )
                }
                Text(
                    "Or type an address",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = ip,
                    onValueChange = { ip = it.trim() },
                    label = { Text("PC address") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = { Text("Port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = ip.isNotBlank() && port.isNotBlank(),
                onClick = {
                    viewModel.useTypedPc(ip, port)
                    onClose()
                }
            ) { Text("Save and use") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } }
    )

    editing?.let { pc ->
        var label by remember(pc) { mutableStateOf(pc.label) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Saved PC") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it.take(30) },
                        label = { Text("Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "${pc.ip} : ${pc.port}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = label.isNotBlank(),
                    onClick = {
                        SavedPcStore.rename(pc, label)
                        editing = null
                    }
                ) { Text("Save name") }
            },
            dismissButton = {
                TextButton(onClick = {
                    SavedPcStore.delete(pc)
                    editing = null
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            }
        )
    }
}

@Composable
private fun PcRow(
    title: String,
    detail: String,
    selected: Boolean,
    online: Boolean,
    onClick: () -> Unit,
    onEdit: (() -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (online) LocalAirMicColors.current.green else MaterialTheme.colorScheme.outlineVariant)
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (selected) Icon(Icons.Rounded.Check, contentDescription = "In use", tint = LocalAirMicColors.current.green)
        if (onEdit != null) {
            IconButton(onClick = onEdit) {
                Icon(Icons.Rounded.Edit, contentDescription = "Rename or remove $title")
            }
        } else {
            Spacer(Modifier.width(8.dp))
        }
    }
}


@Composable
private fun AirMicSettings(state: AppUiState, viewModel: MainViewModel, onClose: () -> Unit) {
    var logCopied by remember { mutableStateOf(false) }
    Scaffold(containerColor = MaterialTheme.colorScheme.surface) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
                Spacer(Modifier.width(4.dp))
                Text("Settings", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }

            SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Keep the screen on", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Stops the phone from sleeping while AirMic is open.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = state.keepScreenOn, onCheckedChange = { viewModel.setKeepScreenOn(it) })
                }
            }

            SettingsCard {
                Text("If it disconnects when the screen is off", fontWeight = FontWeight.SemiBold)
                Text(
                    "In the phone's Settings, open Apps, AirMic, Battery usage, and allow background activity. " +
                        "Also lock AirMic in the recent apps list so the system does not close it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            SettingsCard {
                Text("Log", fontWeight = FontWeight.SemiBold)
                Text(
                    "If something goes wrong, copy the log and send it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = {
                    val text = runCatching {
                        Logger.getLogFilePath()?.let { path -> File(path).readText().takeLast(60_000) }
                    }.getOrNull()
                    if (!text.isNullOrBlank()) {
                        copyToClipboard(text)
                        logCopied = true
                    } else {
                        viewModel.showSnackbar("No log yet")
                        onClose()
                    }
                }) { Text(if (logCopied) "Copied" else "Copy log") }
            }

            SettingsCard {
                Text("AirMic ${getAppVersion()}", fontWeight = FontWeight.SemiBold)
                Text(
                    "Based on MicYou by LanRhyme and contributors, " +
                        "used under the GNU General Public License v3.0.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}
