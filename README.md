# AirMic

Use a phone, or the Bluetooth headset connected to it, as the microphone of a Windows PC, and type with your voice.

Headset → Android phone → Wi-Fi → Windows PC (as a normal microphone, or as typed text)

AirMic is a modified version of [MicYou 2.2.3](https://github.com/MicYou-Dev/MicYou). It is not an official MicYou release.

## Install

Both files are on the [Releases](https://github.com/hasanswork/airmic/releases/latest) page. The phone and the PC must be on the same Wi-Fi.

**Windows PC (64-bit)**

1. Install the free [VB-CABLE](https://vb-audio.com/Cable/) and restart the PC.
2. Run the AirMic installer, open AirMic and press **Start**. Allow it through the firewall if Windows asks.
3. In Discord, Zoom or any other program, choose **CABLE Output** as the microphone.

**Android phone (Android 7 or newer)**

1. For a headset, connect it in Android's Bluetooth settings with **Phone calls** turned on.
2. Install the AirMic APK, pick your PC and connect.
3. **Headphone** uses the headset's microphone. **Music** uses the phone's own, so sound in the headphones keeps its normal quality.
4. **PC sound** plays what the PC is playing, in the **Headphones** or on the phone's **Speaker**. The speaker plays only while you are muted, so that the PC does not hear itself.

## Phone

**Phone** in the Windows app shows the phone's screen, upright or sideways, in AirMic or in a window of its own. While it is shown, the phone's own screen is black and its sound plays on the PC, or stays in the headphones when some are connected to the phone. The page also sets the volume (or turn the mouse wheel over it, one step per notch) and has previous, play and next for its music. Android asks each time before the screen is shown. With **Use the mouse and keyboard** on you can click and scroll on the picture and type in the phone's text fields. Ctrl+V pastes the PC's copied text on the phone, Ctrl+C brings the selected text to the PC, and text copied on the phone itself follows when you go to another program (text only; copies that a password app marks as secret stay on the phone). The phone's own window is black, stays on top while its pin is on, and has a small size for a corner of the screen. Both windows can fill the screen (the button at the top, or F11), and AirMic itself has a small window that stays on top, with the microphone, Mute and Start. **Landscape** turns the phone sideways, also in apps that are always upright. The mouse, the keyboard, the black screen and this button need AirMic turned on once in the phone's Accessibility settings. Phones that do not allow a black screen are dimmed instead, and apps that do not let their sound be taken keep playing on the phone. Sound on the PC needs Android 10 or newer, typing Android 13 or newer.

The picture goes straight from the phone to the PC over your own Wi-Fi and is not encrypted, like the voice; that includes what you type and copy. It needs AirMic 2.0 on the phone and 1.7 on the PC.

## Dictation

1. On the PC, open **Dictation** and download a speech model once (650 MB for the standard one). After that it works without the internet, and speech is turned into text on the PC itself.
2. Hold **Right Ctrl**, speak and let go. The text is typed where the cursor is and also copied to the clipboard.

- English only, US and UK. The key can be changed, and can be pressed to start and stop instead of held.
- "Um", "uh" and "hmm" are left out, together with the commas they leave behind.
- Three speech models to choose from: Parakeet (fastest, 650 MB), Cohere Nano (balanced, 550 MB) and Cohere Large (most accurate in published tests, slowest, 2.3 GB).
- They run on the processor or on a graphics card. Parakeet needs a separate 1.4 GB download for the graphics card.
- In a remote desktop window that sends every key to the other computer, choose a key it leaves to Windows (Right Alt for Airscale). The remote desktop program must not run as administrator, or AirMic cannot see the key.

## Changes from MicYou 2.2.3 (December 2026)

- Headset microphone on Android that never falls back to the phone's microphone, with **Headphone** and **Music** buttons on the phone and on the PC.
- New name, icon and screens on both apps; saved PCs on the phone.
- Black AMOLED look on the phone, with a landscape layout for a stand (turn the phone, or tap **Full screen**) and the voice shown on a board of dots.
- Dictation on Windows (`tauri-app/crates/micyou-speech`, `tauri-app/src-tauri/src/dictation.rs`).
- Own app ID on both (`com.airmic`). AirMic for Windows is installed as `AirMic.exe`, takes over the settings and speech models of earlier versions, and runs only once. No in-app update check on the phone.
- Own GitHub Actions workflow in place of the upstream ones; builds fetch libraries from Google and Maven Central directly.

## Credits and license

- MicYou is by [LanRhyme and contributors](https://github.com/MicYou-Dev/MicYou/graphs/contributors). AirMic keeps the same license, GPL-3.0 with the MicYou Plugin Exception (see [LICENSE](LICENSE)).
- Dictation uses [Parakeet TDT 0.6B v2](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v2) by NVIDIA (CC-BY-4.0), in the [ONNX version](https://huggingface.co/istupakov/parakeet-tdt-0.6b-v2-onnx) by istupakov, downloaded from Hugging Face on request.
- The other two are [Cohere Transcribe 2](https://huggingface.co/CohereLabs/cohere-transcribe-2.0) and [2 Nano](https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano) by Cohere Labs (Apache 2.0), in the ONNX versions by onnx-community, also downloaded on request.
- The short test recording for graphics cards is from [LibriSpeech](https://www.openslr.org/12) (CC BY 4.0).

The original MicYou README follows. Parts of it do not apply to AirMic.

---

<div align="center">
  
  <h1>MicYou</h1>
  
  <img src="./img/app_icon.png" width="128" height="128" />

  <br>

  <a href="https://hellogithub.com/repository/LanRhyme/MicYou" target="_blank"><img src="https://abroad.hellogithub.com/v1/widgets/recommend.svg?rid=14f1a7bc70dc4b3daa2b4668200286e3&claim_uid=9B3umTywnclH56q&theme=neutral" alt="Featured｜HelloGitHub" style="width: 250px; height: 54px;" width="250" height="54" /></a>
 <a href="https://trendshift.io/repositories/25451" target="_blank"><img src="https://trendshift.io/api/badge/repositories/25451" alt="LanRhyme%2FMicYou | Trendshift" style="width: 250px; height: 55px;" width="250" height="55"/></a>

  <a href="./README_zh-cn.md">简体中文</a> | <a href="./README_zh-tw.md">繁體中文</a> | <b>English</b> | <a href="./README_ja.md">日本語</a>

  <a href="https://aur.archlinux.org/packages/micyou-bin"><img alt="AUR Version" src="https://img.shields.io/aur/version/micyou-bin?logo=archlinux&label=micyou-bin"></a>
  <a href="https://qm.qq.com/q/V16hPpWPKO"><img alt="QQ" src="https://img.shields.io/badge/QQ-995452107-12B7F5?style=flat&logo=qq&logoColor=white"></a>
  <a href="https://t.me/MicYouChannel"><img alt="TG" src="https://img.shields.io/badge/Telegram-@MicYouChannel-2CA5E0?style=flat&logo=telegram&logoColor=white"></a>

  <h6>Support Me</h6>

  <a href="https://afdian.com/a/LanRhyme" target="_blank" rel="noopener noreferrer"><img src="https://img.shields.io/badge/afdian-@LanRhyme-946ce6?style=for-the-badge&logo=afdian&logoColor=white" alt="afdian"></a>

  MicYou turns your phone into a high-quality microphone for your PC.

  Native Android and iOS clients · Windows / Linux / macOS desktop server · Wi-Fi / USB / Web

</div>

## Features

- Stream from the Android app over Wi-Fi or USB (ADB), from the [iOS app](https://github.com/MicYou-Dev/MicYou-iOS) over Wi-Fi or USB, or use Web mode directly from a mobile browser by scanning a QR code.
- Run the desktop server on Windows, Linux, and macOS with a full GUI, a low-overhead CLI, or an interactive TUI dashboard.
- Configure a processing pipeline with AI and traditional noise suppression, acoustic echo cancellation (AEC), dereverberation, equalizer, amplification, automatic gain control (AGC), and voice activity detection (VAD).
- Inspect audio level, bitrate, latency, jitter, packet loss, and buffer status; mute or monitor incoming audio at any time.
- Route audio through Steam Streaming Microphone on Windows, PipeWire on Linux, or BlackHole on macOS for use in calls, games, streaming, and recording apps.
- The Windows installer installs Valve's Steam Streaming Microphone and configures it for microphone use (stereo 48 kHz 32-bit PCM, matching MicYou's stereo 48 kHz F32LE DSP chain; unity capture gain; exclusive mode disabled). Select **Steam Streaming Microphone** in MicYou's output device list and in the recording application.
- Customize Material 3 interfaces with light/dark themes, dynamic colors, custom backgrounds, desktop pocket mode, system tray controls, and multiple languages.
- Share connection, DSP, language, and theme preferences between the desktop GUI, CLI, and TUI.
- Extend functionality with a dual-runtime plugin system (Native and WASM) and an in-app marketplace for custom DSP nodes, soundpads, and control widgets.
- Connect hands-free: the Android client can stream on launch and retry automatically after an unexpected disconnect, with configurable attempts, intervals, and periodic retries.
- Keep plugins current: the desktop app checks for plugin updates once in the background at startup and shows the result in Settings → Plugins.

## Screenshots

### Android App

|                        Main Screen                        |                           Settings                            |
|:---------------------------------------------------------:|:-------------------------------------------------------------:|
| <img src="img/android_screenshot_main.png" width="300" /> | <img src="img/android_screenshot_settings.png" width="300" /> |

### Desktop App

|                         Main Screen                          |                              Settings                               |
|:------------------------------------------------------------:|:-------------------------------------------------------------------:|
| <img src="img/desktop_screenshot.png" width="480" /> | <img src="img/desktop_screenshot_settings.png" width="480" /> |

## Getting Started

1. Download the desktop package for your operating system and the Android APK from [GitHub Releases](https://github.com/MicYou-Dev/MicYou/releases). On iPhone or iPad, get the IPA from [MicYou for iOS](https://github.com/MicYou-Dev/MicYou-iOS/releases/latest) and sideload it by following [Install on iOS](https://micyou.top/en/docs/how-to-install-in-ios).
2. Set up a virtual microphone for your platform by following the [Quick Start guide](https://micyou.top/en/docs/quick-start).
3. Choose a connection method:
   - Wi-Fi: Keep the phone and PC on the same network, then select Wi-Fi on the desktop. The Android app connects after you select Wi-Fi; the iOS app finds the computer automatically, or you can enter its IP address.
   - USB: Connect the phone with a data cable and select USB on the desktop. On Android, enable USB debugging and select USB in the app; on iOS, choose USB Cable in the app (Windows needs iTunes installed).
   - Web: Select Web on the desktop and scan the QR code with a mobile browser—no app is required.
4. Start streaming, then select the configured virtual microphone in your call, game, streaming, or recording app.

For platform-specific installation steps and troubleshooting, visit the [MicYou documentation](https://micyou.top/en/docs/quick-start).

For browser connections across private networks, see [Web mode across private networks](docs/web-private-networks.md).

## Technology

- Android: Kotlin, Jetpack Compose, Material 3
- iOS: Swift, SwiftUI ([separate repository](https://github.com/MicYou-Dev/MicYou-iOS))
- Desktop: Tauri 2, Rust, Vue 3, Vite, Tailwind CSS
- Protocol and audio: A Rust backend and shared crates for transport, buffering, DSP, and virtual audio device integration

## Contributing

We welcome contributions of all kinds! Whether you want to report a bug, suggest a feature, help with translations, or contribute code, please check our [Contributing Guidelines](./CONTRIBUTING.md) to get started.

## Contributors

<a href="https://github.com/MicYou-Dev/MicYou/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=MicYou-Dev/MicYou" />
</a>

Made with [contrib.rocks](https://contrib.rocks).

## Star History

<a href="https://www.star-history.com/?repos=micyou-dev%2Fmicyou&type=date&legend=top-left">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=micyou-dev/micyou&type=date&theme=dark&legend=top-left" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=micyou-dev/micyou&type=date&legend=top-left" />
   <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=micyou-dev/micyou&type=date&legend=top-left" />
 </picture>
</a>

## Acknowledgments

Special thanks to [a2heng](https://github.com/a2heng) for open-sourcing [AEC7](https://github.com/a2heng/lightweight-aec-48k) and [PureVox](https://github.com/a2heng/lightweight-denoise-48k), which power MicYou's acoustic echo cancellation and AI noise suppression.

Special thanks to [HeRNET Open Source Software Mirror](https://mirrors.ha.edu.cn/) for providing a mirror download service for this project.

Special thanks to [CQU Open Source Software Mirror](https://mirrors.cqu.edu.cn/) for your consistent support in the past.

Special thanks to [MirrorChyan](https://mirrorchyan.com/en/get-start) for providing a high-speed mirror download service for this project.

Special thanks to all the [contributors](https://github.com/MicYou-Dev/MicYou/graphs/contributors) for helping to make the project even better.

## License

This project is licensed under the [GNU General Public License v3.0 with MicYou Plugin Exception](./LICENSE)

