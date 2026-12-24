//! Checks the key watcher and the typing on a real Windows desktop: presses
//! the dictation key, types into its own text field and reads it back.

#[cfg(not(windows))]
fn main() {}

#[cfg(windows)]
fn main() {
    use micyou_speech::win::{self, KeyEvent};
    use std::time::Duration;
    use winapi::um::winuser::*;

    const TEXT: &str = "Colour, 48 % done: “naïve” café. ";
    let wide = |s: &str| s.encode_utf16().chain([0]).collect::<Vec<u16>>();
    println!("graphics card: {:?}", win::gpu_name());
    let (tx, rx) = std::sync::mpsc::channel();
    win::watch_keys(tx);
    win::set_key(VK_RCONTROL as u32);

    // SAFETY: a plain text field, used and destroyed on this thread.
    unsafe {
        let field = CreateWindowExW(
            0,
            wide("EDIT").as_ptr(),
            wide("").as_ptr(),
            WS_OVERLAPPEDWINDOW | WS_VISIBLE,
            100, 100, 600, 200,
            std::ptr::null_mut(), std::ptr::null_mut(), std::ptr::null_mut(), std::ptr::null_mut(),
        );
        assert!(!field.is_null());
        SetForegroundWindow(field);
        SetFocus(field);
        let worker = std::thread::spawn(move || {
            std::thread::sleep(Duration::from_millis(800));
            keybd_event(VK_RCONTROL as u8, 0, KEYEVENTF_EXTENDEDKEY, 0);
            std::thread::sleep(Duration::from_millis(300));
            keybd_event(VK_RCONTROL as u8, 0, KEYEVENTF_EXTENDEDKEY | KEYEVENTF_KEYUP, 0);
            std::thread::sleep(Duration::from_millis(200));
            let typed = win::type_text(TEXT);
            std::thread::sleep(Duration::from_millis(500));
            typed
        });
        let mut message: MSG = std::mem::zeroed();
        while !worker.is_finished() {
            while PeekMessageW(&mut message, std::ptr::null_mut(), 0, 0, PM_REMOVE) != 0 {
                TranslateMessage(&message);
                DispatchMessageW(&message);
            }
            std::thread::sleep(Duration::from_millis(5));
        }
        worker.join().unwrap().expect("typing");
        let mut buffer = [0u16; 256];
        let n = GetWindowTextW(field, buffer.as_mut_ptr(), 256) as usize;
        let events: Vec<KeyEvent> = rx.try_iter().collect();
        println!("key: {events:?}\ntyped: {:?}", String::from_utf16_lossy(&buffer[..n]));
        assert_eq!(events, [KeyEvent::Down, KeyEvent::Up]);
        assert_eq!(String::from_utf16_lossy(&buffer[..n]), TEXT);
        DestroyWindow(field);
    }
}
