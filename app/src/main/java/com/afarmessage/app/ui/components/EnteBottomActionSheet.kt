package com.afarmessage.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.afarmessage.app.ui.theme.LocalEnteColors

/**
 * Faithful Ente Auth style bottom action panel on card long-press:
 * - Header row: [All / Status pill] -- [Center Badge] -- [Selected 1 ×]
 * - Middle row: 3 rounded square action tiles (编辑 / 导出.afarc / 锁定)
 * - Bottom row: full-width pill bar with 3 actions (置顶 / 脉冲试跑 / 回收站)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnteCardBottomSheet(
    title: String,
    locked: Boolean,
    accentColor: Color,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onExport: () -> Unit,
    onToggleLock: () -> Unit,
    onPinTop: () -> Unit,
    onResetCount: () -> Unit = {},
    onPulseTest: () -> Unit,
    onMoveToTrash: () -> Unit
) {
    val c = LocalEnteColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = if (c.isDark) Color(0xFF141416) else Color(0xFFF5F5F7),
        dragHandle = null,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Top bar: Left pill · Center dot · Right "已选择 1 个 ×" pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = c.card,
                    border = BorderStroke(1.dp, c.border)
                ) {
                    Text(
                        text = title.take(10),
                        fontSize = 12.sp,
                        color = c.textPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }

                Box(
                    modifier = Modifier.size(28.dp).clip(CircleShape).background(accentColor.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(accentColor))
                }

                Surface(
                    shape = CircleShape,
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    onClick = onDismiss
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("已选择 1 个", fontSize = 12.sp, color = c.textPrimary)
                        Icon(Icons.Default.Close, contentDescription = "关闭", tint = c.textSecondary, modifier = Modifier.size(14.dp))
                    }
                }
            }

            // Middle row: 3 Ente Auth rounded square tiles
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                EnteSquareAction(Icons.Default.Edit, "编辑", c.textPrimary, Modifier.weight(1f), onEdit)
                EnteSquareAction(Icons.Default.IosShare, "导出卡片", c.textPrimary, Modifier.weight(1f), onExport)
                EnteSquareAction(if (locked) Icons.Default.LockOpen else Icons.Default.Lock, if (locked) "解锁" else "锁定", c.amber, Modifier.weight(1f), onToggleLock)
            }

            // Bottom row: Full-width rounded pill bar with 3 icons (置顶 / 脉冲 / 回收站)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = c.card,
                border = BorderStroke(1.dp, c.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EnteBarAction(Icons.Default.PushPin, "置顶", c.textPrimary, onPinTop)
                    EnteBarAction(Icons.Default.RestartAlt, "命中清零", c.amber, onResetCount)
                    EnteBarAction(Icons.Default.Bolt, "脉冲试跑", c.green, onPulseTest)
                    EnteBarAction(Icons.Default.DeleteOutline, "回收站", if (locked) c.textMuted else c.danger, onMoveToTrash)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun EnteSquareAction(icon: ImageVector, label: String, tint: Color, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalEnteColors.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = c.card,
        border = BorderStroke(1.dp, c.border),
        onClick = onClick,
        modifier = modifier.height(78.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
            Spacer(modifier = Modifier.height(6.dp))
            Text(label, fontSize = 12.sp, color = tint, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun EnteBarAction(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.height(4.dp))
        Text(label, fontSize = 11.sp, color = tint, fontWeight = FontWeight.Medium)
    }
}
