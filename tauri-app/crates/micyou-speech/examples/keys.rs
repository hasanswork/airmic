//! Checks the key watcher and the typing on a real Windows desktop: presses
//! the dictation key, types into its own text field and reads it back.

#[cfg(not(windows))]
fn main() {}

/// Catches typed characters and hides them from Windows, as Airscale does.
#[cfg(windows)]
mod catcher {
    use std::sync::Mutex;
    use winapi::shared::minwindef::{LPARAM, LRESULT, WPARAM};
    use winapi::um::winuser::*;

    pub static CAUGHT: Mutex<Vec<u16>> = Mutex::new(Vec::new());

    unsafe extern "system" fn hook(code: i32, wp: WPARAM, lp: LPARAM) -> LRESULT {
        let info = &*(lp as *const KBDLLHOOKSTRUCT);
        if code == HC_ACTION && info.vkCode == VK_PACKET as u32 && info.flags & LLKHF_INJECTED != 0 {
            if wp as u32 == WM_KEYDOWN || wp as u32 == WM_SYSKEYDOWN {
                CAUGHT.lock().unwrap().push(info.scanCode as u16);
            }
            return 1;
        }
        CallNextHookEx(std::ptr::null_mut(), code, wp, lp)
    }

    pub fn start() {
        std::thread::spawn(|| unsafe {
            assert!(!SetWindowsHookExW(WH_KEYBOARD_LL, Some(hook), std::ptr::null_mut(), 0).is_null());
            let mut message: MSG = std::mem::zeroed();
            while GetMessageW(&mut message, std::ptr::null_mut(), 0, 0) > 0 {}
        });
        std::thread::sleep(std::time::Duration::from_millis(300));
    }
}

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

        win::copy_text(TEXT).expect("copying");
        assert!(OpenClipboard(std::ptr::null_mut()) != 0);
        let copied = winapi::um::winbase::GlobalLock(GetClipboardData(CF_UNICODETEXT)) as *const u16;
        assert!(!copied.is_null());
        let length = (0..).take_while(|i| *copied.add(*i) != 0).count();
        assert_eq!(String::from_utf16_lossy(std::slice::from_raw_parts(copied, length)), TEXT);
        CloseClipboard();
        println!("copied: fine");

        // The sign over a window that fills the screen, even one that is
        // always on top itself and came later.
        let window = |ex: u32, w: i32, h: i32| {
            CreateWindowExW(
                ex, wide("STATIC").as_ptr(), wide("").as_ptr(), WS_POPUP, 0, 0, w, h,
                std::ptr::null_mut(), std::ptr::null_mut(), std::ptr::null_mut(), std::ptr::null_mut(),
            )
        };
        let sign = window(WS_EX_NOACTIVATE | WS_EX_TOPMOST, 300, 56);
        println!("{}", win::show_quietly(sign as _));
        let full = window(WS_EX_TOPMOST, GetSystemMetrics(SM_CXSCREEN), GetSystemMetrics(SM_CYSCREEN));
        ShowWindow(full, SW_SHOW);
        SetForegroundWindow(full);
        SetWindowPos(full, HWND_TOPMOST, 0, 0, 0, 0, SWP_NOMOVE | SWP_NOSIZE);
        println!("{}", win::show_quietly(sign as _));
        let above = |a: winapi::shared::windef::HWND, b| {
            let mut next = a;
            while !next.is_null() && next != b {
                next = GetWindow(next, GW_HWNDNEXT);
            }
            next == b
        };
        assert!(above(sign, full), "the sign is hidden behind a full screen window");
        assert_eq!(GetForegroundWindow(), full);
        DestroyWindow(sign);
        DestroyWindow(full);

        // A program that catches every character: nothing may be lost, and it
        // is no failure. A key that Windows believes is still down is let go.
        catcher::start();
        let mut one: INPUT = std::mem::zeroed();
        one.type_ = INPUT_KEYBOARD;
        *one.u.ki_mut() = KEYBDINPUT { wVk: 0, wScan: 0x41, dwFlags: KEYEVENTF_UNICODE, time: 0, dwExtraInfo: 0 };
        let sent = SendInput(1, &mut one, std::mem::size_of::<INPUT>() as i32);
        println!("caught character: SendInput says {sent}, {}", std::io::Error::last_os_error());
        catcher::CAUGHT.lock().unwrap().clear();
        keybd_event(VK_RSHIFT as u8, 0, 0, 0);
        let long = TEXT.repeat(6);
        win::type_text(&long).expect("typing into a catching program");
        std::thread::sleep(Duration::from_millis(200));
        assert_eq!(String::from_utf16_lossy(&catcher::CAUGHT.lock().unwrap()), long);
        assert!(GetAsyncKeyState(VK_RSHIFT) >= 0);
        println!("caught by the other program: all {} characters", long.chars().count());
    }
}
