package com.beitmiy.rtcharging.energy

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * Calendar boundaries for the ledger: hour, day, week and month in one place.
 * Weeks start on Monday (the zh_CN convention).
 *
 * Ported from charker/internal/energy (calendar.go).
 */
class EnergyCalendar(private val zone: ZoneId = ZoneId.systemDefault()) {
    fun hourStart(t: Instant): Instant {
        val local = t.atZone(zone)
        return local.truncatedTo(java.time.temporal.ChronoUnit.HOURS).toInstant()
    }

    fun hourEnd(t: Instant): Instant = hourStart(t).plusSeconds(3600)

    fun startOfDay(t: Instant): Instant {
        val local = t.atZone(zone)
        return local.toLocalDate().atStartOfDay(zone).toInstant()
    }

    fun addDays(t: Instant, n: Long): Instant = t.atZone(zone).plusDays(n).toInstant()

    fun monthStart(t: Instant): Instant {
        val local = t.atZone(zone)
        return local.toLocalDate().withDayOfMonth(1).atStartOfDay(zone).toInstant()
    }

    /** Weeks start on Monday. */
    fun weekStart(t: Instant): Instant {
        val day = startOfDay(t)
        val back = ((day.atZone(zone).dayOfWeek.value - 1 + 6) % 7).toLong()
        return addDays(day, -back)
    }

    data class Interval(val start: Instant, val end: Instant)

    fun dayInterval(t: Instant): Interval {
        val start = startOfDay(t)
        return Interval(start, addDays(start, 1))
    }

    fun weekInterval(t: Instant): Interval {
        val start = weekStart(t)
        return Interval(start, addDays(start, 7))
    }

    fun monthInterval(t: Instant): Interval {
        val start = monthStart(t)
        return Interval(start, addMonths(start, 1))
    }

    private fun addMonths(t: Instant, months: Int): Instant =
        t.atZone(zone).plusMonths(months.toLong()).toInstant()
}
