package ir.amareh.vpn.crypto

import ir.amareh.vpn.protocol.ByteUtils
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Pure-Kotlin MS-CHAPv2 (RFC 2759) and MPPE/HLAK key derivation (RFC 3079 + MS-SSTP §3.2.5.1).
 */
object MsChapV2 {
    private val MAGIC1 = byteArrayOf(
        0x4D, 0x61, 0x67, 0x69, 0x63, 0x20, 0x73, 0x65, 0x72, 0x76,
        0x65, 0x72, 0x20, 0x74, 0x6F, 0x20, 0x63, 0x6C, 0x69, 0x65,
        0x6E, 0x74, 0x20, 0x73, 0x69, 0x67, 0x6E, 0x69, 0x6E, 0x67,
        0x20, 0x63, 0x6F, 0x6E, 0x73, 0x74, 0x61, 0x6E, 0x74
    )

    private val MAGIC2 = byteArrayOf(
        0x50, 0x61, 0x64, 0x20, 0x74, 0x6F, 0x20, 0x6D, 0x61, 0x6B,
        0x65, 0x20, 0x69, 0x74, 0x20, 0x64, 0x6F, 0x20, 0x6D, 0x6F,
        0x72, 0x65, 0x20, 0x74, 0x68, 0x61, 0x6E, 0x20, 0x6F, 0x6E,
        0x65, 0x20, 0x69, 0x74, 0x65, 0x72, 0x61, 0x74, 0x69, 0x6F,
        0x6E
    )

    // RFC 3079 Section 3.3 constants
    private val MPPE_MAGIC1 = "This is the MPPE Master Key".toByteArray(StandardCharsets.US_ASCII)
    private val MPPE_MAGIC2_CLIENT_SEND =
        "On the client side, this is the send key; on the server side, it is the receive key."
            .toByteArray(StandardCharsets.US_ASCII)
    private val MPPE_MAGIC3_CLIENT_RECV =
        "On the client side, this is the receive key; on the server side, it is the send key."
            .toByteArray(StandardCharsets.US_ASCII)

    private val SHS_PAD1 = ByteArray(40) { 0x00 }
    private val SHS_PAD2 = ByteArray(40) { 0xF2.toByte() }

    /** RFC 2759 Section 8.2: ChallengeHash() */
    fun challengeHash(peerChallenge16: ByteArray, authChallenge16: ByteArray, userName: ByteArray): ByteArray {
        val sha1 = MessageDigest.getInstance("SHA-1")
        sha1.update(peerChallenge16)
        sha1.update(authChallenge16)
        sha1.update(userName)
        return sha1.digest().copyOf(8)
    }

    /** RFC 2759 Section 8.3: NtPasswordHash() */
    fun ntPasswordHash(password: String): ByteArray {
        val utf16le = password.toByteArray(StandardCharsets.UTF_16LE)
        return Md4.digest(utf16le)
    }

    /** RFC 2759 Section 8.4: HashNtPasswordHash() */
    fun hashNtPasswordHash(passwordHash16: ByteArray): ByteArray = Md4.digest(passwordHash16)

    /** RFC 2759 Section 8.5: ChallengeResponse() */
    fun challengeResponse(challenge8: ByteArray, passwordHash16: ByteArray): ByteArray {
        val zHash = ByteArray(21)
        System.arraycopy(passwordHash16, 0, zHash, 0, 16)
        val out = ByteArray(24)
        for (i in 0..2) {
            val key8 = DesCipher.expandKey7To8(zHash, i * 7)
            val enc = DesCipher.encryptBlock(challenge8, key8)
            System.arraycopy(enc, 0, out, i * 8, 8)
        }
        return out
    }

    /** RFC 2759 Section 8.1: GenerateNTResponse() */
    fun generateNtResponse(
        authChallenge16: ByteArray,
        peerChallenge16: ByteArray,
        userName: ByteArray,
        password: String
    ): NtResult {
        val challenge8 = challengeHash(peerChallenge16, authChallenge16, userName)
        val ntHash = ntPasswordHash(password)
        val ntHashHash = hashNtPasswordHash(ntHash)
        val ntResponse = challengeResponse(challenge8, ntHash)
        return NtResult(challenge8, ntHash, ntHashHash, ntResponse)
    }

    /** RFC 2759 Section 8.7: GenerateAuthenticatorResponse() */
    fun generateAuthenticatorResponse(
        passwordHashHash16: ByteArray,
        ntResponse24: ByteArray,
        peerChallenge16: ByteArray,
        authChallenge16: ByteArray,
        userName: ByteArray
    ): String {
        val sha1 = MessageDigest.getInstance("SHA-1")
        sha1.update(passwordHashHash16)
        sha1.update(ntResponse24)
        sha1.update(MAGIC1)
        val digest1 = sha1.digest()

        val challenge8 = challengeHash(peerChallenge16, authChallenge16, userName)
        sha1.reset()
        sha1.update(digest1)
        sha1.update(challenge8)
        sha1.update(MAGIC2)
        val digest2 = sha1.digest()
        return "S=${ByteUtils.toHex(digest2)}"
    }

    /** Constant-time verification of server's S=... authenticator string. */
    fun verifyAuthenticatorResponse(expected: String, actual: String): Boolean {
        val a = expected.trim().uppercase().toByteArray(StandardCharsets.US_ASCII)
        val b = actual.trim().uppercase().toByteArray(StandardCharsets.US_ASCII)
        return MessageDigest.isEqual(a, b)
    }

    /**
     * RFC 3079 Section 3.3 + [MS-SSTP] §3.2.5.1:
     * Client HLAK = ClientMasterSendKey (16B) || ClientMasterReceiveKey (16B)
     */
    fun deriveHlak(passwordHashHash16: ByteArray, ntResponse24: ByteArray): ByteArray {
        val sha1 = MessageDigest.getInstance("SHA-1")
        sha1.update(passwordHashHash16)
        sha1.update(ntResponse24)
        sha1.update(MPPE_MAGIC1)
        val masterKey = sha1.digest().copyOf(16)

        sha1.reset()
        sha1.update(masterKey)
        sha1.update(SHS_PAD1)
        sha1.update(MPPE_MAGIC2_CLIENT_SEND)
        sha1.update(SHS_PAD2)
        val clientSendKey = sha1.digest().copyOf(16)

        sha1.reset()
        sha1.update(masterKey)
        sha1.update(SHS_PAD1)
        sha1.update(MPPE_MAGIC3_CLIENT_RECV)
        sha1.update(SHS_PAD2)
        val clientRecvKey = sha1.digest().copyOf(16)

        val hlak = ByteArray(32)
        System.arraycopy(clientSendKey, 0, hlak, 0, 16)
        System.arraycopy(clientRecvKey, 0, hlak, 16, 16)
        return hlak
    }

    data class NtResult(
        val challenge8: ByteArray,
        val ntHash: ByteArray,
        val ntHashHash: ByteArray,
        val ntResponse: ByteArray
    )
}
