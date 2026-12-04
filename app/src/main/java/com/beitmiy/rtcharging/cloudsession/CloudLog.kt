package com.beitmiy.rtcharging.cloudsession

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory log buffer for MQTT connection debugging.
 * Stores the last 50 log entries with timestamps.
 */
object CloudLog {
    private val buffer = StringBuilder()
    private val lock = Any()
    private const val MAX_LINES = 100

    fun log(msg: String) {
        synchronized(lock) {
            val timestamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date())
            buffer.append("[$timestamp] $msg\n")
            // Trim to last MAX_LINES lines
            val lines = buffer.toString().lines()
            if (lines.size > MAX_LINES) {
                buffer.clear()
                buffer.append(lines.takeLast(MAX_LINES).joinToString("\n"))
                buffer.append("\n")
            }
        }
    }

    fun getLog(): String = synchronized(lock) { buffer.toString() }

    fun clear() = synchronized(lock) { buffer.clear() }
}
