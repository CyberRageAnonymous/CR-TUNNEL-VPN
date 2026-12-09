package com.cr.tunnel.core

import com.cr.tunnel.AppConfig
import com.cr.tunnel.dto.UrlContentRequest
import com.cr.tunnel.handler.MmkvManager
import com.cr.tunnel.handler.SettingsChangeManager
import com.cr.tunnel.util.HttpUtil
import com.cr.tunnel.util.LogUtil
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

object DpiProbe {

    enum class FilterType { NONE, DNS_HIJACK, TCP_RESET, SNI_BLOCKED, HTTP_INTERCEPTED, UNKNOWN }

    data class ProbeResult(val type: FilterType, val detail: String)

    private const val TAG = "DpiProbe"
    private const val PROBE_HOST = "www.google.com"
    private const val HTTP_PROBE_URL = "http://www.gstatic.com/generate_204"
    private const val CONNECT_TIMEOUT_MS = 5000
    private const val TLS_TIMEOUT_MS = 7000
    private const val HTTP_TIMEOUT_MS = 6000

    private val blockPageMarkers = listOf(
        "<html",
        "<!doctype",
        "access denied",
        "has been blocked",
        "site is blocked",
        "censored",
        "not available in your region",
        "مسدود",
        "محدود شده",
        "دسترسی غیر مجاز",
        "запрещ",
        "доступ ограничен",
        "访问被拒绝",
        "禁止访问"
    )

    fun run(): ProbeResult {
        val resolved = try {
            InetAddress.getAllByName(PROBE_HOST)
        } catch (e: Exception) {
            LogUtil.e(TAG, "DNS lookup failed for $PROBE_HOST", e)
            return ProbeResult(FilterType.DNS_HIJACK, "cannot resolve $PROBE_HOST")
        }
        val target = resolved.firstOrNull { !it.isUsable() }
            ?: return ProbeResult(FilterType.DNS_HIJACK, "resolved only to private addresses")

        if (!tcpReachable(target)) {
            return ProbeResult(FilterType.TCP_RESET, "cannot reach $target:443")
        }

        // A DPI that filters by SNI lets the TCP connection open but kills the handshake here.
        if (!tlsHandshakeOk(target)) {
            return ProbeResult(FilterType.SNI_BLOCKED, "TLS handshake failed for $PROBE_HOST")
        }

        if (httpIntercepted()) {
            return ProbeResult(FilterType.HTTP_INTERCEPTED, "unexpected content on plain HTTP")
        }

        return ProbeResult(FilterType.NONE, "clean")
    }

    fun applyRecommendation(typeName: String): Boolean {
        val type = FilterType.entries.firstOrNull { it.name == typeName } ?: return false
        val applied = when (type) {
            FilterType.DNS_HIJACK -> {
                MmkvManager.encodeSettings(
                    AppConfig.PREF_REMOTE_DNS,
                    "https://cloudflare-dns.com/dns-query"
                )
                true
            }

            FilterType.TCP_RESET, FilterType.SNI_BLOCKED, FilterType.HTTP_INTERCEPTED -> {
                MmkvManager.encodeSettings(AppConfig.PREF_FRAGMENT_ENABLED, true)
                MmkvManager.encodeSettings(AppConfig.PREF_SNIFFING_ENABLED, true)
                true
            }

            FilterType.NONE, FilterType.UNKNOWN -> false
        }
        if (applied) {
            SettingsChangeManager.notifySettingChanged(AppConfig.PREF_FRAGMENT_ENABLED)
        }
        return applied
    }

    private fun InetAddress.isUsable(): Boolean =
        isLoopbackAddress || isAnyLocalAddress || isLinkLocalAddress || isSiteLocalAddress

    private fun tcpReachable(ip: InetAddress): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(ip, 443), CONNECT_TIMEOUT_MS)
            true
        }
    } catch (e: Exception) {
        LogUtil.w(TAG, "TCP connect to :443 failed: ${e.message}")
        false
    }

    private fun tlsHandshakeOk(ip: InetAddress): Boolean = try {
        Socket().use { plain ->
            plain.connect(InetSocketAddress(ip, 443), CONNECT_TIMEOUT_MS)
            plain.soTimeout = TLS_TIMEOUT_MS
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val ssl = factory.createSocket(plain, PROBE_HOST, 443, true) as SSLSocket
            ssl.use {
                it.startHandshake()
                true
            }
        }
    } catch (e: Exception) {
        LogUtil.w(TAG, "TLS handshake failed: ${e.message}")
        false
    }

    private fun httpIntercepted(): Boolean {
        val body = HttpUtil.getUrlContent(
            UrlContentRequest(url = HTTP_PROBE_URL, timeout = HTTP_TIMEOUT_MS)
        ) ?: return false
        if (body.isBlank()) return false
        val lower = body.lowercase()
        return blockPageMarkers.any { lower.contains(it) }
    }
}
