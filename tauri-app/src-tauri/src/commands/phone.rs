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
use tauri::{AppHandle, Emitter, Manager, State, WindowEvent};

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
) -> Result<(), String> {
    let command = PhoneCommand {
        action,
        value: value.unwrap_or_default(),
        x: x.unwrap_or_default(),
        y: y.unwrap_or_default(),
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

/// The phone in a window of its own, above the others. Async, because creating a window
/// inside a synchronous command hangs on Windows.
#[tauri::command]
pub async fn open_phone_window(app: AppHandle, title: String, width: f64, height: f64) -> Result<(), String> {
    if let Some(window) = app.get_webview_window(WINDOW) {
        let _ = window.unminimize();
        return window.set_focus().map_err(|e| e.to_string());
    }
    let window = tauri::WebviewWindowBuilder::new(&app, WINDOW, tauri::WebviewUrl::App("index.html#/phone".into()))
        .title(title)
        .inner_size(width, height)
        .min_inner_size(200.0, 200.0)
        .always_on_top(true)
        .build()
        .map_err(|e| e.to_string())?;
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
