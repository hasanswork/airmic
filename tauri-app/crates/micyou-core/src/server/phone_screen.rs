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

//! The phone's screen on this PC. The picture comes over a connection of its own, so
//! it never holds up the voice; what it carries is described in `ScreenSender.kt`.
//! The PC opens a port, tells the phone about it with a one-time key, and passes what
//! arrives on to the windows that show it.

use super::phone_sound::{Feed, Speaker};
use crate::settings::Controls;
use micyou_protocol::micyou::PhoneCommand;
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::Duration;
use tokio::io::AsyncReadExt;
use tokio::net::{TcpListener, TcpStream};
use tokio_util::sync::CancellationToken;

const TOKEN_LEN: usize = 16;
/// Far above any picture the phone's encoder makes.
const MAX_PACKET: usize = 8 * 1024 * 1024;
const KIND_SIZE: u8 = 0;
const KIND_SOUND: u8 = 3;

/// What the phone reported last.
#[derive(serde::Serialize, Clone, Debug, Default, PartialEq)]
pub struct PhoneStatus {
    /// Percent; 0 when muted.
    pub volume: i32,
    pub playing: bool,
    /// 0 not shown, 1 waiting for the answer on the phone, 2 shown.
    pub screen: i32,
    /// The phone allows the mouse.
    pub mouse: bool,
    pub note: String,
    /// The phone's sound is played here; `volume` is then this PC's.
    pub sound: bool,
    /// The phone's own screen: 0 as always, 1 dimmed, 2 black.
    pub dark: i32,
    /// Turned to landscape from here.
    pub landscape: bool,
    /// Steps of the phone's volume keys, counted while its sound is here.
    pub turns: i32,
    /// This PC's keyboard can type on the phone.
    pub keys: bool,
}

/// Takes one packet (its kind, then its data) and returns false once its window is gone.
pub type Viewer = Box<dyn Fn(Vec<u8>) -> bool + Send>;

#[derive(Default)]
struct Inner {
    status: Option<PhoneStatus>,
    /// The phone's last reported screen state, kept while it reconnects.
    last_screen: i32,
    open: Option<(CancellationToken, u16, Vec<u8>)>,
    /// Counts connections, so an older one that lingers shows nothing.
    link: u64,
    /// The size packet, for a window that opens later.
    size: Option<Vec<u8>>,
    viewers: Vec<(u64, Viewer)>,
    next_viewer: u64,
    speaker: Option<Speaker>,
    /// For tests: the sound is kept, and no speaker is opened.
    silent: bool,
}

#[derive(Default)]
pub struct PhoneScreen(Mutex<Inner>, Arc<Feed>);

impl PhoneScreen {
    fn lock(&self) -> MutexGuard<'_, Inner> {
        self.0.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    pub fn status(&self) -> Option<PhoneStatus> {
        let mut status = self.lock().status.clone()?;
        if status.sound {
            status.volume = self.1.volume();
        }
        Some(status)
    }

    /// The phone's sound as it comes in.
    pub fn sound(&self) -> &Arc<Feed> {
        &self.1
    }

    pub fn without_speaker(&self) {
        self.lock().silent = true;
    }

    /// One order for the phone. The volume is set here instead while its sound plays here;
    /// true then, because the phone will not report the change.
    pub fn command(&self, controls: &Controls, command: PhoneCommand) -> Result<bool, String> {
        if self.lock().status.as_ref().is_some_and(|status| status.sound) {
            match command.action.as_str() {
                "volume" => self.1.set_volume(command.value),
                "volume_step" => self.1.step(command.value),
                "mute" => self.1.set_muted(command.value != 0),
                _ => return controls.send_phone(command).map(|()| false),
            }
            return Ok(true);
        }
        controls.send_phone(command).map(|()| false)
    }

    /// The phone reported its state, or left (`None`). It may come back while its picture
    /// still runs, so only the phone saying "not shown" closes the picture's port.
    pub fn set_status(&self, status: Option<PhoneStatus>) {
        let mut inner = self.lock();
        if let Some(now) = &status {
            if now.screen == 0 && inner.last_screen != 0 {
                close(&mut inner);
            }
            inner.last_screen = now.screen;
            // The phone's own volume keys, pressed while its sound is here.
            if let Some(before) = inner.status.as_ref().filter(|before| before.sound && now.sound) {
                let turns = now.turns.saturating_sub(before.turns).clamp(-20, 20);
                for _ in 0..turns.abs() {
                    self.1.step(turns);
                }
            }
        }
        inner.status = status;
    }

    /// Puts text copied on the phone on this PC's clipboard, while its screen is shown.
    pub fn copied(&self, text: String) {
        if text.is_empty() || self.lock().last_screen != 2 {
            return;
        }
        // Another program may hold the clipboard for a moment.
        std::thread::spawn(move || {
            for _ in 0..10 {
                match arboard::Clipboard::new().and_then(|mut board| board.set_text(text.as_str())) {
                    Ok(()) => return,
                    Err(e) => log::debug!("[Phone] clipboard busy: {e}"),
                }
                std::thread::sleep(std::time::Duration::from_millis(50));
            }
            log::warn!("[Phone] the copied text did not reach the clipboard");
        });
    }

    /// Opens the port for the picture and asks the phone, which asks its owner.
    pub async fn start(self: &Arc<Self>, controls: &Controls) -> Result<(), String> {
        let open = self.lock().open.as_ref().map(|(_, port, token)| (*port, token.clone()));
        let (port, token) = match open {
            Some(open) => open,
            None => {
                let mut token = vec![0u8; TOKEN_LEN];
                getrandom::fill(&mut token).map_err(|e| e.to_string())?;
                let listener = listen().await.map_err(|e| e.to_string())?;
                let port = listener.local_addr().map_err(|e| e.to_string())?.port();
                let cancel = CancellationToken::new();
                self.lock().open = Some((cancel.clone(), port, token.clone()));
                log::info!("[Phone] waiting for the phone's screen on port {port}");
                tokio::spawn(accept(self.clone(), listener, token.clone(), cancel));
                (port, token)
            }
        };
        let asked = controls.send_phone(PhoneCommand {
            action: "screen_start".into(),
            value: i32::from(port),
            token,
            away: true,
            ..Default::default()
        });
        if asked.is_err() {
            self.end();
        }
        asked
    }

    pub fn stop(&self, controls: &Controls) {
        self.end();
        let _ = controls.send_phone(PhoneCommand { action: "screen_stop".into(), ..Default::default() });
    }

    /// Closes the port and any picture still coming.
    pub fn end(&self) {
        close(&mut self.lock());
    }

    pub fn watch(&self, viewer: Viewer) -> u64 {
        let mut inner = self.lock();
        if let Some(size) = inner.size.clone() {
            viewer(size);
        }
        inner.next_viewer += 1;
        let id = inner.next_viewer;
        inner.viewers.push((id, viewer));
        id
    }

    pub fn unwatch(&self, id: u64) {
        self.lock().viewers.retain(|(viewer, _)| *viewer != id);
    }

    fn show(&self, link: u64, packet: Vec<u8>) -> bool {
        let mut inner = self.lock();
        if inner.link != link {
            return false;
        }
        if packet[0] == KIND_SOUND {
            if inner.speaker.is_none() && !inner.silent {
                inner.speaker = Some(Speaker::open(self.1.clone()));
            }
            drop(inner);
            self.1.push(&packet[1..]);
            return true;
        }
        if packet[0] == KIND_SIZE {
            inner.size = Some(packet.clone());
        }
        inner.viewers.retain(|(_, viewer)| viewer(packet.clone()));
        true
    }
}

fn close(inner: &mut Inner) {
    if let Some((cancel, ..)) = inner.open.take() {
        cancel.cancel();
    }
    inner.link += 1;
    inner.size = None;
    inner.speaker = None;
}

/// IPv4 and IPv6 where the system has both, on a port it picks.
async fn listen() -> std::io::Result<TcpListener> {
    let both = || {
        let socket = socket2::Socket::new(socket2::Domain::IPV6, socket2::Type::STREAM, None)?;
        socket.set_only_v6(false)?;
        socket.set_nonblocking(true)?;
        socket.bind(&std::net::SocketAddr::from((std::net::Ipv6Addr::UNSPECIFIED, 0)).into())?;
        socket.listen(4)?;
        TcpListener::from_std(socket.into())
    };
    match both() {
        Ok(listener) => Ok(listener),
        Err(_) => TcpListener::bind(("0.0.0.0", 0)).await,
    }
}

async fn accept(screen: Arc<PhoneScreen>, listener: TcpListener, token: Vec<u8>, cancel: CancellationToken) {
    loop {
        let stream = tokio::select! {
            _ = cancel.cancelled() => return,
            next = listener.accept() => match next {
                Ok((stream, _)) => stream,
                Err(e) => {
                    log::warn!("[Phone] cannot accept the picture: {e}");
                    tokio::time::sleep(Duration::from_millis(200)).await;
                    continue;
                }
            },
        };
        let (screen, token, cancel) = (screen.clone(), token.clone(), cancel.clone());
        tokio::spawn(async move {
            tokio::select! {
                _ = cancel.cancelled() => {}
                ended = receive(&screen, stream, &token) => {
                    log::info!("[Phone] the picture's connection ended: {ended}");
                }
            }
        });
    }
}

async fn receive(screen: &PhoneScreen, mut stream: TcpStream, token: &[u8]) -> String {
    let _ = stream.set_nodelay(true);
    let mut sent = [0u8; TOKEN_LEN];
    match tokio::time::timeout(Duration::from_secs(5), stream.read_exact(&mut sent)).await {
        Ok(Ok(_)) if same(&sent, token) => {}
        _ => return "it did not bring the right key".into(),
    }
    let link = {
        let mut inner = screen.lock();
        inner.link += 1;
        inner.link
    };
    log::info!("[Phone] the phone's screen is coming in");
    loop {
        let mut head = [0u8; 5];
        if let Err(e) = stream.read_exact(&mut head).await {
            return e.to_string();
        }
        let len = u32::from_be_bytes([head[1], head[2], head[3], head[4]]) as usize;
        if head[0] > KIND_SOUND || len > MAX_PACKET {
            return "it is not a picture".into();
        }
        let mut packet = vec![0u8; len + 1];
        packet[0] = head[0];
        if let Err(e) = stream.read_exact(&mut packet[1..]).await {
            return e.to_string();
        }
        if !screen.show(link, packet) {
            return "a newer one took over".into();
        }
    }
}

/// Takes the same time wherever the keys differ.
fn same(a: &[u8], b: &[u8]) -> bool {
    a.len() == b.len() && a.iter().zip(b).fold(0, |d, (x, y)| d | (x ^ y)) == 0
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::io::AsyncWriteExt;

    async fn opened() -> (Arc<PhoneScreen>, u16, Vec<u8>, tokio::sync::mpsc::UnboundedReceiver<Vec<u8>>) {
        let screen = Arc::new(PhoneScreen::default());
        let listener = listen().await.unwrap();
        let port = listener.local_addr().unwrap().port();
        let token = vec![7u8; TOKEN_LEN];
        let cancel = CancellationToken::new();
        screen.lock().open = Some((cancel.clone(), port, token.clone()));
        tokio::spawn(accept(screen.clone(), listener, token.clone(), cancel));
        let (tx, rx) = tokio::sync::mpsc::unbounded_channel();
        screen.watch(Box::new(move |packet| tx.send(packet).is_ok()));
        (screen, port, token, rx)
    }

    fn packet(kind: u8, data: &[u8]) -> Vec<u8> {
        let mut out = vec![kind];
        out.extend_from_slice(&(data.len() as u32).to_be_bytes());
        out.extend_from_slice(data);
        out
    }

    #[tokio::test]
    async fn the_picture_reaches_the_window_and_a_later_window_learns_its_size() {
        let (screen, port, token, mut rx) = opened().await;
        let mut phone = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
        phone.write_all(&token).await.unwrap();
        phone.write_all(&packet(0, &[2, 208, 6, 64])).await.unwrap();
        phone.write_all(&packet(1, b"key")).await.unwrap();
        assert_eq!(rx.recv().await.unwrap(), [0, 2, 208, 6, 64]);
        assert_eq!(rx.recv().await.unwrap(), b"\x01key");
        let (tx, mut later) = tokio::sync::mpsc::unbounded_channel();
        screen.watch(Box::new(move |packet| tx.send(packet).is_ok()));
        assert_eq!(later.recv().await.unwrap(), [0, 2, 208, 6, 64]);
    }

    #[test]
    fn the_phones_volume_keys_turn_the_sound_here() {
        let screen = PhoneScreen::default();
        let status = |sound, turns| Some(PhoneStatus { sound, turns, volume: 67, ..Default::default() });
        screen.set_status(status(true, 4));
        assert_eq!(screen.status().unwrap().volume, 100);
        screen.set_status(status(true, 2));
        assert_eq!(screen.status().unwrap().volume, 90);
        screen.set_status(status(false, 3));
        assert_eq!(screen.status().unwrap().volume, 67);
        screen.set_status(status(true, 5));
        assert_eq!(screen.status().unwrap().volume, 90);
    }

    #[tokio::test]
    async fn a_wrong_key_shows_nothing() {
        let (_screen, port, _, mut rx) = opened().await;
        let mut other = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
        other.write_all(&[8u8; TOKEN_LEN]).await.unwrap();
        let _ = other.write_all(&packet(1, b"key")).await;
        let mut end = [0u8; 1];
        assert!(matches!(other.read(&mut end).await, Ok(0) | Err(_)));
        assert!(rx.try_recv().is_err());
    }

    #[tokio::test]
    async fn the_port_closes_when_the_phone_stops_but_not_when_it_reconnects() {
        let (screen, ..) = opened().await;
        let shown = PhoneStatus { screen: 2, ..Default::default() };
        screen.set_status(Some(shown.clone()));
        screen.set_status(None);
        screen.set_status(Some(shown));
        assert!(screen.lock().open.is_some());
        screen.set_status(Some(PhoneStatus::default()));
        assert!(screen.lock().open.is_none());
    }
}
