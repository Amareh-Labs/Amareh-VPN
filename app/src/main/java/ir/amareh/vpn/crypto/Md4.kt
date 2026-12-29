package ir.amareh.vpn.crypto

/**
 * Pure-Kotlin RFC 1320 MD4 message digest.
 * Required by MS-CHAPv2 (RFC 2759) for NT-PasswordHash and PasswordHashHash.
 * Avoids any dependency on Android/OpenSSL legacy MD4 providers.
 */
object Md4 {
    fun digest(input: ByteArray): ByteArray {
        val bitLen = input.size.toLong() * 8L
        val mod = input.size % 64
        val padLen = if (mod < 56) 56 - mod else 120 - mod
        val padded = ByteArray(input.size + padLen + 8)
        System.arraycopy(input, 0, padded, 0, input.size)
        padded[input.size] = 0x80.toByte()

        // 64-bit little-endian bit length
        for (i in 0..7) {
            padded[padded.size - 8 + i] = ((bitLen ushr (i * 8)) and 0xFFL).toByte()
        }

        var a = 0x67452301
        var b = 0xEFCDAB89.toInt()
        var c = 0x98BADCFE.toInt()
        var d = 0x10325476

        val x = IntArray(16)
        var offset = 0
        while (offset < padded.size) {
            for (i in 0..15) {
                val j = offset + i * 4
                x[i] = (padded[j].toInt() and 0xFF) or
                    ((padded[j + 1].toInt() and 0xFF) shl 8) or
                    ((padded[j + 2].toInt() and 0xFF) shl 16) or
                    ((padded[j + 3].toInt() and 0xFF) shl 24)
            }

            val aa = a
            val bb = b
            val cc = c
            val dd = d

            // Round 1
            a = ff(a, b, c, d, x[0], 3)
            d = ff(d, a, b, c, x[1], 7)
            c = ff(c, d, a, b, x[2], 11)
            b = ff(b, c, d, a, x[3], 19)
            a = ff(a, b, c, d, x[4], 3)
            d = ff(d, a, b, c, x[5], 7)
            c = ff(c, d, a, b, x[6], 11)
            b = ff(b, c, d, a, x[7], 19)
            a = ff(a, b, c, d, x[8], 3)
            d = ff(d, a, b, c, x[9], 7)
            c = ff(c, d, a, b, x[10], 11)
            b = ff(b, c, d, a, x[11], 19)
            a = ff(a, b, c, d, x[12], 3)
            d = ff(d, a, b, c, x[13], 7)
            c = ff(c, d, a, b, x[14], 11)
            b = ff(b, c, d, a, x[15], 19)

            // Round 2
            a = gg(a, b, c, d, x[0], 3)
            d = gg(d, a, b, c, x[4], 5)
            c = gg(c, d, a, b, x[8], 9)
            b = gg(b, c, d, a, x[12], 13)
            a = gg(a, b, c, d, x[1], 3)
            d = gg(d, a, b, c, x[5], 5)
            c = gg(c, d, a, b, x[9], 9)
            b = gg(b, c, d, a, x[13], 13)
            a = gg(a, b, c, d, x[2], 3)
            d = gg(d, a, b, c, x[6], 5)
            c = gg(c, d, a, b, x[10], 9)
            b = gg(b, c, d, a, x[14], 13)
            a = gg(a, b, c, d, x[3], 3)
            d = gg(d, a, b, c, x[7], 5)
            c = gg(c, d, a, b, x[11], 9)
            b = gg(b, c, d, a, x[15], 13)

            // Round 3
            a = hh(a, b, c, d, x[0], 3)
            d = hh(d, a, b, c, x[8], 9)
            c = hh(c, d, a, b, x[4], 11)
            b = hh(b, c, d, a, x[12], 15)
            a = hh(a, b, c, d, x[2], 3)
            d = hh(d, a, b, c, x[10], 9)
            c = hh(c, d, a, b, x[6], 11)
            b = hh(b, c, d, a, x[14], 15)
            a = hh(a, b, c, d, x[1], 3)
            d = hh(d, a, b, c, x[9], 9)
            c = hh(c, d, a, b, x[5], 11)
            b = hh(b, c, d, a, x[13], 15)
            a = hh(a, b, c, d, x[3], 3)
            d = hh(d, a, b, c, x[11], 9)
            c = hh(c, d, a, b, x[7], 11)
            b = hh(b, c, d, a, x[15], 15)

            a += aa
            b += bb
            c += cc
            d += dd
            offset += 64
        }

        val out = ByteArray(16)
        writeIntLE(out, 0, a)
        writeIntLE(out, 4, b)
        writeIntLE(out, 8, c)
        writeIntLE(out, 12, d)
        return out
    }

    private fun rotl(x: Int, n: Int): Int = (x shl n) or (x ushr (32 - n))

    private fun ff(a: Int, b: Int, c: Int, d: Int, x: Int, s: Int): Int =
        rotl(a + ((b and c) or (b.inv() and d)) + x, s)

    private fun gg(a: Int, b: Int, c: Int, d: Int, x: Int, s: Int): Int =
        rotl(a + ((b and c) or (b and d) or (c and d)) + x + 0x5A827999, s)

    private fun hh(a: Int, b: Int, c: Int, d: Int, x: Int, s: Int): Int =
        rotl(a + (b xor c xor d) + x + 0x6ED9EBA1, s)

    private fun writeIntLE(out: ByteArray, offset: Int, v: Int) {
        out[offset] = (v and 0xFF).toByte()
        out[offset + 1] = ((v ushr 8) and 0xFF).toByte()
        out[offset + 2] = ((v ushr 16) and 0xFF).toByte()
        out[offset + 3] = ((v ushr 24) and 0xFF).toByte()
    }
}
