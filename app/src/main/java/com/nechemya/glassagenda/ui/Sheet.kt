package com.nechemya.glassagenda.ui

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.BasicText
import androidx.glance.appwidget.updateAll
import com.nechemya.glassagenda.R
import com.nechemya.glassagenda.data.AgendaEvent
import com.nechemya.glassagenda.data.AgendaSnapshot
import com.nechemya.glassagenda.data.CalendarInfo
import com.nechemya.glassagenda.data.CalendarRepo
import com.nechemya.glassagenda.data.Fmt
import com.nechemya.glassagenda.data.Weather
import com.nechemya.glassagenda.data.WeatherRepo
import com.nechemya.glassagenda.data.WxCode
import com.nechemya.glassagenda.data.WxItem
import com.nechemya.glassagenda.widget.AgendaWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.roundToInt

// ---------- design tokens ----------
// Sizes follow the Niagara agenda (measured from a screenshot) on a 4dp grid.
// Motion follows iOS 26: a partial-height sheet floats inset from the screen edges with corners
// that follow the display, the background dims with it (no blur), and it moves on Apple's
// `.smooth` spring (duration 0.5s, bounce 0 → stiffness ≈ 158, critically damped). Dismiss uses
// 56dp / 125dp·s⁻¹ thresholds. Type: 15 / 18 / 24sp (≈1.25), weights 400 + 500.

@OptIn(ExperimentalTextApi::class)
private val Outfit = FontFamily(
    Font(R.font.outfit, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.outfit, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
)

class Palette(dark: Boolean) {
    val sheet = if (dark) Color(0xB8260716) else Color(0xC7FFF5FA)
    val rim = if (dark) Color(0x29FFFFFF) else Color(0xE6FFFFFF)
    val fg = if (dark) Color.White else Color(0xFF1C1016)
    val fg2 = if (dark) Color(0xFFA6A6AB) else Color(0xFF6B6B70)
    val fgHead = if (dark) Color(0xFFDDDDE0) else Color(0xFF3A3A3F)
    val title = if (dark) Color(0xFFF7CFE0) else Color(0xFF8E2A5C)
    val pink = if (dark) Color(0xFFFF9AC8) else Color(0xFFB0306E)
    val box = if (dark) Color(0x14FFFFFF) else Color(0x0F1C1016)
    val rain = if (dark) Color(0xFF8FC8FF) else Color(0xFF1F5FA8)
}

private object T {
    // Measured from Niagara on the same phone: bar 6dp, 10dp in from the margin, 24dp bar→text,
    // ~41dp pitch for one-line rows, ~32dp between days. Type 20 / 18 / 16 (ratio ≈1.12).
    val margin = 32.dp
    val barInset = 10.dp
    val barWidth = 6.dp
    val barToText = 24.dp
    val textStart = 40.dp // barInset + barWidth + barToText
    val rowPad = 8.dp
    val dayGap = 32.dp
    const val small = 16
    const val head = 18
    const val body = 20
    const val title = 24
}

private fun style(size: Int, color: Color, medium: Boolean = false) = TextStyle(
    fontFamily = Outfit,
    fontSize = size.sp,
    lineHeight = (size * 1.25f).sp,
    fontWeight = if (medium) FontWeight.Medium else FontWeight.Normal,
    color = color,
)

private enum class SheetPos { Open, Closed }

/**
 * A 3/4-height glass sheet. Drag it down from anywhere (the list hands over its overscroll),
 * tap above it, or bump [closeSignal] to close; [onClosed] runs once it has slid away.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GlassSheet(
    closeSignal: Int,
    onClosed: () -> Unit,
    onProgress: (Float) -> Unit = {},
    content: @Composable (Palette) -> Unit,
) {
    val p = Palette(isSystemInDarkTheme())
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    DisposableEffect(Unit) {
        com.nechemya.glassagenda.update.UiState.visible = true
        com.nechemya.glassagenda.update.UpdateWorker.checkSoon(ctx.applicationContext)
        onDispose { com.nechemya.glassagenda.update.UiState.visible = false }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val sheetHeight = maxHeight * 0.75f
        val hPx = with(density) { sheetHeight.toPx() }
        // Closed = the whole container height below, so no edge can peek out over the gesture bar.
        val closedPx = with(density) { maxHeight.toPx() }
        // Anchors are set once the real height is known. The overlay's first layout pass can report
        // zero height; building anchors from that left the sheet unable to animate, drag or close.
        val state = remember {
            AnchoredDraggableState(
                initialValue = SheetPos.Closed,
                positionalThreshold = { with(density) { 56.dp.toPx() } },
                velocityThreshold = { with(density) { 125.dp.toPx() } },
                // Apple spring(duration: 0.5, bounce: 0.15): stiffness ≈ (2π/0.5)² ≈ 158, damping ≈ 1 − bounce.
                snapAnimationSpec = spring(dampingRatio = 0.85f, stiffness = 158f),
                decayAnimationSpec = exponentialDecay(),
            )
        }
        var shown by remember { mutableStateOf(false) }   // sheet has been on screen
        var started by remember { mutableStateOf(false) }
        var opening by remember { mutableStateOf(true) } // the open spring is still running
        var finished by remember { mutableStateOf(false) }
        val finish = {
            if (!finished) { finished = true; onClosed() }
        }

        LaunchedEffect(closedPx) {
            if (closedPx <= 0f) return@LaunchedEffect
            state.updateAnchors(
                DraggableAnchors {
                    SheetPos.Open at 0f
                    SheetPos.Closed at closedPx
                },
                if (started) state.targetValue else SheetPos.Closed,
            )
            if (!started) {
                started = true
                // Let one frame draw with the sheet off-screen before animating, so the start isn't dropped.
                withFrameNanos { }
                try { state.animateTo(SheetPos.Open) } finally { opening = false }
            }
        }
        // Closed means: it was on screen, and it has come to rest at the bottom. This no longer waits for
        // the open spring to finish, so a quick swipe-down mid-bounce still removes the window.
        LaunchedEffect(state) {
            snapshotFlow { state.offset }.collect { o -> if (!o.isNaN() && o < closedPx - 2f) shown = true }
        }
        LaunchedEffect(state) {
            snapshotFlow { shown && state.settledValue == SheetPos.Closed && !state.isAnimationRunning }
                .collect { if (it) finish() }
        }
        fun close() {
            scope.launch {
                if (closedPx <= 0f || !started) { finish(); return@launch }
                // Backstop: whatever happens to the animation, the window is gone within a second.
                launch { kotlinx.coroutines.delay(1000); finish() }
                runCatching { state.animateTo(SheetPos.Closed) }
                if (state.currentValue == SheetPos.Closed) finish()
            }
        }

        // Report 0..1 open progress every frame, so the host can drive the background blur with it.
        LaunchedEffect(state) {
            snapshotFlow { if (state.offset.isNaN()) 0f else (1f - state.offset / closedPx).coerceIn(0f, 1f) }
                .collect { onProgress(it) }
        }
        LaunchedEffect(closeSignal) {
            if (closeSignal > 0) close()
        }

        // Hand the list's leftover drag and fling to the sheet, the way Material's sheet does.
        val connection = remember(state) {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    val dy = available.y
                    if (opening) return Offset.Zero
                    return if (dy < 0 && source == NestedScrollSource.Drag) Offset(0f, state.dispatchRawDelta(dy)) else Offset.Zero
                }

                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                    if (!opening && source == NestedScrollSource.Drag) Offset(0f, state.dispatchRawDelta(available.y)) else Offset.Zero

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (opening) return Velocity.Zero
                    val off = state.offset
                    return if (available.y < 0 && !off.isNaN() && off > 0f) {
                        state.settle(available.y); available
                    } else Velocity.Zero
                }

                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                    if (opening) return Velocity.Zero
                    state.settle(available.y)
                    return available
                }
            }
        }

        // Home screen stays visible; it dims in step with the sheet, and tapping it closes the sheet.
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val off = if (state.offset.isNaN()) closedPx else state.offset
                    val progress = (1f - off / hPx).coerceIn(0f, 1f)
                    drawRect(Color.Black, alpha = 0.28f * progress)
                }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "Close") {
                    // Ignore taps while the sheet is still springing up: a quick tap on the sheet's
                    // way in used to land on this area and close it straight away.
                    if (state.settledValue == SheetPos.Open && !state.isAnimationRunning) close()
                }
        )

        // iOS 26 inset sheet: 8dp from the edges, corners that echo the display's.
        val shape = RoundedCornerShape(36.dp)
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
                .fillMaxWidth()
                .height(sheetHeight)
                .offset { IntOffset(0, (if (state.offset.isNaN()) closedPx else state.offset).roundToInt()) }
                .nestedScroll(connection)
                .anchoredDraggable(state, Orientation.Vertical, startDragImmediately = false)
                .clip(shape)
                .background(p.sheet)
                .border(1.dp, p.rim, shape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
        ) {
            Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(width = 32.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(p.fg2))
            }
            content(p)
        }
    }
}

/**
 * The agenda itself. [onAllowCalendar] asks for the calendar permission; [overlayGranted] and
 * [onRequestOverlay] drive the "show over home screen" switch in settings.
 */
@Composable
fun AgendaContent(
    p: Palette,
    reloadKey: Int,
    onAllowCalendar: () -> Unit,
    overlayGranted: Boolean,
    onRequestOverlay: () -> Unit,
) {
    val context = LocalContext.current
    var snap by remember { mutableStateOf<AgendaSnapshot?>(null) }
    var weather by remember { mutableStateOf<Weather?>(null) }
    var calendars by remember { mutableStateOf<List<CalendarInfo>>(emptyList()) }
    var excluded by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var settings by remember { mutableStateOf(false) }
    var dataVersion by remember { mutableStateOf(0) }
    val hasCalendar = CalendarRepo.hasPermission(context)

    LaunchedEffect(reloadKey, dataVersion) {
        val today = LocalDate.now()
        weather = withContext(Dispatchers.IO) { WeatherRepo.cached(context) }
        withContext(Dispatchers.IO) {
            snap = AgendaSnapshot(today, CalendarRepo.events(context, today, 7))
            calendars = CalendarRepo.calendars(context)
            excluded = CalendarRepo.excluded(context)
        }
        weather = withContext(Dispatchers.IO) { WeatherRepo.get(context) } ?: weather
        AgendaWidget().updateAll(context)
    }

    val today = snap?.today ?: LocalDate.now()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = T.margin - 8.dp, end = T.margin - 8.dp, bottom = 32.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { WeatherHeader(p, weather) }
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClickLabel = if (settings) "Back to agenda" else "Choose calendars") { settings = !settings },
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painterResource(if (settings) R.drawable.ic_close else R.drawable.ic_tune),
                        contentDescription = if (settings) "Back to agenda" else "Choose calendars",
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }

        if (settings) {
            item {
                Column {
                    Spacer(Modifier.height(T.dayGap))
                    BasicText("Calendars", style = style(T.body, p.fg, medium = true))
                    BasicText("Choose what shows on the widget and here.", style = style(T.small, p.fg2), modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))
                }
            }
            calendars.groupBy { it.account }.forEach { (account, list) ->
                item(key = "acc-$account") {
                    BasicText(account, style = style(T.small, p.fg2), modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
                }
                list.forEach { cal ->
                    item(key = "cal-${cal.id}") {
                        SwitchRow(p, cal.name, Color(cal.color), checked = cal.id !in excluded) { on ->
                            CalendarRepo.setIncluded(context, cal.id, on)
                            excluded = CalendarRepo.excluded(context)
                            dataVersion++
                        }
                    }
                }
            }
            item {
                Column {
                    Spacer(Modifier.height(T.dayGap))
                    BasicText("Display", style = style(T.body, p.fg, medium = true))
                    Spacer(Modifier.height(4.dp))
                    SwitchRow(p, "Draw over home screen (experimental)", null, checked = overlayGranted) { onRequestOverlay() }
                    BasicText(
                        "Off is best: swipe home and recents work normally. On draws the sheet as an overlay, but the home bar swipe goes to your launcher.",
                        style = style(T.small, p.fg2),
                    )
                    GlassSection(p)
                    UpdatesSection(p)
                }
            }
        } else {
            item { Column { Spacer(Modifier.height(20.dp)); WeatherBox(p, weather) } }

            if (!hasCalendar) {
                item {
                    Column {
                        Spacer(Modifier.height(32.dp))
                        BasicText("Allow calendar to show your day", style = style(T.body, p.fg, medium = true))
                        Spacer(Modifier.height(8.dp))
                        BasicText(
                            "Allow access",
                            style = style(T.body, p.pink, medium = true),
                            modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { onAllowCalendar() }.padding(vertical = 12.dp),
                        )
                    }
                }
            } else {
                val s = snap
                if (s != null) {
                    val days = (0..6).map { today.plusDays(it.toLong()) }
                        .filter { it == today || it == today.plusDays(1) || s.forDay(it).isNotEmpty() }
                    days.forEach { day ->
                        item(key = day.toString()) {
                            Column {
                                Spacer(Modifier.height(T.dayGap))
                                DayHeader(p, day, today, weather)
                                val items = s.forDay(day)
                                if (items.isEmpty()) {
                                    BasicText(
                                        if (day == today) "Nothing else today" else "Nothing planned",
                                        style = style(T.small, p.fg2),
                                        modifier = Modifier.padding(start = T.textStart, top = T.rowPad, bottom = T.rowPad),
                                    )
                                }
                                items.forEach { EventRow(p, it, s) { openEvent(context, it) } }
                                if (day == today) NewEventButton(p) { newEvent(context, day) }
                            }
                        }
                    }
                }
            }
            item {
                Column {
                    Spacer(Modifier.height(T.dayGap))
                    BasicText("Weather data by Open-Meteo", style = style(T.small, p.fg2))
                }
            }
        }
    }
}

@Composable
private fun GlassSection(p: Palette) {
    val ctx = LocalContext.current
    // The photo picker needs an activity; the overlay host has none, so the option only shows in the app window.
    if (androidx.activity.compose.LocalActivityResultRegistryOwner.current == null) return
    val scope = rememberCoroutineScope()
    var has by remember { mutableStateOf(com.nechemya.glassagenda.glass.GlassStore.hasWallpaper(ctx)) }
    var busy by remember { mutableStateOf(false) }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.nechemya.glassagenda.glass.GlassStore.saveWallpaper(ctx.applicationContext, uri)
                }
                if (ok) {
                    has = true
                    runCatching { com.nechemya.glassagenda.widget.AgendaWidget().updateAll(ctx.applicationContext) }
                }
                busy = false
            }
        }
    }
    Spacer(Modifier.height(T.dayGap))
    BasicText("Widget glass", style = style(T.body, p.fg, medium = true))
    BasicText(
        when { busy -> "Setting up the glass…"; has -> "Change wallpaper image"; else -> "Choose your wallpaper image" },
        style = style(T.body, p.pink, medium = true),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, enabled = !busy) {
                pick.launch(
                    androidx.activity.result.PickVisualMediaRequest(
                        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                    )
                )
            }
            .padding(vertical = 12.dp),
    )
    BasicText(
        "The long widget bends and frosts your wallpaper. Pick the same image you use as your wallpaper, then tap the widget once so it knows where it sits. Pick it again if you change wallpaper.",
        style = style(T.small, p.fg2),
    )
    if (has) {
        var aligning by remember { mutableStateOf(false) }
        var result by remember { mutableStateOf<String?>(null) }
        val shot = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
        ) { uri ->
            if (uri != null) {
                aligning = true
                scope.launch {
                    val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        com.nechemya.glassagenda.glass.GlassStore.alignFromScreenshot(ctx.applicationContext, uri)
                    }
                    if (ok) runCatching { com.nechemya.glassagenda.widget.AgendaWidget().updateAll(ctx.applicationContext) }
                    result = if (ok) "Lined up. Check the widget." else "Couldn’t match that screenshot to the wallpaper."
                    aligning = false
                }
            }
        }
        BasicText(
            if (aligning) "Lining up…" else "Line up the glass",
            style = style(T.body, p.pink, medium = true),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, enabled = !aligning) {
                    shot.launch(
                        androidx.activity.result.PickVisualMediaRequest(
                            androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                        )
                    )
                }
                .padding(vertical = 12.dp),
        )
        BasicText(
            result ?: "If the glass looks shifted: take a screenshot of your home screen, then pick it here. The app matches it to the wallpaper to find exactly how your launcher places it.",
            style = style(T.small, p.fg2),
        )
    }
}

@Composable
private fun UpdatesSection(p: Palette) {
    val ctx = LocalContext.current
    var allowed by remember { mutableStateOf(ctx.packageManager.canRequestPackageInstalls()) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) allowed = ctx.packageManager.canRequestPackageInstalls()
        }
        lifecycle.lifecycle.addObserver(obs)
        onDispose { lifecycle.lifecycle.removeObserver(obs) }
    }
    Spacer(Modifier.height(T.dayGap))
    BasicText("Updates", style = style(T.body, p.fg, medium = true))
    Spacer(Modifier.height(4.dp))
    SwitchRow(p, "Install updates automatically", null, checked = allowed) {
        runCatching {
            ctx.startActivity(
                Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
    var checking by remember { mutableStateOf(false) }
    BasicText(
        if (checking) "Checking… if there's a new version, it installs when you close this sheet." else "Check for updates now",
        style = style(T.body, p.pink, medium = true),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button) {
                checking = true
                com.nechemya.glassagenda.update.UpdateWorker.checkNow(ctx.applicationContext)
            }
            .padding(vertical = 12.dp),
    )
    BasicText(
        "Version ${com.nechemya.glassagenda.update.Updater.currentVersion(ctx)}. If Play Protect asks, tap More details, then Install anyway. If you dismiss it, it tries again next time you open this.",
        style = style(T.small, p.fg2),
    )
}

@Composable
private fun SwitchRow(p: Palette, label: String, dot: Color?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Switch) { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(14.dp))
        }
        BasicText(label, style = style(T.body, p.fg), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = p.pink, checkedThumbColor = Color.White),
        )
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
                val where = com.nechemya.glassagenda.data.WeatherRepo.place(LocalContext.current)?.let { " · $it" } ?: ""
                BasicText("H ${t.max}° · L ${t.min}°$rain$where", style = style(T.small, p.fg2), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Niagara-style weather box: rounded, horizontally scrollable, sunrise/sunset slotted in, chevron for more. */
@Composable
private fun WeatherBox(p: Palette, wx: Weather?) {
    val items = wx?.timeline(24) ?: return
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(p.box),
    ) {
        LazyRow(
            state = list,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = 6.dp, end = 40.dp, top = 18.dp, bottom = 18.dp),
        ) {
            items(items.size) { i ->
                val it = items[i]
                Column(Modifier.width(84.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    when (it) {
                        is WxItem.Hour -> {
                            BasicText(if (it.now) "now" else "%02d".format(it.h.time.hour), style = style(T.small, p.fg2))
                            Spacer(Modifier.height(12.dp))
                            Image(painterResource(WxCode.icon(it.h.code, it.h.isDay)), contentDescription = WxCode.label(it.h.code), modifier = Modifier.size(26.dp))
                            Spacer(Modifier.height(12.dp))
                            val rain = if (it.h.rainChance >= 10) " ${it.h.rainChance}%" else ""
                            BasicText("${it.h.temp}°$rain", style = style(T.small, p.fg2))
                        }
                        is WxItem.Sun -> {
                            BasicText(Fmt.hhmm(it.time), style = style(T.small, p.fg2))
                            Spacer(Modifier.height(12.dp))
                            Image(
                                painterResource(if (it.rise) R.drawable.ic_wx_sunrise else R.drawable.ic_wx_sunset),
                                contentDescription = if (it.rise) "Sunrise" else "Sunset",
                                modifier = Modifier.size(26.dp),
                            )
                            Spacer(Modifier.height(12.dp))
                            BasicText(if (it.rise) "sunrise" else "sunset", style = style(T.small, p.fg2))
                        }
                    }
                }
            }
        }
        val more by remember { derivedStateOf { list.canScrollForward } }
        if (more) {
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .size(48.dp)
                    .clickable(role = Role.Button, onClickLabel = "More hours") {
                        scope.launch { list.animateScrollBy(list.layoutInfo.viewportSize.width * 0.75f) }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(p.fg),
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun DayHeader(p: Palette, day: LocalDate, today: LocalDate, wx: Weather?) {
    Row(verticalAlignment = Alignment.Bottom) {
        BasicText(Fmt.dayHeader(day), style = style(T.head, p.fgHead))
        val rel = when (day) {
            today -> "today"
            today.plusDays(1) -> "tomorrow"
            else -> "in ${java.time.temporal.ChronoUnit.DAYS.between(today, day)}d"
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
        Row(Modifier.padding(top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // Icon centred on the event bars (bar centre = barInset + barWidth/2 = 13dp)
            Spacer(Modifier.width(T.barInset + T.barWidth / 2 - 11.dp))
            Image(painterResource(WxCode.icon(d.code, true)), contentDescription = null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(T.textStart - (T.barInset + T.barWidth / 2 + 11.dp)))
            BasicText(line, style = style(T.small, p.fg2))
        }
    } else {
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun EventRow(p: Palette, e: AgendaEvent, snap: AgendaSnapshot, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(dampingRatio = 0.6f, stiffness = 800f), label = "press")
    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(interactionSource = press, indication = null, onClick = onClick, role = Role.Button, onClickLabel = "Open ${e.title}")
            .padding(vertical = T.rowPad)
            .height(IntrinsicSize.Min),
    ) {
        Spacer(Modifier.width(T.barInset))
        Box(
            Modifier
                .width(T.barWidth)
                .fillMaxHeight()
                .padding(vertical = 2.dp)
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
                    modifier = Modifier.padding(top = 2.dp),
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
            .padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(T.textStart), contentAlignment = Alignment.CenterStart) {
            BasicText("+", style = style(T.title, p.pink), modifier = Modifier.padding(start = T.barInset - 2.dp))
        }
        BasicText("New event", style = style(T.body, p.pink, medium = true))
    }
}

private fun openEvent(context: Context, e: AgendaEvent) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setData(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.eventId))
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    OverlaySheet.hide(context) // otherwise the calendar opens underneath the sheet
    runCatching { context.startActivity(intent) }
}

private fun newEvent(context: Context, day: LocalDate) {
    val start = java.time.LocalDateTime.now().plusHours(1).withMinute(0)
        .let { if (it.toLocalDate() == day) it else day.atTime(9, 0) }
        .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + 60 * 60 * 1000L)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    OverlaySheet.hide(context)
    runCatching { context.startActivity(intent) }
}
