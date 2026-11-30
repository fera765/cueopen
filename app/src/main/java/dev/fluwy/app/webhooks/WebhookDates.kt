package dev.fluwy.app.webhooks

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Datas em filtros: ISO (2026-11-30, 2026-11-30T10:00:00Z), DD/MM/AAAA [HH:mm], RFC 1123 (cabeçalho Date do Gmail),
 * epoch em segundos ou ms, e relativas ("hoje", "ontem", "amanhã", "7d", "2h", "30min", "há 3 dias"). Puro (JVM).
 */
object WebhookDates {
    private val BR = DateTimeFormatter.ofPattern("d/M/uuuu")
    private val BR_T = DateTimeFormatter.ofPattern("d/M/uuuu H:mm")
    private val REL = Regex("^(?:ha\\s+|últimos?\\s+|ultimos?\\s+)?(\\d{1,4})\\s*(min|minutos?|m|h|horas?|d|dias?|sem|semanas?)$")

    fun parse(s0: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val s = s0.trim().trim('"')
        if (s.isEmpty()) return null
        val n = WebhookFilterLogic.norm(s)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        when (n) {
            "agora" -> return now
            "hoje" -> return today.atStartOfDay(zone).toInstant().toEpochMilli()
            "ontem" -> return today.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            "amanha" -> return today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        }
        REL.find(n)?.let { m ->
            val k = m.groupValues[1].toLong()
            val ms = when (m.groupValues[2].first()) { 'h' -> 3_600_000L; 'd' -> 86_400_000L; 's' -> 7 * 86_400_000L; else -> 60_000L }
            return now - k * ms
        }
        if (Regex("^\\d{9,13}$").matches(s)) return s.toLong().let { if (s.length <= 10) it * 1000 else it }
        return listOf<() -> Long>(
            { OffsetDateTime.parse(s).toInstant().toEpochMilli() },
            { Instant.parse(s).toEpochMilli() },
            { LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli() },
            { LocalDate.parse(s).atStartOfDay(zone).toInstant().toEpochMilli() },
            { LocalDateTime.parse(s, BR_T).atZone(zone).toInstant().toEpochMilli() },
            { LocalDate.parse(s, BR).atStartOfDay(zone).toInstant().toEpochMilli() },
            { ZonedDateTime.parse(s.replace(Regex("\\s*\\([^)]*\\)$"), ""), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() },
        ).firstNotNullOfOrNull { f -> runCatching { f() }.getOrNull() }
    }
}
