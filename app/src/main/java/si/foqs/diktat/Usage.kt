package si.foqs.diktat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.View
import java.time.LocalDate
import java.util.Locale

/**
 * Poraba: koliko sekund govora je slo na Soniox s tega telefona.
 * Stejemo sami, ker Soniox nima javnega API-ja za stanje ali porabo.
 * Zneski so zato ocena: sekunde govora krat cena na uro.
 */
object Usage {

    /** Soniox, prepis v zivo: 0,12 USD na uro zvoka (cenik, december 2026). */
    const val DEFAULT_PRICE = 0.12

    private fun sp(c: Context) = c.getSharedPreferences("usage", Context.MODE_PRIVATE)
    private val sl: Locale = Locale.forLanguageTag("sl")

    fun add(c: Context, seconds: Double) {
        if (seconds <= 0.0) return
        val p = sp(c)
        val key = "d_" + LocalDate.now().toString()
        p.edit()
            .putFloat(key, p.getFloat(key, 0f) + seconds.toFloat())
            .putFloat("total", p.getFloat("total", 0f) + seconds.toFloat())
            .putInt("count", p.getInt("count", 0) + 1)
            .apply()
    }

    fun total(c: Context): Double = sp(c).getFloat("total", 0f).toDouble()
    fun count(c: Context): Int = sp(c).getInt("count", 0)

    fun day(c: Context, daysAgo: Int): Double =
        sp(c).getFloat("d_" + LocalDate.now().minusDays(daysAgo.toLong()).toString(), 0f).toDouble()

    fun lastDays(c: Context, n: Int): DoubleArray {
        val out = DoubleArray(n)
        for (i in 0 until n) out[i] = day(c, n - 1 - i)
        return out
    }

    fun month(c: Context): Double {
        val prefix = "d_" + LocalDate.now().toString().substring(0, 7)
        var sum = 0.0
        for ((k, v) in sp(c).all) {
            if (k.startsWith(prefix) && v is Float) sum += v.toDouble()
        }
        return sum
    }

    fun price(c: Context): Double = sp(c).getFloat("price", DEFAULT_PRICE.toFloat()).toDouble()

    fun cost(c: Context, seconds: Double): Double = seconds / 3600.0 * price(c)

    /** Stanje, ki ga je uporabnik prepisal iz Soniox konzole, in poraba od takrat. */
    fun setBalance(c: Context, usd: Double) {
        sp(c).edit().putFloat("balance", usd.toFloat()).putFloat("balanceAt", total(c).toFloat()).apply()
    }

    fun balanceStart(c: Context): Double = sp(c).getFloat("balance", -1f).toDouble()

    fun balanceLeft(c: Context): Double {
        val start = balanceStart(c)
        if (start < 0) return -1.0
        val since = total(c) - sp(c).getFloat("balanceAt", 0f).toDouble()
        return maxOf(0.0, start - cost(c, since))
    }

    // ---------------------------------------------------------------- izpis

    fun fmtTime(seconds: Double): String {
        val s = seconds.toLong()
        return when {
            s < 60 -> "$s s"
            s < 3600 -> "${s / 60} min"
            else -> "${s / 3600} h ${(s % 3600) / 60} min"
        }
    }

    fun fmtMoney(usd: Double): String =
        if (usd < 1.0) String.format(sl, "%.3f $", usd) else String.format(sl, "%.2f $", usd)
}

/** Stolpci za zadnjih 14 dni. Danasnji je poln, ostali zatemnjeni. */
class DaysChart(ctx: Context) : View(ctx) {
    private var data = DoubleArray(0)
    private val d = resources.displayMetrics.density
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF6F6869.toInt()
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics
        )
    }
    private val r = RectF()

    fun set(values: DoubleArray) {
        data = values
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val n = data.size
        if (n == 0) return
        val w = width.toFloat()
        val labelH = 18f * d
        val h = height - labelH
        var max = 0.0
        for (v in data) if (v > max) max = v
        val gap = 5f * d
        val bw = (w - gap * (n - 1)) / n
        for (i in 0 until n) {
            val frac = if (max > 0.0) (data[i] / max).toFloat() else 0f
            val bh = maxOf(3f * d, h * frac)
            val x = i * (bw + gap)
            bar.color = when {
                i == n - 1 -> 0xFF46BEC5.toInt()
                data[i] > 0.0 -> 0x8846BEC5.toInt()
                else -> 0xFF2D2829.toInt()
            }
            r.set(x, h - bh, x + bw, h)
            c.drawRoundRect(r, 3f * d, 3f * d, bar)
        }
        c.drawText("pred " + (n - 1) + " dnevi", 0f, height - 4f * d, label)
        val t = "danes"
        c.drawText(t, w - label.measureText(t), height - 4f * d, label)
    }
}
