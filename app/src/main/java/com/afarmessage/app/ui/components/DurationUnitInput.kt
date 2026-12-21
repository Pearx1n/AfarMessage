package com.afarmessage.app.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class TimeUnitOption(val label: String, val multiplierSec: Int) {
    SECOND("秒", 1),
    MINUTE("分", 60),
    HOUR("时", 3600)
}

fun formatDurationSeconds(totalSeconds: Int): String {
    if (totalSeconds <= 0) return "0 秒"
    return when {
        totalSeconds % 3600 == 0 -> "${totalSeconds / 3600} 小时"
        totalSeconds % 60 == 0 -> "${totalSeconds / 60} 分钟"
        totalSeconds >= 3600 -> "${totalSeconds / 3600} 时 ${(totalSeconds % 3600) / 60} 分"
        totalSeconds >= 60 -> "${totalSeconds / 60} 分 ${totalSeconds % 60} 秒"
        else -> "$totalSeconds 秒"
    }
}

private fun pickBestUnit(totalSeconds: Int): TimeUnitOption = when {
    totalSeconds >= 3600 && totalSeconds % 3600 == 0 -> TimeUnitOption.HOUR
    totalSeconds >= 60 && totalSeconds % 60 == 0 -> TimeUnitOption.MINUTE
    else -> TimeUnitOption.SECOND
}

/**
 * Unified Hour / Minute / Second duration input.
 * Stores underlying values in seconds so all existing configs, JSON APIs, and CLI schemas remain 100% compatible.
 */
@Composable
fun DurationUnitInput(
    label: String,
    totalSeconds: Int,
    minSeconds: Int = 1,
    maxSeconds: Int = 86400,
    onSecondsChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var unit by remember { mutableStateOf(pickBestUnit(totalSeconds)) }
    var text by remember { mutableStateOf((totalSeconds / unit.multiplierSec).coerceAtLeast(0).toString()) }

    // Sync external quick-preset changes (e.g. clicking a preset chip)
    LaunchedEffect(totalSeconds) {
        val currentComputed = (text.toIntOrNull() ?: -1) * unit.multiplierSec
        if (currentComputed != totalSeconds) {
            val best = pickBestUnit(totalSeconds)
            unit = best
            text = (totalSeconds / best.multiplierSec).toString()
        }
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { raw ->
                val digits = raw.filter { it.isDigit() }
                text = digits
                val n = digits.toIntOrNull()
                if (n != null) {
                    onSecondsChange((n * unit.multiplierSec).coerceIn(minSeconds, maxSeconds))
                }
            },
            label = { Text(label, fontSize = 11.sp, maxLines = 1) },
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TimeUnitOption.entries.forEach { opt ->
                FilterChip(
                    selected = unit == opt,
                    onClick = {
                        unit = opt
                        val n = text.toIntOrNull() ?: 1
                        onSecondsChange((n * opt.multiplierSec).coerceIn(minSeconds, maxSeconds))
                    },
                    label = { Text(opt.label, fontSize = 11.sp) }
                )
            }
        }
    }
}
