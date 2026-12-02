# BMW SST Exhaust Controller — Android & Android Auto App

Control a **BMW SST Exhaust Valve Controller** (tested for a 2026 BMW M440i xDrive Gran Coupé) from both your Android phone and your BMW's **Android Auto** display via Bluetooth Low Energy (BLE).

Supports two switchable RF transmitter backends:
1. **Flipper Zero (BLE Serial + Protobuf RPC)** — works right now using your saved `.sub` recordings.
2. **LilyGO LoRa32 V2.1 433 MHz ESP32 (Custom BLE GATT)** — upcoming permanent switched-USB in-car build.

---

## Valve Modes & Captured RF Codes

Captured on Flipper Zero at **433.92 MHz OOK**, **24-bit Princeton**, `TE ≈ 348 µs`, `Guard_time = 31`:

| Button | Mode | Princeton Key | Flipper Default Path | Command Byte (ESP32) |
| :---: | :--- | :---: | :--- | :---: |
| **A** | **Open** (100% permanently open) | `0xBFC058` | `/ext/subghz/SST_a.sub` | `0x01` |
| **B** | **Closed** (0% permanently closed — avoid full load / high RPM) | `0xBFC054` | `/ext/subghz/SST_b.sub` | `0x02` |
| **C** | **Stock / Serial** (ECU controlled) | `0xBFC052` | `/ext/subghz/SST_c.sub` | `0x03` |
| **D** | **Freestyle** (50% half open) | `0xBFC051` | `/ext/subghz/SST_d.sub` | `0x04` |

See [docs/ble_protocol.md](docs/ble_protocol.md) for the full BLE GATT and Protobuf RPC protocol spec.

---

## Quick Start (Flipper Zero + Android Auto)

### 1. Copy `.sub` files to your Flipper Zero
Ensure your recordings from `sub_recordings/` are saved on the Flipper SD card at:
- `/ext/subghz/SST_a.sub`
- `/ext/subghz/SST_b.sub`
- `/ext/subghz/SST_c.sub`
- `/ext/subghz/SST_d.sub`

*(If they are in a subfolder on your Flipper, you can customize the paths in the phone app under **Settings & Flipper .sub Paths**.)*

### 2. Pair Flipper Zero via Android Bluetooth
- On Flipper Zero: **Settings → Bluetooth → ON**.
- Pair the Flipper Zero with your Android phone.
- **Important:** Close/force-stop the official Flipper Zero mobile app while using SST Exhaust, since Flipper Zero only accepts one active BLE serial connection at a time.

### 3. Build & Sideload for Android Auto
Open `android/` in **Android Studio** (or build via Gradle), then install the APK with the Play Store installer flag so Android Auto lists it in the car launcher:

1. On your phone, open **Settings → Connected devices → Android Auto** (or search *Android Auto*).
2. Scroll to **Version**, tap it **10 times** to unlock Developer Settings.
3. Tap the `⋮` menu → **Developer settings** → enable **Unknown sources**.
4. Build and install via ADB:
   ```bash
   cd android
   ./gradlew assembleDebug
   adb install -r -i "com.android.vending" app/build/outputs/apk/debug/app-debug.apk
   ```
5. Open **SST Exhaust** on your phone once to grant Bluetooth permissions and verify connection to your Flipper Zero.
6. Connect to your BMW (or test on PC using Google's Android Auto **Desktop Head Unit (DHU)**) and launch **SST Exhaust** from the Android Auto launcher.

---

## Testing Android Auto on Your PC (Optional — Desktop Head Unit)
You can preview the exact Android Auto UI on Windows without walking out to the car:
1. In Android Studio **SDK Manager → SDK Tools**, install **Android Auto Desktop Head Unit Emulator**.
2. On your phone: Android Auto Developer settings → `⋮` → **Start head unit server**.
3. Run:
   ```bash
   adb forward tcp:5277 tcp:5277
   "%LOCALAPPDATA%\Android\Sdk\extras\google\auto\desktop-head-unit.exe"
   ```

---

## Custom App Icon (Local-Only / Gitignored)

By default, the app uses the included exhaust vector icon. To use your own custom image (PNG/JPG) locally without committing it to git, run:

```powershell
.\scripts\set_custom_icon.ps1 -ImagePath "C:\path\to\your_icon.png"
```

This generates adaptive and legacy launcher icons inside `android/app/src/localRes/` (ignored by `.gitignore`), which Gradle automatically picks up on the next build. Run `.\scripts\set_custom_icon.ps1 -Reset` to revert to the default icon.

---

## Disclaimer

This software is provided as-is, without warranty of any kind. The author takes no responsibility or liability for any damage or issues resulting from its use — use entirely at your own risk.

## License

This project is licensed under the **MIT License** — see [LICENSE](LICENSE) for full terms, including the complete warranty and liability disclaimer.

