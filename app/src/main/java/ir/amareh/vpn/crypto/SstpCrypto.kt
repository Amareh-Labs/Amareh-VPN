package ir.amareh.vpn.crypto

import ir.amareh.vpn.protocol.ByteUtils
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * [MS-SSTP] §3.2.5.1 Crypto Binding calculation.
 */
object SstpCrypto {
    const val CERT_HASH_PROTOCOL_SHA1 = 0x01
    const val CERT_HASH_PROTOCOL_SHA256 = 0x02

    private val CMK_SEED = "SSTP inner method derived CMK".toByteArray(StandardCharsets.US_ASCII)

    fun chooseHashProtocol(serverBitmask: Int): Int = when {
        (serverBitmask and CERT_HASH_PROTOCOL_SHA256) != 0 -> CERT_HASH_PROTOCOL_SHA256
        (serverBitmask and CERT_HASH_PROTOCOL_SHA1) != 0 -> CERT_HASH_PROTOCOL_SHA1
        else -> CERT_HASH_PROTOCOL_SHA256
    }

    fun hashCertificate(certDer: ByteArray, hashProtocol: Int): ByteArray {
        val algo = if (hashProtocol == CERT_HASH_PROTOCOL_SHA256) "SHA-256" else "SHA-1"
        val digest = MessageDigest.getInstance(algo).digest(certDer)
        val out32 = ByteArray(32)
        System.arraycopy(digest, 0, out32, 0, digest.size.coerceAtMost(32))
        return out32
    }

    fun deriveCmk(hlak32: ByteArray, hashProtocol: Int): ByteArray {
        val macAlgo = if (hashProtocol == CERT_HASH_PROTOCOL_SHA256) "HmacSHA256" else "HmacSHA1"
        val macLen = if (hashProtocol == CERT_HASH_PROTOCOL_SHA256) 32 else 20
        val input = ByteArray(CMK_SEED.size + 3)
        System.arraycopy(CMK_SEED, 0, input, 0, CMK_SEED.size)
        // uint16 little-endian macLen + counter byte 0x01
        input[CMK_SEED.size] = (macLen and 0xFF).toByte()
        input[CMK_SEED.size + 1] = ((macLen ushr 8) and 0xFF).toByte()
        input[CMK_SEED.size + 2] = 0x01
        val mac = Mac.getInstance(macAlgo)
        mac.init(SecretKeySpec(hlak32, macAlgo))
        return mac.doFinal(input).copyOf(macLen)
    }

    /**
     * Builds the complete 112-byte SSTP_MSG_CALL_CONNECTED (0x0004) packet
     * with its 104-byte SSTP_ATTRIB_CRYPTO_BINDING (0x03) and computed Compound MAC.
     */
    fun buildCallConnectedPacket(
        nonce32: ByteArray,
        serverCertDer: ByteArray,
        hashProtocol: Int,
        hlak32: ByteArray
    ): ByteArray {
        val totalLen = 112
        val pkt = ByteArray(totalLen)
        // SSTP header (4 bytes)
        pkt[0] = 0x10 // version 1.0
        pkt[1] = 0x01 // C = 1 (control)
        ByteUtils.writeU16BE(pkt, 2, totalLen)
        // Control message header (4 bytes)
        ByteUtils.writeU16BE(pkt, 4, 0x0004) // SSTP_MSG_CALL_CONNECTED
        ByteUtils.writeU16BE(pkt, 6, 0x0001) // Num Attributes = 1
        // Attribute header (4 bytes)
        pkt[8] = 0x00 // Reserved
        pkt[9] = 0x03 // SSTP_ATTRIB_CRYPTO_BINDING
        ByteUtils.writeU16BE(pkt, 10, 104) // Length = 104 bytes (0x0068)
        // Reserved (3 bytes: 12, 13, 14) = 0
        pkt[15] = hashProtocol.toByte()
        // Nonce (32 bytes: 16..47)
        System.arraycopy(nonce32, 0, pkt, 16, 32)
        // Cert Hash (32 bytes: 48..79)
        val certHash32 = hashCertificate(serverCertDer, hashProtocol)
        System.arraycopy(certHash32, 0, pkt, 48, 32)
        // Compound MAC (32 bytes: 80..111) starts zeroed for HMAC calculation
        val cmk = deriveCmk(hlak32, hashProtocol)
        val macAlgo = if (hashProtocol == CERT_HASH_PROTOCOL_SHA256) "HmacSHA256" else "HmacSHA1"
        val mac = Mac.getInstance(macAlgo)
        mac.init(SecretKeySpec(cmk, macAlgo))
        val compoundMac = mac.doFinal(pkt)
        System.arraycopy(compoundMac, 0, pkt, 80, compoundMac.size.coerceAtMost(32))
        return pkt
    }
}
