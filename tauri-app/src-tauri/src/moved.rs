//! AirMic was called MicYou inside until 1.4.0. Its settings, speech models and window data
//! move to folders with its own name, once; nothing is copied or downloaded again.

use std::path::Path;

/// Moves `old` to `new`. What `new` already has stays, and what cannot be moved stays in `old`.
fn move_folder(old: &Path, new: &Path) {
    if !old.is_dir() {
        return;
    }
    if !new.exists() && std::fs::rename(old, new).is_ok() {
        return;
    }
    let Ok(items) = std::fs::read_dir(old) else { return };
    let _ = std::fs::create_dir_all(new);
    for item in items.flatten() {
        let target = new.join(item.file_name());
        if !target.exists() {
            let _ = std::fs::rename(item.path(), target);
        }
    }
    let _ = std::fs::remove_dir(old);
}

#[cfg(windows)]
pub fn bring_settings() {
    for (place, old, new) in [
        ("APPDATA", "micyou", "AirMic"),
        ("APPDATA", "com.lanrhyme.micyou", "com.airmic"),
        ("LOCALAPPDATA", "com.lanrhyme.micyou", "com.airmic"),
    ] {
        if let Some(place) = std::env::var_os(place).map(std::path::PathBuf::from) {
            move_folder(&place.join(old), &place.join(new));
        }
    }
}

/// "Start with Windows" was set for the old program file.
#[cfg(windows)]
pub fn point_autostart_here(app: &tauri::AppHandle) {
    use tauri_plugin_autostart::ManagerExt;
    let autostart = app.autolaunch();
    if autostart.is_enabled().unwrap_or(false) {
        if let Err(e) = autostart.enable() {
            log::warn!("starting with Windows could not be set again: {e}");
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn everything_moves_once_and_newer_settings_win() {
        let base = std::env::temp_dir().join(format!("airmic-moved-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&base);
        let (old, new) = (base.join("old"), base.join("new"));
        std::fs::create_dir_all(old.join("speech-model-v2")).unwrap();
        std::fs::write(old.join("speech-model-v2/model"), "m").unwrap();
        move_folder(&old, &new);
        assert!(!old.exists() && new.join("speech-model-v2/model").exists());
        std::fs::create_dir_all(&old).unwrap();
        std::fs::write(old.join("a"), "old").unwrap();
        std::fs::write(old.join("b"), "old").unwrap();
        std::fs::write(new.join("a"), "new").unwrap();
        move_folder(&old, &new);
        assert_eq!(std::fs::read_to_string(new.join("a")).unwrap(), "new");
        assert_eq!(std::fs::read_to_string(new.join("b")).unwrap(), "old");
        std::fs::remove_dir_all(&base).unwrap();
    }
}
