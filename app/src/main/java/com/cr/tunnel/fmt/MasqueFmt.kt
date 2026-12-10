package com.cr.tunnel.fmt

import com.cr.tunnel.AppConfig
import com.cr.tunnel.dto.entities.ProfileItem
import com.cr.tunnel.enums.EConfigType
import com.cr.tunnel.enums.NetworkType
import com.cr.tunnel.extension.idnHost
import com.cr.tunnel.extension.nullIfBlank
import com.cr.tunnel.util.Utils
import java.net.URI

object MasqueFmt : FmtBase() {

    fun parse(str: String): ProfileItem? {
        val config = ProfileItem.create(EConfigType.MASQUE)

        val uri = URI(Utils.fixIllegalUrl(str))
        if (uri.rawQuery.isNullOrEmpty()) return null
        val queryParam = getQueryParam(uri)

        getItemFormQuery(config, queryParam)

        config.remarks = Utils.decodeURIComponent(uri.fragment.orEmpty()).let { it.ifEmpty { "none" } }
        config.server = uri.idnHost
        config.serverPort = if (uri.port > 0) uri.port.toString() else "443"
        config.secretKey = uri.userInfo.orEmpty()
        config.publicKey = queryParam["publickey"].orEmpty()
        config.security = AppConfig.TLS
        config.insecure = false
        config.network = NetworkType.MASQUE.type
        config.alpn = config.alpn?.trim()?.nullIfBlank() ?: "h3"
        if (config.alpn != "h2" && config.alpn != "h3") return null
        config.localAddress = queryParam["address"] ?: ""
        config.remoteDNS = queryParam["dns"] ?: ""
        config.headers = queryParam["headers"]?.nullIfBlank()

        return config
    }

    fun toUri(config: ProfileItem): String {
        val dicQuery = getQueryDic(
            config.copy(
                security = AppConfig.TLS,
                network = NetworkType.MASQUE.type,
                alpn = config.alpn?.trim()?.nullIfBlank() ?: "h3"
            )
        )
        // pbk belongs to REALITY; MASQUE keeps the WARP endpoint key in publickey.
        dicQuery.remove("pbk")
        config.host?.nullIfBlank()?.let { dicQuery["host"] = it }
        config.path?.nullIfBlank()?.let { dicQuery["path"] = it }
        config.publicKey?.nullIfBlank()?.let { dicQuery["publickey"] = it }
        dicQuery["address"] = config.localAddress.orEmpty()
        dicQuery["dns"] = config.remoteDNS.orEmpty()
        config.headers?.nullIfBlank()?.let { dicQuery["headers"] = it }
        return toUri(config, config.secretKey, dicQuery)
    }
}
