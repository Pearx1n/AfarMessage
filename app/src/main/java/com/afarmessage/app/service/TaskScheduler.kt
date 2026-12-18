package com.afarmessage.app.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.model.JsTask
import java.util.Calendar
import kotlin.random.Random

object TaskScheduler {
    fun rescheduleAll(context: Context) {
        val tasks = ConfigRepository.config.value.jsTasks
        tasks.forEach { task ->
            if (task.enabled) scheduleTask(context, task) else cancelTask(context, task.id)
        }
    }

    fun scheduleTask(context: Context, task: JsTask) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, task.hour.coerceIn(0, 23))
            set(Calendar.MINUTE, task.minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis() + 5000) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        val jitterMs = if (task.jitterMinutes > 0) Random.nextLong(0, task.jitterMinutes * 60_000L) else 0L
        val triggerAt = cal.timeInMillis + jitterMs
        val pi = buildPendingIntent(context, task.id)

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        }
    }

    fun cancelTask(context: Context, taskId: String) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(buildPendingIntent(context, taskId))
    }

    private fun buildPendingIntent(context: Context, taskId: String): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).putExtra("taskId", taskId)
        return PendingIntent.getBroadcast(
            context,
            taskId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
