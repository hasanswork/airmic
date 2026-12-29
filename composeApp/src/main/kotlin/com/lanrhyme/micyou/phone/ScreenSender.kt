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
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Display
import com.lanrhyme.micyou.util.Logger
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Sends the screen to the PC as H.264 over a connection of its own, so a heavy picture
 * never holds up the voice. After the key, every message is: kind (1 byte), length
 * (4 bytes), data. Kind 0 gives the picture's width and height (2 bytes each), kind 1 is
 * a picture that stands alone, kind 2 one that builds on those before it, kind 3 is 48 kHz
 * stereo sound in 16 bits.
 */
class ScreenSender(
    private val context: Context,
    private val projection: MediaProjection,
    @Volatile private var target: ScreenTarget,
    private val onEnd: () -> Unit
) {
    private val display: Display =
        context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    private var output: VirtualDisplay? = null
    private var codec: MediaCodec? = null
    private var shown = Size(0, 0, 0)
    private var header = ByteArray(0)

    @Volatile private var running = true
    @Volatile private var fresh = false
    @Volatile private var socket: Socket? = null
    private val sending = Any()
    private var sound: PhoneSound? = null

    private var bitrate = MAX_BITRATE
    private var lastSlow = 0L

    private data class Size(val width: Int, val height: Int, val dpi: Int)

    fun start() = Thread(::run, "ScreenSender").start()

    fun stop() {
        running = false
        closeSocket()
    }

    /** The PC started afresh and waits somewhere else. */
    fun redirect(to: ScreenTarget) {
        target = to
        closeSocket()
    }

    /** A still screen sends nothing, so a PC window that has just opened asks for a picture. */
    fun newPicture() {
        fresh = true
    }

    private fun closeSocket() {
        runCatching { socket?.close() }
    }

    private fun run() {
        var lostAt = SystemClock.elapsedRealtime()
        if (target.away && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            sound = PhoneSound(context, projection, ::sendSound).also { it.start() }
        }
        try {
            while (running) {
                try {
                    connect().use { link ->
                        val out = link.getOutputStream()
                        out.write(target.token)
                        socket = link
                        startEncoder(out)
                        while (running) {
                            if (fresh || screenSize() != shown) startEncoder(out)
                            sendNext(out)
                            lostAt = SystemClock.elapsedRealtime()
                        }
                    }
                } catch (e: IOException) {
                    if (!running) break
                    if (SystemClock.elapsedRealtime() - lostAt > GIVE_UP_MS) {
                        Logger.i(TAG, "The PC is gone, the screen is no longer shown: ${e.message}")
                        break
                    }
                    Thread.sleep(700)
                }
            }
        } catch (e: Exception) {
            if (running) {
                Logger.e(TAG, "The picture stopped", e)
                PhoneRemote.note = "failed"
            }
        } finally {
            running = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) sound?.stop()
            closeSocket()
            stopEncoder()
            runCatching { output?.release() }
            onEnd()
        }
    }

    private fun connect(): Socket {
        val to = target
        val link = Socket()
        try {
            link.tcpNoDelay = true
            // Small, so a slow Wi-Fi drops pictures instead of piling up old ones.
            link.sendBufferSize = 128 * 1024
            link.connect(InetSocketAddress(to.address, to.port), 4000)
            return link
        } catch (e: IOException) {
            link.close()
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun screenSize(): Size {
        val m = DisplayMetrics()
        display.getRealMetrics(m)
        return Size(m.widthPixels, m.heightPixels, m.densityDpi)
    }

    /** A new encoder for the screen as it is now; also after turning the phone. */
    private fun startEncoder(out: OutputStream) {
        fresh = false
        stopEncoder()
        val size = screenSize()
        var failure: Exception? = null
        for ((longest, baseline) in listOf(1600 to true, 1600 to false, 1280 to false, 960 to false)) {
            val (width, height) = pictureSize(size.width, size.height, longest)
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            try {
                encoder.configure(format(width, height, baseline), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val surface = encoder.createInputSurface()
                encoder.start()
                val screen = output
                if (screen == null) {
                    output = projection.createVirtualDisplay(
                        "AirMic", width, height, size.dpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null
                    )
                } else {
                    screen.resize(width, height, size.dpi)
                    screen.surface = surface
                }
                codec = encoder
                shown = size
                header = ByteArray(0)
                Logger.i(TAG, "Sending the screen at ${width}x$height")
                write(out, 0, ByteBuffer.allocate(4).putShort(width.toShort()).putShort(height.toShort()).array(), 4)
                return
            } catch (e: IOException) {
                encoder.release()
                codec = null
                throw e
            } catch (e: SecurityException) {
                encoder.release()
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "No encoder for ${width}x$height: ${e.message}")
                encoder.release()
                failure = e
            }
        }
        throw IllegalStateException("no usable video encoder", failure)
    }

    /**
     * Encoders want steps of 16. Android fills any difference from the screen's own shape
     * with black bars, so this takes a slightly smaller picture when its shape fits better.
     */
    private fun pictureSize(width: Int, height: Int, longest: Int): Pair<Int, Int> {
        val long = maxOf(width, height)
        val short = minOf(width, height)
        val top = minOf(longest, long) / 16
        fun shortFor(steps: Int) = (steps.toFloat() * short / long).roundToInt().coerceAtLeast(4)
        val best = (top downTo top * 3 / 4).minBy { steps ->
            abs(shortFor(steps).toFloat() * long / (steps.toFloat() * short) - 1) + (top - steps) * 0.01f / top
        }
        val a = best * 16
        val b = shortFor(best) * 16
        return if (width > height) a to b else b to a
    }

    private fun format(width: Int, height: Int, baseline: Boolean) =
        MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, 60)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 10)
            // Repeats a still screen a few times, so it becomes sharp after a movement.
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) setInteger(MediaFormat.KEY_LATENCY, 1)
            if (baseline) {
                // No pictures out of order, so the PC can show each one at once.
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel42)
            }
        }

    private fun stopEncoder() {
        val old = codec ?: return
        codec = null
        runCatching { output?.surface = null }
        runCatching { old.stop() }
        old.release()
    }

    private val info = MediaCodec.BufferInfo()

    private fun sendNext(out: OutputStream) {
        val encoder = codec ?: return
        val index = encoder.dequeueOutputBuffer(info, 50_000)
        if (index < 0) return
        try {
            if (info.size == 0) return
            val data = encoder.getOutputBuffer(index) ?: return
            data.position(info.offset).limit(info.offset + info.size)
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                header = ByteArray(info.size).also { data.get(it) }
                return
            }
            val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
            val before = if (key) header.size else 0
            val packet = ByteArray(before + info.size)
            if (key) header.copyInto(packet)
            data.get(packet, before, info.size)
            val start = SystemClock.elapsedRealtime()
            write(out, if (key) 1 else 2, packet, packet.size)
            adapt(encoder, SystemClock.elapsedRealtime() - start)
        } finally {
            encoder.releaseOutputBuffer(index, false)
        }
    }

    /** Sending that takes long means the Wi-Fi is full: a plainer picture, then slowly back. */
    private fun adapt(encoder: MediaCodec, tookMs: Long) {
        val now = SystemClock.elapsedRealtime()
        val wanted = when {
            tookMs > 60 && now - lastSlow > 500 -> { lastSlow = now; (bitrate * 0.7).toInt().coerceAtLeast(MIN_BITRATE) }
            tookMs <= 60 && now - lastSlow > 5000 && bitrate < MAX_BITRATE -> {
                lastSlow = now
                (bitrate * 1.25).toInt().coerceAtMost(MAX_BITRATE)
            }
            else -> return
        }
        if (wanted == bitrate) return
        bitrate = wanted
        encoder.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, wanted) })
    }

    private fun write(out: OutputStream, kind: Int, data: ByteArray, size: Int) {
        val packet = ByteBuffer.allocate(5 + size).put(kind.toByte()).putInt(size).put(data, 0, size)
        synchronized(sending) { out.write(packet.array()) }
    }

    /** Without a connection the sound is dropped: old sound is worse than none. */
    private fun sendSound(block: ByteArray, size: Int) {
        val link = socket ?: return
        if (!link.isClosed) runCatching { write(link.getOutputStream(), 3, block, size) }
    }

    private companion object {
        const val TAG = "ScreenSender"
        const val MAX_BITRATE = 8_000_000
        const val MIN_BITRATE = 1_000_000
        const val GIVE_UP_MS = 15_000L
    }
}
