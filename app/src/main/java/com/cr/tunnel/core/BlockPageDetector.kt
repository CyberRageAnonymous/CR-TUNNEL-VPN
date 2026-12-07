package com.cr.tunnel.core

import com.cr.tunnel.dto.UrlContentRequest
import com.cr.tunnel.util.HttpUtil
import com.cr.tunnel.util.LogUtil

object BlockPageDetector {

    private const val TAG = "BlockPageDetector"

    // Plain HTTP on purpose: censors can only swap this response when there is no TLS to protect it.
    private const val PROBE_URL = "http://www.msftconnecttest.com/connecttest.txt"
    private const val EXPECTED_BODY = "Microsoft Connect Test"
    private const val TIMEOUT_MS = 8000

    private val markers = listOf(
        "<html",
        "<!doctype",
        "access denied",
        "has been blocked",
        "site is blocked",
        "censored",
        "مسدود",
        "محدود شده",
        "دسترسی غیر مجاز",
        "запрещ",
        "访问被拒绝",
        "禁止访问"
    )

    fun isIntercepted(): Boolean {
        return try {
            val body = HttpUtil.getUrlContent(
                UrlContentRequest(url = PROBE_URL, timeout = TIMEOUT_MS)
            ) ?: return false
            if (body.isBlank() || body.contains(EXPECTED_BODY)) return false
            val lower = body.lowercase()
            markers.any { lower.contains(it) }
        } catch (e: Exception) {
            LogUtil.e(TAG, "Block page check failed", e)
            false
        }
    }
}
