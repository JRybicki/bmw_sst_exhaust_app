package com.jrybicki.bmwsstexhaust.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ValveModeTest {

    @Test
    fun commandBytesRoundTripForAllModes() {
        ValveMode.entries.forEach { mode ->
            assertEquals(mode, ValveMode.fromCommandByte(mode.commandByte))
        }
        assertNull(ValveMode.fromCommandByte(0x00))
        assertNull(ValveMode.fromCommandByte(0x7F))
    }

    @Test
    fun flipperDefaultPathsMatchRecordedFiles() {
        assertEquals("/ext/subghz/SST_a.sub", ValveMode.OPEN.defaultFlipperPath)
        assertEquals("/ext/subghz/SST_b.sub", ValveMode.CLOSED.defaultFlipperPath)
        assertEquals("/ext/subghz/SST_c.sub", ValveMode.STOCK.defaultFlipperPath)
        assertEquals("/ext/subghz/SST_d.sub", ValveMode.FREESTYLE.defaultFlipperPath)
    }

    @Test
    fun buttonOrderMatchesPhysicalRemoteLayout() {
        assertEquals(
            listOf("A", "B", "C", "D"),
            ValveMode.entries.map { it.buttonLetter }
        )
    }
}
