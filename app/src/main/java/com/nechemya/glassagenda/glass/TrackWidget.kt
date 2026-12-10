package com.nechemya.glassagenda.glass

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import com.nechemya.glassagenda.R
import com.nechemya.glassagenda.data.AgendaSnapshot
import com.nechemya.glassagenda.data.Weather
import com.nechemya.glassagenda.data.WxCode
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** What the long widget says right now (Round 9, option 1). */
data class TrackState(val label: String, val value: String, val unit: String, val title: String, val pct: Float?, val color: Int, val sub: String = "") {
    companion object {
        fun from(snap: AgendaSnapshot, now: Long = System.currentTimeMillis()): TrackState {
            val timed = snap.upcomingTimed
            timed.firstOrNull { it.begin <= now && it.end > now }?.let { e ->
                val mins = ceil((e.end - now) / 60000.0).toInt().coerceAtLeast(1)
                val (v, u) = fmt(mins)
                val pct = ((now - e.begin).toFloat() / max(1L, e.end - e.begin)).coerceIn(0.02f, 1f)
                return TrackState("ENDS IN", v, u, e.title, pct, e.color, "until ${com.nechemya.glassagenda.data.Fmt.time(e.end)}")
            }
            timed.firstOrNull { it.begin > now && it.begin - now < 24 * 3600_000L }?.let { e ->
                val mins = ceil((e.begin - now) / 60000.0).toInt().coerceAtLeast(1)
                val (v, u) = fmt(mins)
                // Fills over the hour before it starts: nearly full = get moving.
                val pct = (1f - mins / 60f).coerceIn(0.02f, 1f)
                return TrackState("STARTS IN", v, u, e.title, pct, e.color, "at ${com.nechemya.glassagenda.data.Fmt.time(e.begin)}")
            }
            return TrackState("TODAY", "Free", "", "Nothing else today", null, Color.WHITE)
        }

        private fun fmt(mins: Int): Pair<String, String> = if (mins < 90) "$mins" to "min" else "${mins / 60}" to "h"
    }
}

/** Draws the glass + text + glowing bar into one image for the 4×2 widget. */
object TrackWidget {
    private val fonts = HashMap<Int, Typeface>()

    /** Outfit (variable) at an exact weight; falls back to the system sans if it can't load. */
    private fun outfit(c: Context, weight: Int): Typeface = fonts.getOrPut(weight) {
        runCatching {
            val f = File(c.cacheDir, "outfit.ttf")
            if (!f.exists()) c.resources.openRawResource(R.font.outfit).use { i -> f.outputStream().use { i.copyTo(it) } }
            Typeface.Builder(f).setFontVariationSettings("'wght' $weight").build()
        }.getOrElse { Typeface.create(Typeface.SANS_SERIF, weight, false) }
    }

    fun render(c: Context, id: Int, w: Int, h: Int, state: TrackState, wx: Weather?): Bitmap {
        val dm = c.resources.displayMetrics
        val bounds = GlassStore.bounds(c, id)
        val key = "$id:${w}x$h:${bounds?.flattenToString()}:${GlassStore.wallpaperVersion(c)}"
        val glass = GlassCache.get(key) ?: run {
            val (sw, sh) = GlassStore.screenSize(c)
            val wp = if (bounds != null) GlassStore.loadWallpaper(c) else null
            GlassRenderer.render(w, h, dm.density, wp, bounds, sw, sh, GlassStore.fit(c)).also { GlassCache.put(key, it) }
        }
        val bmp = glass.copy(Bitmap.Config.ARGB_8888, true)
        drawContent(c, Canvas(bmp), w.toFloat(), h.toFloat(), dm.density, state, wx)
        return bmp
    }

    private fun mix(color: Int, t: Float): Int {
        fun ch(v: Int) = (v + (255 - v) * t).toInt().coerceIn(0, 255)
        return Color.rgb(ch(Color.red(color)), ch(Color.green(color)), ch(Color.blue(color)))
    }

    private fun drawContent(c: Context, cv: Canvas, w: Float, h: Float, density: Float, s: TrackState, wx: Weather?) {
        // Designed at 342×154dp; scale with the real widget height so it stays balanced.
        val u = (h / (154f * density)).coerceIn(0.8f, 1.3f)
        fun dp(v: Float) = v * density * u
        val pad = dp(16f)
        val shadow = 0x40000000
        fun paint(size: Float, weight: Int, alpha: Float = 1f) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = outfit(c, weight); textSize = size; color = Color.WHITE; this.alpha = (alpha * 255).toInt()
            setShadowLayer(dp(2f), 0f, dp(1f), shadow)
        }

        // Round 10, option 3: countdown on the left, event + when on the right, bar under both.
        val padX = dp(18f); val padTop = dp(18f)
        // Label
        val label = paint(dp(12f), 700, 0.75f).apply { letterSpacing = 0.12f }
        cv.drawText(s.label, padX, padTop + dp(12f), label)

        // Weather chip (top right): icon + temperature
        if (wx != null) {
            val temp = paint(dp(16f), 600)
            val t = "${wx.temp}°"
            val tw = temp.measureText(t)
            cv.drawText(t, w - padX - tw, padTop + dp(13f), temp)
            val night = c.createConfigurationContext(Configuration(c.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
            })
            night.getDrawable(WxCode.icon(wx.code, wx.isDay))?.let { d ->
                val sz = dp(20f).toInt()
                val l = (w - padX - tw - dp(5f) - sz).toInt(); val tp = (padTop - dp(3f)).toInt()
                d.setBounds(l, tp, l + sz, tp + sz); d.draw(cv)
            }
        }

        // Big number + unit (label → 6dp → number)
        val num = paint(dp(60f), 800).apply { letterSpacing = -0.03f }
        val base = padTop + dp(16f) + dp(6f) + dp(48f) * 0.86f
        cv.drawText(s.value, padX, base, num)
        var leftEnd = padX + num.measureText(s.value)
        if (s.unit.isNotEmpty()) {
            val unit = paint(dp(22f), 700, 0.92f)
            cv.drawText(s.unit, leftEnd + dp(6f), base, unit)
            leftEnd += dp(6f) + unit.measureText(s.unit)
        }

        // Right column: event name and when, right-aligned, sitting on the number's baseline
        val pad = padX
        val rightX = w - padX
        val maxW = max(dp(60f), rightX - leftEnd - dp(20f))
        val subP = paint(dp(14f), 500, 0.7f).apply { textAlign = Paint.Align.RIGHT }
        val title = paint(dp(17f), 700).apply { textAlign = Paint.Align.RIGHT }
        val tTxt = TextUtils.ellipsize(s.title, title, maxW, TextUtils.TruncateAt.END).toString()
        if (s.sub.isNotEmpty()) {
            cv.drawText(s.sub, rightX, base, subP)
            cv.drawText(tTxt, rightX, base - dp(20f), title)
        } else {
            cv.drawText(tTxt, rightX, base, title)
        }

        // Bar (rounded rectangle, nearly white with a soft tint of the calendar colour, light at the tip)
        val barH = dp(8f)
        val barB = h - padTop
        val barT = barB - barH
        val barL = padX; val barR = w - padX
        val rr = dp(3f)

        val pct = s.pct ?: return
        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; alpha = (0.16f * 255).toInt() }
        cv.drawRoundRect(RectF(barL, barT, barR, barB), rr, rr, track)
        val fillR = barL + (barR - barL) * pct
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(barL, 0f, max(fillR, barL + 1f), 0f,
                intArrayOf(mix(s.color, .45f), mix(s.color, .7f), mix(s.color, .9f), Color.WHITE),
                floatArrayOf(0f, .4f, .75f, 1f), Shader.TileMode.CLAMP)
        }
        cv.drawRoundRect(RectF(barL, barT, fillR, barB), rr, rr, fill)
        // Soft streak of light along the tip (no dot)
        val haloW = min(fillR - barL, (barR - barL) * 0.28f)
        if (haloW > 1f) {
            val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(fillR - haloW, 0f, fillR, 0f,
                    intArrayOf(0x00FFFFFF, 0x4DFFFFFF, 0xCCFFFFFF.toInt()), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
                maskFilter = BlurMaskFilter(barH * 0.42f + 1f, BlurMaskFilter.Blur.NORMAL)
            }
            cv.drawRoundRect(RectF(fillR - haloW, barT - barH * 0.3f, fillR, barB + barH * 0.3f), barH, barH, halo)
            val gloss = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(barL, 0f, fillR, 0f, 0x00FFFFFF, 0x99FFFFFF.toInt(), Shader.TileMode.CLAMP)
            }
            val gh = max(1.5f, barH * 0.12f)
            cv.drawRoundRect(RectF(barL + rr, barT + barH * 0.16f, max(barL + rr, fillR - rr), barT + barH * 0.16f + gh), 2f, 2f, gloss)
        }
    }
}
