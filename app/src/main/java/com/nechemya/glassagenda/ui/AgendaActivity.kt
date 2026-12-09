package com.nechemya.glassagenda.ui

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.CalendarContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.BasicText
import androidx.glance.appwidget.updateAll
import com.nechemya.glassagenda.R
import com.nechemya.glassagenda.data.AgendaEvent
import com.nechemya.glassagenda.data.AgendaSnapshot
import com.nechemya.glassagenda.data.CalendarRepo
import com.nechemya.glassagenda.data.Fmt
import com.nechemya.glassagenda.data.Weather
import com.nechemya.glassagenda.data.WeatherRepo
import com.nechemya.glassagenda.data.WxCode
import com.nechemya.glassagenda.widget.AgendaWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.roundToInt

class AgendaActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        setContent { AgendaScreen(onClose = { finish() }) }
    }
}

// ---------- design tokens (Round 2, glass sheet) ----------

@OptIn(ExperimentalTextApi::class)
private val Outfit = FontFamily(
    Font(R.font.outfit, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.outfit, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
)

private class Palette(dark: Boolean) {
    val sheet = if (dark) Color(0xAD260716) else Color(0xBDFFF5FA)
    val rim = if (dark) Color(0x29FFFFFF) else Color(0xE6FFFFFF)
    val fg = if (dark) Color.White else Color(0xFF1C1016)
    val fg2 = if (dark) Color(0xB8FFFFFF) else Color(0xAD1C1016)
    val title = if (dark) Color(0xFFF7CFE0) else Color(0xFF8E2A5C)
    val pink = if (dark) Color(0xFFFF9AC8) else Color(0xFFB0306E)
}

private fun style(size: Int, color: Color, medium: Boolean = false) = TextStyle(
    fontFamily = Outfit,
    fontSize = size.sp,
    lineHeight = (size * 1.25f).sp,
    fontWeight = if (medium) FontWeight.Medium else FontWeight.Normal,
    color = color,
)

// ---------- screen ----------
//
// Sizes follow the user's Niagara agenda (measured from a screenshot) on a 4dp grid, and
// Material 3's bottom sheet spec: 28dp top corners, 32×4dp drag handle in a 48dp touch area.
// Type: 15 / 18 / 24sp (ratio ≈1.25), weights 400 + 500.

private object T {
    val margin = 32.dp          // side margin (Niagara ≈ 0.089 × screen width)
    val barInset = 8.dp         // bar starts 8dp inside the margin
    val barWidth = 5.dp
    val barToText = 20.dp       // text starts at margin + 33dp
    val allDayBar = 22.dp
    val timedBar = 42.dp
    val dayGap = 28.dp
    const val small = 15
    const val body = 18
    const val title = 24
}

@Composable
fun AgendaScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val p = Palette(isSystemInDarkTheme())
    val scope = rememberCoroutineScope()

    var reload by remember { mutableIntStateOf(0) }
    var snap by remember { mutableStateOf<AgendaSnapshot?>(null) }
    var weather by remember { mutableStateOf<Weather?>(null) }
    var hasCalendar by remember { mutableStateOf(CalendarRepo.hasPermission(context)) }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasCalendar = CalendarRepo.hasPermission(context)
        reload++
    }

    LaunchedEffect(Unit) {
        if (!hasCalendar) {
            permissions.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    LaunchedEffect(reload) {
        val today = LocalDate.now()
        weather = withContext(Dispatchers.IO) { WeatherRepo.cached(context) }
        snap = withContext(Dispatchers.IO) { AgendaSnapshot(today, CalendarRepo.events(context, today, 7)) }
        weather = withContext(Dispatchers.IO) { WeatherRepo.get(context) } ?: weather
        AgendaWidget().updateAll(context)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val sheetHeight = maxHeight * 0.75f
        val sheetPx = with(density) { sheetHeight.toPx() }
        val dismissPx = with(density) { 120.dp.toPx() }
        val sheetY = remember { Animatable(sheetPx) }

        // Slide up with a gentle spring (M3 default spatial: damping 0.9, stiffness 700).
        LaunchedEffect(Unit) { sheetY.animateTo(0f, spring(dampingRatio = 0.9f, stiffness = 700f)) }

        fun close() {
            scope.launch {
                sheetY.animateTo(sheetPx, spring(dampingRatio = 1f, stiffness = 900f))
                onClose()
            }
        }
        BackHandler { close() }

        // The home screen stays visible above the sheet; tapping it closes the sheet.
        Box(
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClickLabel = "Close",
                ) { close() }
        )

        val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(sheetHeight)
                .offset { IntOffset(0, sheetY.value.roundToInt()) }
                .clip(shape)
                .background(p.sheet)
                .border(1.dp, p.rim, shape)
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                ) { /* swallow taps so they don't close the sheet */ }
        ) {
            // M3 drag handle: 32×4dp, in a 48dp tall touch area. Drag past 120dp (or flick) to close.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                if (sheetY.value > dismissPx) close()
                                else scope.launch { sheetY.animateTo(0f, spring(dampingRatio = 0.9f, stiffness = 700f)) }
                            },
                        ) { change, dy ->
                            change.consume()
                            scope.launch { sheetY.snapTo((sheetY.value + dy).coerceAtLeast(0f)) }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(width = 32.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(p.fg2))
            }

            AgendaList(p, snap, weather, hasCalendar, onAllow = {
                permissions.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.ACCESS_COARSE_LOCATION))
            })
        }
    }
}

@Composable
private fun AgendaList(p: Palette, snap: AgendaSnapshot?, wx: Weather?, hasCalendar: Boolean, onAllow: () -> Unit) {
    val context = LocalContext.current
    val today = snap?.today ?: LocalDate.now()
    LazyColumn(
        Modifier.fillMaxSize().navigationBarsPadding(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = T.margin, end = T.margin, top = 0.dp, bottom = 32.dp,
        ),
    ) {
        item { WeatherHeader(p, wx) }
        item { Column { Spacer(Modifier.height(20.dp)); HourlyStrip(p, wx) } }

        if (!hasCalendar) {
            item { Column {
                Spacer(Modifier.height(32.dp))
                BasicText("Allow calendar to show your day", style = style(T.body, p.fg, medium = true))
                Spacer(Modifier.height(8.dp))
                BasicText(
                    "Allow access",
                    style = style(T.body, p.pink, medium = true),
                    modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { onAllow() }.padding(vertical = 12.dp),
                )
            } }
        } else if (snap != null) {
            val days = (0..6).map { today.plusDays(it.toLong()) }
                .filter { it == today || it == today.plusDays(1) || snap.forDay(it).isNotEmpty() }
            days.forEach { day ->
                item(key = day.toString()) { Column {
                    Spacer(Modifier.height(T.dayGap))
                    DayHeader(p, day, today, wx)
                    val items = snap.forDay(day)
                    if (items.isEmpty()) {
                        BasicText(
                            if (day == today) "Nothing else today" else "Nothing planned",
                            style = style(T.small, p.fg2),
                            modifier = Modifier.padding(start = T.barInset + T.barWidth + T.barToText, top = 2.dp, bottom = 4.dp),
                        )
                    }
                    items.forEach { EventRow(p, it, snap) { openEvent(context, it) } }
                    if (day == today) NewEventButton(p) { newEvent(context, day) }
                } }
            }
        }
        item { Column {
            Spacer(Modifier.height(T.dayGap))
            BasicText("Weather data by Open-Meteo", style = style(T.small, p.fg2))
        } }
    }
}

@Composable
private fun WeatherHeader(p: Palette, wx: Weather?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (wx != null) {
            Image(painterResource(WxCode.icon(wx.code, wx.isDay)), contentDescription = null, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(12.dp))
        }
        Column {
            BasicText(
                if (wx == null) "Your agenda" else "${wx.temp}° · ${WxCode.label(wx.code)}",
                style = style(T.title, p.title, medium = true),
            )
            val t = wx?.day(LocalDate.now())
            val tm = wx?.day(LocalDate.now().plusDays(1))
            if (t != null) {
                val rain = if (tm != null && WxCode.isRain(tm.code)) " · rain tomorrow" else ""
                BasicText("H ${t.max}° · L ${t.min}°$rain", style = style(T.small, p.fg2))
            }
        }
    }
}

@Composable
private fun HourlyStrip(p: Palette, wx: Weather?) {
    val hours = wx?.nextHours(6) ?: return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        hours.forEachIndexed { i, h ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                BasicText(if (i == 0) "Now" else "%02d".format(h.time.hour), style = style(T.small, p.fg2))
                Spacer(Modifier.height(6.dp))
                Image(painterResource(WxCode.icon(h.code, h.isDay)), contentDescription = WxCode.label(h.code), modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(6.dp))
                BasicText("${h.temp}°", style = style(T.body, p.fg, medium = true))
            }
        }
    }
}

@Composable
private fun DayHeader(p: Palette, day: LocalDate, today: LocalDate, wx: Weather?) {
    Row(verticalAlignment = Alignment.Bottom) {
        BasicText(Fmt.dayHeader(day), style = style(T.body, p.fg))
        val rel = when (day) {
            today -> "today"
            today.plusDays(1) -> "tomorrow"
            else -> ""
        }
        if (rel.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            BasicText(rel, style = style(T.small, p.fg2), modifier = Modifier.padding(bottom = 1.dp))
        }
    }
    val d = wx?.day(day)
    if (wx != null && d != null) {
        val line = if (day == today) {
            "${wx.temp}° now · ${d.min}° tonight · ${WxCode.label(wx.code).lowercase()}"
        } else {
            val rain = if (d.rainChance > 0) " · ${d.rainChance}%" else ""
            "${d.max}° / ${d.min}°$rain · ${WxCode.label(d.code).lowercase()}"
        }
        Row(Modifier.padding(top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(WxCode.icon(d.code, true)), contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            BasicText(line, style = style(T.small, p.fg2))
        }
    } else {
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun EventRow(p: Palette, e: AgendaEvent, snap: AgendaSnapshot, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick, role = Role.Button, onClickLabel = "Open ${e.title}")
            .padding(top = 4.dp, bottom = if (e.allDay) 4.dp else 10.dp),
    ) {
        Spacer(Modifier.width(T.barInset))
        Box(
            Modifier
                .width(T.barWidth)
                .height(if (e.allDay) T.allDayBar else T.timedBar)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(e.color))
        )
        Spacer(Modifier.width(T.barToText))
        Column(Modifier.weight(1f)) {
            BasicText(e.title, style = style(T.body, p.fg, medium = true), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!e.allDay) {
                val rel = Fmt.relative(e, snap.now)
                BasicText(
                    Fmt.range(e) + if (rel.isEmpty()) "" else " · $rel",
                    style = style(T.small, p.fg2),
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
        }
    }
}

@Composable
private fun NewEventButton(p: Palette, onClick: () -> Unit) {
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick, role = Role.Button)
            .padding(start = T.barInset - 2.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText("+", style = style(T.title, p.pink))
        Spacer(Modifier.width(T.barToText - 4.dp))
        BasicText("New event", style = style(T.body, p.pink, medium = true))
    }
}

private fun openEvent(context: Context, e: AgendaEvent) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setData(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.eventId))
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end)
    runCatching { context.startActivity(intent) }
}

private fun newEvent(context: Context, day: LocalDate) {
    val start = java.time.LocalDateTime.now().plusHours(1).withMinute(0)
        .let { if (it.toLocalDate() == day) it else day.atTime(9, 0) }
        .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + 60 * 60 * 1000L)
    runCatching { context.startActivity(intent) }
}
