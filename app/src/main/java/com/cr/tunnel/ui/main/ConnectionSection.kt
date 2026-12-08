package com.cr.tunnel.ui.main

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cr.tunnel.R
import com.cr.tunnel.ui.compose.LocalEmeraldTheme
import com.cr.tunnel.ui.compose.LocalNeonTheme
import com.cr.tunnel.ui.compose.LocalV2rayTheme
import com.cr.tunnel.ui.compose.colorPing
import com.cr.tunnel.ui.compose.colorFabInactiveDark
import com.cr.tunnel.ui.compose.colorFabInactiveLight
import com.cr.tunnel.ui.compose.glassCyan
import com.cr.tunnel.ui.compose.glassSurface
import com.cr.tunnel.ui.compose.neonCyan
import com.cr.tunnel.ui.compose.neonPink
import com.cr.tunnel.ui.compose.neonPurple
import com.cr.tunnel.ui.compose.neonRingGlow
import com.cr.tunnel.ui.compose.v2rayOrange
import kotlinx.coroutines.delay

private val NeonCyan = Color(0xFF00E5FF)
private val NeonPurple = Color(0xFFA855F7)
private val EmeraldGreen = Color(0xFF34D399)
private val EmeraldLime = Color(0xFFA3E635)
private val V2rayGreen = Color(0xFF009966)

@Composable
fun ConnectionSection(
    displayText: String,
    isRunning: Boolean,
    isConnecting: Boolean,
    isAutoOptimizing: Boolean,
    isDarkTheme: Boolean,
    connectedAtMs: Long?,
    uplinkSpeed: String,
    downlinkSpeed: String,
    totalUplink: String,
    totalDownlink: String,
    modifier: Modifier = Modifier,
    emeraldLayout: Boolean = false,
    v2rayLayout: Boolean = false,
    onToggle: () -> Unit,
    onTest: () -> Unit,
    onAutoOptimize: () -> Unit,
    onCancelAutoOptimize: () -> Unit,
    onImportQr: () -> Unit = {},
    onImportClipboard: () -> Unit = {},
    onImportFile: () -> Unit = {}
) {
    var elapsedSeconds by remember { mutableStateOf(0L) }

    LaunchedEffect(isRunning) {
        if (isRunning) {
            elapsedSeconds = 0L
            while (true) {
                delay(1000)
                if (connectedAtMs != null) {
                    elapsedSeconds = (System.currentTimeMillis() - connectedAtMs) / 1000
                }
            }
        }
    }

    if (v2rayLayout) {
        Box(
            modifier = modifier.fillMaxSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .align(Alignment.TopCenter)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ProtectedBanner(
                    isDarkTheme = isDarkTheme,
                    isRunning = isRunning,
                    isAutoOptimizing = isAutoOptimizing,
                    onAutoOptimize = onAutoOptimize,
                    onCancelAutoOptimize = onCancelAutoOptimize
                )

                Spacer(modifier = Modifier.height(14.dp))

                if (isRunning) {
                    ConnectionStatsBar(
                        isDarkTheme = isDarkTheme,
                        uplinkSpeed = uplinkSpeed,
                        downlinkSpeed = downlinkSpeed,
                        totalUplink = totalUplink,
                        totalDownlink = totalDownlink
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                }

                TrafficHistoryCard(
                    uplinkSpeed = uplinkSpeed,
                    downlinkSpeed = downlinkSpeed,
                    isDarkTheme = isDarkTheme
                )

                // Keeps the last row clear of the floating connection bar.
                Spacer(modifier = Modifier.height(120.dp))
            }

            V2rayConnectionBar(
                statusText = displayText,
                isRunning = isRunning,
                isConnecting = isConnecting,
                isDarkTheme = isDarkTheme,
                onToggle = onToggle,
                onTest = onTest,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
            )
        }
        return
    }

    if (emeraldLayout) {
        Box(
            modifier = modifier.fillMaxSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .align(Alignment.TopCenter)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ProtectedBanner(
                    isDarkTheme = isDarkTheme,
                    isRunning = isRunning,
                    isAutoOptimizing = isAutoOptimizing,
                    onAutoOptimize = onAutoOptimize,
                    onCancelAutoOptimize = onCancelAutoOptimize
                )
                Spacer(modifier = Modifier.height(14.dp))

                TestPillButton(onClick = onTest)

                Spacer(modifier = Modifier.height(12.dp))

                // Quick import actions sit in the top band, right under the
                // test pill, so they can never collide with the fixed
                // connect circle further down the screen.
                QuickActionsRow(
                    onImportQr = onImportQr,
                    onImportClipboard = onImportClipboard,
                    onImportFile = onImportFile
                )

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = displayText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isRunning) colorPing else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(16.dp))

                if (isRunning) {
                    ConnectionStatsBar(
                        isDarkTheme = isDarkTheme,
                        uplinkSpeed = uplinkSpeed,
                        downlinkSpeed = downlinkSpeed,
                        totalUplink = totalUplink,
                        totalDownlink = totalDownlink
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                }

                TrafficHistoryCard(
                    uplinkSpeed = uplinkSpeed,
                    downlinkSpeed = downlinkSpeed,
                    isDarkTheme = isDarkTheme
                )

                // Clears the fixed connect circle below.
                Spacer(modifier = Modifier.height(200.dp))
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ConnectionCircle(
                    isRunning = isRunning,
                    isConnecting = isConnecting,
                    isDarkTheme = isDarkTheme,
                    elapsedSeconds = elapsedSeconds,
                    onClick = onToggle
                )
            }
        }
        return
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ProtectedBanner(
            isDarkTheme = isDarkTheme,
            isRunning = isRunning,
            isAutoOptimizing = isAutoOptimizing,
            onAutoOptimize = onAutoOptimize,
            onCancelAutoOptimize = onCancelAutoOptimize
        )
        Spacer(modifier = Modifier.height(14.dp))

        ConnectionCircle(
            isRunning = isRunning,
            isConnecting = isConnecting,
            isDarkTheme = isDarkTheme,
            elapsedSeconds = elapsedSeconds,
            onClick = onToggle
        )

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = displayText,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onTest),
            style = MaterialTheme.typography.bodyMedium,
            color = if (isRunning) colorPing else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(16.dp))

        if (isRunning) {
            ConnectionStatsBar(
                isDarkTheme = isDarkTheme,
                uplinkSpeed = uplinkSpeed,
                downlinkSpeed = downlinkSpeed,
                totalUplink = totalUplink,
                totalDownlink = totalDownlink
            )
            Spacer(modifier = Modifier.height(16.dp))
        }

        TrafficHistoryCard(
            uplinkSpeed = uplinkSpeed,
            downlinkSpeed = downlinkSpeed,
            isDarkTheme = isDarkTheme
        )
    }
}

@Composable
private fun TestPillButton(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth(0.85f)
            .clip(RoundedCornerShape(50))
            .background(
                Brush.linearGradient(listOf(Color(0x3334D399), Color(0x1F34D399)))
            )
            .border(1.dp, Color(0x6634D399), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_flash_on_24dp),
            contentDescription = null,
            tint = EmeraldGreen,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.connection_test_pending),
            color = Color(0xFFA7F3D0),
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp
        )
    }
}

// Floating connection control modeled after the v2rayNG bottom bar: a status
// track that runs a latency test when tapped, plus a round start/stop knob
// pinned to the physical end of the bar.
@Composable
private fun V2rayConnectionBar(
    statusText: String,
    isRunning: Boolean,
    isConnecting: Boolean,
    isDarkTheme: Boolean,
    onToggle: () -> Unit,
    onTest: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(50))
                .clickable(onClick = onTest)
                .padding(start = 18.dp, end = 74.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(
                        if (isRunning) V2rayGreen
                        else MaterialTheme.colorScheme.outline
                    )
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .size(56.dp)
                .clip(CircleShape)
                .background(
                    when {
                        isRunning -> v2rayOrange
                        isDarkTheme -> colorFabInactiveDark
                        else -> colorFabInactiveLight
                    }
                )
                .clickable(onClick = onToggle),
            contentAlignment = Alignment.Center
        ) {
            if (isConnecting) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(24.dp)
                )
            } else {
                Icon(
                    painter = painterResource(
                        if (isRunning) R.drawable.ic_stop_24dp else R.drawable.ic_play_24dp
                    ),
                    contentDescription = stringResource(
                        if (isRunning) R.string.acc_stop else R.string.acc_start
                    ),
                    tint = Color.White,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
    }
}

@Composable
private fun QuickActionsRow(
    onImportQr: () -> Unit,
    onImportClipboard: () -> Unit,
    onImportFile: () -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        QuickActionButton(
            icon = painterResource(R.drawable.ic_qu_scan_24dp),
            description = stringResource(R.string.menu_item_import_config_qrcode),
            onClick = onImportQr
        )
        QuickActionButton(
            icon = painterResource(R.drawable.ic_copy),
            description = stringResource(R.string.menu_item_import_config_clipboard),
            onClick = onImportClipboard
        )
        QuickActionButton(
            icon = painterResource(R.drawable.ic_file_24dp),
            description = stringResource(R.string.menu_item_import_config_local),
            onClick = onImportFile
        )
    }
}

@Composable
private fun QuickActionButton(icon: Painter, description: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(Color(0x2934D399))
            .border(1.dp, Color(0x5534D399), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = icon,
            contentDescription = description,
            tint = Color(0xFF6EE7B7),
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
private fun ProtectedBanner(
    isDarkTheme: Boolean,
    isRunning: Boolean,
    isAutoOptimizing: Boolean,
    onAutoOptimize: () -> Unit,
    onCancelAutoOptimize: () -> Unit
) {
    val isEmerald = LocalEmeraldTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(
                darkTheme = isDarkTheme,
                cornerRadius = 18.dp,
                fillAlpha = if (isDarkTheme) 0.10f else 0.16f,
                edgeAlpha = 0.45f,
                flat = LocalV2rayTheme.current
            )
            .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(Color(0x3300E5FF), Color(0x33A855F7))), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(R.drawable.ic_lock_24dp),
                    contentDescription = null,
                    tint = colorPing,
                    modifier = Modifier.size(14.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = stringResource(
                        if (isRunning) R.string.protected_title else R.string.status_not_protected
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    color = if (isRunning) colorPing else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(
                        if (isRunning) R.string.protected_subtitle else R.string.status_tap_connect
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp
                )
            }
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(
                    when {
                        isEmerald -> Color(0x3334D399)
                        isDarkTheme -> Color(0x33A855F7)
                        else -> Color(0x1FA855F7)
                    }
                )
                .clickable(onClick = {
                    if (isAutoOptimizing) onCancelAutoOptimize() else onAutoOptimize()
                })
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isAutoOptimizing)
                    stringResource(R.string.menu_auto_optimize_cancel)
                else stringResource(R.string.auto_connect_label),
                style = MaterialTheme.typography.labelMedium,
                color = if (isEmerald) EmeraldGreen else NeonPurple,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun ConnectionStatsBar(
    isDarkTheme: Boolean,
    uplinkSpeed: String,
    downlinkSpeed: String,
    totalUplink: String,
    totalDownlink: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(
                darkTheme = isDarkTheme,
                cornerRadius = 18.dp,
                fillAlpha = if (isDarkTheme) 0.10f else 0.16f,
                edgeAlpha = 0.35f,
                flat = LocalV2rayTheme.current
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painterResource(R.drawable.ic_flash_on_24dp),
            contentDescription = null,
            tint = colorPing,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.connection_quality_excellent),
                style = MaterialTheme.typography.titleSmall,
                color = colorPing,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
            Text(
                text = "\u2193 $downlinkSpeed   \u2191 $uplinkSpeed",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun ConnectionCircle(
    isRunning: Boolean,
    isConnecting: Boolean,
    isDarkTheme: Boolean,
    elapsedSeconds: Long,
    onClick: () -> Unit
) {
    val isNeon = LocalNeonTheme.current
    val isEmerald = LocalEmeraldTheme.current
    val glowColor = when {
        isRunning || isConnecting -> colorPing
        isEmerald -> EmeraldGreen
        else -> if (isNeon) neonCyan else NeonCyan
    }
    val ringColors = when {
        isRunning || isConnecting -> listOf(colorPing, NeonCyan, colorPing)
        isEmerald -> listOf(EmeraldGreen, EmeraldLime, EmeraldGreen)
        else -> listOf(NeonCyan, NeonPurple, NeonCyan)
    }

    val transition = rememberInfiniteTransition(label = "connectionCircle")

    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            tween(durationMillis = if (isNeon) 3000 else 6000, easing = LinearEasing)
        ),
        label = "rotation"
    )
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 2600, easing = FastOutSlowInEasing)),
        label = "pulse"
    )
    val breath by transition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath"
    )

    Box(
        modifier = Modifier
            .size(190.dp)
            .then(
                if (isNeon) Modifier.neonRingGlow(glowColor, 90.dp) else Modifier
            )
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        // Static base ring
        Box(
            modifier = Modifier
                .size(190.dp)
                .drawWithCache {
                    val stroke = 8.dp.toPx()
                    val arcInset = stroke / 2
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    val arcTopLeft = Offset(arcInset, arcInset)
                    val centerOffset = Offset(size.width / 2f, size.height / 2f)
                    val brush = Brush.sweepGradient(
                        colors = ringColors.map { it.copy(alpha = 0.35f) },
                        center = centerOffset
                    )
                    onDrawBehind {
                        drawArc(
                            brush = brush,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round)
                        )
                    }
                }
        )

        // Rotating comet ring (only this layer rotates)
        Box(
            modifier = Modifier
                .size(190.dp)
                .graphicsLayer { rotationZ = rotation }
                .drawWithCache {
                    val stroke = 3.dp.toPx()
                    val inset = 1.dp.toPx()
                    val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
                    val arcTopLeft = Offset(inset, inset)
                    val centerOffset = Offset(size.width / 2f, size.height / 2f)
                    val brush = Brush.sweepGradient(
                        colors = when {
                            isRunning -> listOf(Color.Transparent, glowColor.copy(alpha = 0.9f), Color.Transparent)
                            isEmerald -> listOf(Color.Transparent, EmeraldGreen.copy(alpha = 0.6f), EmeraldLime.copy(alpha = 0.7f), Color.Transparent)
                            else -> listOf(Color.Transparent, NeonCyan.copy(alpha = 0.6f), NeonPurple.copy(alpha = 0.7f), Color.Transparent)
                        },
                        center = centerOffset
                    )
                    onDrawBehind {
                        drawArc(
                            brush = brush,
                            startAngle = 0f,
                            sweepAngle = if (isRunning) 320f else 230f,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round)
                        )
                    }
                }
        )

        // Counter-rotating neon comet ring
        if (isNeon) {
            Box(
                modifier = Modifier
                    .size(190.dp)
                    .graphicsLayer { rotationZ = -rotation * 1.35f }
                    .drawWithCache {
                        val stroke = 2.dp.toPx()
                        val inset = 6.dp.toPx()
                        val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
                        val arcTopLeft = Offset(inset, inset)
                        val centerOffset = Offset(size.width / 2f, size.height / 2f)
                        val brush = Brush.sweepGradient(
                            colors = listOf(
                                Color.Transparent,
                                neonPink.copy(alpha = 0.75f),
                                neonPurple.copy(alpha = 0.55f),
                                Color.Transparent
                            ),
                            center = centerOffset
                        )
                        onDrawBehind {
                            drawArc(
                                brush = brush,
                                startAngle = 0f,
                                sweepAngle = 180f,
                                useCenter = false,
                                topLeft = arcTopLeft,
                                size = arcSize,
                                style = Stroke(width = stroke, cap = StrokeCap.Round)
                            )
                        }
                    }
            )
        }

        // Expanding pulse rings while running
        if (isRunning) {
            Box(
                modifier = Modifier
                    .size(190.dp)
                    .graphicsLayer {
                        val p = pulse
                        scaleX = 1f + p * 0.4f
                        scaleY = 1f + p * 0.4f
                        alpha = (1f - p) * 0.45f
                    }
                    .border(2.dp, glowColor.copy(alpha = 0.6f), CircleShape)
            )
            Box(
                modifier = Modifier
                    .size(190.dp)
                    .graphicsLayer {
                        val p = pulse
                        scaleX = 1f + p * 0.4f + 0.15f
                        scaleY = 1f + p * 0.4f + 0.15f
                        alpha = (1f - p) * 0.45f * 0.5f
                    }
                    .border(
                        1.5.dp,
                        if (isEmerald) EmeraldLime.copy(alpha = 0.5f) else NeonPurple.copy(alpha = 0.5f),
                        CircleShape
                    )
            )
            if (isNeon) {
                Box(
                    modifier = Modifier
                        .size(190.dp)
                        .graphicsLayer {
                            val p = pulse
                            scaleX = 1f + p * 0.55f + 0.30f
                            scaleY = 1f + p * 0.55f + 0.30f
                            alpha = (1f - p) * 0.35f * 0.4f
                        }
                        .border(1.dp, neonPink.copy(alpha = 0.55f), CircleShape)
                )
            }
        }

        // Main glass body
        Box(
            modifier = Modifier
                .size(170.dp)
                .graphicsLayer {
                    scaleX = breath
                    scaleY = breath
                }
                .padding(22.dp)
                .clip(CircleShape)
                .background(
                    if (isDarkTheme) {
                        Brush.linearGradient(
                            listOf(
                                Color(0xFF2A3A6E).copy(alpha = 0.45f),
                                Color(0xFF101830).copy(alpha = 0.85f)
                            )
                        )
                    } else {
                        Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = 0.85f),
                                Color(0xFFDFF2FF).copy(alpha = 0.75f)
                            )
                        )
                    }
                )
                .drawWithCache {
                    val highlightBrush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = if (isDarkTheme) 0.08f else 0.30f),
                            Color.Transparent
                        ),
                        startY = 0f,
                        endY = size.height * 0.45f
                    )
                    val edgeBrush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = if (isRunning) 0.55f else 0.30f),
                            glassCyan.copy(alpha = 0.35f),
                            Color.White.copy(alpha = 0.15f)
                        )
                    )
                    onDrawBehind {
                        drawRoundRect(
                            brush = highlightBrush,
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(85.dp.toPx(), 85.dp.toPx())
                        )
                        drawRoundRect(
                            brush = edgeBrush,
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(85.dp.toPx(), 85.dp.toPx()),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx())
                        )
                    }
                }
                .border(
                    1.dp,
                    Brush.linearGradient(
                        listOf(
                            glowColor.copy(alpha = if (isRunning || isConnecting) 0.8f else if (isNeon) 0.75f else 0.4f),
                            when {
                                isEmerald -> EmeraldLime.copy(alpha = 0.35f)
                                isNeon -> neonPink.copy(alpha = 0.45f)
                                else -> NeonPurple.copy(alpha = 0.3f)
                            }
                        )
                    ),
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (isRunning) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stringResource(R.string.connected_status),
                        style = MaterialTheme.typography.titleSmall,
                        color = colorPing,
                        fontFamily = FontFamily.Serif,
                        fontStyle = FontStyle.Italic,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        letterSpacing = 1.5.sp
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = formatElapsed(elapsedSeconds),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                }
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_play_24dp),
                    contentDescription = stringResource(R.string.acc_start),
                    tint = when {
                        isConnecting -> colorPing
                        isEmerald -> EmeraldGreen
                        else -> NeonCyan
                    },
                    modifier = Modifier.size(48.dp)
                )
            }
        }
    }
}

private fun formatElapsed(totalSeconds: Long): String {
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return if (h > 0) String.format("%02d:%02d:%02d", h, m, s)
    else String.format("%02d:%02d", m, s)
}