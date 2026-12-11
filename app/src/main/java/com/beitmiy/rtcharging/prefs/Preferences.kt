package com.beitmiy.rtcharging.prefs

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * User preferences, persisted as JSON in the app's files dir with the same
 * key names as the Windows version's preferences.json.
 *
 * Ported from charker/internal/prefs (prefs.go).
 */
data class Preferences(
    var locale: String = "",
    var appearance: String = "system",
    var decimals: Int = 1,
    var hideIdlePorts: Boolean = false,
    var showIconOnly: Boolean = false,
    var launchAtLogin: Boolean = false,
    var demoMode: Boolean = false,
    var initialSetupCompleted: Boolean = false,
    var demoProduct: String = "A2687",
    var connectionMode: String = "bluetooth",
    var a2345SelectedSerial: String = "",
    var matterEnabled: Boolean = false,
    var lastDeviceId: String = "",
    var pollSeconds: Int = 6,
    var writesEnabled: Boolean = false,
    var captureRawPayloads: Boolean = false,
    var ownerUserId: String = "",
    var lastSection: String = "dashboard",
    var dashboardEnergyScope: String = "session",
    var a2687PowerChartMaximum: Int = 0,
    var a2345PowerChartMaximum: Int = 0,
    var a2687VoltageChartMaximum: Int = 0,
    var a2345VoltageChartMaximum: Int = 0,
    var a2687CurrentChartMaximum: Int = 0,
    var a2345CurrentChartMaximum: Int = 0,
    var energyCurrencyCode: String = "CNY",
    var energyPricePerKWh: Double = 0.0,
    var notificationEnabled: Boolean = false,
    var portNicknames: List<String> = List(6) { "" },
) {
    companion object {
        const val FILE_NAME = "preferences.json"

        fun defaults() = Preferences()

        fun load(context: Context): Preferences {
            val file = File(context.filesDir, FILE_NAME)
            if (!file.exists()) return defaults()
            return try {
                normalize(JSONObject(file.readText()).toPreferences())
            } catch (e: Exception) {
                defaults()
            }
        }

        fun save(context: Context, prefs: Preferences) {
            val file = File(context.filesDir, FILE_NAME)
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, FILE_NAME + ".tmp")
            tmp.writeText(prefs.toJson().toString())
            if (!tmp.renameTo(file)) {
                file.writeText(prefs.toJson().toString())
                tmp.delete()
            }
        }

        fun normalize(p: Preferences): Preferences {
            var q = p
            if (q.decimals !in 0..3) q = q.copy(decimals = 1)
            if (q.pollSeconds !in 3..30) q = q.copy(pollSeconds = 6)
            q.dashboardEnergyScope = when (q.dashboardEnergyScope) {
                "session", "day", "week", "month" -> q.dashboardEnergyScope
                else -> "session"
            }
            q.energyCurrencyCode = q.energyCurrencyCode.trim().uppercase().takeIf { it.matches(Regex("[A-Z]{3}")) } ?: "CNY"
            if (q.energyPricePerKWh.isNaN() || q.energyPricePerKWh.isInfinite() || q.energyPricePerKWh < 0) {
            }
            if (q.energyPricePerKWh < 0) q = q.copy(energyPricePerKWh = 0.0)
            if (q.demoProduct.uppercase() != "A2345") q = q.copy(demoProduct = "A2687")
            if (q.connectionMode != "cloud") q = q.copy(connectionMode = "bluetooth")
            if (q.lastSection.isEmpty()) q = q.copy(lastSection = "dashboard")
            val nick = ArrayList<String>(6)
            for (i in 0..5) nick.add(q.portNicknames.getOrNull(i)?.trim().orEmpty().take(24))
            q = q.copy(portNicknames = nick)
            return q
        }
    }

    private fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("locale", locale)
        o.put("appearance", appearance)
        o.put("decimals", decimals)
        o.put("hideIdlePorts", hideIdlePorts)
        o.put("showIconOnly", showIconOnly)
        o.put("launchAtLogin", launchAtLogin)
        o.put("demoMode", demoMode)
        o.put("initialSetupCompleted", initialSetupCompleted)
        o.put("demoProduct", demoProduct)
        o.put("connectionMode", connectionMode)
        o.put("a2345SelectedSerial", a2345SelectedSerial)
        o.put("matterEnabled", matterEnabled)
        o.put("lastDeviceId", lastDeviceId)
        o.put("pollSeconds", pollSeconds)
        o.put("writesEnabled", writesEnabled)
        o.put("captureRawPayloads", captureRawPayloads)
        o.put("ownerUserId", ownerUserId)
        o.put("lastSection", lastSection)
        o.put("dashboardEnergyScope", dashboardEnergyScope)
        o.put("a2687PowerChartMaximum", a2687PowerChartMaximum)
        o.put("a2345PowerChartMaximum", a2345PowerChartMaximum)
        o.put("a2687VoltageChartMaximum", a2687VoltageChartMaximum)
        o.put("a2345VoltageChartMaximum", a2345VoltageChartMaximum)
        o.put("a2687CurrentChartMaximum", a2687CurrentChartMaximum)
        o.put("a2345CurrentChartMaximum", a2345CurrentChartMaximum)
        o.put("energyCurrencyCode", energyCurrencyCode)
        o.put("energyPricePerKWh", energyPricePerKWh)
        o.put("notificationEnabled", notificationEnabled)
        o.put("portNicknames", org.json.JSONArray(portNicknames))
        return o
    }
}

fun JSONObject.toPreferences(): Preferences = Preferences(
    locale = optString("locale"),
    appearance = optString("appearance", "system"),
    decimals = optInt("decimals", 1),
    hideIdlePorts = optBoolean("hideIdlePorts", false),
    showIconOnly = optBoolean("showIconOnly", false),
    launchAtLogin = optBoolean("launchAtLogin", false),
    demoMode = optBoolean("demoMode", false),
    initialSetupCompleted = optBoolean("initialSetupCompleted", false),
    demoProduct = optString("demoProduct", "A2687"),
    connectionMode = optString("connectionMode", "bluetooth"),
    a2345SelectedSerial = optString("a2345SelectedSerial"),
    matterEnabled = optBoolean("matterEnabled", false),
    lastDeviceId = optString("lastDeviceId"),
    pollSeconds = optInt("pollSeconds", 6),
    writesEnabled = optBoolean("writesEnabled", false),
    captureRawPayloads = optBoolean("captureRawPayloads", false),
    ownerUserId = optString("ownerUserId"),
    lastSection = optString("lastSection", "dashboard"),
    dashboardEnergyScope = optString("dashboardEnergyScope", "session"),
    a2687PowerChartMaximum = optInt("a2687PowerChartMaximum", 0),
    a2345PowerChartMaximum = optInt("a2345PowerChartMaximum", 0),
    a2687VoltageChartMaximum = optInt("a2687VoltageChartMaximum", 0),
    a2345VoltageChartMaximum = optInt("a2345VoltageChartMaximum", 0),
    a2687CurrentChartMaximum = optInt("a2687CurrentChartMaximum", 0),
    a2345CurrentChartMaximum = optInt("a2345CurrentChartMaximum", 0),
    energyCurrencyCode = optString("energyCurrencyCode", "CNY"),
    energyPricePerKWh = optDouble("energyPricePerKWh", 0.0),
    notificationEnabled = optBoolean("notificationEnabled", false),
    portNicknames = (optJSONArray("portNicknames")?.let { arr ->
        (0 until arr.length()).map { arr.optString(it) }
    } ?: List(6) { "" }),
)
