package com.cr.tunnel.util

import java.math.BigInteger
import java.security.SecureRandom

/**
 * The X25519 key agreement WARP uses for its WireGuard device keys, in plain Kotlin.
 *
 * Android only gained XDH support in API 33 and the app runs on much older releases, so
 * the few keys a WARP registration needs are computed here. The ladder follows RFC 7748.
 */
object X25519 {

    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val A24: BigInteger = BigInteger.valueOf(121665)
    private val BASE_POINT: ByteArray = ByteArray(32).also { it[0] = 9 }

    fun generatePrivateKey(random: SecureRandom = SecureRandom()): ByteArray {
        val key = ByteArray(32)
        random.nextBytes(key)
        return clamp(key)
    }

    fun publicKey(privateKey: ByteArray): ByteArray {
        require(privateKey.size == 32) { "X25519 private key must be 32 bytes" }
        val scalar = BigInteger(1, clamp(privateKey).reversedArray())
        val x1 = decodeUCoordinate(BASE_POINT)
        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = x1
        var z3 = BigInteger.ONE
        var swap = 0

        for (bit in 254 downTo 0) {
            val kt = if (scalar.testBit(bit)) 1 else 0
            swap = swap xor kt
            if (swap == 1) {
                var tmp = x2; x2 = x3; x3 = tmp
                tmp = z2; z2 = z3; z3 = tmp
            }
            swap = kt

            val a = x2.add(z2).mod(P)
            val aa = a.multiply(a).mod(P)
            val b = x2.subtract(z2).mod(P)
            val bb = b.multiply(b).mod(P)
            val e = aa.subtract(bb)
            val c = x3.add(z3).mod(P)
            val d = x3.subtract(z3).mod(P)
            val da = d.multiply(a).mod(P)
            val cb = c.multiply(b).mod(P)

            x3 = da.add(cb).mod(P).pow(2).mod(P)
            z3 = x1.multiply(da.subtract(cb).mod(P).pow(2)).mod(P)
            x2 = aa.multiply(bb).mod(P)
            z2 = e.multiply(aa.add(A24.multiply(e)).mod(P)).mod(P)
        }

        if (swap == 1) {
            var tmp = x2; x2 = x3; x3 = tmp
            tmp = z2; z2 = z3; z3 = tmp
        }

        return encodeUCoordinate(x2.multiply(z2.modInverse(P)).mod(P))
    }

    private fun clamp(key: ByteArray): ByteArray {
        val clamped = key.copyOf()
        clamped[0] = (clamped[0].toInt() and 248).toByte()
        clamped[31] = ((clamped[31].toInt() and 127) or 64).toByte()
        return clamped
    }

    private fun decodeUCoordinate(bytes: ByteArray): BigInteger {
        val value = bytes.copyOf()
        value[31] = (value[31].toInt() and 127).toByte()
        return BigInteger(1, value.reversedArray())
    }

    private fun encodeUCoordinate(value: BigInteger): ByteArray {
        var remaining = value.mod(P)
        val out = ByteArray(32)
        val mask = BigInteger.valueOf(0xff)
        for (index in out.indices) {
            out[index] = remaining.and(mask).toByte()
            remaining = remaining.shiftRight(8)
        }
        return out
    }
}
