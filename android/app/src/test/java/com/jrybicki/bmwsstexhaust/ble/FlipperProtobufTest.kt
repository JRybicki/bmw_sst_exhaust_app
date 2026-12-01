package com.jrybicki.bmwsstexhaust.ble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlipperProtobufTest {

    @Test
    fun encodePingRequest_matchesWireFormat() {
        // PB.Main { command_id = 1 (0x08 0x01), system_ping_request = {} (field 5, len 0 -> 0x2A 0x00) }
        // Length prefix = 4
        val encoded = FlipperProtobuf.encodePingRequest(commandId = 1)
        assertArrayEquals(
            byteArrayOf(0x04, 0x08, 0x01, 0x2A, 0x00),
            encoded
        )
    }

    @Test
    fun encodeAppStartRequest_matchesFlipperProtoField16() {
        // field 16 wire type 2 => (16 << 3) | 2 = 130 = 0x82 0x01
        val encoded = FlipperProtobuf.encodeAppStartRequest(
            commandId = 2,
            name = "Sub-GHz",
            args = "RPC"
        )
        // Verify length prefix matches body size
        val declaredLen = encoded[0].toInt() and 0xFF
        assertEquals(encoded.size - 1, declaredLen)
        // command_id = 2 -> 0x08 0x02
        assertEquals(0x08.toByte(), encoded[1])
        assertEquals(0x02.toByte(), encoded[2])
        // app_start_request tag -> 0x82 0x01
        assertEquals(0x82.toByte(), encoded[3])
        assertEquals(0x01.toByte(), encoded[4])
        assertTrue(encoded.toString(Charsets.UTF_8).contains("Sub-GHz"))
        assertTrue(encoded.toString(Charsets.UTF_8).contains("RPC"))
    }

    @Test
    fun encodeAppLoadFileAndButtonRequests_useVerifiedFieldTags() {
        val load = FlipperProtobuf.encodeAppLoadFileRequest(3, "/ext/subghz/SST_a.sub")
        // field 48 wire type 2 => (48 << 3) | 2 = 386 => 0x82 0x03
        assertEquals(0x82.toByte(), load[3])
        assertEquals(0x03.toByte(), load[4])

        val press = FlipperProtobuf.encodeAppButtonPressRequest(4)
        // field 49 wire type 2 => (49 << 3) | 2 = 394 => 0x8A 0x03, len 0 -> 0x00
        assertArrayEquals(
            byteArrayOf(0x05, 0x08, 0x04, 0x8A.toByte(), 0x03, 0x00),
            press
        )

        val release = FlipperProtobuf.encodeAppButtonReleaseRequest(5)
        // field 50 wire type 2 => (50 << 3) | 2 = 402 => 0x92 0x03, len 0 -> 0x00
        assertArrayEquals(
            byteArrayOf(0x05, 0x08, 0x05, 0x92.toByte(), 0x03, 0x00),
            release
        )

        val exit = FlipperProtobuf.encodeAppExitRequest(6)
        // field 47 wire type 2 => (47 << 3) | 2 = 378 => 0xFA 0x02, len 0 -> 0x00
        assertArrayEquals(
            byteArrayOf(0x05, 0x08, 0x06, 0xFA.toByte(), 0x02, 0x00),
            exit
        )
    }

    @Test
    fun streamDecoder_handlesFragmentedAndCoalescedFrames() {
        val decoder = FlipperProtobuf.StreamDecoder()

        // Frame 1: command_id=7, command_status=OK (0), empty={} (field 4 -> 0x22 0x00)
        val frame1 = byteArrayOf(0x04, 0x08, 0x07, 0x22, 0x00)
        // Frame 2: unsolicited app_state_response (field 58 -> 0xD2 0x03), len=2, state=APP_STARTED (0x08 0x01)
        val frame2 = byteArrayOf(0x05, 0xD2.toByte(), 0x03, 0x02, 0x08, 0x01)

        val combined = frame1 + frame2

        // Split right in the middle of frame 1 and frame 2
        val partA = combined.copyOfRange(0, 3)
        val partB = combined.copyOfRange(3, 8)
        val partC = combined.copyOfRange(8, combined.size)

        assertEquals(0, decoder.feed(partA).size)

        val afterB = decoder.feed(partB)
        assertEquals(1, afterB.size)
        assertEquals(7, afterB[0].commandId)
        assertEquals(FlipperProtobuf.CommandStatus.OK, afterB[0].status)
        assertTrue(afterB[0].isEmpty)

        val afterC = decoder.feed(partC)
        assertEquals(1, afterC.size)
        assertEquals(0, afterC[0].commandId)
        assertEquals(FlipperProtobuf.AppState.APP_STARTED, afterC[0].appState)
    }

    @Test
    fun decodeMain_parsesAppErrorResponse() {
        // PB.Main { command_id = 9, app_get_error_response (field 64 -> 0x82 0x04) = { code=3, text="Region locked" } }
        val text = "Region locked".toByteArray(Charsets.UTF_8)
        val inner = byteArrayOf(0x08, 0x03, 0x12, text.size.toByte()) + text
        val main = byteArrayOf(0x08, 0x09, 0x82.toByte(), 0x04, inner.size.toByte()) + inner

        val decoded = FlipperProtobuf.decodeMain(main)
        assertEquals(9, decoded.commandId)
        assertEquals(3, decoded.appError?.code)
        assertEquals("Region locked", decoded.appError?.text)
    }
}
