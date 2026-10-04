# IZISBridge

> **⚠️ DISCLAIMER**
> This repository is the result of personal reverse engineering research through decompilation and serial packet inspection. The author makes no guarantees regarding its accuracy, safety, or whether it aligns with Izis's original design intentions. Incorrect usage of these commands may potentially cause damage to the hardware. The author is in no way affiliated with Izis. Furthermore, there is no guarantee that Izis will not update their system in the future to block or restrict third-party development. Use this information entirely at your own risk.

## Overview
**IZISBridge** is a native Android application designed to run directly on the **Izis (隱智) Smart Go Board**. Its purpose is to expose the internal Go board hardware serial device (`/dev/ttyS1`) over a local TCP socket, allowing PC-based, Web-based, or mobile applications (such as KataGo bridges or custom GUIs) to interact with the board over Wi-Fi.

For complete protocol documentation, packet timing constraints, and LED/sensor instruction sets, see the main repository:  
👉 [**IZIS Smart Go Board - Third-Party Development Kit & Reverse Engineering Specs**](https://github.com/wjchen-vlsi/izis_go_board_reng)

---

## Architecture

```text
[ PC Local Environment ]                                     [ Physical Izis Smart Go Board ]
                                       Wi-Fi (TCP)
+-----------------------+                                    +----------------------------------+
|   Android Emulator,   |          192.168.X.X:5000          | Android OS (IZISBridge)          |
|   PC App, or Test CLI | <--------------------------------> | Package: cn.izis.izisbridge      |
|                       |                                    | Listens on Port: 5000            |
| Connects to:          |                                    | Forwards to: /dev/ttyS1          |
| <BOARD_IP>:5000       |                                    +-----------------|----------------+
+-----------------------+                                                      |
                                                                               | UART (/dev/ttyS1, 115200)
                                                                               v
                                                             +----------------------------------+
                                                             | Go Board Hardware MCU            |
                                                             | (19x19 LEDs, Hall Sensors, Keys) |
                                                             +----------------------------------+
```

---

## Features

* **UI-Driven Control:** Start and stop serial forwarding with one tap—no terminal emulators or `socat` commands required.
* **Stock Launcher Compatible:** Built under the `cn.izis.izisbridge` package namespace, bypassing the proprietary launcher filter so the app icon displays directly on the home screen.
* **Thread-Safe Serial Forwarding:** Dedicated single-reader serial pump prevents packet fragmentation and UART port contention when clients reconnect.
* **Live Traffic Monitor:** Optional real-time console toggles for inspecting inbound commands (`APP > BRD`) and outbound responses (`BRD > APP`).
* **Auto-IP Resolution:** Displays the board's current local IPv4 address directly on the main screen for quick connection setup.

---

## Quick Start

### 1. Installation
* **Pre-built APK:** Download `app-debug.apk` from the [Releases](https://github.com/wjchen-vlsi/IZISBridge/releases) section.
* **Install via USB Drive:**
  1. Copy `app-debug.apk` to a FAT32/NTFS USB flash drive.
  2. Plug the drive into the USB Host port on the side of the board.
  3. Open Android `Settings -> Storage -> Documents & other`, locate the APK, and install it.
* **Install via ADB over Wi-Fi:**
  ```bash
  adb connect <BOARD_IP>:<PORT>
  adb install -r app-debug.apk
  ```

### 2. Usage
1. Launch **Izis Bridge** from the board's home screen.
2. Verify settings:
   * **Device Path:** `/dev/ttyS1` (default)
   * **Port:** `5000` (default)
3. Tap **Start Forwarding**. The status indicator will switch to `Listening on <BOARD_IP>:5000...`.
4. Connect your client application, AI engine, or test script to `<BOARD_IP>:5000`.

---

## Building from Source
```bash
git clone [https://github.com/wjchen-vlsi/IZISBridge.git](https://github.com/wjchen-vlsi/IZISBridge.git)
cd IZISBridge
./gradlew assembleDebug
```
The compiled APK will be output to `app/build/outputs/apk/debug/app-debug.apk`.

---

## Technical Notes

* **Serial Baudrate:** The hardware UART interface operates at **115200 baud, 8 data bits, no parity, 1 stop bit (115200 8-N-1)**.
* **Permissions & Root:** The board firmware is pre-rooted. IZISBridge automatically invokes `/system/xbin/su` to ensure read/write access to `/dev/ttyS1` if standard Android user permissions are restricted.
* **Single Active Client:** To avoid interleaved writes and race conditions on the physical UART line, the bridge handles one active TCP client connection at a time. Connecting a new client will cleanly terminate the previous socket session.