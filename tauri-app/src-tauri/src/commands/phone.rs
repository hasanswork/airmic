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

//! AirMic's Phone page: the phone's screen, volume and songs, and the mouse on it.

use micyou_core::micyou_protocol::micyou::PhoneCommand;
use micyou_core::server::phone_screen::PhoneStatus;
use micyou_core::server::ServerState;
use tauri::ipc::{Channel, InvokeResponseBody};
use tauri::window::Color;
use tauri::{AppHandle, Emitter, LogicalSize, Manager, PhysicalPosition, PhysicalSize, State, WebviewWindow, WindowEvent};
use std::collections::BTreeMap;
use std::sync::Mutex;

const WINDOW: &str = "phone";

#[tauri::command]
pub fn get_phone_status(state: State<'_, ServerState>) -> Option<PhoneStatus> {
    state.phone_screen.status()
}

/// Not async on purpose: touches have to reach the phone in the order they were made.
#[tauri::command]
pub fn phone_command(
    app: AppHandle,
    state: State<'_, ServerState>,
    action: String,
    value: Option<i32>,
    x: Option<f32>,
    y: Option<f32>,
    text: Option<String>,
    meta: Option<i32>,
) -> Result<(), String> {
    let command = PhoneCommand {
        action,
        value: value.unwrap_or_default(),
        x: x.unwrap_or_default(),
        y: y.unwrap_or_default(),
        text: text.unwrap_or_default(),
        meta: meta.unwrap_or_default(),
        ..Default::default()
    };
    if state.phone_screen.command(&state.controls(), command)? {
        let _ = app.emit("phone-status", state.phone_screen.status());
    }
    Ok(())
}

#[tauri::command]
pub async fn show_phone_screen(state: State<'_, ServerState>) -> Result<(), String> {
    let controls = state.controls();
    state.phone_screen.start(&controls).await
}

#[tauri::command]
pub fn stop_phone_screen(state: State<'_, ServerState>) {
    state.phone_screen.stop(&state.controls());
}

#[tauri::command]
pub fn watch_phone_screen(state: State<'_, ServerState>, packets: Channel<InvokeResponseBody>) -> u64 {
    state
        .phone_screen
        .watch(Box::new(move |packet| packets.send(InvokeResponseBody::Raw(packet)).is_ok()))
}

#[tauri::command]
pub fn unwatch_phone_screen(state: State<'_, ServerState>, id: u64) {
    state.phone_screen.unwatch(id);
}

/// The phone in a black window of its own, above the others while it is pinned. Async, because creating a window
/// inside a synchronous command hangs on Windows.
#[tauri::command]
pub async fn open_phone_window(app: AppHandle, title: String, width: f64, height: f64, pinned: bool) -> Result<(), String> {
    if let Some(window) = app.get_webview_window(WINDOW) {
        let _ = window.unminimize();
        return window.set_focus().map_err(|e| e.to_string());
    }
    let window = tauri::WebviewWindowBuilder::new(&app, WINDOW, tauri::WebviewUrl::App("index.html#/phone".into()))
        .title(title)
        .inner_size(width, height)
        .min_inner_size(200.0, 200.0)
        .always_on_top(pinned)
        // Its own black title bar; a shadow would draw a light line around it on Windows 10.
        .decorations(false)
        .shadow(false)
        .background_color(Color(0, 0, 0, 255))
        .build()
        .map_err(|e| e.to_string())?;
    PLACES_BEFORE.lock().unwrap().remove(WINDOW);
    let _ = app.emit("phone-window", true);
    let handle = app.clone();
    window.on_window_event(move |event| {
        if let WindowEvent::Destroyed = event {
            let _ = handle.emit("phone-window", false);
        }
    });
    Ok(())
}

#[tauri::command]
pub async fn close_phone_window(app: AppHandle) -> Result<(), String> {
    match app.get_webview_window(WINDOW) {
        Some(window) => window.close().map_err(|e| e.to_string()),
        None => Ok(()),
    }
}

/// Where each window was before it was made small; set exactly while it is small.
static PLACES_BEFORE: Mutex<BTreeMap<&str, PhysicalPosition<i32>>> = Mutex::new(BTreeMap::new());

type Area = (i32, i32, i32, i32);

/// The top left corner for a window of `size` that keeps it inside `area`.
fn inside(corner: (i32, i32), size: (i32, i32), area: Area) -> (i32, i32) {
    let fit = |at: i32, long: i32, from: i32, room: i32| at.min(from + room - long).max(from);
    (fit(corner.0, size.0, area.0, area.2), fit(corner.1, size.1, area.1, area.3))
}

/// Sizes AirMic's window or the phone's. Small, it goes to the lower right corner and stays above every
/// other window; large again, it returns to its place. It never ends up outside the screen.
#[tauri::command]
pub async fn size_window(
    window: WebviewWindow,
    width: f64,
    height: f64,
    small: bool,
    pinned: bool,
) -> Result<(), String> {
    let (label, least) = match window.label() {
        WINDOW => (WINDOW, Some(200.0)),
        "main" => ("main", None),
        _ => return Err("not a window that has a small size".into()),
    };
    let text = |e: tauri::Error| e.to_string();
    let scale = window.scale_factor().map_err(text)?;
    let new: PhysicalSize<i32> = LogicalSize::new(width, height).to_physical(scale);
    let old = window.outer_size().map_err(text)?;
    let at = window.outer_position().map_err(text)?;
    let area = window.current_monitor().map_err(text)?.map(|monitor| {
        let area = monitor.work_area();
        (area.position.x, area.position.y, area.size.width as i32, area.size.height as i32)
    });
    let corner = {
        let mut before = PLACES_BEFORE.lock().unwrap();
        match (small, before.get(label).copied()) {
            (true, None) => {
                before.insert(label, at);
                let gap = (16.0 * scale) as i32;
                area.map_or((at.x, at.y), |a| (a.0 + a.2 - new.width - gap, a.1 + a.3 - new.height - gap))
            }
            // Turned while small: its lower right corner stays.
            (true, Some(_)) => (at.x + old.width as i32 - new.width, at.y + old.height as i32 - new.height),
            (false, Some(place)) => {
                before.remove(label);
                (place.x, place.y)
            }
            (false, None) => (at.x, at.y),
        }
    };
    let corner = area.map_or(corner, |area| inside(corner, (new.width, new.height), area));
    if window.is_maximized().unwrap_or(false) {
        window.unmaximize().map_err(text)?;
    }
    let least = if small { Some(90.0) } else { least };
    window.set_min_size(least.map(|least| LogicalSize::new(least, least))).map_err(text)?;
    window.set_always_on_top(small || pinned).map_err(text)?;
    window.set_size(new).map_err(text)?;
    window.set_position(PhysicalPosition::new(corner.0, corner.1)).map_err(text)
}

#[tauri::command]
pub async fn pin_phone_window(window: WebviewWindow, pinned: bool) -> Result<(), String> {
    if window.label() != WINDOW {
        return Err("only the phone's window".into());
    }
    window.set_always_on_top(pinned).map_err(|e| e.to_string())
}

#[cfg(test)]
mod tests {
    use super::inside;

    #[test]
    fn the_window_stays_on_the_screen() {
        let area = (0, 0, 1920, 1040);
        assert_eq!(inside((100, 100), (300, 600), area), (100, 100));
        assert_eq!(inside((1800, 900), (300, 600), area), (1620, 440));
        assert_eq!(inside((-50, -20), (300, 600), area), (0, 0));
        // A second screen on the left, and a window taller than the screen.
        assert_eq!(inside((-2000, 10), (300, 2000), (-1920, 0, 1920, 1040)), (-1920, 0));
    }
}
