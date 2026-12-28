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
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.audiofx.DynamicsProcessing
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Process
import android.os.SystemClock
import androidx.annotation.RequiresApi
import com.lanrhyme.micyou.util.Logger

/**
 * Takes what the phone's speaker would play, for the PC, while the phone itself is silent.
 * With headphones on the phone it stays there. Some apps do
 * not allow their sound to be taken; then the phone plays it itself, so it is never lost.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class PhoneSound(context: Context, private val projection: MediaProjection, private val send: (ByteArray, Int) -> Unit) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)

    @Volatile private var running = true

    fun start() = Thread(::run, "PhoneSound").start()

    fun stop() {
        running = false
    }

    @SuppressLint("MissingPermission") // AirMic does not start without the microphone.
    private fun open(): AudioRecord {
        val format = AudioFormat.Builder().setSampleRate(48_000)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
        val what = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            // The PC's own sound, played here by AirMic, must not go back to the PC.
            .excludeUid(Process.myUid())
            .build()
        return AudioRecord.Builder().setAudioFormat(format).setAudioPlaybackCaptureConfig(what)
            .setBufferSizeInBytes(BLOCK * 20).build()
    }

    /** The phone's volume keys turn the PC's volume, one step for one; the speaker stays silent. */
    private fun followKeys() {
        val moved = audio.getStreamVolume(AudioManager.STREAM_MUSIC) - 1
        if (moved == 0) return
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 1, 0)
        turns += moved
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var record: AudioRecord? = null
        try {
            record = open()
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "it did not start" }
            val block = ByteArray(BLOCK)
            var heard = SystemClock.elapsedRealtime()
            var asked = 0L
            var headphones = hasHeadphones(audio)
            var looked = heard
            var keys = heard
            while (running) {
                val size = record.read(block, 0, BLOCK)
                if (size < 0) error("reading failed ($size)")
                val now = SystemClock.elapsedRealtime()
                if (now - looked > 250) {
                    looked = now
                    headphones = hasHeadphones(audio)
                }
                if (isOn && !headphones && now - keys > 60) {
                    keys = now
                    followKeys()
                }
                if (headphones) {
                    heard = now
                    if (isOn) {
                        isOn = false
                        quiet(app, false)
                    }
                    continue
                }
                if (block.any { it.toInt() != 0 }) {
                    heard = now
                    if (!isOn) {
                        isOn = true
                        quiet(app, true)
                        Logger.i(TAG, "The phone's sound goes to the PC")
                    }
                } else if (now - asked > 500) {
                    asked = now
                    if (!audio.isMusicActive) {
                        heard = now
                    } else if (isOn && now - heard > 4000) {
                        Logger.i(TAG, "This app keeps its sound to itself, so the phone plays it")
                        isOn = false
                        quiet(app, false)
                    }
                }
                // Silence needs no Wi-Fi; a little of it closes what came before.
                if (isOn && now - heard < 300) send(block, size)
            }
        } catch (e: Exception) {
            if (running) Logger.w(TAG, "The phone keeps its sound: ${e.message}")
        } finally {
            isOn = false
            quiet(app, false)
            runCatching { record?.stop() }
            record?.release()
        }
    }

    companion object {
        private const val TAG = "PhoneSound"
        /** 20 ms, stereo, 16 bit. */
        private const val BLOCK = 48_000 / 50 * 4
        /** Steps the volume keys were pressed up, minus those down, while the PC has the sound. */
        @Volatile
        var turns = 0
            private set

        private const val KEY = "silenced"
        private const val VOLUME = "volume_before"

        /** The phone's sound is heard on the PC now, and not on the phone. */
        @Volatile
        var isOn = false
            private set

        /** Headphones on the phone keep the phone's sound: whoever wears them listens there. */
        private fun hasHeadphones(audio: AudioManager) =
            audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in HEADPHONES }

        private val HEADPHONES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_HEARING_AID, 26 /* TYPE_BLE_HEADSET */
        )

        private var silence: DynamicsProcessing? = null

        /**
         * The phone's speaker goes to its lowest step, not to zero and not muted: music players
         * pause themselves then. A sound effect takes away what is left, where the phone allows
         * it. The volume from before is remembered, also over a crash, and headphones, which have
         * a volume of their own in Android, are never touched.
         */
        @Synchronized
        private fun quiet(context: Context, on: Boolean) {
            val saved = context.getSharedPreferences("phone_sound", Context.MODE_PRIVATE)
            val audio = context.getSystemService(AudioManager::class.java)
            if (on) {
                val now = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (!saved.contains(VOLUME)) saved.edit().putInt(VOLUME, now).commit()
                if (now != 1) {
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, 1, 0)
                }
                if (silence == null) silence = runCatching {
                    DynamicsProcessing(0, 0, null).apply {
                        setInputGainAllChannelsTo(-100f)
                        enabled = true
                    }
                }.onFailure { Logger.i(TAG, "No silent speaker here: ${it.message}") }.getOrNull()
                return
            }
            silence?.let { runCatching { it.release() } }
            silence = null
            // Version 1.8 muted the phone.
            if (saved.getBoolean(KEY, false)) {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                saved.edit().putBoolean(KEY, false).commit()
            }
            val before = saved.getInt(VOLUME, -1)
            if (before < 0 || hasHeadphones(audio)) return
            // Changed by hand meanwhile: that one counts.
            if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 1) {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0)
            }
            saved.edit().remove(VOLUME).commit()
        }

        /** After a crash, or once the headphones are off: gives the speaker its volume back. */
        @Synchronized
        fun recover(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !isOn) quiet(context, false)
        }
    }
}
