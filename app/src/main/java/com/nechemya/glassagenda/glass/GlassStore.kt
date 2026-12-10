package com.nechemya.glassagenda.glass

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import android.view.WindowManager
import java.io.File

/** Wallpaper copy (picked once from the gallery) and where each widget sits on screen. */
object GlassStore {
    private fun prefs(c: Context) = c.getSharedPreferences("glass", Context.MODE_PRIVATE)

    fun wallpaperFile(c: Context) = File(c.filesDir, "wallpaper.jpg")
    fun hasWallpaper(c: Context) = wallpaperFile(c).exists()
    fun wallpaperVersion(c: Context) = prefs(c).getLong("wp", 0)

    fun screenSize(c: Context): Pair<Int, Int> {
        val b = c.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        return minOf(b.width(), b.height()) to maxOf(b.width(), b.height())
    }

    /** Copies the picked image, scaled to cover the screen, so the glass can sample it. */
    fun saveWallpaper(c: Context, uri: Uri): Boolean = runCatching {
        val (sw, sh) = screenSize(c)
        val src = ImageDecoder.createSource(c.contentResolver, uri)
        val bmp = ImageDecoder.decodeBitmap(src) { d, info, _ ->
            val s = maxOf(sw.toFloat() / info.size.width, sh.toFloat() / info.size.height).coerceAtMost(1f)
            d.setTargetSize((info.size.width * s).toInt().coerceAtLeast(1), (info.size.height * s).toInt().coerceAtLeast(1))
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        wallpaperFile(c).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        prefs(c).edit().putLong("wp", System.currentTimeMillis()).remove("fs").remove("ftx").remove("fty").apply()
        GlassCache.clear()
        true
    }.getOrDefault(false)

    fun loadWallpaper(c: Context): Bitmap? =
        if (!hasWallpaper(c)) null else runCatching { BitmapFactory.decodeFile(wallpaperFile(c).path) }.getOrNull()

    /** Where the launcher says the widget is, corrected by the offset learnt from a screenshot. */
    fun bounds(c: Context, id: Int): Rect? =
        prefs(c).getString("b$id", null)?.let { Rect.unflattenFromString(it) }?.apply {
            offset(prefs(c).getInt("bdx", 0), prefs(c).getInt("bdy", 0))
        }

    private fun rawBounds(c: Context, id: Int): Rect? =
        prefs(c).getString("b$id", null)?.let { Rect.unflattenFromString(it) }

    private fun anyWidgetId(c: Context): Int? =
        prefs(c).all.keys.firstOrNull { it.length > 1 && it[0] == 'b' && it.substring(1).toIntOrNull() != null }?.substring(1)?.toInt()

    /** Returns true if the position changed (so the glass needs redrawing). */
    fun setBounds(c: Context, id: Int, r: Rect): Boolean {
        if (r.width() <= 0 || r.height() <= 0) return false
        val old = rawBounds(c, id)
        if (old == r) return false
        prefs(c).edit().putString("b$id", r.flattenToString()).apply()
        return true
    }

    fun hasAnyBounds(c: Context) = prefs(c).all.keys.any { it.startsWith("b") }

    /**
     * How the launcher actually draws the wallpaper: screen px (X, Y) -> wallpaper px ((X + tx) / s, (Y + ty) / s).
     * Found by matching a home-screen screenshot against the wallpaper (see [Aligner]); null = assume centred cover.
     */
    data class Fit(val s: Float, val tx: Float, val ty: Float)

    fun fit(c: Context): Fit? = prefs(c).let {
        if (!it.contains("fs")) null else Fit(it.getFloat("fs", 1f), it.getFloat("ftx", 0f), it.getFloat("fty", 0f))
    }

    fun setFit(c: Context, f: Fit?) {
        prefs(c).edit().apply {
            if (f == null) { remove("fs"); remove("ftx"); remove("fty") }
            else { putFloat("fs", f.s); putFloat("ftx", f.tx); putFloat("fty", f.ty) }
        }.putLong("wp", System.currentTimeMillis()).apply()
        GlassCache.clear()
    }

    /**
     * Lines the glass up using a screenshot of the home screen with the widget on it.
     * Returns a short report for the settings screen, or null if it couldn't work it out.
     */
    fun alignFromScreenshot(c: Context, uri: Uri): String? = runCatching {
        val wp = loadWallpaper(c) ?: return null
        val src = ImageDecoder.createSource(c.contentResolver, uri)
        val shot = ImageDecoder.decodeBitmap(src) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }
        val (sw, sh) = screenSize(c)
        val id = anyWidgetId(c)
        val shown = id?.let { bounds(c, it) }
        // 1. Where the widget really is: find the glass exactly as it was drawn.
        var moved = ""
        if (id != null && shown != null) {
            val dm = c.resources.displayMetrics
            val was = GlassRenderer.render(shown.width(), shown.height(), dm.density, wp, shown, sw, sh, fit(c))
            Aligner.locate(was, shot, sw, sh, shown)?.let { (dx, dy, _) ->
                if (dx != 0 || dy != 0) {
                    val p = prefs(c)
                    p.edit().putInt("bdx", p.getInt("bdx", 0) + dx).putInt("bdy", p.getInt("bdy", 0) + dy).apply()
                    moved = " Widget position corrected by ${dx}, ${dy} px."
                }
            }
        }
        // 2. How the launcher places the wallpaper, ignoring the widget area.
        val (f, score) = Aligner.find(wp, shot, sw, sh, id?.let { bounds(c, it) })
        if (score < 0.5f) return "Couldn’t match that screenshot to the wallpaper (${"%.2f".format(score)}). Is it the same image?"
        setFit(c, f)
        "Lined up (match ${"%.2f".format(score)}).$moved"
    }.getOrNull()
}

/** Keeps the expensive glass background between minute updates; only the text and bar are redrawn. */
object GlassCache {
    private val map = HashMap<String, Bitmap>()
    @Synchronized fun get(k: String) = map[k]
    @Synchronized fun put(k: String, b: Bitmap) { if (map.size > 6) map.clear(); map[k] = b }
    @Synchronized fun clear() = map.clear()
}
