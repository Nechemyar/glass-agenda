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
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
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
        provideContent {
            Box(
                modifier = GlanceModifier.fillMaxSize().clickable(actionStartActivity<AgendaActivity>()),
            ) {
                if (!hasCalendar) {
                    Tile(GlanceModifier.fillMaxSize(), big = true) {
                        Label("Tap to allow calendar", 15)
                    }
                } else {
                    WidgetBody(snap, weather)
                }
            }
        }
    }
}

// ---- colours (day = light home screen, night = dark) ----
private val Fg = ColorProvider(day = Color(0xFF1C1016), night = Color.White)

@Composable
private fun WidgetBody(snap: AgendaSnapshot, wx: Weather?) {
    val up = snap.upcomingTimed
    val tomorrow = snap.today.plusDays(1)
    val gap = 8.dp
    when (LocalSize.current) {
        AgendaWidget.ROW -> Row(GlanceModifier.fillMaxSize()) {
            WeatherTile(GlanceModifier.defaultWeight().fillMaxHeight(), wx)
            Spacer(GlanceModifier.width(gap))
            EventTile(GlanceModifier.defaultWeight().fillMaxHeight(), up.getOrNull(0), snap)
            Spacer(GlanceModifier.width(gap))
            TomorrowTile(GlanceModifier.defaultWeight().fillMaxHeight(), wx, tomorrow)
            Spacer(GlanceModifier.width(gap))
            EventTile(GlanceModifier.defaultWeight().fillMaxHeight(), up.getOrNull(1), snap)
        }

        AgendaWidget.WIDE -> WideBlock(GlanceModifier.fillMaxSize(), snap, wx)

        AgendaWidget.TALL -> Column(GlanceModifier.fillMaxSize()) {
            WideBlock(GlanceModifier.fillMaxWidth().height(160.dp), snap, wx)
            Spacer(GlanceModifier.height(gap))
            ListTile(GlanceModifier.fillMaxWidth().defaultWeight(), snap, wx)
        }

        else -> Column(GlanceModifier.fillMaxSize()) { // SQUARE
            Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                WeatherTile(GlanceModifier.defaultWeight().fillMaxHeight(), wx)
                Spacer(GlanceModifier.width(gap))
                EventTile(GlanceModifier.defaultWeight().fillMaxHeight(), up.getOrNull(0), snap)
            }
            Spacer(GlanceModifier.height(gap))
            Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                TomorrowTile(GlanceModifier.defaultWeight().fillMaxHeight(), wx, tomorrow)
                Spacer(GlanceModifier.width(gap))
                EventTile(GlanceModifier.defaultWeight().fillMaxHeight(), up.getOrNull(1), snap)
            }
        }
    }
}

@Composable
private fun WideBlock(modifier: GlanceModifier, snap: AgendaSnapshot, wx: Weather?) {
    val up = snap.upcomingTimed
    val gap = 8.dp
    Row(modifier) {
        NextTile(GlanceModifier.defaultWeight().fillMaxHeight(), snap.next, snap)
        Spacer(GlanceModifier.width(gap))
        Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
            Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                WeatherTile(GlanceModifier.defaultWeight().fillMaxHeight(), wx)
                Spacer(GlanceModifier.width(gap))
                TomorrowTile(GlanceModifier.defaultWeight().fillMaxHeight(), wx, snap.today.plusDays(1))
            }
            Spacer(GlanceModifier.height(gap))
            Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                EventTile(GlanceModifier.defaultWeight().fillMaxHeight(), up.getOrNull(1), snap)
                Spacer(GlanceModifier.width(gap))
                EventTile(GlanceModifier.defaultWeight().fillMaxHeight(), up.getOrNull(2), snap)
            }
        }
    }
}

// ---- tiles ----

@Composable
private fun Tile(modifier: GlanceModifier, big: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .background(ImageProvider(if (big) R.drawable.tile_glass_big else R.drawable.tile_glass))
            .padding(8.dp),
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
private fun WeatherTile(modifier: GlanceModifier, wx: Weather?) {
    Tile(modifier) {
        if (wx == null) {
            Label("—", 17)
        } else {
            Image(
                provider = ImageProvider(WxCode.icon(wx.code, wx.isDay)),
                contentDescription = WxCode.label(wx.code),
                modifier = GlanceModifier.size(26.dp),
            )
            Spacer(GlanceModifier.height(4.dp))
            Label("${wx.temp}°", 17)
        }
    }
}

@Composable
private fun TomorrowTile(modifier: GlanceModifier, wx: Weather?, date: LocalDate) {
    val d = wx?.day(date)
    Tile(modifier) {
        if (d == null) {
            Label("Tmrw", 13, bold = false)
        } else {
            Image(
                provider = ImageProvider(WxCode.icon(d.code, true)),
                contentDescription = "Tomorrow: ${WxCode.label(d.code)}",
                modifier = GlanceModifier.size(22.dp),
            )
            Spacer(GlanceModifier.height(2.dp))
            Label("${d.max}°", 15)
            Label("Tmrw", 12, bold = false)
        }
    }
}

@Composable
private fun EventTile(modifier: GlanceModifier, e: AgendaEvent?, snap: AgendaSnapshot) {
    Tile(modifier) {
        if (e == null) {
            Label("Free", 15)
        } else {
            Bar(e.color, 18)
            Spacer(GlanceModifier.height(6.dp))
            Label(Fmt.time(e.begin), 17)
            val day = snap.dayLabel(e)
            Label(if (day.isEmpty()) e.title else "$day · ${e.title}", 12, bold = false)
        }
    }
}

@Composable
private fun NextTile(modifier: GlanceModifier, e: AgendaEvent?, snap: AgendaSnapshot) {
    Column(
        modifier = modifier
            .background(ImageProvider(R.drawable.tile_glass_big))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalAlignment = Alignment.Start,
    ) {
        if (e == null) {
            Label("Nothing next", 17)
            Label("Enjoy the gap", 13, bold = false)
        } else {
            Bar(e.color, 28)
            Spacer(GlanceModifier.defaultWeight())
            Label(Fmt.time(e.begin), 32)
            val rel = Fmt.relative(e)
            val day = snap.dayLabel(e)
            val sub = listOf(day, e.title, rel).filter { it.isNotEmpty() }.joinToString(" · ")
            Label(sub, 15, bold = false)
        }
    }
}

@Composable
private fun ListTile(modifier: GlanceModifier, snap: AgendaSnapshot, wx: Weather?) {
    val tomorrow = snap.today.plusDays(1)
    val later = snap.forDay(snap.today).filter { !it.allDay && it != snap.next }
    val tmrw = snap.forDay(tomorrow)
    val tw = wx?.day(tomorrow)
    Column(
        modifier = modifier
            .background(ImageProvider(R.drawable.tile_glass_big))
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        if (later.isNotEmpty()) {
            Header("Later today", "")
            later.take(2).forEach { ListRow(it) }
            Spacer(GlanceModifier.height(6.dp))
        }
        Header("Tomorrow", if (tw == null) "" else "${tw.max}° / ${tw.min}° · ${WxCode.label(tw.code).lowercase()}")
        val room = if (later.isNotEmpty()) 3 else 5
        tmrw.take(room).forEach { ListRow(it) }
        if (tmrw.size > room) Label("+${tmrw.size - room} more", 13, bold = false)
    }
}

@Composable
private fun Header(left: String, right: String) {
    Row(GlanceModifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(GlanceModifier.defaultWeight()) { Label(left, 13) }
        if (right.isNotEmpty()) Label(right, 13, bold = false)
    }
}

@Composable
private fun ListRow(e: AgendaEvent) {
    Row(GlanceModifier.fillMaxWidth().height(26.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            GlanceModifier.width(3.dp).height(16.dp).cornerRadius(2.dp).background(FixedColor(Color(e.color))),
        ) {}
        Spacer(GlanceModifier.width(10.dp))
        Box(GlanceModifier.defaultWeight()) { Label(e.title, 15) }
        Label(if (e.allDay) "all day" else Fmt.time(e.begin), 13, bold = false)
    }
}
