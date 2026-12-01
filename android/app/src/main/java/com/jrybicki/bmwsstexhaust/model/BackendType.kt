package com.jrybicki.bmwsstexhaust.model

enum class BackendType(val displayName: String, val shortName: String) {
    FLIPPER_ZERO("Flipper Zero (BLE RPC)", "Flipper Zero"),
    LILYGO_ESP32("LilyGO LoRa32 433 MHz (BLE)", "LilyGO ESP32")
}
