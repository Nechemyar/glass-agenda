package com.nechemya.glassagenda.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** One event instance, already placed on a local day. */
data class AgendaEvent(
    val eventId: Long,
    val title: String,
    val begin: Long,
    val end: Long,
    val allDay: Boolean,
    val color: Int,
    /** Local day the event belongs to (for all-day events, the day it covers). */
    val day: LocalDate,
)

object CalendarRepo {

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /**
     * Events from the start of [from] until the end of [from] + [days] - 1, sorted:
     * all-day events first within each day, then by start time.
     */
    fun events(context: Context, from: LocalDate, days: Int): List<AgendaEvent> {
        if (!hasPermission(context)) return emptyList()
        val zone = ZoneId.systemDefault()
        val start = from.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = from.plusDays(days.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()

        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        // All-day events are stored in UTC, so widen the window by a day on each side and filter below.
        ContentUris.appendId(builder, start - DAY_MS)
        ContentUris.appendId(builder, end + DAY_MS)

        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.DISPLAY_COLOR,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
        )

        val out = mutableListOf<AgendaEvent>()
        try {
            context.contentResolver.query(
                builder.build(), projection, null, null,
                "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val status = c.getInt(6)
                    if (status == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                    val allDay = c.getInt(4) == 1
                    val b = c.getLong(2)
                    val e = c.getLong(3)
                    val title = c.getString(1)?.takeIf { it.isNotBlank() } ?: "(No title)"
                    val color = c.getInt(5)
                    if (allDay) {
                        // Expand multi-day all-day events onto each day they cover (UTC dates).
                        var d = Instant.ofEpochMilli(b).atZone(ZoneOffset.UTC).toLocalDate()
                        val last = Instant.ofEpochMilli(e - 1).atZone(ZoneOffset.UTC).toLocalDate()
                        while (!d.isAfter(last)) {
                            if (!d.isBefore(from) && d.isBefore(from.plusDays(days.toLong()))) {
                                out += AgendaEvent(c.getLong(0), title, b, e, true, color, d)
                            }
                            d = d.plusDays(1)
                        }
                    } else {
                        if (e <= start || b >= end) continue
                        val d = Instant.ofEpochMilli(b).atZone(zone).toLocalDate()
                        val day = if (d.isBefore(from)) from else d
                        out += AgendaEvent(c.getLong(0), title, b, e, false, color, day)
                    }
                }
            }
        } catch (_: SecurityException) {
            return emptyList()
        }
        return out.sortedWith(compareBy<AgendaEvent>({ it.day }, { !it.allDay }, { it.begin }))
    }

    private const val DAY_MS = 24L * 60 * 60 * 1000
}
