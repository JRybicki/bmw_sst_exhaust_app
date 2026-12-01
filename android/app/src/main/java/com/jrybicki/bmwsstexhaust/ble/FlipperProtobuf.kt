package com.jrybicki.bmwsstexhaust.ble

import java.io.ByteArrayOutputStream

/**
 * Minimal, verified Protobuf wire-format encoder/decoder for Flipper Zero RPC.
 *
 * Field numbers verified directly against official flipperdevices/flipperzero-protobuf:
 *  - flipper.proto (PB.Main, PB.CommandStatus)
 *  - application.proto (PB_App.StartRequest, AppLoadFileRequest, AppButtonPressRequest,
 *    AppButtonReleaseRequest, AppExitRequest, AppStateResponse, GetErrorRequest/Response)
 *
 * Every message sent/received over Flipper BLE Serial is prefixed with an unsigned
 * base-128 varint specifying the byte length of the serialized PB.Main payload.
 */
object FlipperProtobuf {

    // PB.Main field numbers (flipper.proto)
    private const val FIELD_COMMAND_ID = 1
    private const val FIELD_COMMAND_STATUS = 2
    private const val FIELD_HAS_NEXT = 3
    private const val FIELD_EMPTY = 4
    private const val FIELD_SYSTEM_PING_REQUEST = 5
    private const val FIELD_SYSTEM_PING_RESPONSE = 6
    private const val FIELD_APP_START_REQUEST = 16
    private const val FIELD_STOP_SESSION = 19
    private const val FIELD_APP_EXIT_REQUEST = 47
    private const val FIELD_APP_LOAD_FILE_REQUEST = 48
    private const val FIELD_APP_BUTTON_PRESS_REQUEST = 49
    private const val FIELD_APP_BUTTON_RELEASE_REQUEST = 50
    private const val FIELD_APP_STATE_RESPONSE = 58
    private const val FIELD_APP_GET_ERROR_REQUEST = 63
    private const val FIELD_APP_GET_ERROR_RESPONSE = 64

    // Wire types
    private const val WIRE_VARINT = 0
    private const val WIRE_64BIT = 1
    private const val WIRE_LENGTH_DELIMITED = 2
    private const val WIRE_32BIT = 5

    enum class CommandStatus(val code: Int) {
        OK(0),
        ERROR(1),
        ERROR_DECODE(2),
        ERROR_NOT_IMPLEMENTED(3),
        ERROR_BUSY(4),
        ERROR_STORAGE_NOT_READY(5),
        ERROR_STORAGE_EXIST(6),
        ERROR_STORAGE_NOT_EXIST(7),
        ERROR_STORAGE_INVALID_PARAMETER(8),
        ERROR_STORAGE_DENIED(9),
        ERROR_STORAGE_INVALID_NAME(10),
        ERROR_STORAGE_INTERNAL(11),
        ERROR_STORAGE_NOT_IMPLEMENTED(12),
        ERROR_STORAGE_ALREADY_OPEN(13),
        ERROR_CONTINUOUS_COMMAND_INTERRUPTED(14),
        ERROR_INVALID_PARAMETERS(15),
        ERROR_APP_CANT_START(16),
        ERROR_APP_SYSTEM_LOCKED(17),
        ERROR_STORAGE_DIR_NOT_EMPTY(18),
        ERROR_VIRTUAL_DISPLAY_ALREADY_STARTED(19),
        ERROR_VIRTUAL_DISPLAY_NOT_STARTED(20),
        ERROR_APP_NOT_RUNNING(21),
        ERROR_APP_CMD_ERROR(22),
        UNKNOWN(-1);

        companion object {
            fun fromCode(code: Int): CommandStatus =
                entries.firstOrNull { it.code == code } ?: UNKNOWN
        }
    }

    enum class AppState(val code: Int) {
        APP_CLOSED(0),
        APP_STARTED(1),
        UNKNOWN(-1);

        companion object {
            fun fromCode(code: Int): AppState =
                entries.firstOrNull { it.code == code } ?: UNKNOWN
        }
    }

    data class AppError(val code: Int, val text: String)

    data class DecodedMain(
        val commandId: Int = 0,
        val status: CommandStatus = CommandStatus.OK,
        val hasNext: Boolean = false,
        val appState: AppState? = null,
        val appError: AppError? = null,
        val isPingResponse: Boolean = false,
        val isEmpty: Boolean = false
    )

    // --- Encoders (return varint-length-delimited bytes ready for BLE write) ---

    fun encodePingRequest(commandId: Int): ByteArray =
        wrapMain(commandId, FIELD_SYSTEM_PING_REQUEST, ByteArray(0))

    fun encodeAppStartRequest(commandId: Int, name: String, args: String = ""): ByteArray {
        val body = ByteArrayOutputStream().apply {
            if (name.isNotEmpty()) writeStringField(1, name)
            if (args.isNotEmpty()) writeStringField(2, args)
        }.toByteArray()
        return wrapMain(commandId, FIELD_APP_START_REQUEST, body)
    }

    fun encodeAppLoadFileRequest(commandId: Int, path: String): ByteArray {
        val body = ByteArrayOutputStream().apply {
            if (path.isNotEmpty()) writeStringField(1, path)
        }.toByteArray()
        return wrapMain(commandId, FIELD_APP_LOAD_FILE_REQUEST, body)
    }

    fun encodeAppButtonPressRequest(commandId: Int, args: String = "", index: Int = 0): ByteArray {
        val body = ByteArrayOutputStream().apply {
            if (args.isNotEmpty()) writeStringField(1, args)
            if (index != 0) writeVarintField(2, index.toLong())
        }.toByteArray()
        return wrapMain(commandId, FIELD_APP_BUTTON_PRESS_REQUEST, body)
    }

    fun encodeAppButtonReleaseRequest(commandId: Int): ByteArray =
        wrapMain(commandId, FIELD_APP_BUTTON_RELEASE_REQUEST, ByteArray(0))

    fun encodeAppExitRequest(commandId: Int): ByteArray =
        wrapMain(commandId, FIELD_APP_EXIT_REQUEST, ByteArray(0))

    fun encodeAppGetErrorRequest(commandId: Int): ByteArray =
        wrapMain(commandId, FIELD_APP_GET_ERROR_REQUEST, ByteArray(0))

    fun encodeStopSession(commandId: Int): ByteArray =
        wrapMain(commandId, FIELD_STOP_SESSION, ByteArray(0))

    private fun wrapMain(commandId: Int, contentFieldNumber: Int, contentPayload: ByteArray): ByteArray {
        val mainBytes = ByteArrayOutputStream().apply {
            if (commandId != 0) {
                writeVarintField(FIELD_COMMAND_ID, commandId.toLong() and 0xFFFFFFFFL)
            }
            writeBytesField(contentFieldNumber, contentPayload)
        }.toByteArray()

        return ByteArrayOutputStream(mainBytes.size + 5).apply {
            writeVarint(mainBytes.size.toLong())
            write(mainBytes)
        }.toByteArray()
    }

    // --- Decoder ---

    fun decodeMain(payload: ByteArray): DecodedMain {
        var commandId = 0
        var status = CommandStatus.OK
        var hasNext = false
        var appState: AppState? = null
        var appError: AppError? = null
        var isPingResponse = false
        var isEmpty = false

        val reader = ProtoReader(payload)
        while (reader.hasRemaining()) {
            val tag = reader.readVarint().toInt()
            val fieldNumber = tag ushr 3
            val wireType = tag and 0x07

            when (fieldNumber) {
                FIELD_COMMAND_ID -> commandId = reader.readVarint().toInt()
                FIELD_COMMAND_STATUS -> status = CommandStatus.fromCode(reader.readVarint().toInt())
                FIELD_HAS_NEXT -> hasNext = reader.readVarint() != 0L
                FIELD_EMPTY -> {
                    reader.readLengthDelimited()
                    isEmpty = true
                }
                FIELD_SYSTEM_PING_RESPONSE -> {
                    reader.readLengthDelimited()
                    isPingResponse = true
                }
                FIELD_APP_STATE_RESPONSE -> {
                    val sub = reader.readLengthDelimited()
                    appState = decodeAppStateResponse(sub)
                }
                FIELD_APP_GET_ERROR_RESPONSE -> {
                    val sub = reader.readLengthDelimited()
                    appError = decodeAppErrorResponse(sub)
                }
                else -> reader.skipField(wireType)
            }
        }

        return DecodedMain(
            commandId = commandId,
            status = status,
            hasNext = hasNext,
            appState = appState,
            appError = appError,
            isPingResponse = isPingResponse,
            isEmpty = isEmpty
        )
    }

    private fun decodeAppStateResponse(bytes: ByteArray): AppState {
        var state = AppState.APP_CLOSED // proto3 default = 0
        val reader = ProtoReader(bytes)
        while (reader.hasRemaining()) {
            val tag = reader.readVarint().toInt()
            val fieldNumber = tag ushr 3
            val wireType = tag and 0x07
            if (fieldNumber == 1 && wireType == WIRE_VARINT) {
                state = AppState.fromCode(reader.readVarint().toInt())
            } else {
                reader.skipField(wireType)
            }
        }
        return state
    }

    private fun decodeAppErrorResponse(bytes: ByteArray): AppError {
        var code = 0
        var text = ""
        val reader = ProtoReader(bytes)
        while (reader.hasRemaining()) {
            val tag = reader.readVarint().toInt()
            val fieldNumber = tag ushr 3
            val wireType = tag and 0x07
            when {
                fieldNumber == 1 && wireType == WIRE_VARINT -> code = reader.readVarint().toInt()
                fieldNumber == 2 && wireType == WIRE_LENGTH_DELIMITED ->
                    text = reader.readLengthDelimited().toString(Charsets.UTF_8)
                else -> reader.skipField(wireType)
            }
        }
        return AppError(code = code, text = text)
    }

    /**
     * Stateful decoder that accumulates arbitrarily fragmented/coalesced BLE indication
     * chunks and emits complete [DecodedMain] messages.
     */
    class StreamDecoder {
        private val buffer = ByteArrayOutputStream()

        @Synchronized
        fun feed(chunk: ByteArray): List<DecodedMain> {
            buffer.write(chunk)
            val data = buffer.toByteArray()
            val messages = mutableListOf<DecodedMain>()
            var offset = 0

            while (offset < data.size) {
                val varintResult = tryReadVarint(data, offset) ?: break
                val msgLen = varintResult.value.toInt()
                val headerEnd = varintResult.nextOffset
                if (msgLen < 0 || msgLen > MAX_FRAME_SIZE) {
                    // Corrupted framing; reset stream buffer
                    buffer.reset()
                    return messages
                }
                if (headerEnd + msgLen > data.size) {
                    // Wait for remaining BLE packets
                    break
                }
                val frame = data.copyOfRange(headerEnd, headerEnd + msgLen)
                runCatching { decodeMain(frame) }.onSuccess { messages.add(it) }
                offset = headerEnd + msgLen
            }

            if (offset > 0) {
                buffer.reset()
                if (offset < data.size) {
                    buffer.write(data, offset, data.size - offset)
                }
            }

            return messages
        }

        @Synchronized
        fun reset() {
            buffer.reset()
        }

        companion object {
            private const val MAX_FRAME_SIZE = 65_536
        }
    }

    // --- Low-level Protobuf helpers ---

    private data class VarintParse(val value: Long, val nextOffset: Int)

    private fun tryReadVarint(data: ByteArray, startOffset: Int): VarintParse? {
        var result = 0L
        var shift = 0
        var i = startOffset
        while (i < data.size && shift < 64) {
            val b = data[i].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            i++
            if ((b and 0x80) == 0) {
                return VarintParse(result, i)
            }
            shift += 7
        }
        return null
    }

    private fun ByteArrayOutputStream.writeVarint(value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                write(v.toInt())
                return
            } else {
                write(((v.toInt() and 0x7F) or 0x80))
                v = v ushr 7
            }
        }
    }

    private fun ByteArrayOutputStream.writeTag(fieldNumber: Int, wireType: Int) {
        writeVarint(((fieldNumber shl 3) or wireType).toLong())
    }

    private fun ByteArrayOutputStream.writeVarintField(fieldNumber: Int, value: Long) {
        writeTag(fieldNumber, WIRE_VARINT)
        writeVarint(value)
    }

    private fun ByteArrayOutputStream.writeStringField(fieldNumber: Int, value: String) {
        writeBytesField(fieldNumber, value.toByteArray(Charsets.UTF_8))
    }

    private fun ByteArrayOutputStream.writeBytesField(fieldNumber: Int, bytes: ByteArray) {
        writeTag(fieldNumber, WIRE_LENGTH_DELIMITED)
        writeVarint(bytes.size.toLong())
        write(bytes)
    }

    private class ProtoReader(private val data: ByteArray) {
        private var pos = 0

        fun hasRemaining(): Boolean = pos < data.size

        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (pos < data.size && shift < 64) {
                val b = data[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            throw IllegalArgumentException("Truncated varint in protobuf payload")
        }

        fun readLengthDelimited(): ByteArray {
            val len = readVarint().toInt()
            if (len < 0 || pos + len > data.size) {
                throw IllegalArgumentException("Invalid length-delimited field length: $len")
            }
            val slice = data.copyOfRange(pos, pos + len)
            pos += len
            return slice
        }

        fun skipField(wireType: Int) {
            when (wireType) {
                WIRE_VARINT -> readVarint()
                WIRE_64BIT -> pos = (pos + 8).coerceAtMost(data.size)
                WIRE_LENGTH_DELIMITED -> readLengthDelimited()
                WIRE_32BIT -> pos = (pos + 4).coerceAtMost(data.size)
                else -> pos = data.size
            }
        }
    }
}
