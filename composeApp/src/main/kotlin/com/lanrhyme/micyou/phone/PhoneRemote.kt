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

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import com.lanrhyme.micyou.network.PhoneCommand
import com.lanrhyme.micyou.network.PhoneState
import com.lanrhyme.micyou.util.ContextHelper
import com.lanrhyme.micyou.util.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * The phone as the PC sees it: its volume, its songs, its screen and the mouse on it.
 * The PC sends [PhoneCommand]; the phone answers with its [PhoneState] whenever that changes.
 */
object PhoneRemote {
    private const val TAG = "PhoneRemote"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var owner: Any? = null
    private var reports: Job? = null
    private val soon = Channel<Unit>(Channel.CONFLATED)

    /** AirMic is on the phone's screen, so it may open a page by itself. */
    @Volatile
    var appVisible = false

    /** What went wrong last, for the PC to show; empty when nothing did. */
    @Volatile
    var note = ""

    /** A connection to a PC began: report the phone's state to it until [detach]. */
    fun attach(session: Any, send: (PhoneState) -> Unit, sendClip: (String) -> Unit) {
        scope.launch {
            owner = session
            PhoneClipboard.toPc = sendClip
            reports?.cancel()
            reports = scope.launch {
                var last: PhoneState? = null
                while (isActive) {
                    val now = state()
                    if (now != last) {
                        last = now
                        now?.let(send)
                    }
                    // Sooner after an order from the PC, which waits to see what it did.
                    withTimeoutOrNull(400) { soon.receive() }
                    ContextHelper.getContext()?.let(PhoneSound::recover)
                }
            }
        }
    }

    fun detach(session: Any) {
        scope.launch {
            if (owner !== session) return@launch
            owner = null
            PhoneClipboard.toPc = null
            reports?.cancel()
            reports = null
        }
    }

    private fun state(): PhoneState? {
        val audio = audio() ?: return null
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val volume = if (isMuted(audio)) 0 else audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        return PhoneState(
            volume = (volume * 100f / max).roundToInt(),
            playing = audio.isMusicActive,
            screen = ScreenShare.state,
            mouse = MouseService.isOn,
            note = note,
            sound = PhoneSound.isOn,
            dark = ScreenShare.dark,
            landscape = ScreenShare.landscape,
            turns = PhoneSound.turns,
            keys = MouseService.canType
        )
    }

    /** [pcAddress] is where this connection's PC is; its screen window listens there too. */
    fun onCommand(command: PhoneCommand, pcAddress: String) {
        scope.launch {
            try {
                handle(command, pcAddress)
                if (command.action != "move") soon.trySend(Unit)
            } catch (e: Exception) {
                Logger.w(TAG, "${command.action} failed: ${e.message}")
            }
        }
    }

    private fun handle(command: PhoneCommand, pcAddress: String) {
        val context = ContextHelper.getContext() ?: return
        when (command.action) {
            "volume" -> setVolume(command.value)
            "volume_step" -> stepVolume(command.value)
            "mute" -> setMuted(command.value != 0)
            "cover_off" -> ScreenShare.uncover()
            "landscape" -> if (MouseService.isOn) ScreenShare.turn(command.value != 0) else openMouseSetup(context)
            "previous" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "play" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            "next" -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            "screen_start" -> {
                note = ""
                ScreenShare.ask(context, ScreenTarget(pcAddress, command.value, command.token, command.away))
            }
            "screen_stop" -> ScreenShare.stop(context)
            "picture" -> ScreenShare.refresh()
            "mouse_setup" -> openMouseSetup(context)
            // The mouse and keyboard only reach a phone whose screen its owner chose to show.
            else -> if (ScreenShare.state == ScreenShare.ON) MouseService.act(command)
        }
    }

    private fun audio() = ContextHelper.getContext()?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private fun isMuted(audio: AudioManager) =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && audio.isStreamMute(AudioManager.STREAM_MUSIC)

    private fun setVolume(percent: Int) {
        val audio = audio() ?: return
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val wanted = (percent.coerceIn(0, 100) * max / 100f).roundToInt()
        // A little sound was asked for, so give the lowest step and not silence.
        val step = if (percent > 0) wanted.coerceAtLeast(1) else 0
        if (step > 0 && isMuted(audio)) setMuted(false)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, AudioManager.FLAG_SHOW_UI)
        matchCall(audio)
    }

    /** One step of the phone's own volume, as with its buttons. */
    private fun stepVolume(direction: Int) {
        val audio = audio() ?: return
        val change = if (direction > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, change, AudioManager.FLAG_SHOW_UI)
        matchCall(audio)
    }

    /** With the headset's microphone Android treats everything as a call, with a volume of its own. */
    private fun matchCall(audio: AudioManager) {
        if (audio.mode != AudioManager.MODE_IN_COMMUNICATION) return
        val part = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val most = audio.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
        audio.setStreamVolume(AudioManager.STREAM_VOICE_CALL, (part * most).roundToInt().coerceIn(1, most), 0)
    }

    private fun setMuted(muted: Boolean) {
        val audio = audio() ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            @Suppress("DEPRECATION")
            audio.setStreamMute(AudioManager.STREAM_MUSIC, muted)
            return
        }
        val change = if (muted) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, change, AudioManager.FLAG_SHOW_UI)
        // Turned all the way down is not "muted" to Android, so unmuting would change nothing.
        if (!muted && audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) setVolume(30)
    }

    private fun mediaKey(code: Int) {
        val audio = audio() ?: return
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
    }

    fun openMouseSetup(context: Context) {
        if (MouseService.isOn) return
        ScreenShare.openOrNotify(
            context,
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            "Let the PC's mouse use this phone",
            "Tap, open AirMic in the list and turn it on"
        )
    }
}
