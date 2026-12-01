package com.jrybicki.bmwsstexhaust.model

import androidx.annotation.DrawableRes
import com.jrybicki.bmwsstexhaust.R

/**
 * Exhaust flap modes matching the BMW SST Exhaust Valve Controller remote (buttons A–D).
 *
 * All four signals are 433.92 MHz OOK 24-bit Princeton fixed codes (TE ≈ 348 µs, Guard_time = 31).
 */
enum class ValveMode(
    val buttonLetter: String,
    val title: String,
    val subtitle: String,
    val carSubtitle: String,
    val commandByte: Byte,
    val princetonKeyHex: String,
    val defaultFlipperPath: String,
    @DrawableRes val iconRes: Int,
    val warningNote: String? = null
) {
    OPEN(
        buttonLetter = "A",
        title = "Open",
        subtitle = "Permanently Open (100%)",
        carSubtitle = "100% Open (A)",
        commandByte = 0x01,
        princetonKeyHex = "0xBFC058",
        defaultFlipperPath = "/ext/subghz/SST_a.sub",
        iconRes = R.drawable.ic_valve_open
    ),
    CLOSED(
        buttonLetter = "B",
        title = "Closed",
        subtitle = "Permanently Closed (0%)",
        carSubtitle = "Closed (B)",
        commandByte = 0x02,
        princetonKeyHex = "0xBFC054",
        defaultFlipperPath = "/ext/subghz/SST_b.sub",
        iconRes = R.drawable.ic_valve_closed,
        warningNote = "SST manual: avoid full load / very high RPM when permanently closed."
    ),
    STOCK(
        buttonLetter = "C",
        title = "Stock",
        subtitle = "ECU Controlled (Serial)",
        carSubtitle = "ECU Serial (C)",
        commandByte = 0x03,
        princetonKeyHex = "0xBFC052",
        defaultFlipperPath = "/ext/subghz/SST_c.sub",
        iconRes = R.drawable.ic_valve_stock
    ),
    FREESTYLE(
        buttonLetter = "D",
        title = "Freestyle",
        subtitle = "Half Open (50%)",
        carSubtitle = "50% Open (D)",
        commandByte = 0x04,
        princetonKeyHex = "0xBFC051",
        defaultFlipperPath = "/ext/subghz/SST_d.sub",
        iconRes = R.drawable.ic_valve_freestyle
    );

    companion object {
        fun fromCommandByte(byte: Byte): ValveMode? =
            entries.firstOrNull { it.commandByte == byte }
    }
}
