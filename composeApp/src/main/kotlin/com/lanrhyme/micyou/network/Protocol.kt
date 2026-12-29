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

package com.lanrhyme.micyou.network

import kotlinx.serialization.Serializable
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoNumber
import com.lanrhyme.micyou.audio.AudioFormat
import com.lanrhyme.micyou.audio.ChannelCount
import com.lanrhyme.micyou.audio.SampleRate
import com.lanrhyme.micyou.network.AudioPacketMessage
import com.lanrhyme.micyou.network.AudioPacketMessageOrdered
import com.lanrhyme.micyou.network.calculateUdpPort
import com.lanrhyme.micyou.network.MessageWrapper
import com.lanrhyme.micyou.network.PACKET_MAGIC
import com.lanrhyme.micyou.network.UDP_PACKET_MAGIC
import com.lanrhyme.micyou.network.UDP_PORT_OFFSET

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class AudioPacketMessage(
    @ProtoNumber(1)
    val buffer: ByteArray,
    @ProtoNumber(2)
    val sampleRate: Int,
    @ProtoNumber(3)
    val channelCount: Int,
    @ProtoNumber(4)
    val audioFormat: Int,
    // 0 = PCM（旧版默认），1 = Opus。Opus 载荷为压缩音频，
    // audioFormat 仍描述采集格式仅供遥测，解码不依赖它。
    @ProtoNumber(5)
    val codec: Int = 0
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false

        other as AudioPacketMessage

        if (!buffer.contentEquals(other.buffer)) return false
        if (sampleRate != other.sampleRate) return false
        if (channelCount != other.channelCount) return false
        if (audioFormat != other.audioFormat) return false
        if (codec != other.codec) return false

        return true
    }

    override fun hashCode(): Int {
        var result = buffer.contentHashCode()
        result = 31 * result + sampleRate
        result = 31 * result + channelCount
        result = 31 * result + audioFormat
        result = 31 * result + codec
        return result
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class AudioPacketMessageOrdered(
    @ProtoNumber(1)
    val sequenceNumber: Int,
    @ProtoNumber(2)
    val audioPacket: AudioPacketMessage,
    @ProtoNumber(3)
    val timestamp: Long = 0,
    @ProtoNumber(4)
    val fecBuffer: ByteArray? = null,
    @ProtoNumber(5)
    val fecSequenceNumber: Int = -1,
    @ProtoNumber(6)
    val sessionId: Long = 0,
    // 原始源包长度；空列表表示旧版发送端，接收端保持旧版恢复行为。
    @ProtoNumber(7)
    val fecPacketLengths: List<Int> = emptyList()
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class MuteMessage(
    @ProtoNumber(1)
    val isMuted: Boolean = false
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ConnectMessage(
    @ProtoNumber(1)
    val sessionId: Long = 0,
    // 客户端平台，桌面端据此显示设备类型；默认值不会被编码，发送时须显式传入 CLIENT_PLATFORM
    @ProtoNumber(2)
    val platform: String = "",
    // 传输协议：both (TCP+UDP) 或 tcp (纯TCP)；默认值不编码
    @ProtoNumber(3)
    val transport: String = ""
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PingMessage(
    @ProtoNumber(1)
    val timestamp: Long
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PongMessage(
    @ProtoNumber(1)
    val timestamp: Long
)

/**
 * Cross-device plugin message, mirroring `micyou.PluginMessage` in
 * micyou-protocol/proto/network.proto (MessageWrapper field 7).
 *
 * Carries plugin-bus traffic between the phone and desktop plugins (e.g. the
 * Soundpad remote control). `correlationId` pairs requests with responses on
 * the host bus (0 = one-way); `target` empty = broadcast; `errorCode` mirrors
 * the plugin error codes (0 = ok). Payload semantics are defined by the
 * plugins themselves — the app routes on `source`/`target` only.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PluginMessage(
    @ProtoNumber(1)
    val source: String = "",
    @ProtoNumber(2)
    val target: String = "",
    @ProtoNumber(3)
    val topic: String = "",
    @ProtoNumber(4)
    val payload: ByteArray = ByteArray(0),
    // uint64 on the wire; correlation ids stay well below Long.MAX in practice.
    @ProtoNumber(5)
    val correlationId: Long = 0,
    @ProtoNumber(6)
    val isResponse: Boolean = false,
    @ProtoNumber(7)
    val errorCode: Int = 0,
    @ProtoNumber(8)
    val errorMessage: String = ""
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false

        other as PluginMessage

        if (source != other.source) return false
        if (target != other.target) return false
        if (topic != other.topic) return false
        if (!payload.contentEquals(other.payload)) return false
        if (correlationId != other.correlationId) return false
        if (isResponse != other.isResponse) return false
        if (errorCode != other.errorCode) return false
        if (errorMessage != other.errorMessage) return false

        return true
    }

    override fun hashCode(): Int {
        var result = source.hashCode()
        result = 31 * result + target.hashCode()
        result = 31 * result + topic.hashCode()
        result = 31 * result + payload.contentHashCode()
        result = 31 * result + correlationId.hashCode()
        result = 31 * result + isResponse.hashCode()
        result = 31 * result + errorCode
        result = 31 * result + errorMessage.hashCode()
        return result
    }
}

// TCP handshake strings, matching HANDSHAKE_CLIENT_STR / HANDSHAKE_SERVER_STR in micyou-protocol
const val HANDSHAKE_CLIENT = "MicYouCheck1"
const val HANDSHAKE_SERVER = "MicYouCheck2"
const val PACKET_MAGIC = 0x4D696359 // "MicY" in ASCII
const val UDP_PACKET_MAGIC = 0x4D696355 // "MicU" in ASCII
/** ConnectMessage.platform 取值，与 micyou-core 的 ClientPlatform 对应 */
const val CLIENT_PLATFORM = "android"
/** TCP 控制帧负载上限，与 micyou-core 的 MAX_CONTROL_PAYLOAD_LEN 一致 */
const val MAX_CONTROL_PAYLOAD_SIZE = 1024 * 1024
const val UDP_CUSTOM_HEADER_SIZE = 8
const val UDP_MAX_DATAGRAM_SIZE = 1472
// 为自定义头、嵌套 protobuf、64 位字段及 FEC 长度元数据预留最坏情况预算。
const val UDP_PCM_PAYLOAD_SIZE = 1320

/** 音频 buffer 编码：0 = PCM（旧版默认），1 = Opus */
const val CODEC_PCM = 0
const val CODEC_OPUS = 1

/** UDP 端口 = TCP 端口 + 1 */
const val UDP_PORT_OFFSET = 1

/**
 * 计算 UDP 端口，带边界校验防止端口溢出。
 * @param tcpPort TCP 端口号
 * @return UDP 端口号
 * @throws IllegalArgumentException 当计算结果超出有效端口范围 (0-65535)
 */
fun calculateUdpPort(tcpPort: Int): Int {
    val udpPort = tcpPort + UDP_PORT_OFFSET
    if (udpPort !in 0..65535) {
        throw IllegalArgumentException("UDP 端口溢出: TCP 端口 $tcpPort + 偏移量 $UDP_PORT_OFFSET = $udpPort，超出有效范围 0-65535")
    }
    return udpPort
}

/** 判断 MessageWrapper 是否包含控制消息（应通过 TCP 发送） */
fun MessageWrapper.hasControlMessage(): Boolean {
    return connect != null || mute != null || ping != null || pong != null || pluginMessage != null ||
        playback != null || micSource != null || phoneState != null || phoneClip != null
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class MessageWrapper(
    @ProtoNumber(1)
    val audioPacket: AudioPacketMessageOrdered? = null,
    @ProtoNumber(2)
    val connect: ConnectMessage? = null,
    @ProtoNumber(3)
    val mute: MuteMessage? = null,
    @ProtoNumber(5)
    val ping: PingMessage? = null,
    @ProtoNumber(6)
    val pong: PongMessage? = null,
    // Cross-device plugin messaging (micyou-protocol network.proto field 7).
    // proto3 skips unknown fields, so legacy desktops simply ignore it.
    @ProtoNumber(7)
    val pluginMessage: PluginMessage? = null,
    // MicYou BT: PC sound played on the phone. High numbers stay clear of upstream's fields.
    @ProtoNumber(100)
    val playback: PlaybackControl? = null,
    @ProtoNumber(101)
    val playbackAudio: PlaybackAudio? = null,
    @ProtoNumber(102)
    val micSource: MicSource? = null,
    // AirMic: the phone's screen, volume and songs, used from the PC.
    @ProtoNumber(103)
    val phoneCommand: PhoneCommand? = null,
    @ProtoNumber(104)
    val phoneState: PhoneState? = null,
    @ProtoNumber(105)
    val phoneClip: PhoneClip? = null
)

/** PC to phone: one thing to do. What [value], [x] and [y] mean depends on the action. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
class PhoneCommand(
    @ProtoNumber(1)
    val action: String = "",
    /** Volume in percent, a port, on or off, or thousandths of the screen for the wheel. */
    @ProtoNumber(2)
    val value: Int = 0,
    /** A place on the screen, from 0 to 1. */
    @ProtoNumber(3)
    val x: Float = 0f,
    @ProtoNumber(4)
    val y: Float = 0f,
    @ProtoNumber(5)
    val token: ByteArray = ByteArray(0),
    /** With the picture: the sound goes to the PC too, and the phone goes black. */
    @ProtoNumber(6)
    val away: Boolean = false,
    /** What was typed or pasted on the PC, or the name of an edit. */
    @ProtoNumber(7)
    val text: String = "",
    /** Held with a key: 1 shift, 2 ctrl. */
    @ProtoNumber(8)
    val meta: Int = 0
)

/** Phone to PC: text copied on the phone, for the PC's clipboard. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
class PhoneClip(
    @ProtoNumber(1)
    val text: String = ""
)

/** Phone to PC, at the start and at every change. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PhoneState(
    /** Percent; 0 when muted. */
    @ProtoNumber(1)
    val volume: Int = 0,
    @ProtoNumber(2)
    val playing: Boolean = false,
    /** 0 not shown, 1 waiting for the answer on the phone, 2 shown. */
    @ProtoNumber(3)
    val screen: Int = 0,
    /** The PC's mouse was allowed on this phone. */
    @ProtoNumber(4)
    val mouse: Boolean = false,
    /** Why the screen is not shown: refused, failed, openapp, or empty. */
    @ProtoNumber(5)
    val note: String = "",
    /** The phone's sound is heard on the PC and not on the phone. */
    @ProtoNumber(6)
    val sound: Boolean = false,
    /** The phone's own screen: 0 as always, 1 dimmed, 2 black. */
    @ProtoNumber(7)
    val dark: Int = 0,
    /** Turned to landscape by the PC. */
    @ProtoNumber(8)
    val landscape: Boolean = false,
    /** Steps of the volume keys, counted while the PC has the sound. */
    @ProtoNumber(9)
    val turns: Int = 0,
    /** The PC's keyboard can type here (Android 13 and newer). */
    @ProtoNumber(10)
    val keys: Boolean = false
)

/** Phone to PC: the microphone now in use. PC to phone: ask the phone to change it. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class MicSource(
    /** True for the Bluetooth headset's microphone, false for the phone's. */
    @ProtoNumber(1)
    val headset: Boolean = false
)

/** Phone to PC: start or stop sending PC sound. PC to phone: ask the phone to switch it. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PlaybackControl(
    @ProtoNumber(1)
    val enabled: Boolean = false
)

/** One 20 ms block of PC sound: 48 kHz, stereo, 16-bit little-endian PCM. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
class PlaybackAudio(
    @ProtoNumber(1)
    val pcm: ByteArray = ByteArray(0)
)
