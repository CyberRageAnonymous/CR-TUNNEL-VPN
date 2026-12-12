package com.cr.tunnel.handler

import android.util.Base64
import com.cr.tunnel.AngApplication
import com.cr.tunnel.AppConfig
import com.cr.tunnel.util.LogUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

object NpvtDecoder {

    private const val MAGIC = "NPVTTBL1"
    private const val LAST_V1_ASSET = "npvs_tlast_v1.bin"
    private val TABLES_ASSETS = arrayOf("npvt_tables.bin", "npvt_tables.bin.gz")
    private val PERM = intArrayOf(0, 5, 10, 15, 4, 9, 14, 3, 8, 13, 2, 7, 12, 1, 6, 11)
    private val SPLIT = Regex("\\s*,\\s*")
    private val WS = Regex("\\s+")

    private var tablesReady = false
    private var nr = 0
    private var xor = IntArray(0)
    private var tyboxes = IntArray(0)
    private var tboxesLast = IntArray(0)
    private var tboxesLastV1 = IntArray(0)
    private var mbl = IntArray(0)

    fun decodeServers(content: String): String? {
        return try {
            val trimmed = content.trim()
            if (!trimmed.startsWith("NPVT1")) return null
            ensureTables()
            if (!tablesReady) return null
            val parts = trimmed.substring(5).trim().split(SPLIT)
            if (parts.size != 3) return null
            val version = String(decryptPart(parts[0]), Charsets.UTF_8).trim()
            if ((version.toIntOrNull() ?: Int.MAX_VALUE) > 1) {
                LogUtil.e(AppConfig.TAG, "Unsupported npvt version: $version")
                return null
            }
            val servers = String(decryptPart(parts[1]), Charsets.UTF_8).trim()
            if (!servers.startsWith("[")) return null
            servers
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to decode npvt config", e)
            null
        }
    }

    private fun decryptPart(part: String): ByteArray {
        val cleaned = part.replace(WS, "")
        val binary = decodeBase64(cleaned) ?: throw IllegalArgumentException("bad base64")
        if (binary.size < 17) throw IllegalArgumentException("truncated payload")
        return decrypt(binary)
    }

    private fun decodeBase64(text: String): ByteArray? {
        return runCatching { Base64.decode(text, Base64.NO_WRAP) }.getOrNull()
            ?: runCatching {
                Base64.decode(text, Base64.NO_WRAP or Base64.URL_SAFE)
            }.getOrNull()
    }

    private fun ensureTables() {
        if (tablesReady) return
        synchronized(this) {
            if (tablesReady) return
            val bytes = loadTables() ?: return
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(8)
            bb.get(magic)
            if (String(magic, Charsets.US_ASCII) != MAGIC) return
            nr = bb.int
            xor = readBlock(bb)
            tyboxes = readBlock(bb)
            tboxesLast = readBlock(bb)
            mbl = readBlock(bb)
            tboxesLastV1 = loadLastV1() ?: IntArray(0)
            tablesReady = true
        }
    }

    private fun loadTables(): ByteArray? {
        var lastError: Exception? = null
        for (name in TABLES_ASSETS) {
            try {
                val raw = AngApplication.application.assets.open(name).use { it.readBytes() }
                if (raw.size < 16) continue
                return if (raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte()) {
                    GZIPInputStream(raw.inputStream()).use { it.readBytes() }
                } else {
                    raw
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        if (lastError != null) {
            LogUtil.e(AppConfig.TAG, "Failed to load npvt tables", lastError)
        }
        return null
    }

    /**
     * The older app-key table generation. It only differs in the last-round box,
     * so the rest of the white-box tables is shared.
     */
    private fun loadLastV1(): IntArray? = try {
        val raw = AngApplication.application.assets.open(LAST_V1_ASSET).use { it.readBytes() }
        if (raw.size != 4096) null else IntArray(4096) { raw[it].toInt() and 255 }
    } catch (e: Exception) {
        null
    }

    private fun readBlock(bb: ByteBuffer): IntArray {
        val n = bb.int
        val data = IntArray(n)
        for (i in 0 until n) data[i] = bb.int
        return data
    }

    private fun xorAt(r: Int, a: Int, b: Int, c: Int): Int = xor[((r * 96 + a) * 16 + b) * 16 + c]
    private fun tyAt(r: Int, b: Int, c: Int): Int = tyboxes[(r * 16 + b) * 256 + c]
    private fun tbAt(last: IntArray, b: Int, c: Int): Int = last[b * 256 + c]
    private fun mblAt(r: Int, b: Int, c: Int): Int = mbl[(r * 16 + b) * 256 + c]

    private fun shiftRows(b: IntArray) {
        val copy = b.copyOf()
        for (i in 0 until 16) b[i] = copy[PERM[i]]
    }

    private fun encryptBlock(input: IntArray, last: IntArray = tboxesLast): IntArray {
        val b = input.copyOf()
        val lastRound = nr - 1
        for (round in 0 until lastRound) {
            shiftRows(b)
            for (i11 in 0 until 4) {
                val i13 = i11 * 4
                val i14 = i13 + 1
                val i15 = i13 + 2
                val i16 = i13 + 3
                val iC = tyAt(round, i13, b[i13] and 255)
                val iC2 = tyAt(round, i14, b[i14] and 255)
                val iC3 = tyAt(round, i15, b[i15] and 255)
                val iC4 = tyAt(round, i16, b[i16] and 255)
                for (i17 in 0 until 4) {
                    val i18 = i11 * 24 + i17 * 6
                    val i19 = i17 * 8
                    val i20 = 28 - i19
                    val i22 = 24 - i19
                    val b10 = xorAt(round, i18, (iC ushr i20) and 15, (iC2 ushr i20) and 15)
                    val b11 = xorAt(round, i18 + 1, (iC3 ushr i20) and 15, (iC4 ushr i20) and 15)
                    val idx2 = xorAt(round, i18 + 2, (iC ushr i22) and 15, (iC2 ushr i22) and 15) and 255
                    val idx3 = xorAt(round, i18 + 3, (iC3 ushr i22) and 15, (iC4 ushr i22) and 15) and 255
                    val val5 = xorAt(round, i18 + 5, idx2, idx3)
                    val val4 = xorAt(round, i18 + 4, b10 and 255, b11 and 255)
                    b[i13 + i17] = (val5 or (val4 shl 4)) and 255
                }
                val iC5 = mblAt(round, i13, b[i13] and 255)
                val iC6 = mblAt(round, i14, b[i14] and 255)
                val iC7 = mblAt(round, i15, b[i15] and 255)
                val iC8 = mblAt(round, i16, b[i16] and 255)
                for (i27 in 0 until 4) {
                    val i28 = i11 * 24 + i27 * 6
                    val i29 = i27 * 8
                    val i30 = 28 - i29
                    val i31 = 24 - i29
                    val e0 = xorAt(round, i28, (iC5 ushr i30) and 15, (iC6 ushr i30) and 15) and 255
                    val e1 = xorAt(round, i28 + 1, (iC7 ushr i30) and 15, (iC8 ushr i30) and 15) and 255
                    val e2 = xorAt(round, i28 + 2, (iC5 ushr i31) and 15, (iC6 ushr i31) and 15) and 255
                    val e3 = xorAt(round, i28 + 3, (iC7 ushr i31) and 15, (iC8 ushr i31) and 15) and 255
                    val v4 = xorAt(round, i28 + 4, e0, e1) and 255
                    val v5 = xorAt(round, i28 + 5, e2, e3)
                    b[i13 + i27] = ((v4 shl 4) or v5) and 255
                }
            }
        }
        shiftRows(b)
        val out = IntArray(16)
        for (i in 0 until 16) out[i] = tbAt(last, i, b[i] and 255) and 255
        return out
    }

    private fun decrypt(input: ByteArray, last: IntArray = tboxesLast): ByteArray {
        require(input.size >= 17) { "truncated payload" }
        return ctr(input.copyOfRange(0, 16), input.copyOfRange(16, input.size), last)
    }

    private fun ctr(nonce: ByteArray, data: ByteArray, last: IntArray): ByteArray {
        require(nonce.size == 16) { "bad nonce" }
        val counter = nonce.copyOf()
        val out = ByteArray(data.size)
        val ks = ByteArray(16)
        for (i in data.indices) {
            if (i and 15 == 0) {
                val block = IntArray(16) { counter[it].toInt() and 255 }
                val stream = encryptBlock(block, last)
                for (j in 0 until 16) ks[j] = stream[j].toByte()
                var idx = 15
                while (idx > -1) {
                    val next = (counter[idx].toInt() and 255) + 1
                    counter[idx] = next.toByte()
                    idx = if (next and 255 == 0) idx - 1 else -1
                }
            }
            out[i] = (ks[i and 15].toInt() xor data[i].toInt()).toByte()
        }
        return out
    }

    /**
     * Key derivation keys for Gen-1 NPVS files that were exported with the app
     * key. Both last-round table generations are tried, as older exports used
     * the other one.
     */
    fun appKeyKdks(salt: ByteArray): List<ByteArray> {
        ensureTables()
        if (!tablesReady) return emptyList()
        val nonce = ByteArray(16)
        System.arraycopy(salt, 0, nonce, 0, minOf(16, salt.size))
        val prefix = "npvtunnel/appkey/v1 ".toByteArray(Charsets.UTF_8)
        val variants = if (tboxesLastV1.isNotEmpty()) listOf(tboxesLast, tboxesLastV1) else listOf(tboxesLast)
        val result = ArrayList<ByteArray>(variants.size)
        for (last in variants) {
            val stream = ctr(nonce, ByteArray(16), last)
            result.add(MessageDigest.getInstance("SHA-256").digest(prefix + stream))
        }
        return result
    }
}
