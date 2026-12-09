package com.cr.tunnel.ui.community

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.cr.tunnel.R
import com.cr.tunnel.dto.CommunityConfigItem
import com.cr.tunnel.extension.toastSuccess
import com.cr.tunnel.ui.base.BaseComponentActivity
import com.cr.tunnel.ui.compose.AppTopBar
import com.cr.tunnel.ui.compose.LocalDarkTheme
import com.cr.tunnel.ui.compose.LocalV2rayTheme
import com.cr.tunnel.ui.compose.glassDialogColor
import com.cr.tunnel.ui.compose.glassSurface

class CommunityConfigActivity : BaseComponentActivity() {

    private val viewModel: CommunityViewModel by viewModels()

    @Composable
    override fun ScreenContent() {
        CommunityScreen(viewModel = viewModel, onBackClick = { finish() })
    }
}

@Composable
fun CommunityScreen(
    viewModel: CommunityViewModel,
    onBackClick: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.load()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets,
        topBar = {
            AppTopBar(
                title = stringResource(R.string.community_title),
                onBackClick = onBackClick,
                isLoading = uiState.loading,
                actions = {
                    IconButton(onClick = { viewModel.load() }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh_24dp),
                            contentDescription = stringResource(R.string.community_refresh)
                        )
                    }
                }
            )
        },
        bottomBar = {
            ShareButton(onClick = { viewModel.startSharing() })
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (!uiState.loading && uiState.rows.isEmpty()) {
                Text(
                    text = stringResource(R.string.community_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp)
                        .align(Alignment.Center)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(uiState.rows, key = { it.config.id }) { row ->
                        CommunityCard(
                            row = row,
                            onCopy = {
                                copyToClipboard(context, row.config.link)
                                context.toastSuccess(R.string.community_copied)
                            },
                            onPing = { viewModel.pingRow(row.config.id) },
                            onDelete = { viewModel.deleteRow(row.config.id) },
                            onLike = { viewModel.likeRow(row.config.id) }
                        )
                    }
                }
            }
        }

        uiState.shareStep?.let { step ->
            ShareStepDialog(
                step = step,
                draft = uiState.draft,
                submitting = uiState.submitting,
                onNext = { viewModel.nextShareStep(it) },
                onLinkChange = { viewModel.updateLinkInput(it) },
                onCancel = { viewModel.cancelSharing() }
            )
        }
    }
}

@Composable
private fun ShareButton(onClick: () -> Unit) {
    Box(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Button(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(16.dp)
        ) {
            Text(text = stringResource(R.string.community_share_config))
        }
    }
}

@Composable
private fun CommunityCard(
    row: CommunityRow,
    onCopy: () -> Unit,
    onPing: () -> Unit,
    onDelete: () -> Unit,
    onLike: () -> Unit
) {
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val config = row.config
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(
                darkTheme = LocalDarkTheme.current,
                cornerRadius = 16.dp,
                fillAlpha = if (LocalDarkTheme.current) 0.12f else 0.24f,
                edgeAlpha = 0.32f,
                flat = LocalV2rayTheme.current
            )
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProtocolChip(link = config.link)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = config.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            PingText(row = row)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onLike)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(
                        if (row.isLiked) R.drawable.ic_heart_filled_24dp
                        else R.drawable.ic_heart_24dp
                    ),
                    contentDescription = stringResource(R.string.community_like),
                    tint = if (row.isLiked) Color(0xFFFF2D78)
                    else if (row.isMine) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                    else Color(0xFF00B8D4),
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = row.config.likes.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (row.isLiked) Color(0xFFFF2D78)
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (row.isMine) {
                IconButton(onClick = { showDeleteConfirm = true }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_delete_24dp),
                        contentDescription = stringResource(R.string.community_delete),
                        tint = Color(0xFFF44336)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetaText(label = stringResource(R.string.community_label_volume), value = config.volume, modifier = Modifier.weight(1f))
            MetaText(label = stringResource(R.string.community_label_duration), value = config.duration, modifier = Modifier.weight(1f))
            MetaText(label = stringResource(R.string.community_label_users), value = config.users, modifier = Modifier.weight(1f))
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onCopy, shape = RoundedCornerShape(10.dp)) {
                Text(stringResource(R.string.community_copy))
            }
            OutlinedButton(
                onClick = onPing,
                enabled = !row.isPinging,
                shape = RoundedCornerShape(10.dp)
            ) {
                if (row.isPinging) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(stringResource(R.string.community_ping))
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.community_delete)) },
            text = { Text(stringResource(R.string.community_delete_confirm)) },
            confirmButton = {
                Button(onClick = {
                    showDeleteConfirm = false
                    onDelete()
                }) {
                    Text(stringResource(R.string.community_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            containerColor = glassDialogColor()
        )
    }
}

@Composable
private fun ProtocolChip(link: String) {
    val protocol = link.substringBefore("://").uppercase().ifBlank { "?" }
    Box(
        modifier = Modifier
            .background(Color(0x3300E5FF), CircleShape)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = protocol.take(9),
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFF00B8D4),
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun PingText(row: CommunityRow) {
    val color = when {
        row.isInvalid -> Color(0xFFF44336)
        row.pingText.endsWith("ms") -> Color(0xFF43A047)
        row.pingText.isNotEmpty() -> Color(0xFFF44336)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = when {
            row.isPinging -> stringResource(R.string.connection_test_testing)
            row.isInvalid -> stringResource(R.string.connection_test_fail)
            else -> row.pingText.ifEmpty { "" }
        },
        style = MaterialTheme.typography.labelMedium,
        color = color,
        maxLines = 1
    )
}

@Composable
private fun MetaText(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value.ifBlank { "-" },
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ShareStepDialog(
    step: ShareStep,
    draft: ShareDraft,
    submitting: Boolean,
    onNext: (String) -> Unit,
    onLinkChange: (String) -> Unit,
    onCancel: () -> Unit
) {
    var input by remember(step) { mutableStateOf(if (step == ShareStep.LINK) draft.link else "") }
    val titleRes = when (step) {
        ShareStep.VOLUME -> R.string.community_q_volume
        ShareStep.DURATION -> R.string.community_q_duration
        ShareStep.USERS -> R.string.community_q_users
        ShareStep.LINK -> R.string.community_paste_link
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(text = stringResource(titleRes)) },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                singleLine = step != ShareStep.LINK,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    if (step == ShareStep.LINK) {
                        onLinkChange(input)
                        onNext(input)
                    } else {
                        onNext(input)
                    }
                },
                enabled = !submitting && input.isNotBlank()
            ) {
                Text(
                    stringResource(
                        if (step == ShareStep.LINK) R.string.community_publish else R.string.community_next
                    )
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !submitting) {
                Text(stringResource(R.string.action_cancel))
            }
        },
        containerColor = glassDialogColor()
    )
}

private fun copyToClipboard(context: Context, link: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("config", link))
}
