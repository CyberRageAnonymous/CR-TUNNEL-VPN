package com.cr.tunnel.ui

import android.os.Bundle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cr.tunnel.AppConfig
import com.cr.tunnel.R
import com.cr.tunnel.ui.base.BaseComponentActivity
import com.cr.tunnel.ui.compose.AppTopBar
import com.cr.tunnel.ui.compose.PreferenceGroupHeader
import com.cr.tunnel.ui.compose.SettingsMenuItem
import com.cr.tunnel.util.Utils

class CreditsActivity : BaseComponentActivity() {

    @Composable
    override fun ScreenContent() {
        CreditsScreen(onBackClick = { finish() })
    }
}

private data class CreditProject(val name: String, val url: String)

private val creditProjects = listOf(
    CreditProject("Xray-core", "https://github.com/XTLS/Xray-core"),
    CreditProject("AndroidLibXrayLite", "https://github.com/2dust/AndroidLibXrayLite"),
    CreditProject("v2rayNG", "https://github.com/2dust/v2rayNG"),
    CreditProject("hev-socks5-tunnel", "https://github.com/heiher/hev-socks5-tunnel"),
    CreditProject("Aether", "https://github.com/CluvexStudio/Aether"),
    CreditProject("3x-ui", "https://github.com/MHSanaei/3x-ui"),
    CreditProject("PattNG", "https://github.com/patterniha/PattNG"),
)

@Composable
fun CreditsScreen(onBackClick: () -> Unit) {
    val context = LocalContext.current

    Scaffold(
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets,
        topBar = {
            AppTopBar(
                title = stringResource(R.string.title_sources_credits),
                onBackClick = onBackClick
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                text = stringResource(R.string.credits_intro),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )
            PreferenceGroupHeader(title = stringResource(R.string.title_sources_credits))
            creditProjects.forEach { project ->
                SettingsMenuItem(
                    icon = painterResource(R.drawable.ic_source_code_24dp),
                    title = project.name,
                    onClick = { Utils.openUri(context, project.url) }
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.credits_note),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )
            SettingsMenuItem(
                icon = painterResource(R.drawable.ic_telegram_24dp),
                title = stringResource(R.string.credits_telegram_dm),
                onClick = { Utils.openUri(context, AppConfig.TG_CHANNEL_URL) }
            )
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
