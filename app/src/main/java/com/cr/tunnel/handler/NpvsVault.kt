package com.cr.tunnel.handler

import android.util.Base64
import com.cr.tunnel.AngApplication
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.math.BigInteger
import java.net.URLEncoder
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.zip.GZIPInputStream
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** An NPVS file that is sealed with a creator password. */
class NpvsPasswordException(val wrong: Boolean) : IllegalArgumentException(
    if (wrong) "wrong password for this .npvs file" else "this .npvs file is password protected"
)

/**
 * Reads NapsternetV `.npvs` files. Three shapes are accepted:
 *
 *  * `NPVO1` open text, with optional `npvs1:` value encoding;
 *  * the binary v0/v1 envelope (Gen-1);
 *  * the compact v5 envelope (Gen-2).
 *
 * The output is a list of ordinary share links, so the existing import path
 * keeps handling profiles, names and transports without a second code path.
 */
object NpvsVault {

    private const val MAX_BYTES = 8 * 1024 * 1024
    private const val BINARY_HEADER = "NPVS"
    private const val OPEN_HEADER = "NPVO1"
    private val SENTINEL_VALUE = Regex("npvs1:([A-Za-z0-9+/=_-]+)")
    private val WS = Regex("\\s+")
    private val LINK_SCHEMES = arrayOf(
        "vless://", "vmess://", "trojan://", "ss://",
        "hysteria2://", "hy2://", "tuic://", "wireguard://"
    )

    private var gen2: Gen2Tables? = null

    data class Decoded(val links: List<String>, val version: Int)

    fun isBinary(bytes: ByteArray?): Boolean =
        bytes != null && bytes.size >= 4 &&
            String(bytes, 0, 4, Charsets.US_ASCII) == BINARY_HEADER

    fun isOpenText(text: String?): Boolean {
        val t = text?.trimStart('\uFEFF', ' ', '\n', '\r', '\t') ?: return false
        if (!t.startsWith(OPEN_HEADER)) return false
        val next = t.getOrNull(OPEN_HEADER.length) ?: return true
        return next == '\n' || next == '\r' || next == ' ' || next == '\t' ||
            next == '{' || next == '['
    }

    fun looksLikeText(text: String?): Boolean {
        if (isOpenText(text)) return true
        val clean = text?.trim()?.filterNot { it.isWhitespace() } ?: return false
        return clean.startsWith("TlBWUw") || clean.startsWith("TlBWTz")
    }

    /**
     * True when this file needs a creator password. The full decode is attempted
     * so an AppKey file does not ask for a password it does not need.
     */
    fun needsPassword(bytes: ByteArray): Boolean = try {
        val binary = if (isBinary(bytes)) bytes else base64Binary(bytes)
        if (binary == null) {
            false
        } else {
            decode(binary, null)
            false
        }
    } catch (e: NpvsPasswordException) {
        true
    } catch (e: Exception) {
        false
    }

    fun decode(bytes: ByteArray, password: String? = null): Decoded {
        require(bytes.size in 9..MAX_BYTES) { "truncated .npvs file" }
        if (isBinary(bytes)) {
            return when (bytes[4].toInt() and 255) {
                5 -> decodeV5(bytes, password)
                0, 1 -> decodeLegacy(bytes, password)
                else -> throw IllegalArgumentException(
                    "unsupported .npvs version ${bytes[4].toInt() and 255}"
                )
            }
        }
        val text = String(bytes, Charsets.UTF_8).trimStart('\uFEFF')
        if (isOpenText(text)) return decodeOpen(text)
        throw IllegalArgumentException("not an .npvs file")
    }

    /** Decodes text input: an open export, or base64 of a binary export. */
    fun decodeText(text: String, password: String? = null): Decoded? {
        val trimmed = text.trimStart('\uFEFF').trim()
        if (isOpenText(trimmed)) return decodeOpen(trimmed)
        val clean = trimmed.filterNot { it.isWhitespace() }
        if (clean.startsWith("TlBWUw") || clean.startsWith("TlBWTz")) {
            val bytes = decodeLoose(clean) ?: return null
            return decode(bytes, password)
        }
        return null
    }

    // ------------------------------------------------------------- open export

    private fun decodeOpen(text: String): Decoded {
        val body = text.trimStart('\uFEFF').trim().removePrefix(OPEN_HEADER).trim()
        if (body.isEmpty()) throw IllegalArgumentException("the .npvs file is empty")
        val root = runCatching { JsonParser.parseString(body) }.getOrNull()
            ?: throw IllegalArgumentException("the .npvs file is not valid JSON")
        val links = configsToLinks(decodeSentinels(root))
        if (links.isEmpty()) throw IllegalArgumentException("the .npvs file holds no supported configs")
        return Decoded(links, 0)
    }

    // ------------------------------------------------------------- Gen-1 / v0-v1

    private fun decodeLegacy(bytes: ByteArray, password: String?): Decoded {
        val headerLength = u32(bytes, 5)
        require(headerLength >= 2) { "truncated .npvs header" }
        val headerBytes = cut(bytes, 9, headerLength)
        val headerText = String(headerBytes, Charsets.UTF_8)
        val header = runCatching { JsonParser.parseString(headerText) }.getOrNull() as? JsonObject
            ?: throw IllegalArgumentException("the .npvs header is not valid JSON")
        val bodyOffset = 9 + headerLength
        val nonce = cut(bytes, bodyOffset, 12)
        val bodyLength = u32(bytes, bodyOffset + 12)
        val sealed = cut(bytes, bodyOffset + 16, bodyLength)
        val dek = legacyKey(header, password)
        val plain = open(dek, nonce, sealed, headerBytes)
        val text = String(plain, Charsets.UTF_8).trim()
        val root = runCatching { JsonParser.parseString(text) }.getOrNull()
            ?: throw IllegalArgumentException("the .npvs body is not valid JSON")
        val links = configsToLinks(decodeSentinels(root))
        if (links.isEmpty()) throw IllegalArgumentException("the .npvs file holds no supported configs")
        return Decoded(links, bytes[4].toInt() and 255)
    }

    private fun legacyKey(header: JsonObject, password: String?): ByteArray {
        val appKey = header.getAsJsonObject("appKey")
        if (appKey != null) {
            val kdf = appKey.text("kdf")
            require(kdf.isEmpty() || kdf == "wbaes-ctr-sha256") {
                "unsupported .npvs app-key method"
            }
            val salt = decodeLoose(appKey.text("salt"))
            val wrap = decodeLoose(appKey.text("wrap"))
            if (salt != null && wrap != null && salt.size >= 16 && wrap.size >= 60) {
                for (kdk in NpvtDecoder.appKeyKdks(salt)) {
                    try {
                        return open(kdk, wrap.copyOfRange(0, 12), wrap.copyOfRange(12, wrap.size), salt)
                    } catch (_: IllegalArgumentException) {
                    }
                }
            }
        }
        val passphrase = header.getAsJsonObject("passphrase")
        if (passphrase != null) {
            val kdf = passphrase.text("kdf")
            require(kdf.isEmpty() || kdf == "pbkdf2-hmac-sha256") {
                "unsupported .npvs passphrase method"
            }
            if (password.isNullOrEmpty()) throw NpvsPasswordException(false)
            val salt = decodeLoose(passphrase.text("salt"))
                ?: throw IllegalArgumentException("the .npvs salt is missing")
            val wrap = decodeLoose(passphrase.text("wrap"))
                ?: throw IllegalArgumentException("the .npvs key is missing")
            val iterations = passphrase.number("iters") ?: 600_000
            require(iterations in 1..2_000_000) { "unsupported .npvs work factor" }
            val kdk = pbkdf2(password, salt, iterations)
            try {
                return open(kdk, wrap.copyOfRange(0, 12), wrap.copyOfRange(12, wrap.size), salt)
            } catch (_: IllegalArgumentException) {
                throw NpvsPasswordException(true)
            }
        }
        throw IllegalArgumentException("this .npvs file needs its owner's device key")
    }

    // ------------------------------------------------------------- Gen-2 / v5

    private fun decodeV5(bytes: ByteArray, password: String?): Decoded {
        require((bytes[4].toInt() and 255) == 5) { "not an NPVS v5 file" }
        val headerLength = u32(bytes, 5)
        require(headerLength >= 135) { "truncated .npvs header" }
        val h = cut(bytes, 9, headerLength)
        require((h[0].toInt() and 255) == 1) { "unsupported .npvs header" }
        val method = h[50].toInt() and 255
        val recipients = u16(h, 51)
        require(recipients <= 1024) { "too many .npvs recipients" }
        var off = 53 + recipients * 125
        val salt: ByteArray
        val wrap: ByteArray
        val iterations: Int
        when (method) {
            1 -> {
                iterations = u32(h, off)
                require(iterations in 1..2_000_000) { "unsupported .npvs work factor" }
                salt = cut(h, off + 4, 16)
                wrap = cut(h, off + 20, 60)
                off += 80
            }

            2 -> {
                salt = cut(h, off + 2, 16)
                wrap = cut(h, off + 18, 60)
                off += 78
                iterations = 0
            }

            0 -> throw IllegalArgumentException("this .npvs file is bound to its owner's device key")
            else -> throw IllegalArgumentException("unsupported .npvs unlock method $method")
        }
        val metaLength = u32(h, off)
        require(off + 4L + metaLength <= h.size.toLong()) { "invalid .npvs metadata length" }

        val bodyOffset = 9 + headerLength
        val nonce = cut(bytes, bodyOffset, 12)
        val bodyLength = u32(bytes, bodyOffset + 12)
        val body = cut(bytes, bodyOffset + 16, bodyLength)
        require(bodyOffset + 16L + bodyLength + 64 == bytes.size.toLong()) {
            "invalid .npvs body length"
        }
        verifyEnvelope(bytes, cut(h, 17, 33))

        if (method == 1 && password.isNullOrEmpty()) throw NpvsPasswordException(false)
        val kdk = if (method == 2) {
            val a16 = gen2Tables().encryptBlock(IntArray(16) { salt[it].toInt() and 255 })
                .map { it.toByte() }.toByteArray()
            sha256("npvtunnel/appkey/v2 ".toByteArray(Charsets.UTF_8) + a16 + cut(h, 1, 16))
        } else {
            pbkdf2(password!!, salt, iterations)
        }
        val dek = try {
            open(kdk, wrap.copyOfRange(0, 12), wrap.copyOfRange(12, 60), salt)
        } catch (e: IllegalArgumentException) {
            if (method == 1) throw NpvsPasswordException(true) else throw e
        }

        require(body.size >= 38 && body[0] == 78.toByte() && body[1] == 80.toByte() &&
            body[2] == 70.toByte() && body[3] == 1.toByte()) {
            "invalid .npvs body"
        }
        val contentId = cut(body, 4, 32)
        val count = u16(body, 36)
        require(count in 1..8192) { "invalid .npvs field count" }
        val fields = HashMap<Int, ByteArray>()
        var p = 38
        repeat(count) {
            require(p + 6 <= body.size) { "truncated .npvs field" }
            val seq = u16(body, p)
            val length = u16(body, p + 4)
            p += 6
            require(seq !in fields && length >= 16) { "unsupported .npvs field" }
            val cipher = cut(body, p, length)
            p += length
            val key = hkdf(
                dek, contentId,
                "NPV-fields-v1/field/".toByteArray(Charsets.UTF_8) + be16(seq)
            )
            fields[seq] = open(
                key, ByteArray(12), cipher,
                "NPV-fields-v1/record/".toByteArray(Charsets.UTF_8) + contentId + be16(seq) + be32(length - 16)
            )
        }
        val spec = parseObject(
            fields[65535] ?: throw IllegalArgumentException("the .npvs config table is missing")
        )
        val configs = spec.getAsJsonArray("configs")
            ?: throw IllegalArgumentException("the .npvs configs are missing")
        require(configs.size() in 1..5000) { "invalid .npvs config count" }
        val servers = JsonArray()
        for (element in configs) {
            val server = substitute(element, fields, 0) as? JsonObject ?: continue
            if (server.get("v2rayProfile")?.isJsonObject != true || server.has("lockConfig")) {
                continue
            }
            val copy = server.deepCopy()
            copy.addProperty("type", "V2RAY")
            servers.add(copy)
        }
        val links = configsToLinks(servers)
        if (links.isEmpty()) throw IllegalArgumentException("the .npvs file holds no supported configs")
        return Decoded(links, 5)
    }

    private fun substitute(value: JsonElement, fields: Map<Int, ByteArray>, depth: Int): JsonElement {
        require(depth <= 48) { ".npvs config is nested too deeply" }
        return when (value) {
            is JsonObject -> JsonObject().apply {
                for ((key, child) in value.entrySet()) add(key, substitute(child, fields, depth + 1))
            }

            is JsonArray -> JsonArray().apply {
                for (child in value) add(substitute(child, fields, depth + 1))
            }

            is JsonPrimitive -> {
                if (value.isString) {
                    JsonPrimitive(decodeSentinels(value.asString))
                } else {
                    val seq = runCatching { value.asInt }.getOrNull()
                    val raw = seq?.let { fields[it] }
                    if (raw == null) value else JsonPrimitive(decodeSentinels(fieldText(raw)))
                }
            }

            else -> value
        }
    }

    private fun fieldText(raw: ByteArray): String {
        val text = String(raw, Charsets.UTF_8).trim()
        if (text.length >= 2 && text.startsWith("\"") && text.endsWith("\"")) {
            return runCatching { JsonParser.parseString(text).asString }
                .getOrElse { text.substring(1, text.length - 1) }
        }
        return text
    }

    // ------------------------------------------------------------- config to link

    private fun configsToLinks(root: JsonElement): List<String> {
        val configs: List<JsonElement> = when (root) {
            is JsonArray -> root.toList()
            is JsonObject -> root.getAsJsonArray("configs")?.toList() ?: listOf(root)
            else -> emptyList()
        }
        val links = LinkedHashSet<String>()
        for (element in configs) {
            val config = element as? JsonObject ?: continue
            val profile = config.getAsJsonObject("v2rayProfile") ?: continue
            val link = profileLink(config, profile) ?: continue
            links.add(link)
        }
        // Some exports store ready-made share links instead of profile objects.
        collectLinks(root, links)
        return links.toList()
    }

    private fun collectLinks(element: JsonElement, links: MutableSet<String>) {
        when (element) {
            is JsonPrimitive -> if (element.isString) {
                val text = element.asString.trim()
                if (LINK_SCHEMES.any { text.startsWith(it, ignoreCase = true) }) links.add(text)
            }

            is JsonObject -> for ((_, child) in element.entrySet()) collectLinks(child, links)
            is JsonArray -> for (child in element) collectLinks(child, links)
            else -> Unit
        }
    }

    private fun profileLink(config: JsonObject, profile: JsonObject): String? {
        val address = config.text("address")
        var host = profile.text("server")
        var port = profile.number("serverPort") ?: profile.number("port")
        if (host.isBlank() || port == null || port !in 1..65535) {
            val (addressHost, addressPort) = splitHostPort(address)
            if (host.isBlank()) host = addressHost
            if (port == null || port !in 1..65535) port = addressPort
        }
        val resolvedPort = port
        if (host.isBlank() || resolvedPort == null || resolvedPort !in 1..65535) return null
        host = host.removeSurrounding("[", "]")
        val name = profile.text("remarks").ifEmpty { config.text("name") }.ifEmpty { "NPVS" }
        return when (profile.number("configType")) {
            1 -> vmessLink(host, resolvedPort, name, profile)
            3 -> shadowsocksLink(host, resolvedPort, name, profile)
            5 -> vlessLink(host, resolvedPort, name, profile)
            6 -> trojanLink(host, resolvedPort, name, profile)
            else -> null
        }
    }

    private fun vlessLink(host: String, port: Int, name: String, profile: JsonObject): String? {
        val user = profile.text("password")
        if (user.isBlank()) return null
        val network = profile.text("network").ifEmpty { "tcp" }
        val security = profile.text("security").ifEmpty { "none" }.let { if (it == "xtls") "tls" else it }
        val query = Query()
        query.put("type", network)
        query.put("security", security)
        query.put("encryption", profile.text("method").ifEmpty { "none" })
        when (network) {
            "ws", "httpupgrade", "xhttp", "splithttp" -> {
                query.put("host", profile.text("host"))
                query.put("path", profile.text("path"))
                if (network == "xhttp" || network == "splithttp") {
                    query.put("mode", profile.text("xhttpMode").ifEmpty { profile.text("mode") })
                    query.put("extra", profile.text("xhttpExtra"))
                }
            }

            "grpc" -> {
                query.put("serviceName", profile.text("serviceName").ifEmpty { profile.text("path") })
                query.put("mode", profile.text("mode").ifEmpty { profile.text("xhttpMode") })
                query.put("authority", profile.text("authority"))
            }

            "kcp" -> {
                query.put("headerType", profile.text("headerType"))
                query.put("seed", profile.text("seed"))
            }

            else -> {
                val header = profile.text("headerType")
                if (header.isNotEmpty() && header != "none") {
                    query.put("headerType", header)
                    query.put("host", profile.text("host"))
                    query.put("path", profile.text("path"))
                }
            }
        }
        if (security == "tls") {
            query.put("sni", profile.text("sni"))
            query.put("fp", profile.text("fingerPrint"))
            query.put("alpn", profile.text("alpn"))
            if (profile.truthy("tlsAllowInsecure") || profile.truthy("insecure")) {
                query.put("allowInsecure", "1")
            }
        } else if (security == "reality") {
            query.put("sni", profile.text("sni"))
            query.put("fp", profile.text("fingerPrint"))
            query.put("pbk", profile.text("publicKey"))
            query.put("sid", profile.text("shortId"))
            query.put("spx", profile.text("spiderX"))
        }
        query.put("flow", profile.text("flow"))
        return "vless://${encode(user)}@${hostPort(host, port)}?${query.build()}#${encode(name)}"
    }

    private fun trojanLink(host: String, port: Int, name: String, profile: JsonObject): String? {
        val password = profile.text("password")
        if (password.isBlank()) return null
        val network = profile.text("network").ifEmpty { "tcp" }
        val security = profile.text("security").ifEmpty { "tls" }.let { if (it == "xtls") "tls" else it }
        val query = Query()
        query.put("type", network)
        query.put("security", security)
        when (network) {
            "ws", "httpupgrade", "xhttp", "splithttp" -> {
                query.put("host", profile.text("host"))
                query.put("path", profile.text("path"))
            }

            "grpc" -> {
                query.put("serviceName", profile.text("serviceName").ifEmpty { profile.text("path") })
                query.put("mode", profile.text("mode").ifEmpty { "gun" })
                query.put("authority", profile.text("authority"))
            }
        }
        if (security == "tls") {
            query.put("sni", profile.text("sni"))
            query.put("fp", profile.text("fingerPrint"))
            query.put("alpn", profile.text("alpn"))
            if (profile.truthy("tlsAllowInsecure") || profile.truthy("insecure")) {
                query.put("allowInsecure", "1")
            }
        }
        query.put("flow", profile.text("flow"))
        return "trojan://${encode(password)}@${hostPort(host, port)}?${query.build()}#${encode(name)}"
    }

    private fun vmessLink(host: String, port: Int, name: String, profile: JsonObject): String? {
        val id = profile.text("password")
        if (id.isBlank()) return null
        val network = profile.text("network").ifEmpty { "tcp" }
        val security = profile.text("security")
        var headerType = profile.text("headerType").ifEmpty { "none" }
        var hostHeader = profile.text("host")
        var path = profile.text("path")
        when (network) {
            "kcp" -> path = profile.text("seed").ifEmpty { path }
            "grpc" -> {
                headerType = profile.text("mode").ifEmpty { "gun" }
                path = profile.text("serviceName").ifEmpty { path }
                hostHeader = profile.text("authority").ifEmpty { hostHeader }
            }
        }
        val obj = JsonObject()
        obj.addProperty("v", "2")
        obj.addProperty("ps", name)
        obj.addProperty("add", host)
        obj.addProperty("port", port.toString())
        obj.addProperty("id", id)
        obj.addProperty("aid", profile.number("alterId")?.toString() ?: "0")
        obj.addProperty("scy", profile.text("method").ifEmpty { "auto" })
        obj.addProperty("net", network)
        obj.addProperty("type", headerType)
        obj.addProperty("host", hostHeader)
        obj.addProperty("path", path)
        obj.addProperty("tls", if (security == "tls" || security == "reality") "tls" else "")
        obj.addProperty("sni", profile.text("sni"))
        obj.addProperty("fp", profile.text("fingerPrint"))
        obj.addProperty("alpn", profile.text("alpn"))
        obj.addProperty(
            "insecure",
            if (security == "tls") {
                if (profile.truthy("tlsAllowInsecure") || profile.truthy("insecure")) "1" else "0"
            } else {
                ""
            }
        )
        val json = obj.toString().toByteArray(Charsets.UTF_8)
        return "vmess://" + Base64.encodeToString(json, Base64.NO_WRAP)
    }

    private fun shadowsocksLink(host: String, port: Int, name: String, profile: JsonObject): String? {
        val method = profile.text("method").ifEmpty { "aes-256-gcm" }
        val password = profile.text("password")
        if (method.isBlank() || password.isBlank()) return null
        val userInfo = Base64.encodeToString(
            "$method:$password".toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
        )
        return "ss://$userInfo@${hostPort(host, port)}#${encode(name)}"
    }

    private fun hostPort(host: String, port: Int): String =
        if (host.contains(':') && !host.startsWith("[")) "[$host]:$port" else "$host:$port"

    private fun splitHostPort(value: String): Pair<String, Int> {
        val text = value.trim()
        if (text.startsWith("[")) {
            val end = text.indexOf(']')
            if (end > 0) {
                val host = text.substring(1, end)
                val port = text.substringAfter("]:", "").toIntOrNull() ?: 0
                return host to port
            }
        }
        val host = text.substringBeforeLast(':', text)
        val port = text.substringAfterLast(':', "").toIntOrNull() ?: 0
        return host to port
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private class Query {
        private val values = LinkedHashMap<String, String>()

        fun put(key: String, value: String) {
            if (value.isNotBlank()) values[key] = value
        }

        fun build(): String = values.entries.joinToString("&") {
            NpvsVault.encode(it.key) + "=" + NpvsVault.encode(it.value)
        }
    }

    // ------------------------------------------------------------- JSON helpers

    private fun decodeSentinels(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject().apply {
            for ((key, child) in element.entrySet()) add(key, decodeSentinels(child))
        }

        is JsonArray -> JsonArray().apply {
            for (child in element) add(decodeSentinels(child))
        }

        is JsonPrimitive -> if (element.isString) {
            JsonPrimitive(decodeSentinels(element.asString))
        } else {
            element
        }

        else -> element
    }

    private fun decodeSentinels(text: String): String =
        SENTINEL_VALUE.replace(text) { match ->
            val token = match.groupValues[1]
            val decoded = decodeLoose(token)?.toString(Charsets.UTF_8)
            decoded ?: match.value
        }

    private fun parseObject(bytes: ByteArray): JsonObject =
        runCatching { JsonParser.parseString(String(bytes, Charsets.UTF_8)) }.getOrNull() as? JsonObject
            ?: throw IllegalArgumentException("the .npvs data is not valid JSON")

    private fun JsonObject.text(key: String): String =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()

    private fun JsonObject.number(key: String): Int? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.toIntOrNull()

    private fun JsonObject.truthy(key: String): Boolean {
        val value = get(key)?.takeIf { it.isJsonPrimitive } ?: return false
        return when {
            value.asJsonPrimitive.isBoolean -> value.asBoolean
            else -> value.asString.trim().lowercase() in setOf("1", "true", "yes")
        }
    }

    // ------------------------------------------------------------- envelope crypto

    private fun verifyEnvelope(bytes: ByteArray, creator: ByteArray) {
        require(bytes.size > 64) { "truncated .npvs signature" }
        val signed = bytes.copyOf(bytes.size - 64)
        val raw = bytes.copyOfRange(bytes.size - 64, bytes.size)
        try {
            val params = ecParams
            val point = decodePoint(creator, params.curve)
            val key = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, params))
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(key)
            verifier.update(signed)
            require(verifier.verify(derSignature(raw))) { "invalid .npvs creator signature" }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (_: Exception) {
            throw IllegalArgumentException("invalid .npvs creator signature")
        }
    }

    private val ecParams: ECParameterSpec by lazy {
        val parameters = AlgorithmParameters.getInstance("EC")
        parameters.init(ECGenParameterSpec("secp256r1"))
        parameters.getParameterSpec(ECParameterSpec::class.java)
    }

    private fun decodePoint(value: ByteArray, curve: java.security.spec.EllipticCurve): ECPoint {
        if (value.size == 65 && value[0] == 4.toByte()) {
            return ECPoint(
                BigInteger(1, value.copyOfRange(1, 33)),
                BigInteger(1, value.copyOfRange(33, 65))
            )
        }
        require(value.size == 33 && (value[0] == 2.toByte() || value[0] == 3.toByte())) {
            "bad .npvs creator key"
        }
        val x = BigInteger(1, value.copyOfRange(1, 33))
        val prime = (curve.field as ECFieldFp).p
        val y2 = x.modPow(BigInteger.valueOf(3), prime)
            .add(curve.a.multiply(x))
            .add(curve.b)
            .mod(prime)
        var y = y2.modPow(prime.add(BigInteger.ONE).shiftRight(2), prime)
        require(y.multiply(y).mod(prime) == y2) { "bad .npvs creator key" }
        if (y.testBit(0) != ((value[0].toInt() and 1) == 1)) y = prime.subtract(y)
        return ECPoint(x, y)
    }

    private fun derSignature(raw: ByteArray): ByteArray {
        require(raw.size == 64) { "bad .npvs signature" }
        val r = derInteger(BigInteger(1, raw.copyOfRange(0, 32)))
        val s = derInteger(BigInteger(1, raw.copyOfRange(32, 64)))
        val body = r + s
        return byteArrayOf(0x30, body.size.toByte()) + body
    }

    private fun derInteger(value: BigInteger): ByteArray {
        val bytes = value.toByteArray()
        return byteArrayOf(0x02, bytes.size.toByte()) + bytes
    }

    private fun open(key: ByteArray, nonce: ByteArray, sealed: ByteArray, aad: ByteArray): ByteArray {
        require(key.size == 32 && nonce.size == 12 && sealed.size >= 16) {
            "bad .npvs cipher parameters"
        }
        val cipher = sealed.copyOfRange(0, sealed.size - 16)
        val tag = sealed.copyOfRange(sealed.size - 16, sealed.size)
        val polyKey = chachaBlock(key, 0, nonce).copyOfRange(0, 32)
        val expected = poly1305(polyKey, aad, cipher)
        if (!MessageDigest.isEqual(expected, tag)) {
            throw IllegalArgumentException("NPVS authentication failed (wrong password or damaged file)")
        }
        return chachaXor(key, 1, nonce, cipher)
    }

    private fun pbkdf2(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        var u = mac.doFinal(salt + be32(1))
        val result = u.copyOf()
        repeat(iterations - 1) {
            u = mac.doFinal(u)
            for (i in result.indices) result[i] = (result[i].toInt() xor u[i].toInt()).toByte()
        }
        return result
    }

    private fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray): ByteArray =
        hmac(hmac(salt, ikm), info + byteArrayOf(1))

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun sha256(data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(data)

    // ------------------------------------------------------------- ChaCha20-Poly1305

    private fun chachaBlock(key: ByteArray, counter: Int, nonce: ByteArray): ByteArray {
        require(key.size == 32 && nonce.size == 12) { "bad ChaCha20 parameters" }
        val state = IntArray(16)
        state[0] = 0x61707865
        state[1] = 0x3320646e
        state[2] = 0x79622d32
        state[3] = 0x6b206574
        for (i in 0 until 8) state[4 + i] = le32(key, i * 4)
        state[12] = counter
        for (i in 0 until 3) state[13 + i] = le32(nonce, i * 4)
        val work = state.copyOf()
        repeat(10) {
            quarterRound(work, 0, 4, 8, 12)
            quarterRound(work, 1, 5, 9, 13)
            quarterRound(work, 2, 6, 10, 14)
            quarterRound(work, 3, 7, 11, 15)
            quarterRound(work, 0, 5, 10, 15)
            quarterRound(work, 1, 6, 11, 12)
            quarterRound(work, 2, 7, 8, 13)
            quarterRound(work, 3, 4, 9, 14)
        }
        val out = ByteArray(64)
        for (i in 0 until 16) {
            val value = work[i] + state[i]
            out[i * 4] = value.toByte()
            out[i * 4 + 1] = (value ushr 8).toByte()
            out[i * 4 + 2] = (value ushr 16).toByte()
            out[i * 4 + 3] = (value ushr 24).toByte()
        }
        return out
    }

    private fun quarterRound(x: IntArray, a: Int, b: Int, c: Int, d: Int) {
        x[a] += x[b]; x[d] = rotateLeft(x[d] xor x[a], 16)
        x[c] += x[d]; x[b] = rotateLeft(x[b] xor x[c], 12)
        x[a] += x[b]; x[d] = rotateLeft(x[d] xor x[a], 8)
        x[c] += x[d]; x[b] = rotateLeft(x[b] xor x[c], 7)
    }

    private fun rotateLeft(value: Int, bits: Int): Int =
        (value shl bits) or (value ushr (32 - bits))

    private fun chachaXor(key: ByteArray, startCounter: Int, nonce: ByteArray, data: ByteArray): ByteArray {
        val out = ByteArray(data.size)
        var counter = startCounter
        var position = 0
        while (position < data.size) {
            val block = chachaBlock(key, counter, nonce)
            counter++
            val count = minOf(64, data.size - position)
            for (i in 0 until count) {
                out[position + i] = (data[position + i].toInt() xor block[i].toInt()).toByte()
            }
            position += count
        }
        return out
    }

    private val polyPrime: BigInteger = BigInteger.ONE.shiftLeft(130).subtract(BigInteger.valueOf(5))
    private val polyMask: BigInteger = BigInteger.ONE.shiftLeft(128).subtract(BigInteger.ONE)
    private val polyHighBit: BigInteger = BigInteger.ONE.shiftLeft(128)

    private fun poly1305(key: ByteArray, aad: ByteArray, cipher: ByteArray): ByteArray {
        require(key.size == 32) { "bad Poly1305 key" }
        val rBytes = key.copyOfRange(0, 16).also {
            it[3] = (it[3].toInt() and 15).toByte()
            it[7] = (it[7].toInt() and 15).toByte()
            it[11] = (it[11].toInt() and 15).toByte()
            it[15] = (it[15].toInt() and 15).toByte()
            it[4] = (it[4].toInt() and 252).toByte()
            it[8] = (it[8].toInt() and 252).toByte()
            it[12] = (it[12].toInt() and 252).toByte()
        }
        val r = littleEndianInt(rBytes)
        val s = littleEndianInt(key.copyOfRange(16, 32))
        var accumulator = BigInteger.ZERO

        // AEAD pads each segment to a whole 16-byte block before it reaches
        // Poly1305, so every block is handled as a full block.
        fun segment(data: ByteArray) {
            var offset = 0
            while (offset < data.size) {
                val length = minOf(16, data.size - offset)
                val block = ByteArray(16)
                System.arraycopy(data, offset, block, 0, length)
                val number = littleEndianInt(block).add(polyHighBit)
                accumulator = accumulator.add(number).multiply(r).mod(polyPrime)
                offset += length
            }
        }

        segment(aad)
        segment(cipher)
        val lengths = ByteArray(16)
        writeLe64(lengths, 0, aad.size.toLong())
        writeLe64(lengths, 8, cipher.size.toLong())
        val number = littleEndianInt(lengths).add(polyHighBit)
        accumulator = accumulator.add(number).multiply(r).mod(polyPrime)
        return littleEndianBytes(accumulator.add(s).and(polyMask), 16)
    }

    private fun littleEndianInt(bytes: ByteArray): BigInteger {
        if (bytes.isEmpty()) return BigInteger.ZERO
        return BigInteger(1, bytes.reversedArray())
    }

    private fun littleEndianBytes(value: BigInteger, size: Int): ByteArray {
        val bytes = value.toByteArray()
        // A positive value with the top bit set carries an extra sign byte.
        val start = maxOf(0, bytes.size - size)
        val out = ByteArray(size)
        for (i in 0 until minOf(size, bytes.size - start)) {
            out[i] = bytes[bytes.size - 1 - i]
        }
        return out
    }

    private fun writeLe64(out: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) out[offset + i] = ((value ushr (8 * i)) and 255).toByte()
    }

    private fun le32(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 255) or
            ((bytes[offset + 1].toInt() and 255) shl 8) or
            ((bytes[offset + 2].toInt() and 255) shl 16) or
            ((bytes[offset + 3].toInt() and 255) shl 24)

    // ------------------------------------------------------------- Gen-2 tables

    private fun gen2Tables(): Gen2Tables {
        gen2?.let { return it }
        synchronized(this) {
            gen2?.let { return it }
            val raw = loadGen2Asset()
            val bytes = if (raw.size > 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte()) {
                GZIPInputStream(raw.inputStream()).use { it.readBytes() }
            } else {
                raw
            }
            return Gen2Tables.parse(bytes).also { gen2 = it }
        }
    }

    /**
     * Android packaging unpacks `.gz` assets and drops the suffix, so look for
     * both names before failing.
     */
    private fun loadGen2Asset(): ByteArray {
        var lastError: Exception? = null
        for (name in arrayOf("npvs_gen2_wb.bin", "npvs_gen2_wb.bin.gz")) {
            try {
                return AngApplication.application.assets.open(name).use { it.readBytes() }
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IllegalArgumentException("the Gen-2 table asset is missing", lastError)
    }

    private class Gen2Tables(
        private val rounds: Int,
        private val xor: ByteArray,
        private val ty: IntArray,
        private val mbl: IntArray,
        private val last: ByteArray,
    ) {
        private fun x(round: Int, index: Int, a: Int, b: Int): Int =
            xor[((round * 96 + index) * 16 + (a and 15)) * 16 + (b and 15)].toInt() and 255

        fun encryptBlock(input: IntArray): IntArray {
            var b = input.copyOf()
            for (round in 0 until rounds) {
                b = shiftRows(b)
                for (column in 0 until 4) {
                    val o = column * 4
                    var v0 = ty[(round * 16 + o) * 256 + (b[o] and 255)]
                    var v1 = ty[(round * 16 + o + 1) * 256 + (b[o + 1] and 255)]
                    var v2 = ty[(round * 16 + o + 2) * 256 + (b[o + 2] and 255)]
                    var v3 = ty[(round * 16 + o + 3) * 256 + (b[o + 3] and 255)]
                    for (row in 0 until 4) {
                        val k = column * 24 + row * 6
                        val s1 = 28 - row * 8
                        val s2 = 24 - row * 8
                        val b10 = x(round, k, v0 ushr s1, v1 ushr s1)
                        val b11 = x(round, k + 1, v2 ushr s1, v3 ushr s1)
                        val i2 = x(round, k + 2, v0 ushr s2, v1 ushr s2)
                        val i3 = x(round, k + 3, v2 ushr s2, v3 ushr s2)
                        b[o + row] = (x(round, k + 5, i2, i3) or (x(round, k + 4, b10, b11) shl 4)) and 255
                    }
                    v0 = mbl[(round * 16 + o) * 256 + (b[o] and 255)]
                    v1 = mbl[(round * 16 + o + 1) * 256 + (b[o + 1] and 255)]
                    v2 = mbl[(round * 16 + o + 2) * 256 + (b[o + 2] and 255)]
                    v3 = mbl[(round * 16 + o + 3) * 256 + (b[o + 3] and 255)]
                    for (row in 0 until 4) {
                        val k = column * 24 + row * 6
                        val s1 = 28 - row * 8
                        val s2 = 24 - row * 8
                        val e0 = x(round, k, v0 ushr s1, v1 ushr s1)
                        val e1 = x(round, k + 1, v2 ushr s1, v3 ushr s1)
                        val e2 = x(round, k + 2, v0 ushr s2, v1 ushr s2)
                        val e3 = x(round, k + 3, v2 ushr s2, v3 ushr s2)
                        b[o + row] = ((x(round, k + 4, e0, e1) shl 4) or x(round, k + 5, e2, e3)) and 255
                    }
                }
            }
            b = shiftRows(b)
            return IntArray(16) { last[it * 256 + (b[it] and 255)].toInt() and 255 }
        }

        companion object {
            private val SHIFT = intArrayOf(0, 5, 10, 15, 4, 9, 14, 3, 8, 13, 2, 7, 12, 1, 6, 11)

            private fun shiftRows(b: IntArray): IntArray = IntArray(16) { b[SHIFT[it]] }

            fun parse(blob: ByteArray): Gen2Tables {
                require(blob.size > 5 && String(blob, 0, 4, Charsets.US_ASCII) == "AWB1") {
                    "not a Gen-2 table file"
                }
                val nr = blob[4].toInt() and 255
                val rounds = nr - 1
                require(rounds >= 1) { "bad Gen-2 round count" }
                var p = 5
                val xorLength = rounds * 96 * 256
                val boxLength = rounds * 16 * 256
                require(blob.size == 5 + xorLength + boxLength * 8 + 16 * 256) {
                    "the Gen-2 table file has the wrong size"
                }
                val xor = blob.copyOfRange(p, p + xorLength)
                p += xorLength
                fun u32s(): IntArray = IntArray(boxLength) {
                    val q = p + it * 4
                    ((blob[q].toInt() and 255) shl 24) or
                        ((blob[q + 1].toInt() and 255) shl 16) or
                        ((blob[q + 2].toInt() and 255) shl 8) or
                        (blob[q + 3].toInt() and 255)
                }
                val ty = u32s()
                p += boxLength * 4
                val mbl = u32s()
                p += boxLength * 4
                val last = blob.copyOfRange(p, p + 16 * 256)
                return Gen2Tables(rounds, xor, ty, mbl, last)
            }
        }
    }

    // ------------------------------------------------------------- low-level helpers

    private fun u16(bytes: ByteArray, offset: Int): Int {
        require(offset >= 0 && offset + 2 <= bytes.size) { "truncated .npvs field" }
        return ((bytes[offset].toInt() and 255) shl 8) or (bytes[offset + 1].toInt() and 255)
    }

    private fun u32(bytes: ByteArray, offset: Int): Int {
        require(offset >= 0 && offset + 4 <= bytes.size) { "truncated .npvs length" }
        val value = ((bytes[offset].toLong() and 255) shl 24) or
            ((bytes[offset + 1].toLong() and 255) shl 16) or
            ((bytes[offset + 2].toLong() and 255) shl 8) or
            (bytes[offset + 3].toLong() and 255)
        require(value <= MAX_BYTES) { ".npvs length exceeds the limit" }
        return value.toInt()
    }

    private fun cut(bytes: ByteArray, offset: Int, length: Int): ByteArray {
        require(offset >= 0 && length >= 0 && offset.toLong() + length <= bytes.size) {
            "truncated .npvs payload"
        }
        return bytes.copyOfRange(offset, offset + length)
    }

    private fun be16(value: Int): ByteArray =
        byteArrayOf((value ushr 8).toByte(), value.toByte())

    private fun be32(value: Int): ByteArray =
        byteArrayOf(
            (value ushr 24).toByte(),
            (value ushr 16).toByte(),
            (value ushr 8).toByte(),
            value.toByte()
        )

    private fun base64Binary(bytes: ByteArray): ByteArray? {
        if (bytes.isEmpty()) return null
        val text = String(bytes, Charsets.UTF_8).trim()
        val clean = text.filterNot { it.isWhitespace() }
        if (!clean.startsWith("TlBWUw") && !clean.startsWith("TlBWTz")) return null
        return decodeLoose(clean)
    }

    private fun decodeLoose(text: String?): ByteArray? {
        val clean = text?.replace(WS, "")?.trim().orEmpty()
        if (clean.isEmpty()) return null
        val withoutPadding = clean.trimEnd('=')
        val padded = withoutPadding + "=".repeat((4 - withoutPadding.length % 4) % 4)
        return runCatching { Base64.decode(padded, Base64.DEFAULT) }.getOrNull()
            ?: runCatching { Base64.decode(padded, Base64.URL_SAFE) }.getOrNull()
    }
}
