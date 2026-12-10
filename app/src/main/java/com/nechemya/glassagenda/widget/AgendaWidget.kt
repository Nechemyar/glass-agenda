package com.nechemya.glassagenda.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.AndroidRemoteViews
import android.appwidget.AppWidgetManager
import android.widget.RemoteViews
import com.nechemya.glassagenda.glass.GlassStore
import com.nechemya.glassagenda.glass.OpenReceiver
import com.nechemya.glassagenda.glass.TickReceiver
import com.nechemya.glassagenda.glass.TrackState
import com.nechemya.glassagenda.glass.TrackWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.nechemya.glassagenda.R
import com.nechemya.glassagenda.data.AgendaEvent
import com.nechemya.glassagenda.data.AgendaSnapshot
import com.nechemya.glassagenda.data.CalendarRepo
import com.nechemya.glassagenda.data.Fmt
import com.nechemya.glassagenda.data.Weather
import com.nechemya.glassagenda.data.WeatherRepo
import com.nechemya.glassagenda.data.WxCode
import com.nechemya.glassagenda.ui.AgendaActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import androidx.glance.unit.ColorProvider as FixedColor

/**
 * Tiles widget. One widget, four layouts picked by size:
 * 2×2 square (4 tiles) · 4×1 row (4 tiles) · 4×2 (big "next" tile + 4 small) · 4×4 (adds a list).
 */
class AgendaWidget : GlanceAppWidget() {

    companion object {
        val SQUARE = DpSize(110.dp, 110.dp)
        val ROW = DpSize(250.dp, 50.dp)
        val WIDE = DpSize(250.dp, 130.dp)
        val TALL = DpSize(250.dp, 280.dp)
    }

    override val sizeMode = SizeMode.Responsive(setOf(SQUARE, ROW, WIDE, TALL))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val today = LocalDate.now()
        val hasCalendar = CalendarRepo.hasPermission(context)
        val (events, weather) = withContext(Dispatchers.IO) {
            CalendarRepo.events(context, today, 2) to WeatherRepo.get(context, maxAgeMs = 60 * 60 * 1000L)
        }
        val snap = AgendaSnapshot(today, events)
        // With "draw over other apps" granted, open via OpenSheetAction (no launcher launch animation).
        val overlay = android.provider.Settings.canDrawOverlays(context)
        val appWidgetId = runCatching { GlanceAppWidgetManager(context).getAppWidgetId(id) }.getOrDefault(-1)
        // 4×2: the whole widget is one baked glass image (Round 9). Glass is cached; text + bar redraw each minute.
        val state = TrackState.from(snap)
        val wide = if (hasCalendar && appWidgetId != -1) withContext(Dispatchers.Default) {
            runCatching { renderWide(context, appWidgetId, state, weather) }.getOrNull()
        } else null
        TickReceiver.schedule(context)
        provideContent {
            if (wide != null && LocalSize.current == AgendaWidget.WIDE) {
                val rv = RemoteViews(context.packageName, R.layout.widget_glass).apply {
                    setImageViewBitmap(R.id.glass_img, wide)
                    setContentDescription(R.id.glass_img, "${state.label.lowercase()} ${state.value} ${state.unit}, ${state.title}")
                    setOnClickPendingIntent(
                        R.id.glass_root,
                        if (overlay) OpenReceiver.pendingIntent(context, appWidgetId)
                        else android.app.PendingIntent.getActivity(
                            context, 0, android.content.Intent(context, AgendaActivity::class.java),
                            android.app.PendingIntent.FLAG_IMMUTABLE,
                        ),
                    )
                }
                AndroidRemoteViews(rv, GlanceModifier.fillMaxSize())
                return@provideContent
            }
            Box(
                modifier = GlanceModifier.fillMaxSize().clickable(
                    if (overlay) actionRunCallback<OpenSheetAction>() else actionStartActivity<AgendaActivity>(),
                    rippleOverride = R.drawable.no_ripple, // no white flash on tap
                ),
            ) {
                if (!hasCalendar) {
                    Panel(GlanceModifier.fillMaxSize()) {
                        Label("Tap to allow calendar", 15)
                    }
                } else {
                    WidgetBody(snap, weather)
                }
            }
        }
    }
}

private fun renderWide(c: Context, id: Int, state: TrackState, wx: Weather?): android.graphics.Bitmap {
    val dm = c.resources.displayMetrics
    val b = GlassStore.bounds(c, id)
    val (w, h) = if (b != null) b.width() to b.height() else {
        val o = AppWidgetManager.getInstance(c).getAppWidgetOptions(id)
        val wd = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 320)
        val hd = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 160)
        (wd * dm.density).toInt() to (hd * dm.density).toInt()
    }
    return TrackWidget.render(c, id, w.coerceIn(120, 1600), h.coerceIn(80, 900), state, wx)
}

// ---- colours (day = light home screen, night = dark) ----
private val Fg = ColorProvider(day = Color(0xFF1C1016), night = Color.White)

// Folder geometry on the ColorOS home screen: 2×2-cell panels, ~32dp apart, 26dp corners,
// with icon-like cells inside. Measured from the user's screenshot.
private val PanelGap = 32.dp
private val CellGap = 8.dp

@Composable
private fun WidgetBody(snap: AgendaSnapshot, wx: Weather?) {
    // Round 5 "minimal": one light glass panel per widget, just what's next and the weather.
    when (LocalSize.current) {
        AgendaWidget.ROW -> MinRow(snap, wx)
        AgendaWidget.WIDE -> MinWide(GlanceModifier.fillMaxSize(), snap, wx)
        AgendaWidget.TALL -> Column(GlanceModifier.fillMaxSize()) {
            MinWide(GlanceModifier.fillMaxWidth().defaultWeight(), snap, wx)
            Spacer(GlanceModifier.height(PanelGap))
            ListPanel(GlanceModifier.fillMaxWidth().defaultWeight(), snap, wx)
        }
        else -> MinSquare(snap, wx)
    }
}

@Composable
private fun MinPanel(modifier: GlanceModifier, h: Int = 16, v: Int = 16, content: @Composable () -> Unit) {
    Box(modifier.background(ImageProvider(R.drawable.glass_min)).padding(horizontal = h.dp, vertical = v.dp)) { content() }
}

@Composable
private fun WxNow(wx: Weather?) {
    if (wx == null) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(ImageProvider(WxCode.icon(wx.code, wx.isDay)), WxCode.label(wx.code), GlanceModifier.size(22.dp))
        Spacer(GlanceModifier.width(6.dp))
        Label("${wx.temp}°", 20)
    }
}

@Composable
private fun WxDay(wx: Weather?, date: LocalDate) {
    val d = wx?.day(date) ?: return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(ImageProvider(WxCode.icon(d.code, true)), WxCode.label(d.code), GlanceModifier.size(22.dp))
        Spacer(GlanceModifier.width(6.dp))
        Label("${d.max}°", 20)
    }
}

/** Vertical colour bar + bold title + quieter second line. */
@Composable
private fun Block(color: Int?, title: String, sub: String, titleSize: Int = 22) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (color != null) {
            Box(GlanceModifier.width(3.dp).height(42.dp).cornerRadius(2.dp).background(FixedColor(Color(color)))) {}
            Spacer(GlanceModifier.width(10.dp))
        }
        Column {
            Label(title, titleSize)
            if (sub.isNotEmpty()) Label(sub, 15, bold = false)
        }
    }
}

private fun nextLine(e: AgendaEvent, snap: AgendaSnapshot): String {
    val day = snap.dayLabel(e)
    val rel = Fmt.relative(e)
    return listOf(Fmt.time(e.begin), if (day.isNotEmpty()) day else rel).filter { it.isNotEmpty() }.joinToString(" · ")
}

@Composable
private fun NextBlock(snap: AgendaSnapshot) {
    val e = snap.next
    if (e == null) Block(null, "Nothing next", "Enjoy the gap") else Block(e.color, e.title, nextLine(e, snap))
}

@Composable
private fun MinSquare(snap: AgendaSnapshot, wx: Weather?) {
    MinPanel(GlanceModifier.fillMaxSize()) {
        Column(GlanceModifier.fillMaxSize()) {
            WxNow(wx)
            Spacer(GlanceModifier.defaultWeight())
            NextBlock(snap)
        }
    }
}

@Composable
private fun MinRow(snap: AgendaSnapshot, wx: Weather?) {
    MinPanel(GlanceModifier.fillMaxSize(), v = 0) {
        Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Box(GlanceModifier.defaultWeight()) {
                val e = snap.next
                if (e == null) Block(null, "Nothing next", "", 20) else Block(e.color, e.title, nextLine(e, snap), 20)
            }
            Spacer(GlanceModifier.width(12.dp))
            WxNow(wx)
        }
    }
}

@Composable
private fun MinWide(modifier: GlanceModifier, snap: AgendaSnapshot, wx: Weather?) {
    val tomorrow = snap.today.plusDays(1)
    val tm = snap.forDay(tomorrow)
    val first = tm.firstOrNull { !it.allDay } ?: tm.firstOrNull()
    MinPanel(modifier) {
        Row(GlanceModifier.fillMaxSize()) {
            Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
                WxNow(wx)
                Spacer(GlanceModifier.defaultWeight())
                NextBlock(snap)
            }
            Spacer(GlanceModifier.width(20.dp))
            Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
                WxDay(wx, tomorrow)
                Spacer(GlanceModifier.defaultWeight())
                if (first == null) {
                    Block(null, "Tomorrow", "Nothing planned")
                } else {
                    val more = if (tm.size > 1) " · +${tm.size - 1}" else ""
                    val time = if (first.allDay) "" else " ${Fmt.time(first.begin)}"
                    Block(first.color, "Tomorrow", "${first.title}$time$more")
                }
            }
        }
    }
}

@Composable
private fun TwoPanels(modifier: GlanceModifier, snap: AgendaSnapshot, wx: Weather?) {
    Row(modifier) {
        NextPanel(GlanceModifier.defaultWeight().fillMaxHeight(), snap.next, snap)
        Spacer(GlanceModifier.width(PanelGap))
        Panel(GlanceModifier.defaultWeight().fillMaxHeight()) {
            FourCells(snap, wx, skipFirst = true)
        }
    }
}

@Composable
private fun FourCells(snap: AgendaSnapshot, wx: Weather?, skipFirst: Boolean = false) {
    val up = snap.upcomingTimed
    val a = if (skipFirst) 1 else 0
    Column(GlanceModifier.fillMaxSize()) {
        Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
            WeatherCell(GlanceModifier.defaultWeight().fillMaxHeight(), wx)
            Spacer(GlanceModifier.width(CellGap))
            EventCell(GlanceModifier.defaultWeight().fillMaxHeight(), up.getOrNull(a), snap)
        }
        Spacer(GlanceModifier.height(CellGap))
        Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
            TomorrowCell(GlanceModifier.defaultWeight().fillMaxHeight(), wx, snap.today.plusDays(1))
            Spacer(GlanceModifier.width(CellGap))
            EventCell(GlanceModifier.defaultWeight().fillMaxHeight(), up.getOrNull(a + 1), snap)
        }
    }
}

// ---- building blocks ----

@Composable
private fun Panel(modifier: GlanceModifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier.background(ImageProvider(R.drawable.tile_glass_big)).padding(10.dp),
    ) { content() }
}

@Composable
private fun Cell(modifier: GlanceModifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier.background(ImageProvider(R.drawable.tile_glass)).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

@Composable
private fun Label(text: String, size: Int, bold: Boolean = true) {
    Text(
        text = text,
        maxLines = 1,
        style = TextStyle(
            color = Fg,
            fontSize = size.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
        ),
    )
}

@Composable
private fun Bar(color: Int, width: Int) {
    Box(
        modifier = GlanceModifier
            .width(width.dp).height(4.dp)
            .cornerRadius(2.dp)
            .background(FixedColor(Color(color))),
    ) {}
}

@Composable
private fun WeatherCell(modifier: GlanceModifier, wx: Weather?) {
    Cell(modifier) {
        if (wx == null) {
            Label("—", 15)
        } else {
            Image(
                provider = ImageProvider(WxCode.icon(wx.code, wx.isDay)),
                contentDescription = WxCode.label(wx.code),
                modifier = GlanceModifier.size(22.dp),
            )
            Spacer(GlanceModifier.height(2.dp))
            Label("${wx.temp}°", 15)
        }
    }
}

@Composable
private fun TomorrowCell(modifier: GlanceModifier, wx: Weather?, date: LocalDate) {
    val d = wx?.day(date)
    Cell(modifier) {
        if (d == null) {
            Label("Tmrw", 12, bold = false)
        } else {
            Image(
                provider = ImageProvider(WxCode.icon(d.code, true)),
                contentDescription = "Tomorrow: ${WxCode.label(d.code)}",
                modifier = GlanceModifier.size(20.dp),
            )
            Label("${d.max}°", 15)
            Label("Tmrw", 11, bold = false)
        }
    }
}

@Composable
private fun EventCell(modifier: GlanceModifier, e: AgendaEvent?, snap: AgendaSnapshot) {
    Cell(modifier) {
        if (e == null) {
            Label("Free", 13, bold = false)
        } else {
            Bar(e.color, 16)
            Spacer(GlanceModifier.height(4.dp))
            Label(Fmt.time(e.begin), 15)
            val day = snap.dayLabel(e)
            Label(if (day.isEmpty()) e.title else "$day · ${e.title}", 11, bold = false)
        }
    }
}

@Composable
private fun NextPanel(modifier: GlanceModifier, e: AgendaEvent?, snap: AgendaSnapshot) {
    Column(
        modifier = modifier
            .background(ImageProvider(R.drawable.tile_glass_big))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalAlignment = Alignment.Start,
    ) {
        if (e == null) {
            Label("Nothing next", 15)
            Label("Enjoy the gap", 13, bold = false)
        } else {
            Bar(e.color, 24)
            Spacer(GlanceModifier.defaultWeight())
            Label(Fmt.time(e.begin), 28)
            val rel = Fmt.relative(e)
            val day = snap.dayLabel(e)
            Label(listOf(day, e.title).filter { it.isNotEmpty() }.joinToString(" · "), 13)
            if (rel.isNotEmpty()) Label(rel, 13, bold = false)
        }
    }
}

@Composable
private fun ListPanel(modifier: GlanceModifier, snap: AgendaSnapshot, wx: Weather?) {
    val tomorrow = snap.today.plusDays(1)
    val later = snap.forDay(snap.today).filter { !it.allDay && it != snap.next }
    val tmrw = snap.forDay(tomorrow)
    val tw = wx?.day(tomorrow)
    Column(
        modifier = modifier
            .background(ImageProvider(R.drawable.glass_min))
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        if (later.isNotEmpty()) {
            Header("Later today", "")
            later.take(2).forEach { ListRow(it) }
            Spacer(GlanceModifier.height(6.dp))
        }
        Header("Tomorrow", if (tw == null) "" else "${tw.max}° / ${tw.min}° · ${WxCode.label(tw.code).lowercase()}")
        val room = if (later.isNotEmpty()) 2 else 4
        tmrw.take(room).forEach { ListRow(it) }
        if (tmrw.size > room) Label("+${tmrw.size - room} more", 12, bold = false)
    }
}

@Composable
private fun Header(left: String, right: String) {
    Row(GlanceModifier.fillMaxWidth().padding(bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(GlanceModifier.defaultWeight()) { Label(left, 13) }
        if (right.isNotEmpty()) Label(right, 12, bold = false)
    }
}

@Composable
private fun ListRow(e: AgendaEvent) {
    Row(GlanceModifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            GlanceModifier.width(3.dp).height(14.dp).cornerRadius(2.dp).background(FixedColor(Color(e.color))),
        ) {}
        Spacer(GlanceModifier.width(10.dp))
        Box(GlanceModifier.defaultWeight()) { Label(e.title, 14) }
        Label(if (e.allDay) "all day" else Fmt.time(e.begin), 12, bold = false)
    }
}
