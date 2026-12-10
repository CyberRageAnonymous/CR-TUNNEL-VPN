package com.cr.tunnel.util

import android.os.Build
import android.os.Looper
import android.util.Base64
import com.cr.tunnel.AppConfig
import com.cr.tunnel.dto.entities.ProfileItem
import com.cr.tunnel.enums.EConfigType
import com.cr.tunnel.fmt.MasqueFmt
import com.cr.tunnel.fmt.WireguardFmt
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Registers WARP devices with Cloudflare and builds share links for the two ways this client
 * can run them: a WireGuard outbound for the regular WARP endpoint and a MASQUE outbound for
 * the HTTP/3 tunnel. The MASQUE path follows the same two-step enrollment the WARP apps use,
 * because Cloudflare only accepts a MASQUE key after it has been attached to a device.
 */
object WarpRegistrar {

    private const val MASQUE_SNI = "consumer-masque.cloudflareclient.com"
    private const val JSON = "application/json"

    data class DeviceConfig(
        val endpoint: String,
        val publicKey: String,
        val ipv4: String,
        val ipv6: String,
    )

    fun registerWireGuard(): String {
        val privateKey = X25519.generatePrivateKey()
        val publicKey = Base64.encodeToString(X25519.publicKey(privateKey), Base64.NO_WRAP)
        val body = registrationBody(publicKey)
        val response = post(AppConfig.WARP_API_BASE + "/reg", body, AppConfig.WARP_CLIENT_VERSION)
        val json = JSONObject(response)
        val config = json.optJSONObject("config") ?: error("WARP returned no config")
        val peer = config.optJSONArray("peers")?.optJSONObject(0)
            ?: error("WARP returned no endpoint")
        val endpoint = endpointHost(peer.optJSONObject("endpoint"))
            ?: AppConfig.WARP_WG_SERVER
        val addresses = addressesOf(config)
        if (addresses.isEmpty()) error("WARP returned no address")
        val reserved = reservedOf(config.optString("client_id"))
        return AppConfig.WIREGUARD + WireguardFmt.toUri(
            ProfileItem(
                configType = EConfigType.WIREGUARD,
                remarks = "WARP WireGuard",
                server = endpoint,
                serverPort = AppConfig.WARP_WG_PORT,
                secretKey = Base64.encodeToString(privateKey, Base64.NO_WRAP),
                publicKey = peer.optString("public_key"),
                localAddress = addresses.joinToString(","),
                reserved = reserved,
                mtu = 1280,
            )
        )
    }

    fun registerMasque(): String {
        val registrationKey = X25519.generatePrivateKey()
        val registrationPublic = Base64.encodeToString(
            X25519.publicKey(registrationKey),
            Base64.NO_WRAP
        )
        val body = registrationBody(registrationPublic)
        val response = post(AppConfig.WARP_MASQUE_API_BASE + "/reg", body, AppConfig.WARP_MASQUE_CLIENT_VERSION)
        val json = JSONObject(response)
        val deviceId = json.optString("id")
        val token = json.optString("token")
        if (deviceId.isBlank() || token.isBlank()) error("WARP returned no device token")

        val keyPair = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
        }.generateKeyPair()
        val spki = Base64.encodeToString(keyPair.public.encoded, Base64.NO_WRAP)
        val privatePem = pem("PRIVATE KEY", keyPair.private.encoded)
        val enrollBody = JSONObject()
            .put("key", spki)
            .put("key_type", "secp256r1")
            .put("tunnel_type", "masque")
            .put("name", deviceName())
            .toString()
        val enrolled = patch(
            AppConfig.WARP_MASQUE_API_BASE + "/reg/" + deviceId,
            enrollBody,
            token
        )
        val config = JSONObject(enrolled).optJSONObject("config")
            ?: error("WARP returned no config")
        val peer = config.optJSONArray("peers")?.optJSONObject(0)
            ?: error("WARP returned no MASQUE endpoint")
        val publicKey = peer.optString("public_key")
        if (publicKey.isBlank()) error("WARP returned no endpoint key")
        val endpoint = endpointHost(peer.optJSONObject("endpoint"))
            ?: AppConfig.MASQUE_SERVER
        val addresses = addressesOf(config)
        if (addresses.isEmpty()) error("WARP returned no address")
        return masqueLink(endpoint, publicKey, privatePem, addresses, "WARP MASQUE")
    }

    /**
     * Reads the current device record for an existing WARP identity. Aether keeps the account
     * token in its identity file, and the record carries the endpoint key that a MASQUE
     * profile needs for pinning.
     */
    fun fetchMasqueConfig(deviceId: String, accessToken: String): DeviceConfig? {
        if (deviceId.isBlank() || accessToken.isBlank()) return null
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        val request = Request.Builder()
            .url(AppConfig.WARP_MASQUE_API_BASE + "/reg/" + deviceId)
            .header("Authorization", "Bearer $accessToken")
            .header("CF-Client-Version", AppConfig.WARP_MASQUE_CLIENT_VERSION)
            .header("User-Agent", AppConfig.WARP_USER_AGENT)
            .header("Accept", JSON)
            .get()
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) return null
                val json = JSONObject(text)
                val config = json.optJSONObject("config") ?: return null
                val peer = config.optJSONArray("peers")?.optJSONObject(0) ?: return null
                val publicKey = peer.optString("public_key")
                if (publicKey.isBlank()) return null
                val addresses = addressesOf(config)
                DeviceConfig(
                    endpoint = endpointHost(peer.optJSONObject("endpoint")) ?: AppConfig.MASQUE_SERVER,
                    publicKey = publicKey,
                    ipv4 = addresses.firstOrNull { !it.contains(':') }?.substringBefore('/').orEmpty(),
                    ipv6 = addresses.firstOrNull { it.contains(':') }?.substringBefore('/').orEmpty(),
                )
            }
        } catch (e: Exception) {
            null
        }
    }

    fun masqueLink(
        endpoint: String,
        publicKey: String,
        privatePem: String,
        addresses: List<String>,
        remarks: String,
    ): String {
        return AppConfig.MASQUE + MasqueFmt.toUri(
            ProfileItem(
                configType = EConfigType.MASQUE,
                remarks = remarks,
                server = endpoint,
                serverPort = "443",
                secretKey = privatePem,
                publicKey = publicKey,
                localAddress = addresses.joinToString(","),
                remoteDNS = AppConfig.MASQUE_LOCAL_REMOTE_DNS,
                network = com.cr.tunnel.enums.NetworkType.MASQUE.type,
                security = AppConfig.TLS,
                sni = MASQUE_SNI,
                alpn = "h3",
            )
        )
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun registrationBody(publicKey: String): String {
        return JSONObject()
            .put("key", publicKey)
            .put("tos", timestamp())
            .put("type", "PC")
            .put("model", "CR-TUNNEL")
            .put("name", deviceName())
            .toString()
    }

    private fun post(url: String, body: String, clientVersion: String): String {
        val request = Request.Builder()
            .url(url)
            .header("CF-Client-Version", clientVersion)
            .header("User-Agent", AppConfig.WARP_USER_AGENT)
            .header("Accept", JSON)
            .post(body.toRequestBody(JSON.toMediaType()))
            .build()
        return execute(request)
    }

    private fun patch(url: String, body: String, token: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("CF-Client-Version", AppConfig.WARP_MASQUE_CLIENT_VERSION)
            .header("User-Agent", AppConfig.WARP_USER_AGENT)
            .header("Accept", JSON)
            .patch(body.toRequestBody(JSON.toMediaType()))
            .build()
        return execute(request)
    }

    private fun execute(request: Request): String {
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = try {
                    JSONObject(text).optJSONArray("errors")?.optJSONObject(0)
                        ?.optString("message")
                } catch (e: Exception) {
                    null
                }
                error(message?.takeIf { it.isNotBlank() } ?: "WARP request failed (${response.code})")
            }
            return text
        }
    }

    private fun addressesOf(config: JSONObject): List<String> {
        val addresses = config.optJSONObject("interface")?.optJSONObject("addresses")
            ?: return emptyList()
        val list = mutableListOf<String>()
        addresses.optString("v4").trim().takeIf { it.isNotEmpty() }?.let { list.add(withPrefix(it, 32)) }
        addresses.optString("v6").trim().takeIf { it.isNotEmpty() }?.let { list.add(withPrefix(it, 128)) }
        return list
    }

    private fun withPrefix(value: String, bits: Int): String =
        if (value.contains('/')) value else "$value/$bits"

    private fun reservedOf(clientId: String): String {
        if (clientId.isBlank()) return "0,0,0"
        val decoded = try {
            Base64.decode(clientId, Base64.DEFAULT)
        } catch (e: Exception) {
            return "0,0,0"
        }
        if (decoded.isEmpty()) return "0,0,0"
        return decoded.joinToString(",") { (it.toInt() and 0xff).toString() }
    }

    private fun endpointHost(endpoint: JSONObject?): String? {
        if (endpoint == null) return null
        val host = endpoint.optString("host").trim()
        if (host.isNotEmpty()) return stripPort(host)
        val v4 = endpoint.optString("v4").trim()
        if (v4.isNotEmpty()) return stripPort(v4)
        val v6 = endpoint.optString("v6").trim()
        if (v6.isNotEmpty()) return stripPort(v6)
        return null
    }

    private fun stripPort(value: String): String {
        if (value.startsWith("[")) {
            val end = value.indexOf(']')
            if (end > 0) return value.substring(1, end)
        }
        return if (value.count { it == ':' } == 1) value.substringBefore(':') else value
    }

    private fun deviceName(): String =
        (Build.MODEL ?: "").trim().ifEmpty { "Android" }.take(40)

    private fun timestamp(): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date())
    }

    private fun pem(type: String, der: ByteArray): String {
        val encoded = Base64.encodeToString(der, Base64.NO_WRAP)
        val body = encoded.chunked(64).joinToString("\n")
        return "-----BEGIN $type-----\n$body\n-----END $type-----"
    }
}
