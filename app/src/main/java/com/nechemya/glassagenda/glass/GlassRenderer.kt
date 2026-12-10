package com.nechemya.glassagenda.glass

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Bakes "Liquid Glass" into a bitmap from the real wallpaper behind the widget (Round 8, glass C+):
 * frosted, colour-boosted middle with a slight lens, refraction + colour dispersion along the rim,
 * a top-left highlight, inner shadow, sheen and a bright rim. Without a wallpaper or position it
 * falls back to a light frosted tint.
 */
object GlassRenderer {
    private const val TR = 255f; private const val TG = 214f; private const val TB = 236f // tint

    fun render(w: Int, h: Int, density: Float, wallpaper: Bitmap?, bounds: Rect?, screenW: Int, screenH: Int, fit: GlassStore.Fit? = null): Bitmap {
        val radius = 26f * density
        // Clear glass (Round 11 B): no frost, no lens; a thin, strong band bends the wallpaper only at the rim.
        val band = 13.5f * density
        val m = (band * 1.6f).toInt()
        val out = IntArray(w * h)

        var sharp: IntArray? = null
        var soft: IntArray? = null
        val sw = w + 2 * m
        val sh = h + 2 * m
        if (wallpaper != null && bounds != null) {
            // Wallpaper as the launcher draws it: scaled to cover the screen, centred.
            val cover = max(screenW.toFloat() / wallpaper.width, screenH.toFloat() / wallpaper.height)
            val s = fit?.s ?: cover
            val ox = fit?.tx ?: ((wallpaper.width * s - screenW) / 2f)
            val oy = fit?.ty ?: ((wallpaper.height * s - screenH) / 2f)
            val sx = bounds.width().toFloat() / w
            val sy = bounds.height().toFloat() / h
            val region = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
            Canvas(region).apply {
                drawColor(0xFF1A0A12.toInt())
                // Past the screen edge there's no wallpaper; draw it mirrored so the rim doesn't pull in a dark band.
                val mx = Matrix()
                mx.postScale(s, s)
                mx.postTranslate(-ox - bounds.left + m * sx, -oy - bounds.top + m * sy)
                mx.postScale(1f / sx, 1f / sy)
                val pnt = Paint(Paint.FILTER_BITMAP_FLAG)
                drawBitmap(wallpaper, mx, pnt)
                val toRegion = { X: Float -> (X - bounds.left) / sx + m }
                val toRegionY = { Y: Float -> (Y - bounds.top) / sy + m }
                // mirror strips beyond the right/left/bottom/top screen edges
                val rightEdge = toRegion(screenW.toFloat()); val leftEdge = toRegion(0f)
                val bottomEdge = toRegionY(screenH.toFloat()); val topEdge = toRegionY(0f)
                if (rightEdge < sw) { save(); clipRect(rightEdge, 0f, sw.toFloat(), sh.toFloat()); scale(-1f, 1f, rightEdge, 0f); drawBitmap(wallpaper, mx, pnt); restore() }
                if (leftEdge > 0) { save(); clipRect(0f, 0f, leftEdge, sh.toFloat()); scale(-1f, 1f, leftEdge, 0f); drawBitmap(wallpaper, mx, pnt); restore() }
                if (bottomEdge < sh) { save(); clipRect(0f, bottomEdge, sw.toFloat(), sh.toFloat()); scale(1f, -1f, 0f, bottomEdge); drawBitmap(wallpaper, mx, pnt); restore() }
                if (topEdge > 0) { save(); clipRect(0f, 0f, sw.toFloat(), topEdge); scale(1f, -1f, 0f, topEdge); drawBitmap(wallpaper, mx, pnt); restore() }
            }
            sharp = IntArray(sw * sh).also { region.getPixels(it, 0, sw, 0, 0, sw, sh) }
            // Frost: blur at quarter size (≈10dp sigma), then scale back up.
            val q = 4
            val small = Bitmap.createScaledBitmap(region, max(1, sw / q), max(1, sh / q), true)
            val sp = IntArray(small.width * small.height).also { small.getPixels(it, 0, small.width, 0, 0, small.width, small.height) }
            val r = max(1, (3.6f * density / q * 1.2f).toInt()) // light frost: the wallpaper stays readable through the glass
            repeat(3) { boxBlur(sp, small.width, small.height, r) }
            small.setPixels(sp, 0, small.width, 0, 0, small.width, small.height)
            val up = Bitmap.createScaledBitmap(small, sw, sh, true)
            soft = IntArray(sw * sh).also { up.getPixels(it, 0, sw, 0, 0, sw, sh) }
        }

        val cx = w / 2f; val cy = h / 2f
        val hx = w / 2f - radius; val hy = h / 2f - radius
        val lx = -0.45f; val ly = -0.89f
        val edgeW = 3.6f * density; val shadowW = 7f * density; val rimW = 0.7f * density
        for (y in 0 until h) {
            val py = y + 0.5f
            for (x in 0 until w) {
                val px = x + 0.5f
                val qx = abs(px - cx) - hx; val qy = abs(py - cy) - hy
                val ox = max(qx, 0f); val oy = max(qy, 0f)
                val outside = sqrt(ox * ox + oy * oy)
                val d = outside + min(max(qx, qy), 0f) - radius
                val cover = (0.5f - d).coerceIn(0f, 1f)
                if (cover <= 0f) { out[y * w + x] = 0; continue }
                val sxn = if (px >= cx) 1f else -1f; val syn = if (py >= cy) 1f else -1f
                val nx: Float; val ny: Float
                if (qx > 0f && qy > 0f && outside > 0f) { nx = ox / outside * sxn; ny = oy / outside * syn }
                else if (qx > qy) { nx = sxn; ny = 0f } else { nx = 0f; ny = syn }
                val t = if (d < 0f) (1f - (-d) / band).coerceIn(0f, 1f) else 0f
                val facing = (-(nx * lx + ny * ly)).coerceIn(0f, 1f)
                val back = (nx * lx + ny * ly).coerceIn(0f, 1f)
                val edge = if (d < 0f) (1f - (-d) / edgeW).coerceIn(0f, 1f) else 0f
                val spec = edge * (facing * facing + 0.38f * back.pow(2.6f))
                val shadow = if (d < 0f) (1f - (-d) / shadowW).coerceIn(0f, 1f) * ny.coerceIn(0f, 1f) * 0.14f else 0f
                val sheen = (1f - py / (h * 0.45f)).coerceIn(0f, 1f) * 0.07f
                val rb = (1f - abs(d + rimW * 0.5f) / rimW).coerceIn(0f, 1f)
                val rimA = rb * (0.2f + 0.35f * (-ny).coerceIn(0f, 1f))

                var r: Float; var g: Float; var b: Float; var a: Float
                if (sharp != null && soft != null) {
                    val disp = band * 1.15f * t.pow(2.2f)
                    val bx = x + m.toFloat(); val by = y + m.toFloat()
                    val rr = channel(sharp, sw, sh, bx + nx * disp * 1.24f, by + ny * disp * 1.24f, 16)
                    val gg = channel(sharp, sw, sh, bx + nx * disp, by + ny * disp, 8)
                    val bb = channel(sharp, sw, sh, bx + nx * disp * 0.8f, by + ny * disp * 0.8f, 0)
                    val lxp = px + m; val lyp = py + m
                    var ir = channel(sharp, sw, sh, lxp, lyp, 16); var ig = channel(sharp, sw, sh, lxp, lyp, 8); var ib = channel(sharp, sw, sh, lxp, lyp, 0)
                    var gm = (ir + ig + ib) / 3f; ir = gm + (ir - gm) * 1.2f; ig = gm + (ig - gm) * 1.2f; ib = gm + (ib - gm) * 1.2f
                    gm = (rr + gg + bb) / 3f
                    val fr = gm + (rr - gm) * 1.25f; val fg = gm + (gg - gm) * 1.25f; val fb = gm + (bb - gm) * 1.25f
                    val k = (t * 1.4f).coerceIn(0f, 1f)
                    r = (ir * (1 - k) + fr * k) * 0.9f + TR * 0.11f
                    g = (ig * (1 - k) + fg * k) * 0.9f + TG * 0.11f
                    b = (ib * (1 - k) + fb * k) * 0.9f + TB * 0.11f
                    r = r * (1 - spec) + 255f * spec; g = g * (1 - spec) + 255f * spec; b = b * (1 - spec) + 255f * spec
                    r *= (1 - shadow); g *= (1 - shadow); b *= (1 - shadow)
                    r = r * (1 - sheen) + 255f * sheen; g = g * (1 - sheen) + 255f * sheen; b = b * (1 - sheen) + 255f * sheen
                    r = r * (1 - rimA) + 255f * rimA; g = g * (1 - rimA) + 255f * rimA; b = b * (1 - rimA) + 255f * rimA
                    a = cover
                } else {
                    // Fallback: translucent tint the launcher's wallpaper shows through, plus rim and highlight.
                    val white = (spec * 0.8f + rimA + sheen).coerceIn(0f, 1f)
                    val tintA = 0.18f
                    a = (1f - (1f - tintA) * (1f - white)) * cover
                    val wsum = tintA * (1 - white) + white
                    r = (TR * tintA * (1 - white) + 255f * white) / wsum
                    g = (TG * tintA * (1 - white) + 255f * white) / wsum
                    b = (TB * tintA * (1 - white) + 255f * white) / wsum
                }
                out[y * w + x] = ((a * 255f).toInt().coerceIn(0, 255) shl 24) or
                    (r.toInt().coerceIn(0, 255) shl 16) or (g.toInt().coerceIn(0, 255) shl 8) or b.toInt().coerceIn(0, 255)
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Bilinear sample of one 8-bit channel. */
    private fun channel(px: IntArray, w: Int, h: Int, x: Float, y: Float, shift: Int): Float {
        val fx = (x - 0.5f).coerceIn(0f, (w - 1).toFloat()); val fy = (y - 0.5f).coerceIn(0f, (h - 1).toFloat())
        val x0 = fx.toInt(); val y0 = fy.toInt()
        val x1 = min(x0 + 1, w - 1); val y1 = min(y0 + 1, h - 1)
        val ax = fx - x0; val ay = fy - y0
        fun c(i: Int) = ((px[i] shr shift) and 0xFF).toFloat()
        val top = c(y0 * w + x0) * (1 - ax) + c(y0 * w + x1) * ax
        val bot = c(y1 * w + x0) * (1 - ax) + c(y1 * w + x1) * ax
        return top * (1 - ay) + bot * ay
    }

    private fun boxBlur(px: IntArray, w: Int, h: Int, r: Int) {
        val tmp = IntArray(px.size)
        pass(px, tmp, w, h, r, true)
        pass(tmp, px, w, h, r, false)
    }

    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val len = if (horizontal) w else h
        val lines = if (horizontal) h else w
        val div = 2 * r + 1
        for (l in 0 until lines) {
            var sr = 0; var sg = 0; var sb = 0
            fun at(i: Int): Int { val c = i.coerceIn(0, len - 1); return if (horizontal) src[l * w + c] else src[c * w + l] }
            for (i in -r..r) { val p = at(i); sr += (p shr 16) and 0xFF; sg += (p shr 8) and 0xFF; sb += p and 0xFF }
            for (i in 0 until len) {
                val idx = if (horizontal) l * w + i else i * w + l
                dst[idx] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val add = at(i + r + 1); val rem = at(i - r)
                sr += ((add shr 16) and 0xFF) - ((rem shr 16) and 0xFF)
                sg += ((add shr 8) and 0xFF) - ((rem shr 8) and 0xFF)
                sb += (add and 0xFF) - (rem and 0xFF)
            }
        }
    }
}
