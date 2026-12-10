package com.nechemya.glassagenda.glass

import android.graphics.Bitmap
import android.graphics.Rect
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Lines the glass up with what's really on screen, using a home-screen screenshot.
 * Uses normalised correlation, so it still matches when the launcher dims or tints the wallpaper,
 * and white text/icons are left out of the comparison.
 */
object Aligner {
    data class Result(val fit: GlassStore.Fit, val dx: Int, val dy: Int, val score: Float)

    private fun luma(b: Bitmap, w: Int, h: Int): FloatArray {
        val s = Bitmap.createScaledBitmap(b, w, h, true)
        val px = IntArray(w * h); s.getPixels(px, 0, w, 0, 0, w, h)
        return FloatArray(w * h) { val p = px[it]; 0.299f * ((p shr 16) and 255) + 0.587f * ((p shr 8) and 255) + 0.114f * (p and 255) }
    }

    /** Pearson correlation of paired samples. */
    private class Ncc {
        var n = 0; var sa = 0.0; var sb = 0.0; var saa = 0.0; var sbb = 0.0; var sab = 0.0
        fun add(a: Float, b: Float) { n++; sa += a; sb += b; saa += a * a; sbb += b * b; sab += a * b }
        fun value(): Float {
            if (n < 30) return -1f
            val cov = sab - sa * sb / n; val va = saa - sa * sa / n; val vb = sbb - sb * sb / n
            return if (va <= 1e-6 || vb <= 1e-6) -1f else (cov / sqrt(va * vb)).toFloat()
        }
    }

    /** How the launcher places the wallpaper: screen (X, Y) -> wallpaper ((X + tx) / s, (Y + ty) / s). */
    fun find(wallpaper: Bitmap, shot: Bitmap, screenW: Int, screenH: Int, skip: Rect? = null): Pair<GlassStore.Fit, Float> {
        val gw = 72; val gh = max(1, (gw * screenH.toFloat() / screenW).toInt())
        val S = luma(shot, gw, gh)
        val cell = screenW.toFloat() / gw
        val ww = 360; val wh = max(1, (ww * wallpaper.height.toFloat() / wallpaper.width).toInt())
        val W = luma(wallpaper, ww, wh)
        val k = ww.toFloat() / wallpaper.width
        val cover = max(screenW.toFloat() / wallpaper.width, screenH.toFloat() / wallpaper.height)
        val use = BooleanArray(gw * gh) { i ->
            val gx = i % gw; val gy = i / gw
            val X = (gx + 0.5f) * cell; val Y = (gy + 0.5f) * cell
            S[i] < 215f && (skip == null || !skip.contains(X.toInt(), Y.toInt()))
        }
        fun score(s: Float, tx: Float, ty: Float, step: Int): Float {
            val c = Ncc()
            var gy = 0
            while (gy < gh) {
                var gx = 0
                while (gx < gw) {
                    val i = gy * gw + gx
                    if (use[i]) {
                        val u = ((gx + 0.5f) * cell + tx) / s * k; val v = ((gy + 0.5f) * cell + ty) / s * k
                        if (u >= 0 && v >= 0 && u < ww - 1 && v < wh - 1) c.add(W[v.toInt() * ww + u.toInt()], S[i])
                    }
                    gx += step
                }
                gy += step
            }
            return c.value()
        }
        var bs = cover; var btx = (wallpaper.width * cover - screenW) / 2f; var bty = (wallpaper.height * cover - screenH) / 2f
        var best = score(bs, btx, bty, 1)
        var z = 0.95f
        while (z <= 1.3f) {
            val s = cover * z
            val spanX = wallpaper.width * s - screenW; val spanY = wallpaper.height * s - screenH
            val minX = minOf(0f, spanX) - cell * 6; val maxX = max(0f, spanX) + cell * 6
            val minY = minOf(0f, spanY) - cell * 6; val maxY = max(0f, spanY) + cell * 6
            val stX = max(cell * 1.5f, (maxX - minX) / 30f); val stY = max(cell * 1.5f, (maxY - minY) / 30f)
            var tx = minX
            while (tx <= maxX) {
                var ty = minY
                while (ty <= maxY) {
                    val e = score(s, tx, ty, 2)
                    if (e > best) { best = e; bs = s; btx = tx; bty = ty }
                    ty += stY
                }
                tx += stX
            }
            z += 0.025f
        }
        var span = cell * 2; var zs = 0.012f * cover
        repeat(6) {
            var ns = bs; var nx = btx; var ny = bty; var nb = score(bs, btx, bty, 1)
            for (dz in -2..2) for (dx in -2..2) for (dy in -2..2) {
                val e = score(bs + dz * zs, btx + dx * span, bty + dy * span, 1)
                if (e > nb) { nb = e; ns = bs + dz * zs; nx = btx + dx * span; ny = bty + dy * span }
            }
            bs = ns; btx = nx; bty = ny; best = nb; span /= 2; zs /= 2
        }
        return GlassStore.Fit(bs, btx, bty) to best
    }

    /**
     * Finds the glass we drew ([img], placed at [at]) in the screenshot. Returns the correction (dx, dy)
     * in screen px and how well it matched.
     */
    fun locate(img: Bitmap, shot: Bitmap, screenW: Int, screenH: Int, at: Rect): Triple<Int, Int, Float>? {
        val q = 4
        val sw = screenW / q; val sh = screenH / q
        val S = luma(shot, sw, sh)
        val iw = max(1, at.width() / q); val ih = max(1, at.height() / q)
        val I = luma(img, iw, ih)
        val a = Bitmap.createScaledBitmap(img, iw, ih, true)
        val alpha = IntArray(iw * ih).also { a.getPixels(it, 0, iw, 0, 0, iw, ih) }
        // inner area only (the rim and corners are mostly highlight)
        val inset = max(2, ih / 6)
        val r = 220 / q
        var best = -2f; var bx = 0; var by = 0
        for (dy in -r..r) for (dx in -r..r) {
            val c = Ncc()
            var y = inset
            while (y < ih - inset) {
                var x = inset
                while (x < iw - inset) {
                    val i = y * iw + x
                    if ((alpha[i] ushr 24) > 220) {
                        val X = at.left / q + dx + x; val Y = at.top / q + dy + y
                        if (X in 0 until sw && Y in 0 until sh) {
                            val sv = S[Y * sw + X]
                            if (sv < 200f) c.add(I[i], sv) // skip the widget's white text
                        }
                    }
                    x += 2
                }
                y += 2
            }
            val v = c.value()
            if (v > best) { best = v; bx = dx; by = dy }
        }
        return if (best > 0.35f) Triple(bx * q, by * q, best) else null
    }
}
