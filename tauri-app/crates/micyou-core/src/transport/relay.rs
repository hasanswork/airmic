/*
 * MicYou BT: forwards the phone's audio to a second computer running MicYou.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version, with the MicYou Plugin Exception.
 */

//! The relay connects to another MicYou desktop the way a phone would (TCP
//! control channel, audio over the same connection) and resends every audio
//! packet this computer receives. The packets go out as they arrived, so the
//! other computer decodes and reorders them itself.

use std::sync::Arc;
use std::time::{Duration, Instant};

use micyou_protocol::micyou::{
    AudioPacketMessageOrdered, ConnectMessage, MessageWrapper, PingMessage, PongMessage,
};
use micyou_protocol::{HANDSHAKE_CLIENT_STR, HANDSHAKE_SERVER_STR, PACKET_MAGIC};
use prost::Message;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpStream;
use tokio::sync::mpsc::{Receiver, Sender};
use tokio::time::timeout;
use tokio_util::sync::CancellationToken;

use super::session::AudioStreamEvent;

const DEFAULT_PORT: u16 = 8554;
const QUEUE_CAPACITY: usize = 256;
const IO_TIMEOUT: Duration = Duration::from_secs(5);
const PING_INTERVAL: Duration = Duration::from_secs(3);
const IDLE_CLOSE: Duration = Duration::from_secs(20);
const RETRY_DELAY: Duration = Duration::from_secs(3);
const MAX_FRAME_LEN: usize = 1024 * 1024;

/// One audio packet with the phone session (epoch) it belongs to.
type Item = (u64, AudioPacketMessageOrdered);

/// Adds the port when the user typed only a name or an address.
pub fn normalize_target(target: &str) -> Option<String> {
    let target = target.trim();
    if target.is_empty() {
        return None;
    }
    let has_port = target
        .rsplit_once(':')
        .is_some_and(|(host, port)| !host.is_empty() && port.parse::<u16>().is_ok());
    Some(if has_port {
        target.to_string()
    } else {
        format!("{target}:{DEFAULT_PORT}")
    })
}

/// Puts the relay between the transports and the audio pipeline. Returns the
/// sender the transports must use; every event still reaches `pipeline_tx`.
pub fn attach(
    target: String,
    pipeline_tx: Sender<AudioStreamEvent>,
    stats: Arc<crate::stats::NetworkStats>,
    cancel: CancellationToken,
) -> Sender<AudioStreamEvent> {
    let (tee_tx, mut tee_rx) = tokio::sync::mpsc::channel::<AudioStreamEvent>(128);
    let (relay_tx, relay_rx) = tokio::sync::mpsc::channel::<Item>(QUEUE_CAPACITY);
    tokio::spawn(run(target, relay_rx, cancel.clone()));
    tokio::spawn(async move {
        loop {
            let event = tokio::select! {
                _ = cancel.cancelled() => break,
                event = tee_rx.recv() => match event {
                    Some(event) => event,
                    None => break,
                },
            };
            if let AudioStreamEvent::Packet { packet, epoch } = &event {
                // A full queue means the other computer is slow or away: drop
                // rather than delay the local microphone.
                if !stats.is_muted() {
                    let _ = relay_tx.try_send((*epoch, packet.clone()));
                }
            }
            if pipeline_tx.send(event).await.is_err() {
                break;
            }
        }
    });
    tee_tx
}

enum SessionEnd {
    Cancelled,
    /// The phone reconnected; its sequence numbers restart, so reconnect too.
    NewEpoch(Item),
    Idle,
    Failed(String),
}

async fn run(target: String, mut rx: Receiver<Item>, cancel: CancellationToken) {
    log::info!("[Relay] will send the voice to {target}");
    let mut pending: Option<Item> = None;
    loop {
        let first = match pending.take() {
            Some(item) => item,
            None => tokio::select! {
                _ = cancel.cancelled() => return,
                item = rx.recv() => match item {
                    Some(item) => item,
                    None => return,
                },
            },
        };
        match session(&target, first, &mut rx, &cancel).await {
            SessionEnd::Cancelled => return,
            SessionEnd::NewEpoch(item) => pending = Some(item),
            SessionEnd::Idle => log::info!("[Relay] no voice for a while, disconnected from {target}"),
            SessionEnd::Failed(error) => {
                log::warn!("[Relay] {target}: {error}");
                let wait = tokio::time::sleep(RETRY_DELAY);
                tokio::pin!(wait);
                loop {
                    tokio::select! {
                        _ = cancel.cancelled() => return,
                        _ = &mut wait => break,
                        item = rx.recv() => if item.is_none() { return },
                    }
                }
            }
        }
    }
}

fn frame(message: &MessageWrapper) -> Vec<u8> {
    let payload = message.encode_to_vec();
    let mut out = Vec::with_capacity(8 + payload.len());
    out.extend_from_slice(&PACKET_MAGIC.to_be_bytes());
    out.extend_from_slice(&(payload.len() as i32).to_be_bytes());
    out.extend_from_slice(&payload);
    out
}

async fn write_frame<W: AsyncWriteExt + Unpin>(
    writer: &mut W,
    message: &MessageWrapper,
) -> Result<(), String> {
    match timeout(IO_TIMEOUT, writer.write_all(&frame(message))).await {
        Ok(Ok(())) => Ok(()),
        Ok(Err(e)) => Err(format!("send failed: {e}")),
        Err(_) => Err("send timed out".to_string()),
    }
}

async fn connect(target: &str, session_id: i64) -> Result<TcpStream, String> {
    let mut socket = timeout(IO_TIMEOUT, TcpStream::connect(target))
        .await
        .map_err(|_| "connection timed out".to_string())?
        .map_err(|e| format!("cannot connect: {e}"))?;
    let _ = socket.set_nodelay(true);
    let mut reply = vec![0u8; HANDSHAKE_SERVER_STR.len()];
    timeout(IO_TIMEOUT, async {
        socket.write_all(HANDSHAKE_CLIENT_STR).await?;
        socket.read_exact(&mut reply).await
    })
    .await
    .map_err(|_| "handshake timed out".to_string())?
    .map_err(|e| format!("handshake failed: {e}"))?;
    if reply != HANDSHAKE_SERVER_STR {
        return Err("the other side is not MicYou".to_string());
    }
    let hello = MessageWrapper {
        connect: Some(ConnectMessage {
            session_id,
            platform: String::new(),
            transport: "tcp".to_string(),
        }),
        ..Default::default()
    };
    write_frame(&mut socket, &hello).await?;
    Ok(socket)
}

async fn session(
    target: &str,
    first: Item,
    rx: &mut Receiver<Item>,
    cancel: &CancellationToken,
) -> SessionEnd {
    let session_id = (crate::stats::unix_millis() as i64) | 1;
    let socket = tokio::select! {
        _ = cancel.cancelled() => return SessionEnd::Cancelled,
        result = connect(target, session_id) => match result {
            Ok(socket) => socket,
            Err(error) => return SessionEnd::Failed(error),
        },
    };
    log::info!("[Relay] connected to {target}");
    let (mut read_half, mut write_half) = socket.into_split();

    // The reader answers the other side's pings and notices a closed link.
    let (reply_tx, mut reply_rx) = tokio::sync::mpsc::channel::<MessageWrapper>(8);
    let reader = tokio::spawn(async move {
        loop {
            let mut header = [0u8; 8];
            if read_half.read_exact(&mut header).await.is_err() {
                break;
            }
            let magic = i32::from_be_bytes([header[0], header[1], header[2], header[3]]);
            let len = i32::from_be_bytes([header[4], header[5], header[6], header[7]]);
            if magic != PACKET_MAGIC || len < 0 || len as usize > MAX_FRAME_LEN {
                break;
            }
            let mut payload = vec![0u8; len as usize];
            if read_half.read_exact(&mut payload).await.is_err() {
                break;
            }
            let Ok(message) = MessageWrapper::decode(payload.as_slice()) else {
                break;
            };
            if let Some(ping) = message.ping {
                let pong = MessageWrapper {
                    pong: Some(PongMessage { timestamp: ping.timestamp }),
                    ..Default::default()
                };
                if reply_tx.send(pong).await.is_err() {
                    break;
                }
            }
        }
    });

    let epoch = first.0;
    let mut next = Some(first.1);
    let mut last_audio = Instant::now();
    let mut ping = tokio::time::interval(PING_INTERVAL);
    let end = loop {
        if let Some(mut packet) = next.take() {
            packet.session_id = session_id;
            let message = MessageWrapper { audio_packet: Some(packet), ..Default::default() };
            if let Err(error) = write_frame(&mut write_half, &message).await {
                break SessionEnd::Failed(error);
            }
            last_audio = Instant::now();
        }
        tokio::select! {
            _ = cancel.cancelled() => break SessionEnd::Cancelled,
            reply = reply_rx.recv() => match reply {
                Some(message) => {
                    if let Err(error) = write_frame(&mut write_half, &message).await {
                        break SessionEnd::Failed(error);
                    }
                }
                None => break SessionEnd::Failed("the other side closed the connection".to_string()),
            },
            item = rx.recv() => match item {
                Some((item_epoch, packet)) if item_epoch == epoch => next = Some(packet),
                Some(item) => break SessionEnd::NewEpoch(item),
                None => break SessionEnd::Cancelled,
            },
            _ = ping.tick() => {
                if last_audio.elapsed() > IDLE_CLOSE {
                    break SessionEnd::Idle;
                }
                let message = MessageWrapper {
                    ping: Some(PingMessage { timestamp: crate::stats::unix_millis() as i64 }),
                    ..Default::default()
                };
                if let Err(error) = write_frame(&mut write_half, &message).await {
                    break SessionEnd::Failed(error);
                }
            }
        }
    };
    reader.abort();
    end
}

#[cfg(test)]
mod tests {
    use super::*;
    use micyou_protocol::micyou::AudioPacketMessage;
    use tokio::net::TcpListener;

    async fn read_message(socket: &mut TcpStream) -> MessageWrapper {
        let mut header = [0u8; 8];
        socket.read_exact(&mut header).await.unwrap();
        assert_eq!(i32::from_be_bytes(header[..4].try_into().unwrap()), PACKET_MAGIC);
        let len = i32::from_be_bytes(header[4..].try_into().unwrap()) as usize;
        let mut payload = vec![0u8; len];
        socket.read_exact(&mut payload).await.unwrap();
        MessageWrapper::decode(payload.as_slice()).unwrap()
    }

    fn packet(sequence: i32) -> AudioPacketMessageOrdered {
        AudioPacketMessageOrdered {
            sequence_number: sequence,
            audio_packet: Some(AudioPacketMessage {
                buffer: vec![1, 2, 3, 4],
                sample_rate: 48000,
                channel_count: 1,
                audio_format: 2,
                codec: 0,
            }),
            session_id: 77,
            ..Default::default()
        }
    }

    #[test]
    fn target_gets_the_default_port_only_when_missing() {
        assert_eq!(normalize_target(" 100.80.32.37 ").as_deref(), Some("100.80.32.37:8554"));
        assert_eq!(normalize_target("mac:9000").as_deref(), Some("mac:9000"));
        assert_eq!(normalize_target("  "), None);
    }

    #[tokio::test]
    async fn relay_connects_like_a_phone_and_forwards_audio() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let target = listener.local_addr().unwrap().to_string();
        let (tx, rx) = tokio::sync::mpsc::channel::<Item>(8);
        let cancel = CancellationToken::new();
        let relay = tokio::spawn(run(target, rx, cancel.clone()));

        tx.send((1, packet(5))).await.unwrap();
        let (mut socket, _) = listener.accept().await.unwrap();
        let mut hello = vec![0u8; HANDSHAKE_CLIENT_STR.len()];
        socket.read_exact(&mut hello).await.unwrap();
        assert_eq!(hello, HANDSHAKE_CLIENT_STR);
        socket.write_all(HANDSHAKE_SERVER_STR).await.unwrap();

        let connect = read_message(&mut socket).await.connect.expect("connect first");
        assert_eq!(connect.transport, "tcp");
        assert_ne!(connect.session_id, 0);

        let mut audio = None;
        while audio.is_none() {
            audio = read_message(&mut socket).await.audio_packet;
        }
        let audio = audio.unwrap();
        assert_eq!(audio.sequence_number, 5);
        assert_eq!(audio.session_id, connect.session_id);
        assert_eq!(audio.audio_packet.unwrap().buffer, vec![1, 2, 3, 4]);

        // A new phone session makes the relay reconnect with a fresh session.
        tx.send((2, packet(0))).await.unwrap();
        let (mut second, _) = listener.accept().await.unwrap();
        second.read_exact(&mut hello).await.unwrap();
        second.write_all(HANDSHAKE_SERVER_STR).await.unwrap();
        assert!(read_message(&mut second).await.connect.is_some());

        cancel.cancel();
        relay.await.unwrap();
    }
}
