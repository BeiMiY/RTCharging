package com.beitmiy.rtcharging.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.beitmiy.rtcharging.MainActivity
import com.beitmiy.rtcharging.R
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 一个端口的展示数据。 */
data class WidgetPort(val name: String, val watts: Double, val active: Boolean)

/** 小组件/通知共用的快照。 */
data class WidgetSnapshot(
    val model: String,
    val total: Double,
    val ports: List<WidgetPort>,
    val connected: Boolean,
    val updatedAt: Long,
)

/** 快照持久化：进程存活时由 ViewModel 写入，小组件与通知读取。 */
object WidgetState {
    private const val PREFS = "widget_state"
    private const val KEY = "snapshot"

    fun save(context: Context, snap: WidgetSnapshot) {
        val json = JSONObject()
        json.put("model", snap.model)
        json.put("total", snap.total)
        json.put("connected", snap.connected)
        json.put("updatedAt", snap.updatedAt)
        val arr = JSONArray()
        snap.ports.forEach { p ->
            arr.put(JSONObject().apply {
                put("name", p.name)
                put("watts", p.watts)
                put("active", p.active)
            })
        }
        json.put("ports", arr)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, json.toString()).apply()
    }

    fun load(context: Context): WidgetSnapshot? = try {
        val text = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            ?: return null
        val json = JSONObject(text)
        val arr = json.optJSONArray("ports") ?: JSONArray()
        val ports = (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            WidgetPort(
                name = o.optString("name"),
                watts = o.optDouble("watts", 0.0),
                active = o.optBoolean("active", false),
            )
        }
        WidgetSnapshot(
            model = json.optString("model", "RTCharging"),
            total = json.optDouble("total", 0.0),
            ports = ports,
            connected = json.optBoolean("connected", false),
            updatedAt = json.optLong("updatedAt", 0L),
        )
    } catch (e: Exception) {
        null
    }
}

/** 桌面小组件：显示各端口实时功率。 */
class PowerWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildViews(context))
        }
    }

    companion object {
        private const val PORT_COUNT = 6

        fun buildViews(context: Context): RemoteViews {
            val snap = WidgetState.load(context)
            val views = RemoteViews(context.packageName, R.layout.power_widget)

            views.setTextViewText(R.id.widget_model, snap?.model ?: "RTCharging")
            views.setTextViewText(R.id.widget_total, "%.2f".format(snap?.total ?: 0.0))
            if (snap == null) {
                views.setTextViewText(R.id.widget_status, "打开应用后显示")
            } else if (snap.connected) {
                val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(snap.updatedAt))
                views.setTextViewText(R.id.widget_status, "更新于 $time")
            } else {
                val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(snap.updatedAt))
                views.setTextViewText(R.id.widget_status, if (snap.updatedAt > 0) "未连接 · $time" else "未连接")
            }

            val nameIds = intArrayOf(
                R.id.p1_name, R.id.p2_name, R.id.p3_name,
                R.id.p4_name, R.id.p5_name, R.id.p6_name,
            )
            val valueIds = intArrayOf(
                R.id.p1_value, R.id.p2_value, R.id.p3_value,
                R.id.p4_value, R.id.p5_value, R.id.p6_value,
            )
            val labels = listOf("C1", "C2", "C3", "C4", "A1", "A2")
            for (i in 0 until PORT_COUNT) {
                val port = snap?.ports?.firstOrNull { it.name == labels[i] }
                views.setTextViewText(nameIds[i], labels[i])
                views.setTextViewText(
                    valueIds[i],
                    when {
                        port == null -> "—"
                        port.active -> "%.2f W".format(port.watts)
                        else -> "—"
                    },
                )
            }

            val intent = Intent(context, MainActivity::class.java)
            val pending = PendingIntent.getActivity(
                context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_root, pending)
            return views
        }

        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, PowerWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val views = buildViews(context)
            ids.forEach { manager.updateAppWidget(it, views) }
        }
    }
}