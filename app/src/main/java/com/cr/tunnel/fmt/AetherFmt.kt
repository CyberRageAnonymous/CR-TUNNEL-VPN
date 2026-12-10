package com.cr.tunnel.fmt

import com.cr.tunnel.AppConfig
import com.cr.tunnel.dto.entities.ProfileItem
import com.cr.tunnel.enums.EConfigType
import com.cr.tunnel.enums.NetworkType
import com.cr.tunnel.extension.nullIfBlank
import com.cr.tunnel.util.WarpRegistrar

/**
 * Reads the identity file Aether keeps for a WARP device and turns it into profiles this
 * client can run. Aether works over the same WARP registration, so the identity carries
 * either the P-256 key pair of a MASQUE device or the WireGuard key pair, and both are
 * enough to build a native Xray outbound.
 */
object AetherFmt {

    private val knownKeys = setOf(
        "device_id",
        "access_token",
        "cert_pem",
        "key_pem",
        "cert_issued_at",
        "ipv4",
        "ipv6",
        "wg_private_key",
        "wg_peer_public_key",
        "client_id",
        "organization",
        "gateway_proxy",
        "assigned_endpoint",
    )

    data class Identity(
        val deviceId: String,
        val accessToken: String,
        val keyPem: String,
        val ipv4: String,
        val ipv6: String,
        val wgPrivateKey: String,
        val wgPeerPublicKey: String,
        val clientId: String,
        val organization: String,
        val assignedEndpoint: String,
    )

    fun looksLike(text: String?): Boolean = parseIdentity(text) != null

    fun parseIdentity(text: String?): Identity? {
        if (text.isNullOrBlank()) return null
        val head = text.take(200_000)
        if (!head.contains('=')) return null
        val data = parseToml(head)
        if (data.keys.none { it in knownKeys }) return null
        val identity = Identity(
            deviceId = data["device_id"].orEmpty().trim(),
            accessToken = data["access_token"].orEmpty().trim(),
            keyPem = data["key_pem"].orEmpty().trim(),
            ipv4 = data["ipv4"].orEmpty().trim(),
            ipv6 = data["ipv6"].orEmpty().trim(),
            wgPrivateKey = data["wg_private_key"].orEmpty().trim(),
            wgPeerPublicKey = data["wg_peer_public_key"].orEmpty().trim(),
            clientId = data["client_id"].orEmpty().trim(),
            organization = data["organization"].orEmpty().trim(),
            assignedEndpoint = data["assigned_endpoint"].orEmpty().trim(),
        )
        return if (identity.keyPem.isNotBlank() ||
            (identity.wgPrivateKey.isNotBlank() && identity.wgPeerPublicKey.isNotBlank())
        ) {
            identity
        } else {
            null
        }
    }

    fun toProfiles(identity: Identity, masque: WarpRegistrar.DeviceConfig?): List<ProfileItem> {
        val label = identity.organization.nullIfBlank()?.let { " ($it)" }.orEmpty()
        val masqueAddresses = buildList {
            if (identity.ipv4.isNotEmpty()) add(withPrefix(identity.ipv4, 32))
            if (identity.ipv6.isNotEmpty()) add(withPrefix(identity.ipv6, 128))
        }
        val profiles = mutableListOf<ProfileItem>()

        if (identity.keyPem.isNotBlank() && masque != null) {
            val addresses = buildList {
                if (masque.ipv4.isNotEmpty()) add(withPrefix(masque.ipv4, 32))
                if (masque.ipv6.isNotEmpty()) add(withPrefix(masque.ipv6, 128))
            }.ifEmpty { masqueAddresses }
            profiles += ProfileItem(
                configType = EConfigType.MASQUE,
                remarks = "Aether MASQUE$label",
                server = masque.endpoint,
                serverPort = "443",
                secretKey = identity.keyPem,
                publicKey = masque.publicKey,
                localAddress = addresses.joinToString(","),
                remoteDNS = AppConfig.MASQUE_LOCAL_REMOTE_DNS,
                network = NetworkType.MASQUE.type,
                security = AppConfig.TLS,
                sni = "consumer-masque.cloudflareclient.com",
                alpn = "h3",
            )
        }

        if (identity.wgPrivateKey.isNotBlank() && identity.wgPeerPublicKey.isNotBlank()) {
            val wgAddresses = buildList {
                if (identity.ipv4.isNotEmpty()) add(withPrefix(identity.ipv4, 32))
                if (identity.ipv6.isNotEmpty()) add(withPrefix(identity.ipv6, 128))
            }.ifEmpty {
                buildList {
                    if (masque?.ipv4?.isNotEmpty() == true) add(withPrefix(masque.ipv4, 32))
                    if (masque?.ipv6?.isNotEmpty() == true) add(withPrefix(masque.ipv6, 128))
                }
            }
            profiles += ProfileItem(
                configType = EConfigType.WIREGUARD,
                remarks = "Aether WARP$label",
                server = identity.assignedEndpoint.nullIfBlank()
                    ?.let { stripPort(it) }
                    ?: AppConfig.WARP_WG_SERVER,
                serverPort = AppConfig.WARP_WG_PORT,
                secretKey = identity.wgPrivateKey,
                publicKey = identity.wgPeerPublicKey,
                localAddress = wgAddresses.joinToString(","),
                reserved = reservedOf(identity.clientId),
                mtu = 1280,
            )
        }

        return profiles
    }

    private fun reservedOf(clientId: String): String {
        if (clientId.isBlank()) return "0,0,0"
        val decoded = try {
            android.util.Base64.decode(clientId, android.util.Base64.DEFAULT)
        } catch (e: Exception) {
            return "0,0,0"
        }
        if (decoded.isEmpty()) return "0,0,0"
        return decoded.joinToString(",") { (it.toInt() and 0xff).toString() }
    }

    private fun withPrefix(value: String, bits: Int): String {
        val trimmed = value.trim()
        return if (trimmed.contains('/')) trimmed else "$trimmed/$bits"
    }

    private fun stripPort(value: String): String {
        if (value.startsWith("[")) {
            val end = value.indexOf(']')
            if (end > 0) return value.substring(1, end)
        }
        return if (value.count { it == ':' } == 1) value.substringBefore(':') else value
    }

    /**
     * A small TOML reader for the flat identity file Aether writes. It understands basic,
     * literal and multi-line strings, which is all the identity file needs.
     */
    private fun parseToml(text: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        val lines = text.replace("\r\n", "\n").lines()
        var index = 0
        while (index < lines.size) {
            val rawLine = lines[index]
            index++
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("[")) continue
            val separator = findSeparator(line)
            if (separator <= 0) continue
            val key = line.substring(0, separator).trim().trim('"', '\'')
            var value = line.substring(separator + 1).trim()

            when {
                value.startsWith("\"\"\"") -> {
                    val builder = StringBuilder(value.removePrefix("\"\"\""))
                    if (builder.contains("\"\"\"")) {
                        builder.setLength(builder.indexOf("\"\"\""))
                    } else {
                        while (index < lines.size) {
                            val next = lines[index]
                            index++
                            val end = next.indexOf("\"\"\"")
                            if (end >= 0) {
                                builder.append('\n').append(next.substring(0, end))
                                break
                            }
                            builder.append('\n').append(next)
                        }
                    }
                    result[key] = builder.toString().removePrefix("\n")
                }

                value.startsWith("'''") -> {
                    val builder = StringBuilder(value.removePrefix("'''"))
                    if (builder.contains("'''")) {
                        builder.setLength(builder.indexOf("'''"))
                    } else {
                        while (index < lines.size) {
                            val next = lines[index]
                            index++
                            val end = next.indexOf("'''")
                            if (end >= 0) {
                                builder.append('\n').append(next.substring(0, end))
                                break
                            }
                            builder.append('\n').append(next)
                        }
                    }
                    result[key] = builder.toString().removePrefix("\n")
                }

                value.startsWith("\"") -> {
                    val end = findClosingQuote(value)
                    val raw = if (end > 0) value.substring(1, end) else value.removePrefix("\"")
                    result[key] = unescape(raw)
                }

                value.startsWith("'") -> {
                    val end = value.lastIndexOf('\'')
                    result[key] = if (end > 0) value.substring(1, end) else value.removePrefix("'")
                }

                else -> {
                    val withoutComment = value.substringBefore(" #").substringBefore("\t#").trim()
                    result[key] = withoutComment
                }
            }
        }
        return result
    }

    private fun findSeparator(line: String): Int {
        var inString = false
        var quote = ' '
        line.forEachIndexed { i, c ->
            if (inString) {
                if (c == quote && (i == 0 || line[i - 1] != '\\')) inString = false
            } else if (c == '"' || c == '\'') {
                inString = true
                quote = c
            } else if (c == '=') {
                return i
            }
        }
        return -1
    }

    private fun findClosingQuote(value: String): Int {
        var i = 1
        while (i < value.length) {
            if (value[i] == '\\') {
                i += 2
                continue
            }
            if (value[i] == '"') return i
            i++
        }
        return -1
    }

    private fun unescape(value: String): String {
        val builder = StringBuilder()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c != '\\' || i + 1 >= value.length) {
                builder.append(c)
                i++
                continue
            }
            when (val next = value[i + 1]) {
                'n' -> builder.append('\n')
                't' -> builder.append('\t')
                'r' -> builder.append('\r')
                '"' -> builder.append('"')
                '\\' -> builder.append('\\')
                'u', 'U' -> {
                    val length = if (next == 'u') 4 else 8
                    if (i + 2 + length <= value.length) {
                        val code = value.substring(i + 2, i + 2 + length).toIntOrNull(16)
                        if (code != null) {
                            builder.appendCodePoint(code)
                            i += 2 + length
                            continue
                        }
                    }
                    builder.append(next)
                    i++
                }

                else -> builder.append(next)
            }
            i += 2
        }
        return builder.toString()
    }
}
