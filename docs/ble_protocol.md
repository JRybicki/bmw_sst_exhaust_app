# Shared BLE & RF Protocol Specification

This document defines the valve modes, RF parameters captured from the BMW SST Exhaust Valve Controller remote, and the two BLE backends supported by the Android app.

## 1. SST Exhaust Valve Modes & RF Capture

All four buttons use **433.92 MHz OOK** (`FuriHalSubGhzPresetOok650Async`), **24-bit Princeton** fixed-code protocol, `TE ≈ 348 µs`, `Guard_time = 31` (`1T HIGH + 31T LOW` sync).

| Button | Mode | Enum / Command Byte | 24-bit Princeton Key | Flipper Default File | Notes |
| :--- | :--- | :---: | :---: | :--- | :--- |
| **A** | **Open** (Permanently Open) | `0x01` | `0xBFC058` | `/ext/subghz/SST_a.sub` | 100% open |
| **B** | **Closed** (Permanently Closed) | `0x02` | `0xBFC054` | `/ext/subghz/SST_b.sub` | 0% closed — avoid full load / very high RPM |
| **C** | **Stock / Serial** (ECU Controlled) | `0x03` | `0xBFC052` | `/ext/subghz/SST_c.sub` | Factory OEM behavior |
| **D** | **Freestyle** (Half Open) | `0x04` | `0xBFC051` | `/ext/subghz/SST_d.sub` | 50% / individual half-open |

> **Timing Safety:** Holding any remote button for **4–5 s** or **7–8 s** reconfigures the SST controller's startup memory mode. Both backends transmit a short burst (**~400 ms** default, configurable 200–1000 ms) so tapping a button never triggers reconfiguration.

---

## 2. Backend A: Flipper Zero (BLE Serial + Protobuf RPC)

Used for testing right away before the LilyGO ESP32 arrives.

### BLE GATT UUIDs (`targets/f7/ble_glue/services/serial_service_uuid.inc`)
- **Service:** `8fe5b3d5-2e7f-4a98-2a48-7acc60fe0000`
- **TX (Flipper → Phone, `INDICATE`):** `19ed82ae-ed21-4c9d-4145-228e61fe0000`
- **RX (Phone → Flipper, `WRITE` / `WRITE_NO_RESPONSE`):** `19ed82ae-ed21-4c9d-4145-228e62fe0000`
- **Flow Control (Flipper → Phone, `NOTIFY`, uint32 LE):** `19ed82ae-ed21-4c9d-4145-228e63fe0000`
- **RPC Status (`READ`/`WRITE`/`NOTIFY`):** `19ed82ae-ed21-4c9d-4145-228e64fe0000`

### Sub-GHz Transmit Sequence (Varint-Delimited `PB.Main` Protobuf)
1. `app_start_request(name = "Sub-GHz", args = "RPC")` → wait for `OK` and `app_state_response(APP_STARTED)`
2. `app_load_file_request(path = "/ext/subghz/SST_a.sub")` → wait for `OK`
3. `app_button_press_request()` → wait for `OK` (begins 433.92 MHz OOK TX)
4. Delay `txDurationMs` (default **400 ms**)
5. `app_button_release_request()` → wait for `OK` (stops TX)
6. `app_exit_request()` → wait for `OK` (returns Flipper to desktop)

---

## 3. Backend B: LilyGO LoRa32 V2.1 433 MHz ESP32 (Custom BLE GATT)

Used for permanent in-car installation powered from a switched USB port.

### Custom BLE GATT UUIDs
- **Device Name:** `BMW-SST-Exhaust`
- **Service UUID:** `6e400001-b5a3-4f93-a0e9-535354455848` (`"SSTEXH"` suffix)
- **Command Characteristic (Write / Write Without Response):** `6e400002-b5a3-4f93-a0e9-535354455848`
  - Payload: **1 byte** (`0x01` = Open/A, `0x02` = Closed/B, `0x03` = Stock/C, `0x04` = Freestyle/D)
- **Status Characteristic (Read / Notify):** `6e400003-b5a3-4f93-a0e9-535354455848`
  - Payload: **1 byte** echoing the last transmitted mode (`0x00` = unknown/idle, `0x01`–`0x04` = last mode)
