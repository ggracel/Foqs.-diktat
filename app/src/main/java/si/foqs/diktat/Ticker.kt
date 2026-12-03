package si.foqs.diktat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import kotlin.math.abs
import kotlin.math.exp

/**
 * Sproten izpis besed v kapsuli.
 * Vsaka nova beseda pripluje od spodaj in se iz modre prelije v belo,
 * vrstica gladko drsi v levo, levi rob pa mehko izgine.
 * Besede, ki jih Soniox se popravlja, so rahlo zatemnjene, dokoncne so bele.
 */
class TickerView(ctx: Context) : View(ctx) {

    private class Word(var text: String) {
        var width = 0f
        var born = 0L
        var isFinal = false
        var finalAt = 0L
    }

    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 15f, resources.displayMetrics
        )
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        color = Color.WHITE
    }
    private val space = paint.measureText(" ")
    private val fadeWidth = 26f * d
    private val fadePaint = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        shader = LinearGradient(
            0f, 0f, fadeWidth, 0f, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP
        )
    }

    private val words = ArrayList<Word>()
    private var scroll = 0f
    private var lastFrame = 0L

    fun reset() {
        words.clear()
        scroll = 0f
        lastFrame = 0L
        invalidate()
    }

    /** full: celoten prepis do zdaj. finalLen: koliko znakov od zacetka je ze dokoncnih. */
    fun setText(full: String, finalLen: Int) {
        val now = SystemClock.uptimeMillis()
        val n = full.length
        var i = 0
        var idx = 0
        while (i < n) {
            while (i < n && full[i].isWhitespace()) i++
            if (i >= n) break
            val start = i
            while (i < n && !full[i].isWhitespace()) i++
            val t = full.substring(start, i)
            val fin = i <= finalLen

            if (idx < words.size) {
                val w = words[idx]
                if (w.text != t) {
                    // Beseda, ki samo raste (pos -> posljem), ne zacne animacije znova.
                    val growing = t.startsWith(w.text) || w.text.startsWith(t)
                    w.text = t
                    w.width = paint.measureText(t)
                    if (!growing) {
                        w.born = now
                        w.isFinal = false
                        w.finalAt = 0L
                    }
                }
                if (fin && !w.isFinal) {
                    w.isFinal = true
                    w.finalAt = now
                }
            } else {
                val w = Word(t)
                w.width = paint.measureText(t)
                w.born = now
                if (fin) {
                    w.isFinal = true
                    w.finalAt = now
                }
                words.add(w)
            }
            idx++
        }
        while (words.size > idx) words.removeAt(words.size - 1)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 0f || words.isEmpty()) return

        var total = 0f
        for (w in words) total += w.width + space
        total -= space
        val target = maxOf(0f, total - vw)

        // Drsenje je vezano na cas, ne na stevilo slik, zato je enako gladko na 60 in 120 Hz.
        val dt = if (lastFrame == 0L) 16f else (now - lastFrame).coerceIn(1L, 48L).toFloat()
        lastFrame = now
        scroll += (target - scroll) * (1f - exp(-dt / 120f))
        if (abs(target - scroll) < 0.4f) scroll = target
        var animating = scroll != target

        val base = vh / 2f - (paint.descent() + paint.ascent()) / 2f
        val needFade = scroll > 0.5f
        val layer = if (needFade) c.saveLayer(0f, 0f, vw, vh, null) else -1

        var x = -scroll
        for (w in words) {
            if (x + w.width > 0f && x < vw) {
                val t = ((now - w.born) / 440f).coerceIn(0f, 1f)
                val inv = 1f - t
                val e = 1f - inv * inv * inv
                if (t < 1f) animating = true

                var ft = 0f
                if (w.isFinal) {
                    ft = ((now - w.finalAt) / 320f).coerceIn(0f, 1f)
                    if (ft < 1f) animating = true
                }
                val bright = 0.58f + 0.42f * ft

                // modra (#46BEC5) -> bela
                val r = (0x46 + (0xFF - 0x46) * e).toInt()
                val g = (0xBE + (0xFF - 0xBE) * e).toInt()
                val b = (0xC5 + (0xFF - 0xC5) * e).toInt()
                paint.color = Color.argb((255f * e * bright).toInt().coerceIn(0, 255), r, g, b)
                c.drawText(w.text, x, base + (1f - e) * 8f * d, paint)
            }
            x += w.width + space
        }

        if (needFade) {
            c.drawRect(0f, 0f, fadeWidth, vh, fadePaint)
            c.restoreToCount(layer)
        }
        if (animating) postInvalidateOnAnimation()
    }
}
