package com.afarmessage.app.ui.components

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.model.AppConfig
import com.afarmessage.app.ui.theme.LocalEnteColors

private data class TrashRow(
    val kind: String,
    val id: String,
    val badge: String,
    val title: String,
    val subtitle: String,
    val onRestore: () -> Unit
)

/**
 * Picture-in-Picture style floating Recycle Bin window:
 * - Left-swipe (EndToStart) -> Restore item back to active list
 * - Right-swipe (StartToEnd) -> Permanently delete item
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecycleBinPiPDialog(
    config: AppConfig,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalEnteColors.current

    val rows = buildList {
        config.trashFlows.forEach { f ->
            add(TrashRow("flow", f.id, "卡片", "#${f.ruleOrder} ${f.name}", f.sourceType.label) {
                ConfigRepository.restoreTrashedFlow(f)
            })
        }
        config.trashChannels.forEach { ch ->
            add(TrashRow("channel", ch.id, "通道", ch.name, ch.type.label) {
                ConfigRepository.restoreTrashedChannel(ch)
            })
        }
        config.trashScripts.forEach { s ->
            add(TrashRow("script", s.id, "脚本", s.name, "Rhino JS") {
                ConfigRepository.restoreTrashedScript(s)
            })
        }
        config.trashLogs.forEach { l ->
            add(TrashRow("log", l.id, "日志", l.title, l.detail.take(40)) {
                ConfigRepository.restoreTrashedLog(l)
            })
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = c.card,
            border = BorderStroke(1.dp, c.green.copy(alpha = 0.35f)),
            shadowElevation = 24.dp,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.72f)
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                // PiP Window Title Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("回收站 (${rows.size})", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                        Text("左滑恢复原位 · 右滑永久删除", fontSize = 11.sp, color = c.textSecondary)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (rows.isNotEmpty()) {
                            TextButton(onClick = {
                                ConfigRepository.emptyTrash()
                                Toast.makeText(ctx, "已清空回收站", Toast.LENGTH_SHORT).show()
                            }) { Text("清空", color = c.danger, fontSize = 12.sp) }
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "关闭", tint = c.textPrimary)
                        }
                    }
                }

                HorizontalDivider(color = c.border, modifier = Modifier.padding(vertical = 8.dp))

                if (rows.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("回收站空空如也", fontSize = 13.sp, color = c.textSecondary)
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                        items(rows, key = { "${it.kind}_${it.id}" }) { row ->
                            val state = rememberSwipeToDismissBoxState(
                                positionalThreshold = { it * 0.5f },
                                confirmValueChange = { dir ->
                                    when (dir) {
                                        SwipeToDismissBoxValue.EndToStart -> {
                                            triggerHaptic(ctx, strong = false)
                                            row.onRestore()
                                            Toast.makeText(ctx, "↺ 已恢复「${row.title}」", Toast.LENGTH_SHORT).show()
                                            true
                                        }
                                        SwipeToDismissBoxValue.StartToEnd -> {
                                            triggerHaptic(ctx, strong = true)
                                            ConfigRepository.deletePermanently(row.kind, row.id)
                                            Toast.makeText(ctx, "🗑 已永久删除", Toast.LENGTH_SHORT).show()
                                            true
                                        }
                                        else -> false
                                    }
                                }
                            )

                            SwipeToDismissBox(
                                state = state,
                                backgroundContent = {
                                    val isRight = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
                                    val isLeft = state.dismissDirection == SwipeToDismissBoxValue.EndToStart
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (isRight) c.danger.copy(alpha = 0.25f) else if (isLeft) c.green.copy(alpha = 0.25f) else Color.Transparent)
                                            .padding(horizontal = 16.dp),
                                        contentAlignment = if (isRight) Alignment.CenterStart else Alignment.CenterEnd
                                    ) {
                                        if (isRight) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Icon(Icons.Default.DeleteForever, contentDescription = null, tint = c.danger, modifier = Modifier.size(18.dp))
                                                Text("右滑永久删除", fontSize = 12.sp, color = c.danger, fontWeight = FontWeight.SemiBold)
                                            }
                                        } else if (isLeft) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text("左滑恢复", fontSize = 12.sp, color = c.green, fontWeight = FontWeight.SemiBold)
                                                Icon(Icons.Default.Restore, contentDescription = null, tint = c.green, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = c.bg,
                                    border = BorderStroke(1.dp, c.border),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text(row.badge, fontSize = 10.sp, color = c.green, fontWeight = FontWeight.SemiBold)
                                                Text(row.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            if (row.subtitle.isNotBlank()) {
                                                Text(row.subtitle, fontSize = 11.sp, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
