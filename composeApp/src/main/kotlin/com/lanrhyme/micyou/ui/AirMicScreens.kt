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

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.SystemClock
import android.view.OrientationEventListener
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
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
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Headset
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.coerceIn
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
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

private enum class Phase { Off, Searching, Retrying, Live }

private fun phaseOf(state: AppUiState): Phase = when (state.streamState) {
    StreamState.Idle -> Phase.Off
    StreamState.Connecting -> Phase.Searching
    StreamState.Error -> Phase.Retrying
    StreamState.Streaming -> Phase.Live
}

/** What the controls on the home screen do. */
internal class HomeActions(
    val power: () -> Unit,
    val openSettings: () -> Unit,
    val choosePc: () -> Unit,
    val usePhoneMic: () -> Unit,
    val useHeadsetMic: () -> Unit,
    val pcSoundOff: () -> Unit,
    val pcSoundHeadphones: () -> Unit,
    val pcSoundSpeaker: () -> Unit,
    val toggleMute: () -> Unit,
    val setFullScreen: (Boolean) -> Unit
)

/**
 * Full screen is the sideways layout, also when the phone is upright or its rotation is locked.
 * Leaving it holds the screen upright until the phone itself is upright; then turning works as before.
 */
private fun setFullScreen(activity: Activity?, on: Boolean) {
    activity?.requestedOrientation =
        if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
}

@Composable
private fun FullScreenHandling(activity: Activity?) {
    val sideways = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    BackHandler(
        enabled = sideways && activity?.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    ) { setFullScreen(activity, false) }
    DisposableEffect(activity, sideways) {
        val held = activity != null && !sideways &&
            activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        val listener = if (!held) null else object : OrientationEventListener(activity) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees != ORIENTATION_UNKNOWN && (degrees <= 20 || degrees >= 340)) {
                    disable()
                    // Not if full screen was chosen again in the meantime.
                    if (activity?.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) {
                        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                }
            }
        }
        listener?.enable()
        onDispose { listener?.disable() }
    }
}

/** The whole phone app: one status, one button, three controls. */
@Composable
fun AirMicHome(viewModel: MainViewModel) {
    val state by viewModel.uiState.collectAsState()
    // Read only while drawing the voice, so the level does not rebuild the whole screen.
    val level = viewModel.audioLevels.collectAsState(initial = 0f)
    val snackbar = remember { SnackbarHostState() }
    // Saveable: turning the phone rebuilds the screen.
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showPcDialog by rememberSaveable { mutableStateOf(false) }
    val savedPcs by SavedPcStore.pcs.collectAsState()
    val currentPc = savedPcs.firstOrNull { it.ip == state.ipAddress && it.port == state.port }

    val activity = LocalActivity.current
    FullScreenHandling(activity)
    // After the full screen handler, so that Back closes the settings first.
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

    AirMicHomeContent(
        state = state,
        pcLabel = currentPc?.label,
        level = { level.value },
        snackbar = snackbar,
        actions = HomeActions(
            power = { if (state.streamState == StreamState.Idle) viewModel.startStream() else viewModel.stopStream() },
            openSettings = { showSettings = true },
            choosePc = { showPcDialog = true },
            usePhoneMic = { viewModel.usePhoneMic() },
            useHeadsetMic = { viewModel.useHeadsetMic() },
            pcSoundOff = { viewModel.turnPcSoundOff() },
            pcSoundHeadphones = { viewModel.playPcSound(onSpeaker = false) },
            pcSoundSpeaker = { viewModel.playPcSound(onSpeaker = true) },
            toggleMute = { viewModel.toggleMute() },
            setFullScreen = { setFullScreen(activity, it) }
        )
    )

    if (showPcDialog) {
        PcDialog(state = state, viewModel = viewModel, onClose = { showPcDialog = false })
    }
}

/** Upright: everything in one column. On its side: the voice on the left, the controls on the right. */
@Composable
internal fun AirMicHomeContent(
    state: AppUiState,
    pcLabel: String?,
    level: () -> Float,
    snackbar: SnackbarHostState,
    actions: HomeActions
) {
    val c = LocalAirMicColors.current
    val phase = phaseOf(state)
    val pcName = pcLabel ?: state.ipAddress
    LaunchedEffect(phase) { if (phase != Phase.Live) LiveSince.at = 0L }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = c.bg,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            if (maxWidth > maxHeight) {
                val low = maxHeight < 345.dp
                val controls = (maxWidth * 0.38f).coerceIn(270.dp, 380.dp)
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        StatusText(phase, state.isMuted, pcName)
                        Voice(phase, state.isMuted, level, Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp))
                        MainKeys(phase, state.isMuted, actions)
                    }
                    Column(Modifier.width(controls).fillMaxHeight()) {
                        TopBar(actions, fullScreen = true)
                        Column(
                            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)
                        ) {
                            PcKey(state, phase, pcLabel, actions.choosePc)
                            MicChoice(state, actions, compact = low)
                            PcSoundChoice(state, actions, compact = low)
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize().padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 16.dp)) {
                    TopBar(actions, fullScreen = false)
                    Spacer(Modifier.height(10.dp))
                    StatusText(phase, state.isMuted, pcName)
                    Voice(phase, state.isMuted, level, Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp))
                    MainKeys(phase, state.isMuted, actions)
                    Spacer(Modifier.height(14.dp))
                    PcKey(state, phase, pcLabel, actions.choosePc)
                    Spacer(Modifier.height(10.dp))
                    MicChoice(state, actions)
                    Spacer(Modifier.height(10.dp))
                    PcSoundChoice(state, actions)
                }
            }
        }
    }
}

@Composable
private fun TopBar(actions: HomeActions, fullScreen: Boolean) {
    val c = LocalAirMicColors.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(c.text),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Mic, contentDescription = null, tint = Color.Black, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(10.dp))
        Text("AirMic", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = c.text)
        Spacer(Modifier.weight(1f))
        Row(
            modifier = Modifier
                .height(40.dp)
                .clip(CircleShape)
                .background(c.side)
                .clickable(role = Role.Button) { actions.setFullScreen(!fullScreen) }
                .semantics { if (fullScreen) contentDescription = "Exit full screen" }
                .padding(start = 12.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (fullScreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                contentDescription = null,
                tint = c.text,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                if (fullScreen) "Exit" else "Full screen",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.text,
                maxLines = 1
            )
        }
        Spacer(Modifier.width(4.dp))
        IconButton(onClick = actions.openSettings) {
            Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = c.dim)
        }
    }
}

@Composable
private fun StatusText(phase: Phase, muted: Boolean, pcName: String) {
    val c = LocalAirMicColors.current
    val tone by animateColorAsState(
        when (phase) {
            Phase.Off -> c.dim
            Phase.Live -> if (muted) c.red else c.green
            else -> c.amber
        },
        label = "tone"
    )
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(tone))
            Spacer(Modifier.width(8.dp))
            Text(
                when (phase) {
                    Phase.Off -> "Off"
                    Phase.Searching -> "Connecting"
                    Phase.Retrying -> "Trying again"
                    Phase.Live -> if (muted) "Muted" else "Live"
                },
                color = tone,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            when (phase) {
                Phase.Off -> "Ready to connect"
                Phase.Searching, Phase.Retrying -> "Looking for your PC"
                Phase.Live -> if (muted) "Connected, muted" else "You are live"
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
                Phase.Live -> if (muted) "Nothing is being sent to $pcName." else "Your voice is going to $pcName."
            },
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = c.dim
        )
    }
}

/** When the voice went live. Kept outside the screen so that turning the phone does not restart it. */
private object LiveSince {
    var at = 0L
}

@Composable
private fun LiveTimer() {
    val c = LocalAirMicColors.current
    if (LiveSince.at == 0L) LiveSince.at = SystemClock.elapsedRealtime()
    var seconds by remember { mutableLongStateOf((SystemClock.elapsedRealtime() - LiveSince.at) / 1000) }
    LaunchedEffect(Unit) {
        while (true) {
            val passed = SystemClock.elapsedRealtime() - LiveSince.at
            seconds = passed / 1000
            delay(1000 - passed % 1000)
        }
    }
    Text(
        "%02d:%02d:%02d".format(Locale.ROOT, seconds / 3600, seconds / 60 % 60, seconds % 60),
        fontSize = 17.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Medium,
        style = TextStyle(fontFeatureSettings = "tnum"),
        color = c.text
    )
}

/** Which PC the voice goes to; tap to change it. */
@Composable
private fun PcKey(state: AppUiState, phase: Phase, pcLabel: String?, onClick: () -> Unit) {
    val c = LocalAirMicColors.current
    val online = phase == Phase.Live ||
        state.discoveredDevices.any { it.hostAddress == state.ipAddress && it.port.toString() == state.port }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .key(c)
            .clickable(role = Role.Button, onClickLabel = "Change the PC", onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.Computer, contentDescription = null, tint = c.dim, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                pcLabel ?: "${state.ipAddress} : ${state.port}",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (online) c.green else c.dim))
                Spacer(Modifier.width(6.dp))
                Text(if (online) "On this Wi-Fi" else "Not seen on this Wi-Fi", fontSize = 13.sp, color = c.dim)
            }
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = c.dim, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun MicChoice(state: AppUiState, actions: HomeActions, compact: Boolean = false) {
    val c = LocalAirMicColors.current
    val usesHeadset = state.androidAudioSourceName == AndroidAudioSource.BluetoothHeadset.name
    val canSwitchMic = state.streamState != StreamState.Connecting
    Column(
        modifier = Modifier.fillMaxWidth().key(c)
            .padding(horizontal = if (compact) 6.dp else 14.dp, vertical = if (compact) 6.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!compact) Text("Microphone", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.dim)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(11.dp))
                .background(c.side)
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            SegmentButton(
                "Music", Icons.Rounded.MusicNote, !usesHeadset, canSwitchMic, Modifier.weight(1f), actions.usePhoneMic
            )
            SegmentButton(
                "Headphone", Icons.Rounded.Headset, usesHeadset, canSwitchMic, Modifier.weight(1f), actions.useHeadsetMic
            )
        }
    }
}

/** Where the PC's sound comes out: nowhere, in the headphones or on this phone's speaker. */
@Composable
private fun PcSoundChoice(state: AppUiState, actions: HomeActions, compact: Boolean = false) {
    val c = LocalAirMicColors.current
    val on = state.pcSoundEnabled
    val speaker = on && state.pcSoundOnSpeaker
    Column(
        modifier = Modifier.fillMaxWidth().key(c)
            .padding(horizontal = if (compact) 6.dp else 14.dp, vertical = if (compact) 6.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!compact) Text("PC sound", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.dim)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (compact) {
                Icon(
                    Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "PC sound",
                    tint = if (on) c.accent else c.dim, modifier = Modifier.padding(horizontal = 4.dp).size(18.dp)
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(11.dp))
                    .background(c.side)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                SegmentButton("Off", null, !on, true, Modifier.weight(0.7f), actions.pcSoundOff)
                SegmentButton("Headphones", null, on && !speaker, true, Modifier.weight(1.3f), actions.pcSoundHeadphones)
                SegmentButton("Speaker", null, speaker, true, Modifier.weight(1f), actions.pcSoundSpeaker)
            }
        }
        if (speaker) {
            Text(
                "Speaker plays while you are muted.",
                fontSize = 13.sp, lineHeight = 17.sp, color = c.dim,
                modifier = Modifier.padding(horizontal = if (compact) 6.dp else 0.dp)
            )
        }
    }
}

@Composable
private fun Voice(phase: Phase, muted: Boolean, level: () -> Float, modifier: Modifier) {
    VoiceDots(
        live = phase == Phase.Live,
        searching = phase == Phase.Searching || phase == Phase.Retrying,
        muted = muted,
        level = level,
        modifier = modifier,
        time = { LiveTimer() }
    )
}

/** The big ones: Start on its own, then Stop and Mute side by side. */
@Composable
private fun MainKeys(phase: Phase, muted: Boolean, actions: HomeActions) {
    val c = LocalAirMicColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (phase == Phase.Off) {
            Pill("Start", Icons.Rounded.Mic, Color.Black, c.text, Modifier.weight(1f), Modifier.clickable(role = Role.Button, onClick = actions.power))
        } else {
            Pill("Stop", Icons.Rounded.Stop, c.accent, c.side, Modifier.weight(1f), Modifier.clickable(role = Role.Button, onClick = actions.power))
            Pill(
                if (muted) "Muted" else "Mute",
                if (muted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                if (muted) Color.Black else c.text,
                if (muted) c.red else c.side,
                Modifier.weight(1f), Modifier.toggleable(value = muted, role = Role.Switch, onValueChange = { actions.toggleMute() })
            )
        }
    }
}

@Composable
private fun Pill(label: String, icon: ImageVector, content: Color, fill: Color, modifier: Modifier, action: Modifier) {
    Row(
        modifier = modifier.height(60.dp).clip(CircleShape).background(fill).then(action),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(9.dp))
        Text(label, color = content, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** A near-black key with a thin edge. */
private fun Modifier.key(c: AirMicColors, radius: Int = 14): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    return this
        .clip(shape)
        .background(Brush.verticalGradient(listOf(c.keyTop, c.key)))
        .border(1.dp, c.edge, shape)
}

@Composable
private fun SegmentButton(
    label: String,
    icon: ImageVector?,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val c = LocalAirMicColors.current
    val fg = if (selected) Color.Black else c.dim
    Row(
        modifier = modifier
            .height(44.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) c.text else Color.Transparent)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(7.dp))
        }
        Text(label, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
    }
}

/** Pick a saved PC, one found on the Wi-Fi, or type an address. */
@Composable
private fun PcDialog(state: AppUiState, viewModel: MainViewModel, onClose: () -> Unit) {
    val saved by SavedPcStore.pcs.collectAsState()
    var ip by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf(state.port) }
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
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .wrapContentWidth()
                .widthIn(max = 640.dp)
                .padding(horizontal = 20.dp, vertical = 12.dp),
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
                Text("Use this phone with the PC's mouse and keyboard", fontWeight = FontWeight.SemiBold)
                Text(
                    "Works while the phone's screen is shown in AirMic on the PC. In Accessibility, open AirMic and turn it on. " +
                        "If Android calls it a restricted setting: Settings, Apps, AirMic, the three dots, Allow restricted settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val context = LocalContext.current
                TextButton(onClick = {
                    runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                }) { Text("Open Accessibility") }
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
