package com.beitmiy.rtcharging.energy

import java.time.Instant
import java.util.UUID

/**
 * The local, observation-only energy ledger: integrated from pairs of
 * trustworthy power samples; gaps are never guessed as consumed energy.
 *
 * Ported from charker/internal/energy (history.go).
 */

const val PORT_SLOT_COUNT = 6
const val MAXIMUM_INTEGRABLE_GAP_SECONDS = 120.0
private const val HOURLY_DETAIL_DAYS = 90
private const val DAILY_DETAIL_DAYS = 730
private const val SESSION_DETAIL_DAYS = 90
private const val SESSION_DETAIL_LIMIT = 4000

/** One point from the live telemetry stream. */
data class Measurement(
    val at: Instant,
    val totalWatts: Double,
    val perPortWatts: DoubleArray,
) {
    companion object {
        fun create(at: Instant, totalWatts: Double, perPortWatts: DoubleArray): Measurement {
            val cleaned = DoubleArray(PORT_SLOT_COUNT)
            for (i in 0 until minOf(PORT_SLOT_COUNT, perPortWatts.size)) {
                cleaned[i] = clean(perPortWatts[i])
            }
            return Measurement(at, clean(totalWatts), cleaned)
        }
    }
}

private fun clean(v: Double): Double = when {
    v.isNaN() || v.isInfinite() -> 0.0
    v < 0 -> 0.0
    else -> v
}

/** A continuous stretch of observed telemetry. */
data class SessionRecord(
    val id: String,
    val startedAt: Instant,
    val endedAt: Instant,
    val energyWh: Double,
    val activeSeconds: Double,
    val peakWatts: Double,
    val perPortWh: DoubleArray,
    val sampleCount: Int,
) {
    val averageWatts: Double get() = averageWatts(energyWh, activeSeconds)
}

/** One storage bucket: an hour, or a day/month once retention folded it. */
data class PeriodRecord(
    val startedAt: Instant,
    val endedAt: Instant,
    val energyWh: Double,
    val activeSeconds: Double,
    val peakWatts: Double,
    val perPortWh: DoubleArray,
) {
    val averageWatts: Double get() = averageWatts(energyWh, activeSeconds)
}

/** The aggregate of a range. */
data class Summary(
    val energyWh: Double,
    val activeSeconds: Double,
    val peakWatts: Double,
    val perPortWh: DoubleArray,
    val sessionCount: Int,
) {
    val averageWatts: Double get() = averageWatts(energyWh, activeSeconds)
}

private fun averageWatts(wh: Double, seconds: Double): Double =
    if (seconds > 0) wh * 3600 / seconds else 0.0

enum class Granularity { HOUR, DAY, MONTH }

class SkippedCompaction(val attemptedAt: Instant, val latestRecordAt: Instant)

// ---- Internal mutable storage ----

private class Bucket(
    var startedAt: Instant,
    var endedAt: Instant,
    var energyWh: Double = 0.0,
    var activeSeconds: Double = 0.0,
    var peakWatts: Double = 0.0,
    val perPortWh: DoubleArray = DoubleArray(PORT_SLOT_COUNT),
)

private class Run(
    var id: String,
    var startedAt: Instant,
    var endedAt: Instant,
    var energyWh: Double = 0.0,
    var activeSeconds: Double = 0.0,
    var peakWatts: Double = 0.0,
    val perPortWh: DoubleArray = DoubleArray(PORT_SLOT_COUNT),
    var sampleCount: Int = 0,
)

private fun Run.toRecord() = SessionRecord(
    id, startedAt, endedAt, energyWh, activeSeconds, peakWatts, perPortWh.clone(), sampleCount,
)

private fun Bucket.toRecord() = PeriodRecord(
    startedAt, endedAt, energyWh, activeSeconds, peakWatts, perPortWh.clone(),
)

/**
 * The ledger. Not thread-safe by design: the owner (EnergyService) serializes
 * access, like the Swift struct.
 */
class EnergyHistory {
    private val sessions = mutableListOf<Run>()
    private val hourly = mutableListOf<Bucket>()
    private var activeSession: Run? = null
    internal var archivedSessionCount = 0
    internal var archivedSessionsBefore: Instant? = null
    private var skippedCompaction: SkippedCompaction? = null
    internal var lastMeasurement: Measurement? = null
    internal var nextCompactionAt: Instant? = null
    private var revision = 0L

    fun revision(): Long = revision

    // ---- Decoding hooks (EnergyStore) ----

    internal fun recordLegacyHourly(p: PeriodRecord) {
        val bucket = Bucket(p.startedAt, p.endedAt, p.energyWh, p.activeSeconds, p.peakWatts, p.perPortWh.clone())
        hourly.add(bucket)
        hourly.sortBy { it.startedAt }
    }

    internal fun recordLegacySession(s: SessionRecord) {
        sessions.add(Run(s.id, s.startedAt, s.endedAt, s.energyWh, s.activeSeconds, s.peakWatts, s.perPortWh.clone(), s.sampleCount))
        sessions.sortBy { it.startedAt }
    }

    internal fun setActiveSession(s: SessionRecord) {
        activeSession = Run(s.id, s.startedAt, s.endedAt, s.energyWh, s.activeSeconds, s.peakWatts, s.perPortWh.clone(), s.sampleCount)
    }

    private fun markChanged() { revision++ }

    fun clone(): EnergyHistory {
        val c = EnergyHistory()
        for (s in sessions) c.sessions.add(s.copyOf())
        for (p in hourly) c.hourly.add(p.copyOf())
        c.activeSession = activeSession?.copyOf()
        c.archivedSessionCount = archivedSessionCount
        c.archivedSessionsBefore = archivedSessionsBefore
        c.skippedCompaction = skippedCompaction
        c.lastMeasurement = lastMeasurement
        c.nextCompactionAt = nextCompactionAt
        c.revision = revision
        return c
    }

    private fun Run.copyOf() = Run(id, startedAt, endedAt, energyWh, activeSeconds, peakWatts, perPortWh.clone(), sampleCount)
    private fun Bucket.copyOf() = Bucket(startedAt, endedAt, energyWh, activeSeconds, peakWatts, perPortWh.clone())

    fun sessions(): List<SessionRecord> = sessions.map { it.toRecord() }
    fun hourly(): List<PeriodRecord> = hourly.map { it.toRecord() }
    fun activeSession(): SessionRecord? = activeSession?.toRecord()
    fun archivedSessionCount(): Int = archivedSessionCount
    fun archivedSessionsBefore(): Instant? = archivedSessionsBefore
    fun skippedCompaction(): SkippedCompaction? = skippedCompaction
    fun isEmpty(): Boolean = hourly.isEmpty() && sessions.isEmpty() && activeSession == null

    /** A launch is a new observation run: close a session left open by a kill. */
    fun recoverAfterLaunch(now: Instant, cal: EnergyCalendar) {
        val watermark = latestObservation()
        finishCurrentSession()
        compact(now, cal, watermark)
    }

    fun removeRecords(start: Instant, end: Instant): Boolean {
        if (!start.isBefore(end)) return false
        val hourlyCount = hourly.size
        val sessionCount = sessions.size
        val removedActive = activeSession != null &&
            activeSession!!.startedAt.isBefore(end) && !activeSession!!.endedAt.isBefore(start)
        val removedLast = lastMeasurement != null &&
            !lastMeasurement!!.at.isBefore(start) && lastMeasurement!!.at.isBefore(end)

        hourly.removeAll { p -> p.startedAt.isBefore(end) && p.endedAt.isAfter(start) }
        sessions.removeAll { s -> s.startedAt.isBefore(end) && !s.endedAt.isBefore(start) }
        if (removedActive) activeSession = null
        if (removedActive || removedLast) lastMeasurement = null
        val changed = hourly.size != hourlyCount || sessions.size != sessionCount ||
            removedActive || removedLast
        if (changed) markChanged()
        return changed
    }

    fun hasRecords(start: Instant, end: Instant): Boolean {
        if (hourly.any { p -> p.startedAt.isBefore(end) && p.endedAt.isAfter(start) }) return true
        if (sessions.any { s -> s.startedAt.isBefore(end) && !s.endedAt.isBefore(start) }) return true
        val a = activeSession
        return a != null && a.startedAt.isBefore(end) && !a.endedAt.isBefore(start)
    }

    /** Integrates one measurement. */
    fun record(m: Measurement, cal: EnergyCalendar) {
        val previous = lastMeasurement
        if (previous == null) {
            beginSession(m)
            markChanged()
            return
        }
        val elapsed = m.at.epochSecond - previous.at.epochSecond
        if (elapsed <= 0) return
        if (elapsed >= MAXIMUM_INTEGRABLE_GAP_SECONDS) {
            finishCurrentSession()
            beginSession(m)
            return
        }
        if (activeSession == null) beginSession(previous!!)
        integrateSession(previous, m, elapsed.toDouble())
        val watermark = latestObservation()
        integrateHourly(previous, m, cal)
        lastMeasurement = m
        compactIfNeeded(m.at, cal, watermark)
        markChanged()
    }

    fun finishCurrentSession() {
        activeSession?.let { sessions.add(it) }
        activeSession = null
        lastMeasurement = null
        markChanged()
    }

    fun currentSessionSummary(): Summary {
        val a = activeSession ?: return Summary(0.0, 0.0, 0.0, DoubleArray(PORT_SLOT_COUNT), 0)
        return Summary(a.energyWh, a.activeSeconds, a.peakWatts, a.perPortWh.clone(), 1)
    }

    fun currentSessionPeriod(): PeriodRecord? {
        val a = activeSession ?: return null
        return Bucket(a.startedAt, a.endedAt, a.energyWh, a.activeSeconds, a.peakWatts, a.perPortWh).toRecord()
    }

    fun summary(start: Instant?, end: Instant): Summary =
        summaryWithSessions(start, end, sessionRecords(start, end))

    fun summaryWithSessions(start: Instant?, end: Instant, records: List<SessionRecord>): Summary {
        var energy = 0.0
        var seconds = 0.0
        var peak = 0.0
        val perPort = DoubleArray(PORT_SLOT_COUNT)
        for (p in hourly) {
            if (!periodInRange(p, start, end)) continue
            energy += p.energyWh
            seconds += p.activeSeconds
            peak = maxOf(peak, p.peakWatts)
            for (i in perPort.indices) perPort[i] += p.perPortWh[i]
        }
        return Summary(energy, seconds, peak, perPort, records.size + archivedSessions(start))
    }

    private fun periodInRange(p: Bucket, start: Instant?, end: Instant): Boolean =
        p.startedAt.isBefore(end) && (start == null || p.endedAt.isAfter(start))

    private fun archivedSessions(start: Instant?): Int {
        if (archivedSessionCount <= 0) return 0
        if (start == null) return archivedSessionCount
        val before = archivedSessionsBefore ?: return 0
        return if (start.isBefore(before)) archivedSessionCount else 0
    }

    /** Sessions touching [start, end), newest first, the open one included. */
    fun sessionRecords(start: Instant?, end: Instant): List<SessionRecord> {
        val records = mutableListOf<SessionRecord>()
        for (r in sessions) {
            if (r.startedAt.isBefore(end) && (start == null || !r.endedAt.isBefore(start))) records.add(r.toRecord())
        }
        val a = activeSession
        if (a != null && a.startedAt.isBefore(end) && (start == null || !a.endedAt.isBefore(start))) records.add(a.toRecord())
        records.sortByDescending { it.startedAt }
        return records
    }

    /** Buckets touching [start, end) grouped by granularity, oldest first. */
    fun periods(start: Instant?, end: Instant, g: Granularity, cal: EnergyCalendar): List<PeriodRecord> =
        aggregateBuckets(hourly.filter { periodInRange(it, start, end) }, g, cal).map { it.toRecord() }

    private fun aggregateBuckets(source: List<Bucket>, g: Granularity, cal: EnergyCalendar): List<Bucket> {
        val grouped = LinkedHashMap<Instant, Bucket>()
        for (p in source) {
            val key = when (g) {
                Granularity.HOUR -> cal.hourStart(p.startedAt)
                Granularity.DAY -> cal.startOfDay(p.startedAt)
                Granularity.MONTH -> cal.monthStart(p.startedAt)
            }
            val agg = grouped[key]
            if (agg == null) {
                grouped[key] = Bucket(key, p.endedAt)
            } else {
                if (p.endedAt.isAfter(agg.endedAt)) agg.endedAt = p.endedAt
            }
            val target = grouped[key]!!
            target.energyWh += p.energyWh
            target.activeSeconds += p.activeSeconds
            target.peakWatts = maxOf(target.peakWatts, p.peakWatts)
            for (i in target.perPortWh.indices) target.perPortWh[i] += p.perPortWh[i]
        }
        return grouped.values.sortedBy { it.startedAt }
    }

    private fun beginSession(m: Measurement) {
        activeSession = Run(
            id = UUID.randomUUID().toString().replace("-", "").uppercase(),
            startedAt = m.at,
            endedAt = m.at,
            peakWatts = m.totalWatts,
            sampleCount = 1,
        )
        lastMeasurement = m
    }

    private fun integrateSession(previous: Measurement, current: Measurement, seconds: Double) {
        val a = activeSession ?: return
        a.endedAt = current.at
        a.activeSeconds += seconds
        a.energyWh += wattHours(previous.totalWatts, current.totalWatts, seconds)
        a.peakWatts = maxOf(a.peakWatts, maxOf(previous.totalWatts, current.totalWatts))
        a.sampleCount++
        for (i in a.perPortWh.indices) {
            a.perPortWh[i] += wattHours(previous.perPortWatts[i], current.perPortWatts[i], seconds)
        }
    }

    /** Splits the step at hour boundaries, interpolating the watts at each cut. */
    private fun integrateHourly(previous: Measurement, current: Measurement, cal: EnergyCalendar) {
        val total = current.at.epochSecond - previous.at.epochSecond
        if (total <= 0) return
        var segmentStart = previous.at
        while (segmentStart.isBefore(current.at)) {
            val periodStart = cal.hourStart(segmentStart)
            var segmentEnd = cal.hourEnd(segmentStart)
            if (current.at.isBefore(segmentEnd)) segmentEnd = current.at
            if (!segmentEnd.isAfter(segmentStart)) break
            val startFraction = (segmentStart.epochSecond - previous.at.epochSecond).toDouble() / total.toDouble()
            val endFraction = (segmentEnd.epochSecond - previous.at.epochSecond).toDouble() / total.toDouble()
            val startPorts = DoubleArray(PORT_SLOT_COUNT)
            val endPorts = DoubleArray(PORT_SLOT_COUNT)
            for (i in 0 until PORT_SLOT_COUNT) {
                startPorts[i] = interpolate(previous.perPortWatts[i], current.perPortWatts[i], startFraction)
                endPorts[i] = interpolate(previous.perPortWatts[i], current.perPortWatts[i], endFraction)
            }
            accumulateHour(
                periodStart,
                segmentEnd,
                (segmentEnd.epochSecond - segmentStart.epochSecond).toDouble(),
                interpolate(previous.totalWatts, current.totalWatts, startFraction),
                interpolate(previous.totalWatts, current.totalWatts, endFraction),
                startPorts,
                endPorts,
            )
            segmentStart = segmentEnd
        }
    }

    private fun accumulateHour(
        start: Instant,
        end: Instant,
        seconds: Double,
        startTotal: Double,
        endTotal: Double,
        startPorts: DoubleArray,
        endPorts: DoubleArray,
    ) {
        val existing = hourly.firstOrNull { it.startedAt == start }
        if (existing == null) {
            hourly.add(Bucket(start, end))
            hourly.sortBy { it.startedAt }
        }
        val p = hourly.first { it.startedAt == start }
        if (end.isAfter(p.endedAt)) p.endedAt = end
        p.activeSeconds += seconds
        p.energyWh += wattHours(startTotal, endTotal, seconds)
        p.peakWatts = maxOf(p.peakWatts, maxOf(startTotal, endTotal))
        for (i in p.perPortWh.indices) {
            p.perPortWh[i] += wattHours(startPorts[i], endPorts[i], seconds)
        }
    }

    // ---- Retention: folding may lower resolution but never lose totals ----

    private fun compactIfNeeded(now: Instant, cal: EnergyCalendar, latestRecord: Instant?) {
        nextCompactionAt?.let {
            if (java.time.Duration.between(now, it).seconds > 2 * 86400) nextCompactionAt = null
        }
        nextCompactionAt?.let {
            if (now.isBefore(it) && sessions.size <= SESSION_DETAIL_LIMIT) return
        }
        compact(now, cal, latestRecord)
    }

    private fun compact(now: Instant, cal: EnergyCalendar, latestRecord: Instant?) {
        val reference = if (skippedCompaction != null) skippedCompaction!!.latestRecordAt else latestRecord
        if (reference != null && now.epochSecond - reference.epochSecond > DAILY_DETAIL_DAYS * 86400) {
            skippedCompaction = SkippedCompaction(now, reference)
            return
        }
        skippedCompaction = null
        compactHourly(now, cal)
        compactSessions(now, cal)
        if (latestObservation() == null) {
            nextCompactionAt = null
            return
        }
        nextCompactionAt = cal.addDays(cal.startOfDay(now), 1)
    }

    private fun latestObservation(): Instant? {
        val bucket = hourly.lastOrNull()?.endedAt
        val session = sessions.lastOrNull()?.endedAt
        return when {
            bucket == null -> session
            session == null -> bucket
            session.isAfter(bucket) -> session
            else -> bucket
        }
    }

    private fun compactHourly(now: Instant, cal: EnergyCalendar) {
        val today = cal.startOfDay(now)
        val hourCutoff = cal.addDays(today, -HOURLY_DETAIL_DAYS.toLong())
        val dayCutoff = cal.addDays(today, -DAILY_DETAIL_DAYS.toLong())
        val kept = mutableListOf<Bucket>()
        val toDays = mutableListOf<Bucket>()
        val toMonths = mutableListOf<Bucket>()
        for (p in hourly) {
            when {
                p.startedAt.isBefore(dayCutoff) -> toMonths.add(p)
                p.startedAt.isBefore(hourCutoff) -> toDays.add(p)
                else -> kept.add(p)
            }
        }
        if (toDays.isEmpty() && toMonths.isEmpty()) return
        val folded = aggregateBuckets(toMonths, Granularity.MONTH, cal) +
            aggregateBuckets(toDays, Granularity.DAY, cal)
        hourly.clear()
        hourly.addAll(folded + kept)
    }

    private fun compactSessions(now: Instant, cal: EnergyCalendar) {
        val cutoff = cal.addDays(cal.startOfDay(now), -SESSION_DETAIL_DAYS.toLong())
        var drop = 0
        while (drop < sessions.size && sessions[drop].startedAt.isBefore(cutoff)) drop++
        var folded = drop
        if (sessions.size - drop > SESSION_DETAIL_LIMIT) folded += sessions.size - drop - SESSION_DETAIL_LIMIT
        if (folded <= 0) return
        var watermark: Instant? = null
        for (s in sessions.take(folded)) {
            if (watermark == null || s.endedAt.isAfter(watermark)) watermark = s.endedAt
        }
        repeat(folded) { sessions.removeAt(0) }
        archivedSessionCount += folded
        if (watermark != null && (archivedSessionsBefore == null || watermark.isAfter(archivedSessionsBefore!!))) {
            archivedSessionsBefore = watermark
        }
    }

    private fun interpolate(start: Double, end: Double, fraction: Double): Double {
        val f = fraction.coerceIn(0.0, 1.0)
        return start + (end - start) * f
    }

    private fun wattHours(start: Double, end: Double, seconds: Double): Double =
        seconds * (start + end) / 2 / 3600
}
