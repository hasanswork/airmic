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
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Headset
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speaker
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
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

private val LiveGreen = Color(0xFF10B981)
private val WaitAmber = Color(0xFFF59E0B)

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
    val tone by animateColorAsState(
        when (phase) {
            Phase.Off -> MaterialTheme.colorScheme.onSurfaceVariant
            Phase.Live -> LiveGreen
            else -> WaitAmber
        },
        label = "tone"
    )

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.surface
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            // Top bar
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Mic,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text("AirMic", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { showSettings = true }) {
                    Icon(
                        Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Status and the one main button
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                StatusPill(phase = phase, tone = tone)
                Spacer(Modifier.height(16.dp))
                Text(
                    text = when (phase) {
                        Phase.Off -> "AirMic is off"
                        Phase.Searching -> "Connecting to your PC"
                        Phase.Retrying -> "Looking for your PC"
                        Phase.Live -> if (state.isMuted) "Connected, muted" else "You're live"
                    },
                    fontSize = 28.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = when (phase) {
                        Phase.Off -> "Tap Start. AirMic finds the PC and stays connected."
                        Phase.Searching -> "Trying ${state.ipAddress}"
                        Phase.Retrying -> "No answer yet. AirMic keeps trying; make sure AirMic is started on the PC."
                        Phase.Live -> if (state.isMuted) "Nothing is being sent to the PC." else "Your voice is going to the PC."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                Spacer(Modifier.height(28.dp))
                PowerButton(
                    phase = phase,
                    tone = tone,
                    onClick = { if (phase == Phase.Off) viewModel.startStream() else viewModel.stopStream() }
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = if (phase == Phase.Off) "START" else "STOP",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(24.dp))
                LevelMeter(level = if (phase == Phase.Live && !state.isMuted) level else 0f, active = phase == Phase.Live)
            }

            // Which PC
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(role = Role.Button) { showPcDialog = true }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Computer, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (currentPc != null) "${state.ipAddress} : ${state.port}" else "PC",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        currentPc?.label ?: "${state.ipAddress} : ${state.port}",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text("Change", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(10.dp))

            // Controls
            val usesHeadset = state.androidAudioSourceName == AndroidAudioSource.BluetoothHeadset.name
            val canSwitchMic = state.streamState != StreamState.Connecting
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "MICROPHONE",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    SegmentButton(
                        label = "Music",
                        icon = Icons.Rounded.MusicNote,
                        selected = !usesHeadset,
                        enabled = canSwitchMic,
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.usePhoneMic() }
                    )
                    SegmentButton(
                        label = "Headphone",
                        icon = Icons.Rounded.Headset,
                        selected = usesHeadset,
                        enabled = canSwitchMic,
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.useHeadsetMic() }
                    )
                }
                Text(
                    if (usesHeadset) "Headset microphone. Sound in the headset drops to call quality."
                    else "Phone microphone. Headphones keep full music quality.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    ToggleTile(
                        label = "PC sound",
                        value = if (state.pcSoundEnabled) "On" else "Off",
                        icon = Icons.Rounded.Speaker,
                        active = state.pcSoundEnabled,
                        activeColor = LiveGreen,
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.togglePcSound() }
                    )
                    ToggleTile(
                        label = "Mute",
                        value = if (state.isMuted) "Muted" else "Mic on",
                        icon = if (state.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                        active = state.isMuted,
                        activeColor = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.toggleMute() }
                    )
                }
            }
        }
    }

    if (showPcDialog) {
        PcDialog(state = state, viewModel = viewModel, onClose = { showPcDialog = false })
    }
}

@Composable
private fun StatusPill(phase: Phase, tone: Color) {
    val pulse = rememberInfiniteTransition(label = "pulse")
    val dotAlpha by pulse.animateFloat(
        initialValue = 1f,
        targetValue = if (phase == Phase.Off) 1f else 0.35f,
        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
        label = "dot"
    )
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(tone.copy(alpha = 0.14f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(8.dp)
                .alpha(dotAlpha)
                .clip(CircleShape)
                .background(tone)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = when (phase) {
                Phase.Off -> "OFF"
                Phase.Searching -> "CONNECTING"
                Phase.Retrying -> "RETRYING"
                Phase.Live -> "LIVE"
            },
            color = tone,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.2.sp
        )
    }
}

@Composable
private fun PowerButton(phase: Phase, tone: Color, onClick: () -> Unit) {
    val on = phase != Phase.Off
    val fill by animateColorAsState(
        if (on) tone.copy(alpha = 0.14f) else MaterialTheme.colorScheme.primary,
        label = "fill"
    )
    val content = if (on) tone else MaterialTheme.colorScheme.onPrimary
    Box(
        modifier = Modifier
            .size(148.dp)
            .clip(CircleShape)
            .background(fill)
            .then(if (on) Modifier.border(3.dp, tone, CircleShape) else Modifier)
            .clickable(role = Role.Button, onClickLabel = if (on) "Stop" else "Start", onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (phase == Phase.Searching) {
            CircularProgressIndicator(
                modifier = Modifier.size(132.dp),
                color = tone.copy(alpha = 0.6f),
                strokeWidth = 2.dp
            )
        }
        Icon(
            Icons.Rounded.PowerSettingsNew,
            contentDescription = if (on) "Stop" else "Start",
            tint = content,
            modifier = Modifier.size(56.dp)
        )
    }
}

@Composable
private fun LevelMeter(level: Float, active: Boolean) {
    val bars = 24
    // Speech sits low on a linear scale; lift it so normal talking fills most of the meter.
    val shown by animateFloatAsState(
        targetValue = kotlin.math.sqrt(level.coerceIn(0f, 1f)).coerceIn(0f, 1f),
        animationSpec = tween(90),
        label = "level"
    )
    val lit = (shown * bars * 1.6f).toInt().coerceIn(0, bars)
    val idle = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (active) 0.22f else 0.1f)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
        repeat(bars) { i ->
            Box(
                Modifier
                    .width(6.dp)
                    .height(if (i < lit) 24.dp else 8.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (i < lit) LiveGreen else idle)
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
    val bg = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = modifier
            .height(48.dp)
            .clip(CircleShape)
            .background(bg)
            .alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
}

@Composable
private fun ToggleTile(
    label: String,
    value: String,
    icon: ImageVector,
    active: Boolean,
    activeColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(
        if (active) activeColor.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHighest,
        label = "tile"
    )
    val fg = if (active) activeColor else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = modifier
            .height(60.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .clickable(role = Role.Switch, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                .background(if (online) LiveGreen else MaterialTheme.colorScheme.outlineVariant)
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
        if (selected) Icon(Icons.Rounded.Check, contentDescription = "In use", tint = LiveGreen)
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
                Text("Settings", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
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
                    "A private build based on MicYou by LanRhyme and contributors, " +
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
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}
