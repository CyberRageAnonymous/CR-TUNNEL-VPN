package com.cr.tunnel.ui.main

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cr.tunnel.R
import com.cr.tunnel.handler.StatsManager
import com.cr.tunnel.ui.compose.LocalDarkTheme
import com.cr.tunnel.ui.compose.LocalNeonTheme
import com.cr.tunnel.ui.compose.LocalV2rayTheme
import com.cr.tunnel.ui.compose.NeonHairline
import com.cr.tunnel.ui.compose.glassDialogColor
import com.cr.tunnel.ui.compose.glassSurface
import com.cr.tunnel.ui.compose.neonCyan
import com.cr.tunnel.ui.compose.neonPurple
import com.cr.tunnel.ui.compose.v2rayOrange
import kotlin.math.PI
import kotlin.math.sin

enum class MainTab(@androidx.annotation.DrawableRes val iconRes: Int, @androidx.annotation.StringRes val labelRes: Int) {
    Home(R.drawable.ic_home_24dp, R.string.nav_home),
    Configs(R.drawable.ic_configs_24dp, R.string.nav_configs),
    Stats(R.drawable.ic_stats_24dp, R.string.nav_stats),
    Settings(R.drawable.ic_settings_24dp, R.string.nav_settings)
}

private val NeonCyan = Color(0xFF00E5FF)
private val NeonPurple = Color(0xFFA855F7)

@Composable
fun MainBottomBar(
    selectedTab: MainTab,
    onTabSelected: (MainTab) -> Unit
) {
    val isDarkTheme = LocalDarkTheme.current
    val isNeon = LocalNeonTheme.current
    val isV2ray = LocalV2rayTheme.current

    val transition = rememberInfiniteTransition(label = "neonNav")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4000, easing = LinearEasing)),
        label = "navPhase"
    )
    val shift = (sin(phase * 2 * PI).toFloat() + 1f) / 2f
    val selectedColor = when {
        isV2ray -> v2rayOrange
        isNeon -> lerp(neonCyan, neonPurple, shift)
        else -> NeonCyan
    }

    Column {
        if (isNeon) {
            NeonHairline()
        }
        NavigationBar(
            containerColor = when {
                isV2ray -> MaterialTheme.colorScheme.surface
                isNeon -> Color(0xF2000000)
                isDarkTheme -> Color(0xF00F1530)
                else -> Color(0xF5FFFFFF)
            },
            tonalElevation = 0.dp
        ) {
            MainTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                NavigationBarItem(
                    selected = selected,
                    onClick = { onTabSelected(tab) },
                    icon = {
                        Box(contentAlignment = Alignment.Center) {
                            if (isNeon && selected) {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .drawWithCache {
                                            val center =
                                                Offset(size.width / 2f, size.height / 2f)
                                            onDrawBehind {
                                                drawCircle(
                                                    brush = Brush.radialGradient(
                                                        colors = listOf(
                                                            selectedColor.copy(alpha = 0.40f),
                                                            selectedColor.copy(alpha = 0.12f),
                                                            Color.Transparent
                                                        ),
                                                        center = center,
                                                        radius = size.minDimension / 2f
                                                    ),
                                                    radius = size.minDimension / 2f,
                                                    center = center
                                                )
                                            }
                                        }
                                )
                            }
                            Icon(
                                painter = painterResource(tab.iconRes),
                                contentDescription = stringResource(tab.labelRes),
                                tint = if (selected) selectedColor
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    label = {
                        Text(
                            text = stringResource(tab.labelRes),
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) selectedColor
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = selectedColor,
                        selectedTextColor = selectedColor,
                        indicatorColor = when {
                            isV2ray -> v2rayOrange.copy(alpha = 0.14f)
                            isNeon -> selectedColor.copy(alpha = 0.18f)
                            isDarkTheme -> Color(0x2200E5FF)
                            else -> Color(0x1F00A8C4)
                        },
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
            }
        }
    }
}

@Composable
fun StatsPage(
    isRunning: Boolean,
    uplinkSpeed: String,
    downlinkSpeed: String,
    totalUplink: String,
    totalDownlink: String,
    connectedAtMs: Long?,
    statusText: String,
    modifier: Modifier = Modifier
) {
    val isDarkTheme = LocalDarkTheme.current
    var now by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(System.currentTimeMillis()) }

    androidx.compose.runtime.LaunchedEffect(isRunning) {
        while (isRunning) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .glassSurface(
                    darkTheme = isDarkTheme,
                    cornerRadius = 18.dp,
                    fillAlpha = if (isDarkTheme) 0.12f else 0.18f,
                    edgeAlpha = 0.4f,
                    flat = LocalV2rayTheme.current
                )
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .background(
                        when {
                            LocalV2rayTheme.current && isRunning -> Color(0xFF009966)
                            LocalV2rayTheme.current -> v2rayOrange
                            isRunning -> Color(0xFF00E5FF)
                            else -> Color(0xFFA855F7)
                        },
                        RoundedCornerShape(6.dp)
                    )
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = if (isRunning) stringResource(R.string.stats_connected)
                    else stringResource(R.string.stats_disconnected),
                    style = MaterialTheme.typography.titleMedium,
                    color = when {
                        LocalV2rayTheme.current && isRunning -> Color(0xFF009966)
                        LocalV2rayTheme.current -> v2rayOrange
                        isRunning -> Color(0xFF00E5FF)
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }

        StatCard(
            title = stringResource(R.string.stats_speed),
            items = listOf(
                stringResource(R.string.stats_downlink) to downlinkSpeed,
                stringResource(R.string.stats_uplink) to uplinkSpeed
            ),
            isDarkTheme = isDarkTheme
        )

        StatCard(
            title = stringResource(R.string.stats_session_title),
            items = listOf(
                stringResource(R.string.stats_downlink) to totalDownlink,
                stringResource(R.string.stats_uplink) to totalUplink
            ),
            isDarkTheme = isDarkTheme
        )

        StatCard(
            title = stringResource(R.string.stats_uptime),
            items = listOf(
                if (isRunning && connectedAtMs != null) {
                    formatElapsedForStats(connectedAtMs, now)
                } else {
                    "—"
                } to ""
            ),
            isDarkTheme = isDarkTheme
        )

        val snapshot = StatsManager.snapshot()
        StatCard(
            title = stringResource(R.string.stats_today_title),
            items = listOf(
                stringResource(R.string.stats_downlink) to StatsManager.formatBytes(snapshot.todayDown),
                stringResource(R.string.stats_uplink) to StatsManager.formatBytes(snapshot.todayUp),
                stringResource(R.string.stats_total) to StatsManager.formatBytes(snapshot.todayDown + snapshot.todayUp)
            ),
            isDarkTheme = isDarkTheme
        )

        StatCard(
            title = stringResource(R.string.stats_month_title),
            items = listOf(
                stringResource(R.string.stats_downlink) to StatsManager.formatBytes(snapshot.monthDown),
                stringResource(R.string.stats_uplink) to StatsManager.formatBytes(snapshot.monthUp),
                stringResource(R.string.stats_total) to StatsManager.formatBytes(snapshot.monthDown + snapshot.monthUp)
            ),
            isDarkTheme = isDarkTheme
        )

        var showResetConfirm by androidx.compose.runtime.remember {
            androidx.compose.runtime.mutableStateOf(false)
        }
        Button(
            onClick = { showResetConfirm = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.stats_reset))
        }

        if (showResetConfirm) {
            AlertDialog(
                onDismissRequest = { showResetConfirm = false },
                title = { Text(stringResource(R.string.stats_reset)) },
                text = { Text(stringResource(R.string.stats_reset_confirm)) },
                confirmButton = {
                    TextButton(onClick = {
                        StatsManager.reset()
                        showResetConfirm = false
                    }) {
                        Text(stringResource(R.string.action_ok))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showResetConfirm = false }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
                containerColor = glassDialogColor()
            )
        }
    }
}

@Composable
private fun StatCard(
    title: String,
    items: List<Pair<String, String>>,
    isDarkTheme: Boolean
) {
    val isV2ray = LocalV2rayTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(
                darkTheme = isDarkTheme,
                cornerRadius = 18.dp,
                fillAlpha = if (isDarkTheme) 0.12f else 0.18f,
                edgeAlpha = 0.35f,
                flat = isV2ray
            )
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = if (isV2ray) v2rayOrange else Color(0xFF00E5FF),
            fontWeight = FontWeight.Bold
        )
        items.forEach { (label, value) ->
            if (label.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = value,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsPage(
    onNavigate: (MainDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    val isDarkTheme = LocalDarkTheme.current
    val items = listOf(
        MainDestination.Subscriptions,
        MainDestination.PerAppProxy,
        MainDestination.Routing,
        MainDestination.UserAssets,
        MainDestination.Settings,
        MainDestination.Community,
        MainDestination.Promotion,
        MainDestination.Logcat,
        MainDestination.CheckUpdate,
        MainDestination.BackupRestore,
        MainDestination.About
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items.forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassSurface(
                        darkTheme = isDarkTheme,
                        cornerRadius = 16.dp,
                        fillAlpha = if (isDarkTheme) 0.10f else 0.20f,
                        edgeAlpha = 0.32f,
                        flat = LocalV2rayTheme.current
                    )
                    .clickable { onNavigate(item) }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(item.iconRes),
                    contentDescription = null,
                    tint = when {
                        LocalV2rayTheme.current -> v2rayOrange
                        item == MainDestination.Settings -> NeonPurple
                        else -> NeonCyan
                    },
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Text(
                    text = stringResource(item.labelRes),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

private fun formatElapsedForStats(connectedAtMs: Long, now: Long = System.currentTimeMillis()): String {
    val totalSeconds = (now - connectedAtMs).coerceAtLeast(0L) / 1000
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return if (h > 0) String.format("%02d:%02d:%02d", h, m, s)
    else String.format("%02d:%02d", m, s)
}