package com.cr.tunnel.ui.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cr.tunnel.AppConfig
import com.cr.tunnel.R
import com.cr.tunnel.dto.entities.ProfileItem
import com.cr.tunnel.enums.EConfigType
import com.cr.tunnel.extension.toast
import com.cr.tunnel.ui.compose.FormDropdownField
import com.cr.tunnel.ui.compose.FormTextField
import com.cr.tunnel.ui.compose.PreferenceGroupHeader
import com.cr.tunnel.util.JsonUtil

class ServerMasqueActivity : BaseServerActivity() {

    override val serverConfigType: EConfigType = EConfigType.MASQUE

    @Composable
    override fun ScreenContent() {
        val uiState = rememberSaveable(saver = ServerUiState.Saver) {
            ServerUiState.from(initialConfig = initialConfig).apply {
                if (localAddress.isBlank()) localAddress = AppConfig.MASQUE_LOCAL_ADDRESS_V4
                if (remoteDNS.isBlank()) remoteDNS = AppConfig.MASQUE_LOCAL_REMOTE_DNS
                if (alpn.isBlank()) alpn = ALPN_H3
            }
        }.apply {
            configType = EConfigType.MASQUE
            streamSecurity = AppConfig.TLS
        }

        ServerEditorScaffold(
            title = serverConfigType.toString(),
            onSaveClick = { saveServer(uiState) }
        ) {
            CommonBasicFields(uiState)
            MasqueProtocolFields(uiState)
            PreferenceGroupHeader(title = stringResource(R.string.server_lab_stream_security))
            MasqueSecurityFields(uiState)
        }
    }

    @Composable
    private fun MasqueProtocolFields(state: ServerUiState) {
        FormTextField(
            stringResource(R.string.server_lab_request_host_masque),
            state.host,
            { state.host = it }
        )
        FormTextField(
            stringResource(R.string.server_lab_path_masque),
            state.path,
            { state.path = it }
        )
        FormTextField(
            stringResource(R.string.sub_setting_request_headers),
            state.headers,
            { state.headers = it }
        )
        FormTextField(
            stringResource(R.string.server_lab_remote_dns),
            state.remoteDNS,
            { state.remoteDNS = it },
            supportingText = stringResource(
                R.string.server_lab_remote_dns_hint,
                AppConfig.MASQUE_LOCAL_REMOTE_DNS
            )
        )
        PreferenceGroupHeader(title = stringResource(R.string.server_lab_masque_warp_settings))
        FormTextField(
            stringResource(R.string.server_lab_local_address),
            state.localAddress,
            { state.localAddress = it },
            supportingText = stringResource(
                R.string.server_lab_local_address_hint,
                "${AppConfig.MASQUE_LOCAL_ADDRESS_V4},${AppConfig.MASQUE_LOCAL_ADDRESS_V6}"
            )
        )
        FormTextField(
            stringResource(R.string.server_lab_masque_warp_private_key),
            state.secretKey,
            { state.secretKey = it }
        )
        FormTextField(
            stringResource(R.string.server_lab_masque_warp_public_key),
            state.publicKey,
            { state.publicKey = it }
        )
    }

    @Composable
    private fun MasqueSecurityFields(state: ServerUiState) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FormTextField(
                stringResource(R.string.server_lab_sni),
                state.sni,
                { state.sni = it }
            )
            FormDropdownField(
                stringResource(R.string.server_lab_stream_alpn),
                state.alpn,
                stringArrayResource(R.array.streamsecurity_alpn_masque).toList(),
                { state.alpn = it }
            )
            if (state.alpn == ALPN_H2) {
                FormDropdownField(
                    stringResource(R.string.server_lab_stream_fingerprint),
                    state.fingerPrint,
                    stringArrayResource(R.array.streamsecurity_utls).toList(),
                    { state.fingerPrint = it }
                )
            }
        }
    }

    override fun validateProtocolConfig(config: ProfileItem): Boolean {
        if (!config.headers.isNullOrBlank()) {
            val headers = try {
                JsonUtil.parseString(config.headers.orEmpty())
            } catch (_: Exception) {
                null
            }
            if (headers == null || headers.entrySet().any { !it.value.isJsonPrimitive || !it.value.asJsonPrimitive.isString }) {
                toast(R.string.sub_setting_request_headers)
                return false
            }
        }
        config.security = AppConfig.TLS
        config.insecure = false
        config.alpn = config.alpn
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: ALPN_H3
        return config.alpn == ALPN_H2 || config.alpn == ALPN_H3
    }

    private companion object {
        const val ALPN_H2 = "h2"
        const val ALPN_H3 = "h3"
    }
}
