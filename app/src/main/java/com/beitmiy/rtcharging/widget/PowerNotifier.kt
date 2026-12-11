package com.beitmiy.rtcharging.widget

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.beitmiy.rtcharging.MainActivity
import com.beitmiy.rtcharging.R

/** 可选的通知栏常驻实时功率显示（与桌面小组件同源）。 */
object PowerNotifier {
    private const val CHANNEL_ID = "power_status"
    private const val NOTIFICATION_ID = 2101

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "实时端口功率",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "在通知栏常驻显示充电器各端口实时功率"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun hasPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun update(context: Context, snap: WidgetSnapshot) {
        if (!hasPermission(context)) return
        ensureChannel(context)

        val content = buildString {
            append(if (snap.connected) "总 " else "未连接 · 最后总 ")
            append("%.2f W".format(snap.total))
            val active = snap.ports.filter { it.active }
            if (active.isNotEmpty()) {
                append(" · ")
                append(active.joinToString(" · ") { "${it.name} %.2f W".format(it.watts) })
            } else if (snap.connected) {
                append(" · 无端口输出")
            }
        }

        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pending = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("RTCharging · ${snap.model}")
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(pending)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // 权限被撤销时静默忽略
        }
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }
}

/** 数据发布：限频写入快照并刷新小组件/通知。 */
object WidgetPublisher {
    private var lastAt = 0L

    fun publish(
        context: Context,
        model: String,
        total: Double,
        ports: List<WidgetPort>,
        connected: Boolean,
        notificationEnabled: Boolean,
        force: Boolean = false,
    ) {
        val now = System.currentTimeMillis()
        if (!force && now - lastAt < 1500) return
        lastAt = now
        val snap = WidgetSnapshot(model, total, ports, connected, now)
        WidgetState.save(context, snap)
        PowerWidgetProvider.refresh(context)
        if (notificationEnabled) PowerNotifier.update(context, snap)
    }
}