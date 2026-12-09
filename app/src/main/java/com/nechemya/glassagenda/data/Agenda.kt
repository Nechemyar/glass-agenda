package com.nechemya.glassagenda.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object Fmt {
    private val hhmm = DateTimeFormatter.ofPattern("HH:mm")
    private val dayHeader = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())

    fun hhmm(t: java.time.LocalDateTime): String = t.format(hhmm)
    fun time(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(hhmm)
    fun range(e: AgendaEvent): String = "${time(e.begin)}–${time(e.end)}"
    fun dayHeader(d: LocalDate): String = d.format(dayHeader)

    /** "now", "in 12 min", "in 2h", "in 17h", or "" when the event is more than a day away. */
    fun relative(e: AgendaEvent, now: Long = System.currentTimeMillis()): String {
        if (e.allDay) return ""
        if (e.begin <= now && e.end > now) return "now"
        val mins = (e.begin - now) / 60000
        return when {
            mins < 1 -> "now"
            mins < 60 -> "in $mins min"
            mins < 24 * 60 -> "in ${(mins + 30) / 60}h"
            else -> ""
        }
    }
}

/** Shared view of "what's next" for the widget and the full page. */
class AgendaSnapshot(
    val today: LocalDate,
    val events: List<AgendaEvent>,
    val now: Long = System.currentTimeMillis(),
) {
    fun forDay(d: LocalDate): List<AgendaEvent> =
        events.filter { it.day == d && (it.allDay || it.end > now) }

    /** Timed events that haven't finished yet, soonest first. */
    val upcomingTimed: List<AgendaEvent> =
        events.filter { !it.allDay && it.end > now }.sortedBy { it.begin }

    val next: AgendaEvent? get() = upcomingTimed.firstOrNull()

    fun dayLabel(e: AgendaEvent): String = when (e.day) {
        today -> ""
        today.plusDays(1) -> "Tmrw"
        else -> e.day.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.getDefault())
    }
}
