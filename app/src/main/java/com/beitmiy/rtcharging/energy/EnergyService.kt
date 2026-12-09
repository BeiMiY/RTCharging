package com.beitmiy.rtcharging.energy

import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * The energy half of the app: the persisted ledger of the real charger, the
 * in-memory demo fixture shown in demo mode, and the actions on them.
 *
 * Ported from charker/internal/app (energy_wire.go, energy_types.go,
 * service_energy.go) and charker/internal/energy (demo.go).
 */

const val ENERGY_SAVE_DELAY_MS = 15_000L

enum class EnergyRange { SESSION, DAY, WEEK, MONTH, ALL }

data class EnergyScopeSummary(
    val wh: Double,
    val cost: Double?,
    val currency: String,
    val perPort: DoubleArray,
)

data class EnergySummary(
    val hasActiveSession: Boolean,
    val ephemeral: Boolean,
    val revision: Long,
    val product: String,
    val ports: List<String>,
    val scopes: Map<String, EnergyScopeSummary>,
)

data class EnergyRecord(
    val id: String = "",
    val startedAtMs: Long,
    val endedAtMs: Long,
    val energyWh: Double,
    val activeSeconds: Double,
    val peakWatts: Double,
    val averageWatts: Double,
    val perPortWh: DoubleArray,
    val sampleCount: Int = 0,
)

data class EnergyRangeSummary(
    val energyWh: Double,
    val activeSeconds: Double,
    val peakWatts: Double,
    val averageWatts: Double,
    val perPortWh: DoubleArray,
    val sessionCount: Int,
)

data class EnergyReport(
    val range: EnergyRange,
    val product: String,
    val ports: List<String>,
    val ratedWatts: Double,
    val nowMs: Long,
    val rangeStartMs: Long?,
    val weekStartMs: Long,
    val weekEndMs: Long,
    val summary: EnergyRangeSummary,
    val periods: List<EnergyRecord>,
    val sessions: List<EnergyRecord>,
    val activeSessionId: String = "",
    val activeSessionStartMs: Long? = null,
    val archivedSessionCount: Int = 0,
    val ephemeral: Boolean = false,
    val warning: String? = null,
    val skippedCompaction: String? = null,
    val canClear: Boolean = false,
    val clearable: Map<String, Boolean> = emptyMap(),
    val exportable: Boolean = false,
    val revision: Long = 0,
)

class EnergyService(
    private val store: EnergyStore,
    private val cal: EnergyCalendar = EnergyCalendar(),
    initialPricePerKWh: Double = 0.0,
    initialCurrency: String = "CNY",
    private val demo: Boolean = false,
) {
    private var price = initialPricePerKWh
    private var currency = initialCurrency
    private var demoBook: EnergyHistory? = null
    private var book: EnergyHistory? = null
    private var saveScheduled = false

    /** 当前显示台账的设备上下文（型号/端口标签/额定功率），跟随活跃连接切换。 */
    private var product = "A2687"
    private var portLabels: List<String> = listOf("C1", "C2", "C3")
    private var ratedWattsValue = 160.0

    fun setDeviceContext(p: String, labels: List<String>, rated: Double) {
        product = p
        portLabels = labels
        ratedWattsValue = rated
    }

    val isDemo: Boolean get() = demo

    var pricePerKWh: Double
        get() = price
        set(value) { price = value }

    var currencyCode: String
        get() = currency
        set(value) { currency = value }

    init {
        if (demo) demoBook = DemoHistory(Instant.now(), cal)
    }

    private fun displayed(): EnergyHistory =
        if (demo) demoBook ?: DemoHistory(Instant.now(), cal) else ledger()

    private fun ledger(): EnergyHistory =
        book ?: store.load(Instant.now(), cal).first.also { book = it }

    /** Feeds one telemetry sample; simulator samples go to the demo ledger. */
    fun record(atUnixMs: Long, totalWatts: Double, perPortWatts: DoubleArray, mock: Boolean) {
        val m = Measurement.create(Instant.ofEpochMilli(atUnixMs), totalWatts, perPortWatts)
        if (mock) {
            val demoLedger = demoBook ?: DemoHistory(Instant.now(), cal).also { demoBook = it }
            demoLedger.record(m, cal)
            return
        }
        ledger().record(m, cal)
        scheduleSave()
    }

    fun summary(): EnergySummary {
        val h = displayed()
        val now = Instant.now()
        val end = now.plusSeconds(1)
        val scopes = linkedMapOf<String, EnergyScopeSummary>()
        for (scope in arrayOf("session", "day", "week", "month")) {
            val s = if (scope == "session") h.currentSessionSummary()
                else h.summary(rangeStart(EnergyRange.valueOf(scope.uppercase()), now), end)
            scopes[scope] = EnergyScopeSummary(
                wh = s.energyWh,
                cost = estimatedCost(s.energyWh),
                currency = currency,
                perPort = portLabels.map { s.perPortWh[slotOf(it)] }.toDoubleArray(),
            )
        }
        return EnergySummary(
            hasActiveSession = h.activeSession() != null,
            ephemeral = demo,
            revision = h.revision(),
            product = product,
            ports = portLabels,
            scopes = scopes,
        )
    }

    /** The energy page's digest for one range. */
    fun report(range: EnergyRange): EnergyReport {
        val h = displayed()
        val now = Instant.now()
        val end = now.plusSeconds(1)
        val week = cal.weekInterval(now)
        var rep = EnergyReport(
            range = range,
            product = product,
            ports = portLabels,
            ratedWatts = ratedWattsValue,
            nowMs = now.toEpochMilli(),
            rangeStartMs = null,
            weekStartMs = week.start.toEpochMilli(),
            weekEndMs = week.end.toEpochMilli(),
            summary = EnergyRangeSummary(
                energyWh = 0.0,
                activeSeconds = 0.0,
                peakWatts = 0.0,
                averageWatts = 0.0,
                perPortWh = DoubleArray(PORT_SLOT_COUNT),
                sessionCount = 0,
            ),
            periods = emptyList(),
            sessions = emptyList(),
            canClear = canClear(),
            clearable = clearable(now),
            exportable = !demo && !h.isEmpty(),
            revision = h.revision(),
            ephemeral = demo,
        )
        val active = h.activeSession()
        if (active != null) {
            rep = rep.copy(activeSessionId = active.id, activeSessionStartMs = active.startedAt.toEpochMilli())
        }
        rep = when (range) {
            EnergyRange.SESSION -> {
                val summary = h.currentSessionSummary()
                val periods = h.currentSessionPeriod()?.let { listOf(periodRecord(it)) } ?: emptyList()
                val sessions = if (active != null) listOf(sessionRecord(active)) else emptyList()
                rep.copy(
                    summary = summary.toRangeSummary(),
                    periods = periods,
                    sessions = sessions,
                    rangeStartMs = rep.activeSessionStartMs,
                )
            }
            else -> {
                val start = rangeStart(range, now)
                val startMs = start?.toEpochMilli()
                val records = h.sessionRecords(start, end)
                val summary = h.summaryWithSessions(start, end, records)
                rep.copy(
                    summary = summary.toRangeSummary(),
                    sessions = records.map { sessionRecord(it) },
                    periods = h.periods(start, end, granularity(range), cal).map { periodRecord(it) },
                    rangeStartMs = startMs,
                )
            }
        }
        return rep.copy(canClear = canClear(), clearable = clearable(now))
    }

    fun endSession(): Boolean {
        val h = displayed()
        if (h.activeSession() == null) return false
        h.finishCurrentSession()
        if (!demo) saveNow()
        return true
    }

    fun clearAll(): Boolean {
        if (demo || !canClear()) return false
        store.clear()
        book = null
        return true
    }

    fun clearRange(scope: String, now: Instant = Instant.now()): Boolean {
        if (demo) return false
        val interval = when (scope) {
            "day" -> cal.dayInterval(now)
            "week" -> cal.weekInterval(now)
            "month" -> cal.monthInterval(now)
            else -> return false
        }
        val h = ledger()
        val clone = h.clone()
        if (!clone.removeRecords(interval.start, interval.end)) return false
        store.save(clone)
        book = clone
        return true
    }

    /** Renders the whole ledger as CSV (UTF-8 BOM) or JSON. */
    fun export(format: String, locale: String = "zh"): ByteArray? {
        if (demo) return null
        val snapshot = displayed().clone()
        return when (format.lowercase()) {
            "csv" -> exportCsv(snapshot, locale)
            "json" -> exportJson(snapshot)
            else -> null
        }
    }

    fun finish() {
        displayed().finishCurrentSession()
        if (!demo) saveNow()
    }

    fun breakObservation() {
        displayed().finishCurrentSession()
        if (!demo) saveNow()
    }

    private val PORT_SLOTS = listOf(0, 1, 2, 3, 4, 5)

    /** 端口标签 -> PerPortWh 槽位（C1..C4, A1, A2）。 */
    private fun slotOf(label: String): Int =
        listOf("C1", "C2", "C3", "C4", "A1", "A2").indexOf(label).coerceAtLeast(0)

    private fun rangeStart(range: EnergyRange, now: Instant): Instant? = when (range) {
        EnergyRange.DAY -> cal.startOfDay(now)
        EnergyRange.WEEK -> cal.weekStart(now)
        EnergyRange.MONTH -> cal.monthStart(now)
        else -> null
    }

    private fun granularity(range: EnergyRange): Granularity = when (range) {
        EnergyRange.WEEK, EnergyRange.MONTH -> Granularity.DAY
        EnergyRange.ALL -> Granularity.MONTH
        else -> Granularity.HOUR
    }

    private fun estimatedCost(wh: Double): Double? {
        if (!(price > 0) || wh.isNaN() || wh.isInfinite() || wh < 0 || price.isInfinite()) return null
        val amount = wh / 1000 * price
        return if (amount.isFinite()) amount else null
    }

    private fun canClear(): Boolean {
        if (demo) return false
        val h = ledger()
        return !h.isEmpty() || h.archivedSessionCount() > 0 || h.skippedCompaction() != null
    }

    private fun clearable(now: Instant): Map<String, Boolean> {
        val h = ledger()
        val out = linkedMapOf<String, Boolean>()
        for (scope in arrayOf("day", "week", "month")) {
            val iv = when (scope) {
                "day" -> cal.dayInterval(now)
                "week" -> cal.weekInterval(now)
                else -> cal.monthInterval(now)
            }
            out[scope] = !demo && h.hasRecords(iv.start, iv.end)
        }
        return out
    }

    private fun periodRecord(p: PeriodRecord) = EnergyRecord(
        startedAtMs = p.startedAt.toEpochMilli(),
        endedAtMs = p.endedAt.toEpochMilli(),
        energyWh = p.energyWh,
        activeSeconds = p.activeSeconds,
        peakWatts = p.peakWatts,
        averageWatts = p.averageWatts,
        perPortWh = p.perPortWh.clone(),
    )

    private fun sessionRecord(s: SessionRecord) = EnergyRecord(
        id = s.id,
        startedAtMs = s.startedAt.toEpochMilli(),
        endedAtMs = s.endedAt.toEpochMilli(),
        energyWh = s.energyWh,
        activeSeconds = s.activeSeconds,
        peakWatts = s.peakWatts,
        averageWatts = s.averageWatts,
        perPortWh = s.perPortWh.clone(),
        sampleCount = s.sampleCount,
    )

    private fun Summary.toRangeSummary() = EnergyRangeSummary(
        energyWh = energyWh,
        activeSeconds = activeSeconds,
        peakWatts = peakWatts,
        averageWatts = averageWatts,
        perPortWh = perPortWh.clone(),
        sessionCount = sessionCount,
    )

    private fun scheduleSave() {
        if (saveScheduled) return
        saveScheduled = true
        SAVE_HANDLER.postDelayed({ saveNow() }, ENERGY_SAVE_DELAY_MS)
    }

    private fun saveNow() {
        saveScheduled = false
        SAVE_HANDLER.removeCallbacksAndMessages(null)
        book?.let { store.save(it) }
    }

    private object SAVE_HANDLER : android.os.Handler(android.os.Looper.getMainLooper())

    // ---- CSV / JSON export ----

    private fun exportCsv(h: EnergyHistory, locale: String): ByteArray {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val sb = StringBuilder()
        sb.appendLine("时间范围,能量 Wh,活跃秒数,峰值功率 W,平均功率 W,C1 Wh,C2 Wh,C3 Wh")
        for (s in h.sessions()) {
            sb.appendLine(
                listOf(
                    s.startedAt.toString(),
                    "%.2f".format(s.energyWh),
                    "%.0f".format(s.activeSeconds),
                    "%.1f".format(s.peakWatts),
                    "%.1f".format(s.averageWatts),
                    "%.2f".format(s.perPortWh[0]),
                    "%.2f".format(s.perPortWh[1]),
                    "%.2f".format(s.perPortWh[2]),
                ).joinToString(","),
            )
        }
        return bom + sb.toString().toByteArray(Charsets.UTF_8)
    }

    private fun exportJson(h: EnergyHistory): ByteArray {
        val out = org.json.JSONObject()
        out.put("exportedAt", Instant.now().toString())
        out.put("revision", h.revision())
        val sessions = org.json.JSONArray()
        for (s in h.sessions()) {
            val o = org.json.JSONObject()
            o.put("id", s.id)
            o.put("startedAt", s.startedAt.toString())
            o.put("endedAt", s.endedAt.toString())
            o.put("energyWh", s.energyWh)
            o.put("activeSeconds", s.activeSeconds)
            o.put("peakWatts", s.peakWatts)
            o.put("averageWatts", s.averageWatts)
            sessions.put(o)
        }
        out.put("sessions", sessions)
        return out.toString().toByteArray(Charsets.UTF_8)
    }
}

/**
 * The deterministic demo fixture covering every range, in memory only —
 * ported from charker/internal/energy (demo.go).
 */
fun DemoHistory(now: Instant, cal: EnergyCalendar): EnergyHistory {
    val h = EnergyHistory()
    val today = cal.startOfDay(now)
    for (dayOffset in -89..-1) {
        val d = Math.abs(dayOffset)
        if (d % 11 == 0) continue // quiet days show how charts treat absence
        val day = cal.addDays(today, dayOffset.toLong())
        val runCount = if (d % 4 == 0) 2 else 1
        for (run in 0 until runCount) {
            val minuteOfDay = (8 + d % 6 + run * 7) * 60 + run * 13
            val start = day.plusSeconds(minuteOfDay.toLong() * 60)
            val observedMinutes = 5 + Math.abs(dayOffset + run) % 6
            val base = 38.0 + ((d * 13 + run * 19) % 64).toDouble()
            for (minute in 0..observedMinutes) {
                val at = start.plusSeconds(minute.toLong() * 60)
                val wave = ((minute * 7 + d) % 9).toDouble() - 4
                val total = Math.max(8.0, base + wave)
                val c1Share = 0.46 + (d % 4) * 0.05
                val c2Share = if (run != 0) 0.18 else 0.30
                val c1 = total * c1Share
                val c2 = total * c2Share
                val perPort = doubleArrayOf(c1, c2, Math.max(0.0, total - c1 - c2))
                h.record(Measurement.create(at, total, perPort), cal)
            }
            h.finishCurrentSession()
        }
    }
    return h
}
