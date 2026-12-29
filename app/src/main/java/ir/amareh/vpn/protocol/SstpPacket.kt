package ir.amareh.vpn.protocol

import java.io.IOException
import java.io.InputStream

object SstpConstants {
    const val VERSION_1_0 = 0x10
    const val FLAG_DATA = 0x00
    const val FLAG_CONTROL = 0x01

    // Control message types
    const val MSG_CALL_CONNECT_REQUEST = 0x0001
    const val MSG_CALL_CONNECT_ACK = 0x0002
    const val MSG_CALL_CONNECT_NAK = 0x0003
    const val MSG_CALL_CONNECTED = 0x0004
    const val MSG_CALL_ABORT = 0x0005
    const val MSG_CALL_DISCONNECT = 0x0006
    const val MSG_CALL_DISCONNECT_ACK = 0x0007
    const val MSG_ECHO_REQUEST = 0x0008
    const val MSG_ECHO_RESPONSE = 0x0009

    // Attribute IDs
    const val ATTRIB_NO_ERROR = 0x00
    const val ATTRIB_ENCAPSULATED_PROTOCOL_ID = 0x01
    const val ATTRIB_STATUS_INFO = 0x02
    const val ATTRIB_CRYPTO_BINDING = 0x03
    const val ATTRIB_CRYPTO_BINDING_REQ = 0x04

    // Encapsulated protocol
    const val ENCAPSULATED_PROTOCOL_PPP = 0x0001

    // Standard GUID path for MS-SSTP
    const val SSTP_URI = "/sra_{BA195980-CD49-458b-9E23-C84EE0ADCD75}/"
    const val MAX_PACKET_SIZE = 16384

    fun statusName(status: Long): String = when (status) {
        0x00000000L -> "NO_ERROR"
        0x00000001L -> "DUPLICATE_ATTRIBUTE"
        0x00000002L -> "UNRECOGNIZED_ATTRIBUTE"
        0x00000003L -> "INVALID_ATTRIB_VALUE_LENGTH"
        0x00000004L -> "VALUE_NOT_SUPPORTED"
        0x00000005L -> "UNACCEPTED_FRAME_RECEIVED"
        0x00000006L -> "RETRY_COUNT_EXCEEDED"
        0x00000007L -> "INVALID_FRAME_RECEIVED"
        0x00000008L -> "NEGOTIATION_TIMEOUT"
        0x00000009L -> "ATTRIB_NOT_SUPPORTED_IN_MSG"
        0x0000000AL -> "REQUIRED_ATTRIBUTE_MISSING"
        0x0000000BL -> "STATUS_INFO_NOT_SUPPORTED_IN_MSG"
        else -> "0x${status.toString(16).uppercase()}"
    }
}

sealed class SstpFrame {
    data class Data(val pppPayload: ByteArray) : SstpFrame()
    data class Control(val messageType: Int, val rawBody: ByteArray, val numAttributes: Int) : SstpFrame()
}

data class CryptoBindingRequest(
    val hashProtocolBitmask: Int,
    val nonce32: ByteArray
)

object SstpPacketCodec {

    fun buildCallConnectRequest(): ByteArray {
        // 4B SSTP hdr + 4B ctrl hdr + 6B attr (ENCAPSULATED_PROTOCOL_ID = PPP) = 14B
        val pkt = ByteArray(14)
        pkt[0] = SstpConstants.VERSION_1_0.toByte()
        pkt[1] = SstpConstants.FLAG_CONTROL.toByte()
        ByteUtils.writeU16BE(pkt, 2, 14)
        ByteUtils.writeU16BE(pkt, 4, SstpConstants.MSG_CALL_CONNECT_REQUEST)
        ByteUtils.writeU16BE(pkt, 6, 1) // 1 attribute
        pkt[8] = 0x00
        pkt[9] = SstpConstants.ATTRIB_ENCAPSULATED_PROTOCOL_ID.toByte()
        ByteUtils.writeU16BE(pkt, 10, 6)
        ByteUtils.writeU16BE(pkt, 12, SstpConstants.ENCAPSULATED_PROTOCOL_PPP)
        return pkt
    }

    fun buildSimpleControl(messageType: Int): ByteArray {
        val pkt = ByteArray(8)
        pkt[0] = SstpConstants.VERSION_1_0.toByte()
        pkt[1] = SstpConstants.FLAG_CONTROL.toByte()
        ByteUtils.writeU16BE(pkt, 2, 8)
        ByteUtils.writeU16BE(pkt, 4, messageType)
        ByteUtils.writeU16BE(pkt, 6, 0)
        return pkt
    }

    fun buildDisconnect(): ByteArray {
        // 8B header + 12B StatusInfo attribute (NO_ERROR = 0x00000000)
        val pkt = ByteArray(20)
        pkt[0] = SstpConstants.VERSION_1_0.toByte()
        pkt[1] = SstpConstants.FLAG_CONTROL.toByte()
        ByteUtils.writeU16BE(pkt, 2, 20)
        ByteUtils.writeU16BE(pkt, 4, SstpConstants.MSG_CALL_DISCONNECT)
        ByteUtils.writeU16BE(pkt, 6, 1)
        pkt[8] = 0x00
        pkt[9] = SstpConstants.ATTRIB_STATUS_INFO.toByte()
        ByteUtils.writeU16BE(pkt, 10, 12)
        // Reserved (3B) + Attribute ID (1B) + Status (4B) are all 0x00 (NO_ERROR)
        return pkt
    }

    /**
     * Wraps a PPP frame (already including 0xFF 0x03 or raw protocol) in an SSTP Data packet.
     */
    fun buildDataPacket(pppFrame: ByteArray, offset: Int = 0, length: Int = pppFrame.size): ByteArray {
        val totalLen = 4 + length
        val pkt = ByteArray(totalLen)
        pkt[0] = SstpConstants.VERSION_1_0.toByte()
        pkt[1] = SstpConstants.FLAG_DATA.toByte()
        ByteUtils.writeU16BE(pkt, 2, totalLen)
        System.arraycopy(pppFrame, offset, pkt, 4, length)
        return pkt
    }

    /**
     * Wraps a raw IPv4 packet directly into an SSTP Data + PPP(0xFF, 0x03, 0x00, 0x21) packet.
     * Single allocation for high-throughput TUN forwarding.
     */
    fun buildIpv4DataPacket(ipv4: ByteArray, offset: Int, length: Int): ByteArray {
        require(length in 20..4080) { "Invalid IPv4 packet length for SSTP framing: $length" }
        val totalLen = 8 + length
        val pkt = ByteArray(totalLen)
        pkt[0] = SstpConstants.VERSION_1_0.toByte()
        pkt[1] = SstpConstants.FLAG_DATA.toByte()
        ByteUtils.writeU16BE(pkt, 2, totalLen)
        pkt[4] = 0xFF.toByte() // PPP Address
        pkt[5] = 0x03.toByte() // PPP Control
        pkt[6] = 0x00.toByte() // PPP Protocol IPv4 (0x0021)
        pkt[7] = 0x21.toByte()
        System.arraycopy(ipv4, offset, pkt, 8, length)
        return pkt
    }

    /**
     * Writes an IPv4 packet wrapped in SSTP Data + PPP(0xFF, 0x03, 0x00, 0x21) directly into dst.
     * Returns total frame length (8 + length). Zero heap allocation on the hot TX path.
     */
    fun encodeIpv4DataPacketInto(ipv4: ByteArray, srcOffset: Int, length: Int, dst: ByteArray): Int {
        require(length in 20..4080) { "Invalid IPv4 packet length for SSTP framing: $length" }
        val totalLen = 8 + length
        dst[0] = SstpConstants.VERSION_1_0.toByte()
        dst[1] = SstpConstants.FLAG_DATA.toByte()
        ByteUtils.writeU16BE(dst, 2, totalLen)
        dst[4] = 0xFF.toByte() // PPP Address
        dst[5] = 0x03.toByte() // PPP Control
        dst[6] = 0x00.toByte() // PPP Protocol IPv4 (0x0021)
        dst[7] = 0x21.toByte()
        System.arraycopy(ipv4, srcOffset, dst, 8, length)
        return totalLen
    }

    /**
     * Reads one SSTP frame reusing [dataBuf] for data packets (zero allocation on hot RX path).
     * Control packets allocate only their small body.
     */
    fun readFrameZeroCopy(
        input: InputStream,
        headerBuf: ByteArray,
        dataBuf: ByteArray,
        onData: (buf: ByteArray, length: Int) -> Unit,
        onControl: (ctrl: SstpFrame.Control) -> Unit
    ) {
        ByteUtils.readExact(input, headerBuf, 0, 4)
        val version = ByteUtils.readU8(headerBuf, 0)
        if (version != SstpConstants.VERSION_1_0) {
            throw IOException("Unexpected SSTP version: 0x${version.toString(16)}")
        }
        val flags = ByteUtils.readU8(headerBuf, 1)
        val packetLen = ByteUtils.readU16BE(headerBuf, 2) and 0x0FFF
        if (packetLen < 4 || packetLen > SstpConstants.MAX_PACKET_SIZE) {
            throw IOException("Invalid SSTP packet length: $packetLen")
        }
        val payloadLen = packetLen - 4
        if ((flags and SstpConstants.FLAG_CONTROL) != 0) {
            val payload = ByteArray(payloadLen)
            if (payloadLen > 0) {
                ByteUtils.readExact(input, payload, 0, payloadLen)
            }
            if (payloadLen < 4) throw IOException("Truncated SSTP control header")
            val msgType = ByteUtils.readU16BE(payload, 0)
            val numAttrs = ByteUtils.readU16BE(payload, 2)
            onControl(SstpFrame.Control(msgType, payload, numAttrs))
        } else {
            if (payloadLen > 0) {
                ByteUtils.readExact(input, dataBuf, 0, payloadLen)
            }
            onData(dataBuf, payloadLen)
        }
    }

    fun readFrame(input: InputStream, headerBuf: ByteArray): SstpFrame {
        ByteUtils.readExact(input, headerBuf, 0, 4)
        val version = ByteUtils.readU8(headerBuf, 0)
        if (version != SstpConstants.VERSION_1_0) {
            throw IOException("Unexpected SSTP version: 0x${version.toString(16)}")
        }
        val flags = ByteUtils.readU8(headerBuf, 1)
        val packetLen = ByteUtils.readU16BE(headerBuf, 2) and 0x0FFF
        if (packetLen < 4 || packetLen > SstpConstants.MAX_PACKET_SIZE) {
            throw IOException("Invalid SSTP packet length: $packetLen")
        }
        val payloadLen = packetLen - 4
        val payload = ByteArray(payloadLen)
        if (payloadLen > 0) {
            ByteUtils.readExact(input, payload, 0, payloadLen)
        }
        return if ((flags and SstpConstants.FLAG_CONTROL) != 0) {
            if (payloadLen < 4) throw IOException("Truncated SSTP control header")
            val msgType = ByteUtils.readU16BE(payload, 0)
            val numAttrs = ByteUtils.readU16BE(payload, 2)
            SstpFrame.Control(msgType, payload, numAttrs)
        } else {
            SstpFrame.Data(payload)
        }
    }

    fun parseCryptoBindingRequest(ctrl: SstpFrame.Control): CryptoBindingRequest? {
        val b = ctrl.rawBody
        var pos = 4
        repeat(ctrl.numAttributes) {
            if (pos + 4 > b.size) return null
            val attrId = ByteUtils.readU8(b, pos + 1)
            val attrLen = ByteUtils.readU16BE(b, pos + 2) and 0x0FFF
            if (attrLen < 4 || pos + attrLen > b.size) return null
            if (attrId == SstpConstants.ATTRIB_CRYPTO_BINDING_REQ && attrLen >= 40) {
                val hashMask = ByteUtils.readU8(b, pos + 7)
                val nonce = b.copyOfRange(pos + 8, pos + 40)
                return CryptoBindingRequest(hashMask, nonce)
            }
            pos += attrLen
        }
        return null
    }

    fun parseStatusInfo(ctrl: SstpFrame.Control): String {
        val b = ctrl.rawBody
        var pos = 4
        val parts = mutableListOf<String>()
        repeat(ctrl.numAttributes) {
            if (pos + 4 > b.size) return@repeat
            val attrId = ByteUtils.readU8(b, pos + 1)
            val attrLen = ByteUtils.readU16BE(b, pos + 2) and 0x0FFF
            if (attrLen < 4 || pos + attrLen > b.size) return@repeat
            if (attrId == SstpConstants.ATTRIB_STATUS_INFO && attrLen >= 12) {
                val targetAttr = ByteUtils.readU8(b, pos + 7)
                val status = ByteUtils.readU32BE(b, pos + 8)
                parts.add("${SstpConstants.statusName(status)} (attr=$targetAttr)")
            } else if (attrId == SstpConstants.ATTRIB_STATUS_INFO && attrLen >= 8) {
                val status = ByteUtils.readU32BE(b, pos + 4)
                parts.add(SstpConstants.statusName(status))
            }
            pos += attrLen
        }
        return if (parts.isEmpty()) "UNKNOWN_ERROR" else parts.joinToString(", ")
    }
}
