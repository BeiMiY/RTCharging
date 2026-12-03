package com.beitmiy.rtcharging.energy

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persists one EnergyHistory as versioned JSON (energy-history-v1.json),
 * matching the Windows ledger's on-disk shape. A missing file is an empty
 * ledger; an unreadable or foreign-version one is copied once to the recovery
 * file and replaced by an empty ledger with a warning.
 *
 * Ported from charker/internal/energy (store.go).
 */
class EnergyStore(private val file: File) {
    val recoveryFile: File get() = File(file.parentFile, file.nameWithoutExtension + ".corrupt.json")

    fun load(now: java.time.Instant, cal: EnergyCalendar): Pair<EnergyHistory, String?> {
        if (!file.exists()) return EnergyHistory() to null
        return try {
            val json = JSONObject(file.readText())
            val version = json.optInt("version", -1)
            if (version != 1) {
                val backup = preserveCorrupt()
                val recovery = if (backup != null) "原数据已复制为 $backup。" else "原文件不会在本次加载中被覆盖。"
                return EnergyHistory() to "能耗历史来自不受支持的版本，$recovery"
            }
            val history = decode(json.getJSONObject("history"))?.let {
                it.recoverAfterLaunch(now, cal)
                it
            } ?: EnergyHistory()
            history to null
        } catch (e: Exception) {
            val backup = preserveCorrupt()
            val recovery = if (backup != null) "原数据已复制为 $backup。" else "原文件未被覆盖。"
            EnergyHistory() to "能耗历史无法读取，$recovery ${e.message}"
        }
    }

    fun save(history: EnergyHistory) {
        file.parentFile?.mkdirs()
        val json = JSONObject()
        json.put("history", encode(history))
        json.put("version", 1)
        // Atomic write: temp file + rename.
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(json.toString())
            tmp.delete()
        }
    }

    fun clear() {
        file.delete()
        recoveryFile.delete()
    }

    private fun preserveCorrupt(): String? {
        if (recoveryFile.exists()) return recoveryFile.name
        return try {
            file.copyTo(recoveryFile, overwrite = true)
            recoveryFile.name
        } catch (e: Exception) {
            null
        }
    }

    // ---- encoding ----

    private fun encode(h: EnergyHistory): JSONObject {
        val out = JSONObject()
        out.put("archivedSessionCount", h.archivedSessionCount())
        h.archivedSessionsBefore()?.let { out.put("archivedSessionsBefore", it.toEpochMilli().toDouble()) }
        h.nextCompactionAt?.let { out.put("nextCompactionAt", it.toEpochMilli().toDouble()) }
        val hourly = JSONArray()
        for (p in h.hourly()) hourly.put(encodePeriod(p))
        out.put("hourly", hourly)
        val sessions = JSONArray()
        for (s in h.sessions()) sessions.put(encodeSession(s))
        h.activeSession()?.let { out.put("activeSession", encodeSession(it)) }
        h.lastMeasurement?.let { m ->
            val lm = JSONObject()
            lm.put("at", m.at.toEpochMilli().toDouble())
            lm.put("totalWatts", m.totalWatts)
            val ports = JSONArray()
            for (p in m.perPortWatts) ports.put(p)
            lm.put("perPortWatts", ports)
            out.put("lastMeasurement", lm)
        }
        out.put("sessions", sessions)
        return out
    }

    private fun encodeSession(s: SessionRecord): JSONObject {
        val out = JSONObject()
        out.put("id", s.id)
        out.put("startedAt", s.startedAt.toEpochMilli().toDouble())
        out.put("endedAt", s.endedAt.toEpochMilli().toDouble())
        out.put("energyWh", s.energyWh)
        out.put("activeSeconds", s.activeSeconds)
        out.put("peakWatts", s.peakWatts)
        val ports = JSONArray()
        for (p in s.perPortWh) ports.put(p)
        out.put("perPortWh", ports)
        out.put("sampleCount", s.sampleCount)
        return out
    }

    private fun encodePeriod(p: PeriodRecord): JSONObject {
        val out = JSONObject()
        out.put("startedAt", p.startedAt.toEpochMilli().toDouble())
        out.put("endedAt", p.endedAt.toEpochMilli().toDouble())
        out.put("energyWh", p.energyWh)
        out.put("activeSeconds", p.activeSeconds)
        out.put("peakWatts", p.peakWatts)
        val ports = JSONArray()
        for (v in p.perPortWh) ports.put(v)
        out.put("perPortWh", ports)
        return out
    }

    private fun decode(raw: JSONObject): EnergyHistory? = try {
        val h = EnergyHistory()
        val hourlyArr = raw.optJSONArray("hourly")
        if (hourlyArr != null) {
            for (i in 0 until hourlyArr.length()) {
                h.recordLegacyHourly(decodePeriod(hourlyArr.getJSONObject(i)))
            }
        } else {
            // Legacy archives kept folded buckets in separate arrays.
            for (key in arrayOf("monthly", "daily")) {
                raw.optJSONArray(key)?.let { arr ->
                    for (i in 0 until arr.length()) {
                        h.recordLegacyHourly(decodePeriod(arr.getJSONObject(i)))
                    }
                }
            }
        }
        raw.optJSONArray("sessions")?.let { arr ->
            for (i in 0 until arr.length()) {
                h.recordLegacySession(decodeSession(arr.getJSONObject(i)))
            }
        }
        raw.optJSONObject("activeSession")?.let {
            h.setActiveSession(decodeSession(it))
        }
        raw.optJSONObject("lastMeasurement")?.let { m ->
            val at = java.time.Instant.ofEpochMilli(m.optDouble("at").toLong())
            val total = m.optDouble("totalWatts")
            val ports = DoubleArray(PORT_SLOT_COUNT)
            m.optJSONArray("perPortWatts")?.let { arr ->
                for (i in 0 until minOf(PORT_SLOT_COUNT, arr.length())) ports[i] = arr.optDouble(i)
            }
            h.lastMeasurement = Measurement(at, total, ports)
        }
        h.archivedSessionCount = raw.optInt("archivedSessionCount", 0)
        raw.optDouble("archivedSessionsBefore")?.let { v ->
            if (v > 0) h.archivedSessionsBefore = java.time.Instant.ofEpochMilli(v.toLong())
        }
        raw.optDouble("nextCompactionAt")?.let { v ->
            if (v > 0) h.nextCompactionAt = java.time.Instant.ofEpochMilli(v.toLong())
        }
        h
    } catch (e: Exception) {
        null
    }

    private fun decodeSession(a: JSONObject): SessionRecord {
        val id = a.optString("id").ifEmpty { java.util.UUID.randomUUID().toString().replace("-", "").uppercase() }
        return SessionRecord(
            id = id,
            startedAt = java.time.Instant.ofEpochMilli(a.optDouble("startedAt").toLong()),
            endedAt = java.time.Instant.ofEpochMilli(a.optDouble("endedAt").toLong()),
            energyWh = a.optDouble("energyWh"),
            activeSeconds = a.optDouble("activeSeconds"),
            peakWatts = a.optDouble("peakWatts"),
            perPortWh = portsOf(a.optJSONArray("perPortWh")),
            sampleCount = a.optInt("sampleCount"),
        )
    }

    private fun decodePeriod(a: JSONObject): PeriodRecord = PeriodRecord(
        startedAt = java.time.Instant.ofEpochMilli(a.optDouble("startedAt").toLong()),
        endedAt = java.time.Instant.ofEpochMilli(a.optDouble("endedAt").toLong()),
        energyWh = a.optDouble("energyWh"),
        activeSeconds = a.optDouble("activeSeconds"),
        peakWatts = a.optDouble("peakWatts"),
        perPortWh = portsOf(a.optJSONArray("perPortWh")),
    )

    private fun portsOf(arr: JSONArray?): DoubleArray {
        val out = DoubleArray(PORT_SLOT_COUNT)
        arr?.let {
            for (i in 0 until minOf(PORT_SLOT_COUNT, it.length())) out[i] = it.optDouble(i)
        }
        return out
    }

    companion object {
        const val ARCHIVE_FILE_NAME = "energy-history-v1.json"
        const val A2345_ARCHIVE_FILE_NAME = "energy-history-a2345-v1.json"

        fun forBaseDir(context: Context, name: String = ARCHIVE_FILE_NAME): EnergyStore {
            val dir = context.filesDir
            return EnergyStore(File(dir, name))
        }
    }
}
