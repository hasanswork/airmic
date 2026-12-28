/*
 * MicYou — Turns your Android device into a high-quality PC microphone.
 * Copyright (C) 2026 LanRhyme <https://github.com/MicYou-Dev/MicYou>
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version, with the MicYou Plugin Exception.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 */

// Added in the MicYou BT fork (2026-12): plays the PC's sound in the phone's headphones.

package com.lanrhyme.micyou.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat as AndroidAudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.SystemClock
import com.lanrhyme.micyou.util.Logger
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit

/**
 * Plays 20 ms blocks of 48 kHz stereo 16-bit PCM.
 *
 * On the phone's own speaker the microphone would pick the sound up and send the PC its own sound
 * back. So the speaker is used only when it was chosen and the microphone is muted; otherwise
 * nothing is heard unless the sound really goes to headphones.
 */
class PcSoundPlayer {
    private val queue = LinkedBlockingDeque<ByteArray>()
    private val lock = Any()
    private var thread: Thread? = null
    @Volatile
    private var released = false
    @Volatile
    private var callMode = false

    @Volatile
    private var speakerAllowed = false
    @Volatile
    private var speakerHeardAt = 0L

    /** True while the phone's own speaker was chosen and the microphone is muted. */
    fun setSpeakerAllowed(allowed: Boolean) {
        speakerAllowed = allowed
    }

    /** True while the speaker plays, and until what it still held has faded from the room. */
    fun isHeardOnSpeaker(): Boolean {
        val at = speakerHeardAt
        return at != 0L && SystemClock.elapsedRealtime() - at < SPEAKER_TAIL_MS
    }

    /** True while the headset's microphone is open, when only call audio reaches the headset. */
    fun setCallMode(enabled: Boolean) {
        callMode = enabled
    }

    fun push(pcm: ByteArray) {
        if (released || pcm.isEmpty() || pcm.size % FRAME_BYTES != 0) return
        queue.addLast(pcm)
        // Wi-Fi delivered a backlog at once: skip ahead instead of staying late for good.
        if (queue.size > MAX_BLOCKS) {
            while (queue.size > START_BLOCKS) queue.pollFirst()
        }
        synchronized(lock) {
            if (thread == null && !released) {
                thread = Thread({ run() }, "PcSound").apply {
                    isDaemon = true
                    start()
                }
            }
        }
    }

    fun release() {
        released = true
        synchronized(lock) { thread?.interrupt() }
    }

    private fun run() {
        var track: AudioTrack? = null
        var trackCallMode = false
        var silence = ByteArray(0)
        var announced: Route? = null
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
            while (!released) {
                var block = queue.pollFirst(IDLE_WAIT_MS, TimeUnit.MILLISECONDS)
                if (block == null) {
                    // The PC went quiet or the network stalled: build up a cushion before resuming.
                    block = queue.takeFirst()
                    val deadline = System.nanoTime() + CUSHION_WAIT_NS
                    while (queue.size < START_BLOCKS && System.nanoTime() < deadline) Thread.sleep(5)
                }
                if (track == null || trackCallMode != callMode) {
                    val wantedCallMode = callMode
                    close(track)
                    track = null
                    track = open(wantedCallMode)
                    trackCallMode = wantedCallMode
                }
                val out = track ?: break
                val route = routeOf(out)
                val audible = route != Route.Silent
                if (route != announced) {
                    if (announced == Route.Speaker) {
                        // Drop what the speaker has not played yet: the microphone is about to open.
                        out.pause()
                        out.flush()
                        out.play()
                    }
                    announced = route
                    Logger.i(
                        TAG,
                        when (route) {
                            Route.Headphones -> "Playing PC sound in the headphones"
                            Route.Speaker -> "Playing PC sound on the phone's speaker"
                            Route.Silent -> "PC sound is silent (output type ${outputType(out)}, speaker allowed: $speakerAllowed)"
                        }
                    )
                }
                if (route == Route.Speaker) speakerHeardAt = SystemClock.elapsedRealtime()
                if (!audible && silence.size != block.size) silence = ByteArray(block.size)
                val written = out.write(if (audible) block else silence, 0, block.size)
                if (written < 0) {
                    Logger.w(TAG, "Playback failed with code $written, reopening")
                    close(track)
                    track = null
                    Thread.sleep(200)
                }
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            Logger.e(TAG, "PC sound stopped", e)
        } finally {
            close(track)
            queue.clear()
            // A later block starts a fresh thread.
            synchronized(lock) { thread = null }
        }
    }

    private fun open(forCall: Boolean): AudioTrack {
        val minBytes = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AndroidAudioFormat.CHANNEL_OUT_STEREO, AndroidAudioFormat.ENCODING_PCM_16BIT
        )
        val track = AudioTrack(
            AudioAttributes.Builder()
                .setUsage(if (forCall) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                .setContentType(if (forCall) AudioAttributes.CONTENT_TYPE_SPEECH else AudioAttributes.CONTENT_TYPE_MUSIC)
                .build(),
            AndroidAudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AndroidAudioFormat.CHANNEL_OUT_STEREO)
                .setEncoding(AndroidAudioFormat.ENCODING_PCM_16BIT)
                .build(),
            maxOf(minBytes, BUFFER_BYTES),
            AudioTrack.MODE_STREAM,
            AudioManager.AUDIO_SESSION_ID_GENERATE
        )
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            throw IllegalStateException("The phone could not open its audio output")
        }
        track.play()
        Logger.i(TAG, "Audio output opened (${if (forCall) "call" else "music"} quality)")
        return track
    }

    private fun close(track: AudioTrack?) {
        if (track == null) return
        try {
            track.pause()
            track.flush()
            track.release()
        } catch (e: Exception) {
            Logger.w(TAG, "Failed to close the audio output: ${e.message}")
        }
    }

    private enum class Route { Headphones, Speaker, Silent }

    private fun routeOf(track: AudioTrack): Route {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return Route.Headphones
        // Null until the first samples arrive, so silence goes first.
        val type = outputType(track)
        return when {
            type in HEADPHONE_TYPES -> Route.Headphones
            type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER && speakerAllowed -> Route.Speaker
            else -> Route.Silent
        }
    }

    private fun outputType(track: AudioTrack): Int? =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) null else track.routedDevice?.type

    companion object {
        private const val TAG = "PcSoundPlayer"
        private const val SAMPLE_RATE = 48000
        private const val FRAME_BYTES = 4

        /** 80 ms of audio held by Android, on top of the queue below. */
        private const val BUFFER_BYTES = SAMPLE_RATE * FRAME_BYTES * 80 / 1000

        // In 20 ms blocks
        private const val START_BLOCKS = 4
        private const val MAX_BLOCKS = 15

        private const val IDLE_WAIT_MS = 150L
        private const val CUSHION_WAIT_NS = 120_000_000L

        /** Longer than the 80 ms Android holds plus the way through the speaker and the room. */
        private const val SPEAKER_TAIL_MS = 300L

        /** Whether sound would go to headphones now, so that the microphone cannot hear it. */
        fun hasHeadphones(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
            val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            return manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in HEADPHONE_TYPES }
        }

        private val HEADPHONE_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            11, // TYPE_USB_DEVICE
            22, // TYPE_USB_HEADSET, API 26
            23, // TYPE_HEARING_AID, API 28
            26 // TYPE_BLE_HEADSET, API 31
        )
    }
}
