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
        prefs(c).edit().putLong("wp", System.currentTimeMillis()).apply()
        GlassCache.clear()
        true
    }.getOrDefault(false)

    fun loadWallpaper(c: Context): Bitmap? =
        if (!hasWallpaper(c)) null else runCatching { BitmapFactory.decodeFile(wallpaperFile(c).path) }.getOrNull()

    fun bounds(c: Context, id: Int): Rect? =
        prefs(c).getString("b$id", null)?.let { Rect.unflattenFromString(it) }

    /** Returns true if the position changed (so the glass needs redrawing). */
    fun setBounds(c: Context, id: Int, r: Rect): Boolean {
        if (r.width() <= 0 || r.height() <= 0) return false
        val old = bounds(c, id)
        if (old == r) return false
        prefs(c).edit().putString("b$id", r.flattenToString()).apply()
        return true
    }

    fun hasAnyBounds(c: Context) = prefs(c).all.keys.any { it.startsWith("b") }
}

/** Keeps the expensive glass background between minute updates; only the text and bar are redrawn. */
object GlassCache {
    private val map = HashMap<String, Bitmap>()
    @Synchronized fun get(k: String) = map[k]
    @Synchronized fun put(k: String, b: Bitmap) { if (map.size > 6) map.clear(); map[k] = b }
    @Synchronized fun clear() = map.clear()
}
