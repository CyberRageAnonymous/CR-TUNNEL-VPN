package com.cr.tunnel.handler

import android.content.Context
import android.graphics.Bitmap
import android.text.TextUtils
import com.cr.tunnel.AppConfig
import com.cr.tunnel.R
import com.cr.tunnel.core.CoreConfigManager
import com.cr.tunnel.dto.SubscriptionUpdateResult
import com.cr.tunnel.dto.UrlContentRequest
import com.cr.tunnel.dto.entities.ProfileItem
import com.cr.tunnel.dto.entities.SubscriptionCache
import com.cr.tunnel.dto.entities.SubscriptionItem
import com.cr.tunnel.enums.EConfigType
import com.cr.tunnel.extension.isNotNullEmpty
import com.cr.tunnel.fmt.AetherFmt
import com.cr.tunnel.fmt.CustomFmt
import com.cr.tunnel.fmt.Hysteria2Fmt
import com.cr.tunnel.fmt.MasqueFmt
import com.cr.tunnel.fmt.ShadowsocksFmt
import com.cr.tunnel.fmt.SocksFmt
import com.cr.tunnel.fmt.TrojanFmt
import com.cr.tunnel.fmt.V2rayNFmt
import com.cr.tunnel.fmt.VlessFmt
import com.cr.tunnel.fmt.VmessFmt
import com.cr.tunnel.fmt.WireguardFmt
import com.cr.tunnel.util.HttpUtil
import com.cr.tunnel.util.JsonUtil
import com.cr.tunnel.util.LogUtil
import com.cr.tunnel.util.QRCodeDecoder
import com.cr.tunnel.util.Utils
import com.cr.tunnel.util.WarpRegistrar
import com.google.gson.JsonParser
import java.net.URI

object AngConfigManager {

    // Parser mapping for different config types (lazy initialized)
    private val configFmtParsers: Map<String, (String) -> ProfileItem?> by lazy {
        mapOf(
            EConfigType.VMESS.protocolScheme to VmessFmt::parse,
            EConfigType.SHADOWSOCKS.protocolScheme to ShadowsocksFmt::parse,
            EConfigType.SOCKS.protocolScheme to SocksFmt::parse,
            AppConfig.SOCKS4 to SocksFmt::parse,
            AppConfig.SOCKS5 to SocksFmt::parse,
            EConfigType.TROJAN.protocolScheme to TrojanFmt::parse,
            EConfigType.VLESS.protocolScheme to VlessFmt::parse,
            EConfigType.WIREGUARD.protocolScheme to WireguardFmt::parse,
            EConfigType.MASQUE.protocolScheme to MasqueFmt::parse,
            EConfigType.HYSTERIA2.protocolScheme to Hysteria2Fmt::parse,
            AppConfig.HY2 to Hysteria2Fmt::parse,
            AppConfig.V2RAYNFMTS to V2rayNFmt::parse
        )
    }

    fun share2Clipboard(context: Context, guid: String): Int {
        try {
            val conf = shareConfig(guid)
            if (TextUtils.isEmpty(conf)) {
                return -1
            }

            Utils.setClipboard(context, conf)

        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to share config to clipboard", e)
            return -1
        }
        return 0
    }

    fun shareNonCustomConfigsToClipboard(context: Context, serverList: List<String>): Int {
        try {
            val sb = StringBuilder()
            for (guid in serverList) {
                val url = shareConfig(guid)
                if (TextUtils.isEmpty(url)) {
                    continue
                }
                sb.append(url)
                sb.appendLine()
            }
            if (sb.count() > 0) {
                Utils.setClipboard(context, sb.toString())
            }
            return sb.lines().count() - 1
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to share non-custom configs to clipboard", e)
            return -1
        }
    }

    fun share2QRCode(guid: String): Bitmap? {
        try {
            val conf = shareConfig(guid)
            if (TextUtils.isEmpty(conf)) {
                return null
            }
            return QRCodeDecoder.createQRCode(conf)

        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to share config as QR code", e)
            return null
        }
    }

    fun shareFullContent2Clipboard(context: Context, guid: String?): Int {
        try {
            if (guid == null) return -1
            val result = CoreConfigManager.getV2rayConfig(context, guid)
            if (result.status) {
                Utils.setClipboard(context, result.content)
            } else {
                return -1
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to share full content to clipboard", e)
            return -1
        }
        return 0
    }

    fun shareConfig(guid: String): String {
        try {
            val config = MmkvManager.decodeServerConfig(guid) ?: return ""

            return config.configType.protocolScheme + when (config.configType) {
                EConfigType.VMESS -> VmessFmt.toUri(config)
                EConfigType.SHADOWSOCKS -> ShadowsocksFmt.toUri(config)
                EConfigType.SOCKS -> SocksFmt.toUri(config)
                EConfigType.VLESS -> VlessFmt.toUri(config)
                EConfigType.TROJAN -> TrojanFmt.toUri(config)
                EConfigType.WIREGUARD -> WireguardFmt.toUri(config)
                EConfigType.MASQUE -> MasqueFmt.toUri(config)
                EConfigType.HYSTERIA2 -> Hysteria2Fmt.toUri(config)
                else -> {}
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to share config for GUID: $guid", e)
            return ""
        }
    }

    fun generateWireguardConfig(guid: String): String {
        try {
            val config = MmkvManager.decodeServerConfig(guid) ?: return ""
            if (config.configType != EConfigType.WIREGUARD) {
                return ""
            }
            return WireguardFmt.toConf(config)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to generate WireGuard config for GUID: $guid", e)
            return ""
        }
    }

    fun importBatchConfig(
        server: String?,
        subid: String,
        append: Boolean,
        password: String? = null
    ): Pair<Int, Int> {
        val plain = CrtVault.decrypt(server) ?: server
        val aetherText = when {
            AetherFmt.looksLike(plain) -> plain.orEmpty()
            AetherFmt.looksLike(Utils.decode(plain)) -> Utils.decode(plain).orEmpty()
            else -> ""
        }
        if (aetherText.isNotEmpty()) {
            val aetherCount = parseAetherConfig(aetherText, subid, append)
            if (aetherCount > 0) return aetherCount to 0
        }
        var count = parseBatchConfig(Utils.decode(plain), subid, append)
        if (count <= 0) {
            count = parseBatchConfig(plain, subid, append)
        }
        if (count <= 0) {
            count = parseCustomConfigServer(plain, subid, append)
        }
        if (count <= 0) {
            count = parseNpvsText(plain, subid, append, password)
        }
        if (count <= 0) {
            count = parseNpvContent(plain, subid, append)
        }
        if (count <= 0) {
            count = parseNmContent(plain, subid, append)
        }

        var countSub = parseBatchSubscription(plain)
        if (countSub <= 0) {
            countSub = parseBatchSubscription(Utils.decode(plain))
        }
        if (countSub > 0) {
            updateConfigViaSubAll()
        }

        return count to countSub
    }

    /**
     * Imports a file that may be binary, such as an encrypted `.npvs` export.
     * Text files go through the normal text importer.
     */
    fun importBatchConfigBytes(
        bytes: ByteArray?,
        subid: String,
        append: Boolean,
        password: String? = null
    ): Pair<Int, Int> {
        if (bytes == null || bytes.isEmpty()) return 0 to 0
        if (NpvsVault.isBinary(bytes)) {
            val decoded = NpvsVault.decode(bytes, password)
            val count = parseBatchConfig(decoded.links.joinToString("\n"), subid, append)
            return count to 0
        }
        val text = String(bytes, Charsets.UTF_8)
        return importBatchConfig(text, subid, append, password)
    }

    private fun parseNpvsText(
        content: String?,
        subid: String,
        append: Boolean,
        password: String?
    ): Int {
        if (content.isNullOrBlank() || !NpvsVault.looksLikeText(content)) return 0
        val decoded = NpvsVault.decodeText(content, password) ?: return 0
        if (decoded.links.isEmpty()) return 0
        return parseBatchConfig(decoded.links.joinToString("\n"), subid, append)
    }

    private val npvConfigLinkRegex: Regex by lazy {
        val schemes = configFmtParsers.keys
            .map { it.removeSuffix("://").removeSuffix(":") }
            .distinct()
            .sortedByDescending { it.length }
            .joinToString("|") { Regex.escape(it) }
        Regex("(?i)($schemes)://[^\\s\"'<>\\[\\]{},;)]+")
    }

    private val npvBase64RunRegex: Regex by lazy { Regex("[A-Za-z0-9+/]{80,}={0,2}") }

    fun isEncryptedNpvConfig(content: String?): Boolean {
        if (content.isNullOrBlank()) return false
        val trimmed = content.trim()
        if (trimmed.startsWith("NPVT1", ignoreCase = true)) return true
        if (trimmed.startsWith("NPVS")) return true
        val sample = trimmed.take(4096)
        val controlChars = sample.count { it.code < 32 && it != '\n' && it != '\r' && it != '\t' }
        return controlChars > sample.length / 25
    }

    private fun extractNpvLinks(content: String): List<String> {
        val links = linkedSetOf<String>()
        npvConfigLinkRegex.findAll(content).forEach { links.add(it.value) }
        if (links.isEmpty() && content.length <= 2_000_000) {
            npvBase64RunRegex.findAll(content).forEach { match ->
                val decoded = runCatching {
                    String(android.util.Base64.decode(match.value, android.util.Base64.DEFAULT), Charsets.UTF_8)
                }.getOrNull() ?: return@forEach
                npvConfigLinkRegex.findAll(decoded).forEach { links.add(it.value) }
                if (links.isNotEmpty()) return@forEach
            }
        }
        return links.toList()
    }

    fun isCrtContent(content: String?): Boolean = CrtVault.isCrt(content)

    private fun parseNpvContent(content: String?, subid: String, append: Boolean): Int {
        if (content.isNullOrBlank()) return 0
        val trimmed = content.trim()
        if (trimmed.startsWith("NPVT1")) {
            val serversJson = NpvtDecoder.decodeServers(trimmed) ?: return 0
            return parseNpvtServers(serversJson, subid, append)
        }
        val links = extractNpvLinks(content)
        if (links.isNotEmpty()) {
            return parseBatchConfig(links.joinToString("\n"), subid, append)
        }
        if (trimmed.startsWith("{") && trimmed.contains("\"outbounds\"")) {
            try {
                val config = CustomFmt.parse(trimmed) ?: return 0
                config.subscriptionId = subid
                config.description = generateDescription(config)
                if (!append) {
                    MmkvManager.removeServerViaSubid(subid)
                }
                val key = MmkvManager.encodeServerConfig("", config)
                MmkvManager.encodeServerRaw(key, trimmed)
                return 1
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to parse npv config JSON", e)
            }
        }
        return 0
    }

    private fun parseNmContent(content: String?, subid: String, append: Boolean): Int {
        if (content.isNullOrBlank()) return 0
        val links = NetModVault.toStandardLinks(content).toMutableList()
        if (links.isEmpty()) {
            NetModVault.decryptBlobLink(content)?.let { links.add(it) }
        }
        if (links.isEmpty()) return 0
        return parseBatchConfig(links.joinToString("\n"), subid, append)
    }

    private fun parseNpvtServers(serversJson: String, subid: String, append: Boolean): Int {
        try {
            val entries = JsonParser.parseString(serversJson).asJsonArray
            if (entries.size() == 0) return 0

            val removedSelected = getRemovedSelectedProfile(subid, append)
            if (!append) {
                MmkvManager.removeServerViaSubid(subid)
            }

            val serverGuids = MmkvManager.decodeServerList(subid)
            val keyToProfile = mutableMapOf<String, ProfileItem>()
            var guidsChanged = false
            var firstKey: String? = null
            var count = 0

            for (i in entries.size() - 1 downTo 0) {
                val entry = entries.get(i).takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val profile = entry.get("v2rayProfile")?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val raw = profile.get("v2rayJson")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                if (raw.isBlank()) continue
                val config = runCatching { CustomFmt.parse(raw) }.getOrNull() ?: continue
                if (config.remarks.isBlank()) {
                    config.remarks = entry.get("name")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                }
                config.subscriptionId = subid
                config.description = generateDescription(config)

                val key = Utils.getUuid()
                MmkvManager.encodeProfileDirect(key, JsonUtil.toJson(config))
                MmkvManager.encodeServerRaw(key, raw)
                if (!serverGuids.contains(key)) {
                    serverGuids.add(0, key)
                    guidsChanged = true
                }
                if (firstKey == null) firstKey = key
                keyToProfile[key] = config
                count += 1
            }

            if (guidsChanged) {
                MmkvManager.encodeServerList(serverGuids, subid)
            }
            if (count > 0) {
                val matchKey = findMatchedProfileKey(keyToProfile, removedSelected)
                if (matchKey != null) {
                    MmkvManager.setSelectServer(matchKey)
                } else if (MmkvManager.getSelectServer().isNullOrBlank() && firstKey != null) {
                    MmkvManager.setSelectServer(firstKey)
                }
            }
            return count
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to import npvt servers", e)
        }
        return 0
    }

    private fun parseBatchSubscription(servers: String?): Int {
        try {
            if (servers == null) {
                return 0
            }

            var count = 0
            servers.lines()
                .distinct()
                .forEach { str ->
                    if (Utils.isValidSubUrl(str)) {
                        count += importUrlAsSubscription(str)
                    }
                }
            return count
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to parse batch subscription", e)
        }
        return 0
    }

    private fun parseBatchConfig(servers: String?, subid: String, append: Boolean): Int {
        try {
            if (servers == null) {
                return 0
            }
            // Find the currently selected server that belongs to the same subscription before replacement.
            val removedSelected = getRemovedSelectedProfile(subid, append)

            val subItem = MmkvManager.decodeSubscription(subid)

            // Parse all configs first (no I/O during parsing)
            val configs = mutableListOf<ProfileItem>()
            servers.lines()
                .distinct()
                .reversed()
                .forEach {
                    val config = parseConfig(it, subid, subItem)
                    if (config != null) {
                        configs.add(config)
                    }
                }

            // Batch save all parsed configs (only one serverList read/write)
            if (configs.isNotEmpty()) {
                if (!append) {
                    MmkvManager.removeServerViaSubid(subid)
                }
                val keyToProfile = batchSaveConfigs(configs, subid)
                val matchKey = findMatchedProfileKey(keyToProfile, removedSelected)
                matchKey?.let { MmkvManager.setSelectServer(it) }
            }

            return configs.size
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to parse batch config", e)
        }
        return 0
    }

    private fun parseAetherConfig(text: String, subid: String, append: Boolean): Int {
        try {
            val identity = AetherFmt.parseIdentity(text) ?: return 0
            val masque = if (identity.keyPem.isNotBlank()) {
                WarpRegistrar.fetchMasqueConfig(identity.deviceId, identity.accessToken)
            } else {
                null
            }
            val configs = AetherFmt.toProfiles(identity, masque)
            if (configs.isEmpty()) return 0
            val removedSelected = getRemovedSelectedProfile(subid, append)
            if (!append) {
                MmkvManager.removeServerViaSubid(subid)
            }
            configs.forEach {
                it.subscriptionId = subid
                it.description = generateDescription(it)
            }
            val keyToProfile = batchSaveConfigs(configs, subid)
            val matchKey = findMatchedProfileKey(keyToProfile, removedSelected)
            matchKey?.let { MmkvManager.setSelectServer(it) }
            return configs.size
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to parse Aether config", e)
        }
        return 0
    }

    private fun batchSaveConfigs(configs: List<ProfileItem>, subid: String): Map<String, ProfileItem> {
        val keyToProfile = mutableMapOf<String, ProfileItem>()

        // Read serverList once
        val serverList = MmkvManager.decodeServerList(subid)

        configs.forEach { config ->
            val key = Utils.getUuid()
            // Save profile directly without updating serverList
            MmkvManager.encodeProfileDirect(key, JsonUtil.toJson(config))

            if (!serverList.contains(key)) {
                serverList.add(0, key)
            }
            keyToProfile[key] = config
        }

        // Write serverList once
        MmkvManager.encodeServerList(serverList, subid)
        return keyToProfile
    }

    private fun findMatchedProfileKey(keyToProfile: Map<String, ProfileItem>, target: ProfileItem?): String? {
        if (keyToProfile.isEmpty()) return null
        if (target == null) return null

        // Level 0: Full match (remarks + server + port + password)
        if (target.remarks.isNotBlank()) {
            keyToProfile.entries.firstOrNull { (_, saved) ->
                isSameText(saved.remarks, target.remarks) &&
                        isSameText(saved.server, target.server) &&
                        isSameText(saved.serverPort, target.serverPort) &&
                        isSameText(saved.password, target.password)
            }?.key?.let { return it }
        }

        // Level 1: Match by remarks
        if (target.remarks.isNotBlank()) {
            keyToProfile.entries.firstOrNull { (_, saved) ->
                isSameText(saved.remarks, target.remarks)
            }?.key?.let { return it }
        }

        // Level 2: Exact match (server + port + password)
        keyToProfile.entries.firstOrNull { (_, saved) ->
            isSameText(saved.server, target.server) &&
                    isSameText(saved.serverPort, target.serverPort) &&
                    isSameText(saved.password, target.password)
        }?.key?.let { return it }

        // Level 3: Match by server + port
        keyToProfile.entries.firstOrNull { (_, saved) ->
            isSameText(saved.server, target.server) &&
                    isSameText(saved.serverPort, target.serverPort)
        }?.key?.let { return it }

        // Level 4: Match by server only
        keyToProfile.entries.firstOrNull { (_, saved) ->
            isSameText(saved.server, target.server)
        }?.key?.let { return it }

        // If old selected node cannot be matched, fall back to the first imported config.
        return keyToProfile.keys.firstOrNull()
    }

    private fun getRemovedSelectedProfile(subid: String, append: Boolean): ProfileItem? {
        if (subid.isBlank() || append) return null

        return MmkvManager.getSelectServer()
            .takeIf { it?.isNotBlank() == true }
            ?.let { MmkvManager.decodeServerConfig(it) }
            ?.takeIf { it.subscriptionId == subid }
    }

    private fun isSameText(left: String?, right: String?): Boolean {
        if (left.isNullOrBlank() || right.isNullOrBlank()) return false
        return left.trim().equals(right.trim(), ignoreCase = true)
    }

    private fun parseCustomConfigServer(server: String?, subid: String, append: Boolean): Int {
        if (server == null) {
            return 0
        }
        if (server.contains("inbounds")
            && server.contains("outbounds")
            && server.contains("routing")
        ) {
            try {
                val serverList: Array<Any> =
                    JsonUtil.fromJson(server, Array<Any>::class.java) ?: arrayOf()

                if (serverList.isNotEmpty()) {
                    val removedSelected = getRemovedSelectedProfile(subid, append)
                    if (!append) {
                        MmkvManager.removeServerViaSubid(subid)
                    }
                    var count = 0
                    val keyToProfile = mutableMapOf<String, ProfileItem>()
                    val serverGuids = MmkvManager.decodeServerList(subid)
                    var guidsChanged = false
                    var firstKey: String? = null
                    for (srv in serverList.reversed()) {
                        val config = CustomFmt.parse(JsonUtil.toJson(srv)) ?: continue
                        config.subscriptionId = subid
                        config.description = generateDescription(config)
                        val key = Utils.getUuid()
                        MmkvManager.encodeProfileDirect(key, JsonUtil.toJson(config))
                        MmkvManager.encodeServerRaw(key, JsonUtil.toJsonPretty(srv) ?: "")
                        if (!serverGuids.contains(key)) {
                            serverGuids.add(0, key)
                            guidsChanged = true
                        }
                        if (firstKey == null) firstKey = key
                        keyToProfile[key] = config
                        count += 1
                    }
                    if (guidsChanged) {
                        MmkvManager.encodeServerList(serverGuids, subid)
                    }
                    if (count > 0) {
                        val matchKey = findMatchedProfileKey(keyToProfile, removedSelected)
                        if (matchKey != null) {
                            MmkvManager.setSelectServer(matchKey)
                        } else if (MmkvManager.getSelectServer().isNullOrBlank() && firstKey != null) {
                            MmkvManager.setSelectServer(firstKey)
                        }
                    }
                    return count
                }
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to parse custom config server JSON array", e)
            }

            try {
                // For compatibility
                val config = CustomFmt.parse(server) ?: return 0
                config.subscriptionId = subid
                config.description = generateDescription(config)
                if (!append) {
                    MmkvManager.removeServerViaSubid(subid)
                }
                val key = MmkvManager.encodeServerConfig("", config)
                MmkvManager.encodeServerRaw(key, server)
                return 1
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to parse custom config server as single config", e)
            }
            return 0
        } else if (server.startsWith("[Interface]") && server.contains("[Peer]")) {
            try {
                val config = WireguardFmt.parseWireguardConfFile(server) ?: return R.string.toast_incorrect_protocol
                config.description = generateDescription(config)
                if (!append) {
                    MmkvManager.removeServerViaSubid(subid)
                }
                val key = MmkvManager.encodeServerConfig("", config)
                MmkvManager.encodeServerRaw(key, server)
                return 1
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to parse WireGuard config file", e)
            }
            return 0
        } else {
            return 0
        }
    }

    fun parseSingleLink(str: String?): ProfileItem? {
        return parseConfig(str, "", null)
    }

    private fun parseConfig(
        str: String?,
        subid: String,
        subItem: SubscriptionItem?
    ): ProfileItem? {
        try {
            if (str == null || TextUtils.isEmpty(str)) {
                return null
            }

            val config = configFmtParsers.firstNotNullOfOrNull { (scheme, parser) ->
                if (str.startsWith(scheme)) parser(str) else null
            }

            if (config == null) {
                return null
            }

            // Apply filter
            if (subItem?.filter.isNotNullEmpty() && config.remarks.isNotNullEmpty()) {
                val matched = Regex(pattern = subItem?.filter.orEmpty())
                    .containsMatchIn(input = config.remarks)
                if (!matched) return null
            }

            config.subscriptionId = subid
            config.description = generateDescription(config)

            if (str.startsWith(AppConfig.V2RAYNFMTS, ignoreCase = true)
                && config.policyGroupSubscriptionId == "self"
            ) {
                config.policyGroupSubscriptionId = subid
            }

            return config
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to parse config", e)
            return null
        }
    }

    fun updateConfigViaSubAll(): SubscriptionUpdateResult {
        return try {
            val subscriptions = MmkvManager.decodeSubscriptions()
            subscriptions.fold(SubscriptionUpdateResult()) { acc, subscription ->
                acc + updateConfigViaSub(subscription)
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to update config via all subscriptions", e)
            SubscriptionUpdateResult()
        }
    }

    fun updateConfigViaSub(it: SubscriptionCache): SubscriptionUpdateResult {
        try {
            // Check if disabled
            if (!it.subscription.enabled) {
                return SubscriptionUpdateResult(skipCount = 1)
            }

            // Validate subscription info
            if (TextUtils.isEmpty(it.guid)
                || TextUtils.isEmpty(it.subscription.remarks)
                || TextUtils.isEmpty(it.subscription.url)
            ) {
                return SubscriptionUpdateResult(skipCount = 1)
            }

            val url = HttpUtil.toIdnUrl(it.subscription.url)
            if (!Utils.isValidUrl(url)) {
                return SubscriptionUpdateResult(failureCount = 1)
            }
            if (!it.subscription.allowInsecureUrl) {
                if (!Utils.isValidSubUrl(url)) {
                    return SubscriptionUpdateResult(failureCount = 1)
                }
            }
            LogUtil.i(AppConfig.TAG, url)

            var configText = fetchSubscriptionText(it.subscription, url)
            if (configText.isEmpty() && it.subscription.backupUrl.isNotBlank()) {
                val backupUrl = HttpUtil.toIdnUrl(it.subscription.backupUrl)
                if (Utils.isValidUrl(backupUrl) &&
                    (it.subscription.allowInsecureUrl || Utils.isValidSubUrl(backupUrl))
                ) {
                    LogUtil.i(AppConfig.TAG, "Primary subscription URL failed, trying backup")
                    configText = fetchSubscriptionText(it.subscription, backupUrl)
                }
            }
            if (configText.isEmpty()) {
                return SubscriptionUpdateResult(failureCount = 1)
            }

            val count = parseConfigViaSub(configText, it.guid, false)
            if (count > 0) {
                it.subscription.lastUpdated = System.currentTimeMillis()
                MmkvManager.encodeSubscription(it.guid, it.subscription)
                LogUtil.i(AppConfig.TAG, "Subscription updated: ${it.subscription.remarks}, $count configs")
                return SubscriptionUpdateResult(
                    configCount = count,
                    successCount = 1
                )
            } else {
                // Got response but no valid configs parsed
                return SubscriptionUpdateResult(failureCount = 1)
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to update config via subscription", e)
            return SubscriptionUpdateResult(failureCount = 1)
        }
    }

    private fun fetchSubscriptionText(sub: SubscriptionItem, url: String): String {
        val userAgent = sub.userAgent
        val requestHeaders = sub.requestHeaders
        val proxyUsername = SettingsManager.getSocksUsername()
        val proxyPassword = SettingsManager.getSocksPassword()

        var configText = try {
            val httpPort = SettingsManager.getHttpPort()
            HttpUtil.getUrlContentWithUserAgent(
                UrlContentRequest(
                    url = url,
                    userAgent = userAgent,
                    requestHeaders = requestHeaders,
                    timeout = 15000,
                    httpPort = httpPort,
                    proxyUsername = proxyUsername,
                    proxyPassword = proxyPassword
                )
            )
        } catch (e: Exception) {
            LogUtil.e(AppConfig.ANG_PACKAGE, "Update subscription: proxy not ready or other error", e)
            ""
        }
        if (configText.isEmpty()) {
            configText = try {
                HttpUtil.getUrlContentWithUserAgent(
                    UrlContentRequest(
                        url = url,
                        userAgent = userAgent,
                        requestHeaders = requestHeaders
                    )
                )
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Update subscription: Failed to get URL content with user agent", e)
                ""
            }
        }
        return configText
    }

    fun removeInvalidServer(subId: String) {
        val serverList = MmkvManager.decodeServerList(subId)
        val invalidServers = serverList.filter {
            val aff = MmkvManager.decodeServerAffiliationInfo(it)
            aff != null && aff.testDelayMillis < 0L
        }
        MmkvManager.removeServers(invalidServers, subId)
    }

    fun sortByTestResultsForSub(subId: String) {
        val serverList = MmkvManager.decodeServerList(subId)
        if (serverList.isEmpty()) return

        val sorted = serverList
            .map { guid ->
                val delay =
                    MmkvManager.decodeServerAffiliationInfo(guid)?.testDelayMillis ?: 0L
                guid to if (delay <= 0L) Long.MAX_VALUE else delay
            }
            .sortedBy { it.second }
            .map { it.first }
            .toMutableList()
        MmkvManager.encodeServerList(sorted, subId)
    }

    private fun parseConfigViaSub(server: String?, subid: String, append: Boolean): Int {
        var count = parseBatchConfig(Utils.decode(server), subid, append)
        if (count <= 0) {
            count = parseBatchConfig(server, subid, append)
        }
        if (count <= 0) {
            count = parseCustomConfigServer(server, subid, append)
        }
        return count
    }

    private fun importUrlAsSubscription(url: String): Int {
        val subscriptions = MmkvManager.decodeSubscriptions()
        subscriptions.forEach {
            if (it.subscription.url == url) {
                return 0
            }
        }
        val uri = URI(Utils.fixIllegalUrl(url))
        val subItem = SubscriptionItem()
        subItem.remarks = uri.fragment ?: "import sub"
        subItem.url = url
        MmkvManager.encodeSubscription("", subItem)
        return 1
    }

    fun generateDescription(profile: ProfileItem): String {
        // Hide xxx:xxx:***/xxx.xxx.xxx.***
        val server = profile.server
        val port = profile.serverPort
        if (server.isNullOrBlank() && port.isNullOrBlank()) return ""

        val addrPart = server?.let {
            if (it.contains(":"))
                it.split(":").take(2).joinToString(":", postfix = ":***")
            else
                it.split('.').dropLast(1).joinToString(".", postfix = ".***")
        } ?: ""

        return "$addrPart : ${port ?: ""}"
    }
}
