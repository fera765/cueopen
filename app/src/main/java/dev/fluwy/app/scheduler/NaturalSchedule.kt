package dev.fluwy.app.scheduler

import dev.fluwy.app.data.Repeat
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Agendamento por linguagem natural (estilo tarefas agendadas do Grok): "todo dia às 8h", "toda segunda às 9h30",
 * "dias úteis às 7h", "todo mês dia 5 às 10h", "amanhã às 15h", "dia 10/12 às 9h", "a cada hora", "cron: 0 8 * * 1".
 * Puro: devolve a regra (repeat + cron + 1º disparo) e o resumo em pt-BR para o agente confirmar com o usuário.
 */
object NaturalSchedule {
    enum class Freq { ONCE, HALF_HOUR, HOURLY, DAILY, WEEKLY, MONTHLY, CRON }

    data class Spec(val freq: Freq, val repeat: Repeat, val cron: String, val startAt: Long, val summary: String)

    private val DAYS = listOf("domingo" to 0, "segunda" to 1, "terca" to 2, "quarta" to 3, "quinta" to 4, "sexta" to 5, "sabado" to 6)
    private val DAY_NAMES = listOf("domingo", "segunda", "terça", "quarta", "quinta", "sexta", "sábado")

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("\\s+"), " ").trim()

    /** Hora/minuto: "às 8h", "8h30", "08:00", "8 da noite", "meio-dia", "meia-noite". null = não informado. */
    fun time(q: String): Pair<Int, Int>? {
        if (q.contains("meio-dia") || q.contains("meio dia")) return 12 to 0
        if (q.contains("meia-noite") || q.contains("meia noite")) return 0 to 0
        val m = Regex("(?:as |a |@ ?)?\\b(\\d{1,2})(?:[:h](\\d{2})|h| horas?)( da (manha|tarde|noite|madrugada))?").find(q)
            ?: Regex("\\bas (\\d{1,2})\\b( da (manha|tarde|noite|madrugada))?").find(q)?.let { r -> return hm(r.groupValues[1], "", r.groupValues.getOrNull(3).orEmpty()) }
            ?: return null
        return hm(m.groupValues[1], m.groupValues[2], m.groupValues[4])
    }

    private fun hm(h: String, m: String, period: String): Pair<Int, Int>? {
        var hour = h.toInt(); val min = m.toIntOrNull() ?: 0
        if ((period == "tarde" || period == "noite") && hour in 1..11) hour += 12
        return if (hour in 0..23 && min in 0..59) hour to min else null
    }

    fun parse(text: String, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Result<Spec> = runCatching {
        val raw = text.trim()
        Regex("(?i)cron\\s*[:=]?\\s*([^\\n]+)").find(raw)?.let { m ->
            val c = m.groupValues[1].trim()
            CronExpression.validate(c)?.let { error(it) }
            return@runCatching Spec(Freq.CRON, Repeat.DAILY, c, now, "Cron \"$c\"")
        }
        val q = norm(raw)
        val t = time(q)
        val (h, mi) = t ?: (8 to 0)
        val hhmm = "%02d:%02d".format(h, mi)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        fun at(d: LocalDate) = LocalDateTime.of(d, java.time.LocalTime.of(h, mi)).atZone(zone).toInstant().toEpochMilli()
        when {
            Regex("a cada (30|trinta) ?min|de meia em meia hora").containsMatchIn(q) -> return@runCatching Spec(Freq.HALF_HOUR, Repeat.HALF_HOUR, "", now + 30 * 60_000L, "A cada 30 minutos")
            Regex("a cada hora|de hora em hora|toda hora").containsMatchIn(q) -> return@runCatching Spec(Freq.HOURLY, Repeat.HOURLY, "", now + 60 * 60_000L, "A cada hora")
        }
        if (t == null && !Regex("todo|toda|diari|seman|mensal|amanha|hoje|dia \\d").containsMatchIn(q)) error("não entendi o horário: diga, por exemplo, \"todo dia às 8h\" ou \"amanhã às 15h\".")
        // Mensal: "todo mês dia 5", "todo dia 5 (do mês)", "mensalmente".
        Regex("(?:todo mes|todos os meses|mensalmente)(?: no| em)?(?: dia (\\d{1,2}))?|todo dia (\\d{1,2})(?! ?[:h/])(?: de cada mes| do mes)?").find(q)?.let { m ->
            val d = (m.groupValues[1].ifBlank { m.groupValues[2] }).toIntOrNull() ?: 1
            if (d !in 1..31) error("dia do mês inválido: $d")
            return@runCatching Spec(Freq.MONTHLY, Repeat.DAILY, "$mi $h $d * *", now, "Todo mês, dia $d, às $hhmm")
        }
        if (q.contains("dias uteis") || q.contains("dia util") || Regex("segunda a sexta").containsMatchIn(q))
            return@runCatching Spec(Freq.WEEKLY, Repeat.DAILY, "$mi $h * * 1-5", now, "Dias úteis (seg–sex) às $hhmm")
        if (q.contains("fim de semana") || q.contains("fins de semana"))
            return@runCatching Spec(Freq.WEEKLY, Repeat.DAILY, "$mi $h * * 0,6", now, "Fins de semana (sáb e dom) às $hhmm")
        val days = DAYS.filter { (n, _) -> Regex("\\b$n(s)?(-feira(s)?)?\\b").containsMatchIn(q) }.map { it.second }
        if (days.isNotEmpty() && Regex("toda|todas|todo|semanal|cada").containsMatchIn(q))
            return@runCatching Spec(Freq.WEEKLY, Repeat.DAILY, "$mi $h * * ${days.joinToString(",")}", now,
                "Toda " + days.joinToString(", ") { DAY_NAMES[it] } + " às $hhmm")
        if (Regex("todo dia|todos os dias|diariamente|toda manha|toda noite|toda tarde").containsMatchIn(q))
            return@runCatching Spec(Freq.DAILY, Repeat.DAILY, "$mi $h * * *", now, "Todo dia às $hhmm")
        // Uma vez.
        val date: LocalDate = when {
            q.contains("depois de amanha") -> today.plusDays(2)
            q.contains("amanha") -> today.plusDays(1)
            Regex("\\bdia (\\d{1,2})/(\\d{1,2})(?:/(\\d{2,4}))?").find(q) != null -> {
                val m = Regex("\\bdia (\\d{1,2})/(\\d{1,2})(?:/(\\d{2,4}))?").find(q)!!
                val y = m.groupValues[3].toIntOrNull()?.let { if (it < 100) 2000 + it else it } ?: today.year
                var d = LocalDate.of(y, m.groupValues[2].toInt(), m.groupValues[1].toInt())
                if (m.groupValues[3].isBlank() && d.isBefore(today)) d = d.plusYears(1)
                d
            }
            days.isNotEmpty() -> { var d = today.plusDays(1); while (d.dayOfWeek.value % 7 != days.first()) d = d.plusDays(1); d }
            else -> today
        }
        var start = at(date)
        if (start <= now + 30_000) { if (date == today && !q.contains("hoje")) start = at(today.plusDays(1)) else error("esse horário já passou.") }
        val label = java.time.format.DateTimeFormatter.ofPattern("dd/MM 'às' HH:mm").format(Instant.ofEpochMilli(start).atZone(zone))
        Spec(Freq.ONCE, Repeat.ONCE, "", start, "Uma vez, $label")
    }
}
