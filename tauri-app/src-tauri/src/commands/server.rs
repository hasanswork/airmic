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

use micyou_core::server::service::{ConnectionMode, StartRequest};
use micyou_core::server::ServerState;
use micyou_core::settings::StreamingStatus;
use tauri::{AppHandle, State};

#[tauri::command]
pub async fn start_server(
    state: State<'_, ServerState>,
    port: u16,
    mode: String,
    bind_address: Option<String>,
    output_device: Option<String>,
) -> Result<String, String> {
    let request = StartRequest {
        port,
        mode: mode.parse::<ConnectionMode>()?,
        bind_address,
        output_device,
    };
    micyou_core::server::start_server(&state, request).await
}

#[tauri::command]
pub async fn stop_server(state: State<'_, ServerState>) -> Result<String, String> {
    micyou_core::server::stop_server(&state).await
}

#[tauri::command]
pub async fn get_streaming_status(state: State<'_, ServerState>) -> Result<StreamingStatus, String> {
    Ok(state.streaming_status().await)
}

#[tauri::command]
pub fn set_mute_state(state: State<'_, ServerState>, is_muted: bool) {
    state.controls().set_muted(is_muted);
}

/// MicYou BT: false while the virtual microphone device cannot be opened.
#[tauri::command]
pub fn get_output_ready(state: State<'_, ServerState>) -> bool {
    state.audio_output.is_open()
}

#[tauri::command]
pub async fn set_mic_source(state: State<'_, ServerState>, headset: bool) -> Result<(), String> {
    let controls = state.controls();
    controls.request_mic_source(headset).await
}

#[tauri::command]
pub async fn set_playback(state: State<'_, ServerState>, enabled: bool) -> Result<(), String> {
    let controls = state.controls();
    controls.request_playback(enabled).await
}

#[tauri::command]
pub fn set_spectrum_streaming(state: State<'_, ServerState>, enabled: bool) {
    state.set_spectrum_streaming(enabled);
}

#[tauri::command]
pub async fn exit_app(app: AppHandle, state: State<'_, ServerState>) -> Result<(), String> {
    if let Err(e) = micyou_core::server::stop_server(&state).await {
        log::info!(target: "tray", "exit_app: server was not running: {e}");
    }
    log::info!(target: "tray", "exit_app: stopping application");
    micyou_core::mode_lock::release();
    app.exit(0);
    Ok(())
}

/// MicYou BT: the script below, UTF-16LE then base64, as `powershell
/// -EncodedCommand` wants it. It restarts the VB-Cable device and the Windows
/// audio services, which drops every program holding the cable:
///
/// ```powershell
/// $ErrorActionPreference = 'SilentlyContinue'
/// Get-PnpDevice -PresentOnly -Class MEDIA | Where-Object { $_.FriendlyName -like '*VB-Audio Virtual Cable*' } | ForEach-Object { pnputil /restart-device $_.InstanceId | Out-Null }
/// Stop-Service -Name Audiosrv -Force
/// Stop-Service -Name AudioEndpointBuilder -Force
/// Start-Service -Name AudioEndpointBuilder
/// Start-Service -Name Audiosrv
/// ```
#[cfg(target_os = "windows")]
const REPAIR_AUDIO_SCRIPT: &str = "JABFAHIAcgBvAHIAQQBjAHQAaQBvAG4AUAByAGUAZgBlAHIAZQBuAGMAZQAgAD0AIAAnAFMAaQBsAGUAbgB0AGwAeQBDAG8AbgB0AGkAbgB1AGUAJwAKAEcAZQB0AC0AUABuAHAARABlAHYAaQBjAGUAIAAtAFAAcgBlAHMAZQBuAHQATwBuAGwAeQAgAC0AQwBsAGEAcwBzACAATQBFAEQASQBBACAAfAAgAFcAaABlAHIAZQAtAE8AYgBqAGUAYwB0ACAAewAgACQAXwAuAEYAcgBpAGUAbgBkAGwAeQBOAGEAbQBlACAALQBsAGkAawBlACAAJwAqAFYAQgAtAEEAdQBkAGkAbwAgAFYAaQByAHQAdQBhAGwAIABDAGEAYgBsAGUAKgAnACAAfQAgAHwAIABGAG8AcgBFAGEAYwBoAC0ATwBiAGoAZQBjAHQAIAB7ACAAcABuAHAAdQB0AGkAbAAgAC8AcgBlAHMAdABhAHIAdAAtAGQAZQB2AGkAYwBlACAAJABfAC4ASQBuAHMAdABhAG4AYwBlAEkAZAAgAHwAIABPAHUAdAAtAE4AdQBsAGwAIAB9AAoAUwB0AG8AcAAtAFMAZQByAHYAaQBjAGUAIAAtAE4AYQBtAGUAIABBAHUAZABpAG8AcwByAHYAIAAtAEYAbwByAGMAZQAKAFMAdABvAHAALQBTAGUAcgB2AGkAYwBlACAALQBOAGEAbQBlACAAQQB1AGQAaQBvAEUAbgBkAHAAbwBpAG4AdABCAHUAaQBsAGQAZQByACAALQBGAG8AcgBjAGUACgBTAHQAYQByAHQALQBTAGUAcgB2AGkAYwBlACAALQBOAGEAbQBlACAAQQB1AGQAaQBvAEUAbgBkAHAAbwBpAG4AdABCAHUAaQBsAGQAZQByAAoAUwB0AGEAcgB0AC0AUwBlAHIAdgBpAGMAZQAgAC0ATgBhAG0AZQAgAEEAdQBkAGkAbwBzAHIAdgAKAA==";

/// MicYou BT: free the virtual cable when another program holds it. Windows
/// asks the user for administrator permission first.
#[tauri::command]
pub async fn repair_audio() -> Result<(), String> {
    #[cfg(target_os = "windows")]
    {
        super::blocking(|| {
            use std::os::windows::process::CommandExt;
            const CREATE_NO_WINDOW: u32 = 0x0800_0000;
            let launcher = format!(
                "$p = Start-Process powershell -Verb RunAs -WindowStyle Hidden -Wait -PassThru \
                 -ArgumentList '-NoProfile','-ExecutionPolicy','Bypass','-EncodedCommand','{REPAIR_AUDIO_SCRIPT}'; \
                 if (-not $p) {{ exit 1 }}; exit $p.ExitCode"
            );
            let status = std::process::Command::new("powershell")
                .args(["-NoProfile", "-Command", &launcher])
                .creation_flags(CREATE_NO_WINDOW)
                .status()
                .map_err(|e| format!("could not start PowerShell: {e}"))?;
            if status.success() {
                log::info!("[Audio] Repair finished: cable device and audio services restarted");
                Ok(())
            } else {
                log::warn!("[Audio] Repair did not run ({status})");
                Err("The repair was cancelled or Windows refused it".to_string())
            }
        })
        .await
    }
    #[cfg(not(target_os = "windows"))]
    {
        Err("Only available on Windows".to_string())
    }
}
