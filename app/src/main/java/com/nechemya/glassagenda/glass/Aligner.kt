package com.nechemya.glassagenda.glass

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds how the launcher places the wallpaper (zoom + offset) by matching it against a screenshot.
 * Icons and widgets in the screenshot are outliers, so each pixel's error is capped (robust match).
 */
object Aligner {
    private fun luma(b: Bitmap, w: Int, h: Int): FloatArray {
        val s = Bitmap.createScaledBitmap(b, w, h, true)
        val px = IntArray(w * h); s.getPixels(px, 0, w, 0, 0, w, h)
        return FloatArray(w * h) { val p = px[it]; 0.299f * ((p shr 16) and 255) + 0.587f * ((p shr 8) and 255) + 0.114f * (p and 255) }
    }

    fun find(wallpaper: Bitmap, shot: Bitmap, screenW: Int, screenH: Int): GlassStore.Fit? {
        // Screenshot on a small grid, in screen pixels.
        val gw = 90; val gh = max(1, (gw * screenH.toFloat() / screenW).toInt())
        val S = luma(shot, gw, gh)
        val cell = screenW.toFloat() / gw
        // Wallpaper at a working size (~360 px wide) keeps sampling cheap.
        val ww = 360; val wh = max(1, (ww * wallpaper.height.toFloat() / wallpaper.width).toInt())
        val W = luma(wallpaper, ww, wh)
        val wpToWork = ww.toFloat() / wallpaper.width
        val cover = max(screenW.toFloat() / wallpaper.width, screenH.toFloat() / wallpaper.height)

        fun err(s: Float, tx: Float, ty: Float, step: Int): Float {
            var e = 0f; var n = 0
            var gy = 0
            while (gy < gh) {
                var gx = 0
                val Y = (gy + 0.5f) * cell
                while (gx < gw) {
                    val X = (gx + 0.5f) * cell
                    val u = (X + tx) / s * wpToWork; val v = (Y + ty) / s * wpToWork
                    if (u >= 0 && v >= 0 && u < ww - 1 && v < wh - 1) {
                        val d = abs(W[v.toInt() * ww + u.toInt()] - S[gy * gw + gx])
                        e += min(d, 28f); n++
                    } else { e += 28f; n++ }
                    gx += step
                }
                gy += step
            }
            return e / max(1, n)
        }

        var best = Triple(cover, (wallpaper.width * cover - screenW) / 2f, (wallpaper.height * cover - screenH) / 2f)
        var bestE = err(best.first, best.second, best.third, 1)
        // Coarse search: zoom 1.0–1.3 × cover, any horizontal offset (scrolling wallpapers), some vertical play.
        var k = 1.0f
        while (k <= 1.3f) {
            val s = cover * k
            val maxTx = max(0f, wallpaper.width * s - screenW); val maxTy = max(0f, wallpaper.height * s - screenH)
            val stepX = max(cell * 2, maxTx / 24f); val stepY = max(cell * 2, maxTy / 12f)
            var tx = 0f
            while (tx <= maxTx + 0.5f) {
                var ty = 0f
                while (ty <= maxTy + 0.5f) {
                    val e = err(s, tx, ty, 2)
                    if (e < bestE) { bestE = e; best = Triple(s, tx, ty) }
                    ty += stepY
                }
                tx += stepX
            }
            k += 0.025f
        }
        // Refine around the best guess.
        var (s, tx, ty) = best
        var span = cell * 3
        var zs = 0.02f * cover
        repeat(5) {
            var b = Triple(s, tx, ty); var be = err(s, tx, ty, 1)
            for (dz in -2..2) for (dx in -3..3) for (dy in -3..3) {
                val cs = s + dz * zs / 2; val cx = tx + dx * span / 3; val cy = ty + dy * span / 3
                val e = err(cs, cx, cy, 1)
                if (e < be) { be = e; b = Triple(cs, cx, cy) }
            }
            s = b.first; tx = b.second; ty = b.third
            span /= 2; zs /= 2
        }
        return GlassStore.Fit(s, tx, ty)
    }

    /**
     * Finds [img] (drawn at [at]) in the screenshot, searching ±160 px. Returns the correction (dx, dy)
     * in screen px, or null if nothing matches clearly.
     */
    fun locate(img: Bitmap, shot: Bitmap, screenW: Int, screenH: Int, at: android.graphics.Rect): Pair<Int, Int>? {
        val q = 4
        val sw = screenW / q; val sh = screenH / q
        val S = luma(shot, sw, sh)
        val iw = max(1, at.width() / q); val ih = max(1, at.height() / q)
        val I = luma(img, iw, ih)
        val a = Bitmap.createScaledBitmap(img, iw, ih, true)
        val alpha = IntArray(iw * ih).also { a.getPixels(it, 0, iw, 0, 0, iw, ih) }
        val r = 160 / q
        var best = Float.MAX_VALUE; var bx = 0; var by = 0
        for (dy in -r..r) for (dx in -r..r) {
            var e = 0f; var n = 0
            var y = 0
            while (y < ih) {
                var x = 0
                while (x < iw) {
                    val i = y * iw + x
                    if ((alpha[i] ushr 24) > 200) {
                        val X = at.left / q + dx + x; val Y = at.top / q + dy + y
                        if (X in 0 until sw && Y in 0 until sh) { e += min(abs(S[Y * sw + X] - I[i]), 30f); n++ }
                    }
                    x += 2
                }
                y += 2
            }
            if (n > 50) { val m = e / n; if (m < best) { best = m; bx = dx; by = dy } }
        }
        return if (best < 18f) bx * q to by * q else null
    }
}
