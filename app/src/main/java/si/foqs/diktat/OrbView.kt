package si.foqs.diktat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Glavni gumb: steklena krogla, v njej krogla iz pik.
 * V mirovanju se pike pocasi vrtijo. Med govorom se krogla razsiri in valovi z glasnostjo mikrofona.
 * Med urejanjem se stisne v tocko. Ob odprtju aplikacije se "vzge" iz sredine.
 */
class OrbView(ctx: Context) : View(ctx) {

    companion object {
        const val IDLE = 0
        const val LISTEN = 1
        const val PROC = 2
        private const val N = 340
    }

    private val d = resources.displayMetrics.density
    private val orbR = 88f * d

    /** Brez sija okoli gumba (za sliko v widgetu, kjer bi bil sij odrezan v kvadrat). */
    var plain = false

    /** Trenutna glasnost (0 do 1), mehko zglajena. Bere jo sij v ozadju zaslona. */
    val level: Float get() = lvl

    var state: Int = IDLE
        set(v) {
            field = v
            invalidate()
        }

    // tocke na krogli (enakomerno po spirali)
    private val px = FloatArray(N)
    private val py = FloatArray(N)
    private val pz = FloatArray(N)
    // za stanje "Urejam": kot tocke in obroc (zgornji, srednji, spodnji), v katerega se zlozi
    private val theta = FloatArray(N)
    private val bandY = FloatArray(N)
    private val bandR = FloatArray(N)
    private var morph = 0f

    // trenutne vrednosti, ki mehko sledijo ciljnim
    private var rad = 0.5f
    private var amp = 0f
    private var bright = 0.42f
    private var rot = 0.6f
    private var lvl = 0f
    private var spin = 0f
    private var press = 1f
    private var micA = 1f
    private var stopA = 0f
    private var clock = 0f
    private var last = 0L

    private var introAt = 0L
    private var ringAt = 0L
    private var pressed = false

    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val aura = Paint(Paint.ANTI_ALIAS_FLAG)
    private val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99101617.toInt() }
    private val glass = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spec = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.3f * d
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * d
        color = 0xFF46BEC5.toInt()
    }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEAFCFD.toInt() }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0xFFEAFCFD.toInt()
    }
    private val rect = RectF()

    init {
        for (i in 0 until N) {
            val y = 1f - 2f * (i + 0.5f) / N
            val r = sqrt(1f - y * y)
            val th = i * 2.399963f
            px[i] = cos(th) * r
            py[i] = y
            pz[i] = sin(th) * r
            theta[i] = th
            bandY[i] = if (y > 0.33f) 0.5f else if (y < -0.33f) -0.5f else 0f
            bandR[i] = sqrt(1f - bandY[i] * bandY[i])
        }
        isClickable = true
    }

    /** Odprtje aplikacije: krogla se razpre iz sredine in se med vrtenjem umiri, gumb odda en krog. */
    fun playIntro() {
        introAt = SystemClock.uptimeMillis() + 260L
        ringAt = SystemClock.uptimeMillis() + 420L
        micA = 0f
        invalidate()
    }

    /** En krog okoli gumba, ko so zapiski shranjeni. */
    fun burst() {
        ringAt = SystemClock.uptimeMillis()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val cx = w / 2f
        val cy = h / 2f
        aura.shader = RadialGradient(
            cx, cy, orbR * 1.75f,
            intArrayOf(0x6B46BEC5, 0x1F46BEC5, 0x0046BEC5), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        glass.shader = RadialGradient(
            cx - orbR * 0.44f, cy - orbR * 0.68f, orbR * 2.3f,
            intArrayOf(0x29FFFFFF, 0x08FFFFFF, 0x6B061416), floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP
        )
        glow.shader = RadialGradient(
            cx, cy, orbR,
            intArrayOf(0x0046BEC5, 0x0046BEC5, 0x8046BEC5.toInt()), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
        )
        spec.shader = RadialGradient(
            cx, cy, orbR * 0.5f,
            intArrayOf(0x57FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
        rim.shader = LinearGradient(
            0f, cy - orbR, 0f, cy + orbR,
            intArrayOf(0x99FFFFFF.toInt(), 0x2EFFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x2EFFFFFF, 0x99FFFFFF.toInt()),
            floatArrayOf(0f, 0.22f, 0.45f, 0.6f, 0.82f, 1f), Shader.TileMode.CLAMP
        )
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        // samo krogla je gumb, sij okoli nje ne
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            val dx = e.x - width / 2f
            val dy = e.y - height / 2f
            if (dx * dx + dy * dy > orbR * orbR * 1.25f) return false
            pressed = true
            invalidate()
        } else if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
            pressed = false
            invalidate()
        }
        return super.onTouchEvent(e)
    }

    private fun follow(cur: Float, target: Float, k: Float): Float {
        val diff = target - cur
        return if (abs(diff) < 0.0015f) target else cur + diff * k
    }

    private fun back(p: Float): Float {
        val c1 = 1.9f
        val c3 = c1 + 1f
        return 1f + c3 * (p - 1f).pow(3) + c1 * (p - 1f).pow(2)
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L) 0.016f else min(0.05f, (now - last) / 1000f)
        last = now
        clock += dt * (1f + lvl * 1.6f)
        val k = 1f - 0.001f.pow(dt * 1.6f)
        val kFast = 1f - 0.001f.pow(dt * 3.2f)

        // ---- stanje
        var inIntro = false
        if (introAt != 0L) {
            val p = (now - introAt) / 1300f
            if (p >= 1f) {
                introAt = 0L
            } else {
                inIntro = true
                if (p < 0f) {
                    rad = 0f
                    bright = 1f
                    lvl = 0f
                } else {
                    rad = 0.5f * back(p)
                    bright = 1f - 0.58f * p * p
                    rot += (1f - p) * (1f - p) * 8f * dt
                    lvl = (1f - p) * 0.9f
                    amp = 0.16f * (1f - p)
                }
                spin = 0f
            }
        }
        if (!inIntro) {
            val tRad: Float
            val tBright: Float
            val tSpin: Float
            val tAmp: Float
            val tLvl: Float
            morph = follow(morph, if (state == PROC) 1f else 0f, k)
            when (state) {
                LISTEN -> {
                    tLvl = min(1f, Dictation.level * 3.4f)
                    tRad = 0.56f + 0.12f * lvl
                    tBright = 1f
                    tSpin = 0.9f
                    tAmp = 0.03f + 0.3f * lvl
                }
                PROC -> {
                    // Urejam: pike se zlozijo v tri obroce, ki krozijo (glej risanje spodaj)
                    tLvl = 0.22f
                    tRad = 0.5f
                    tBright = 1f
                    tSpin = 0.5f
                    tAmp = 0f
                }
                else -> {
                    tLvl = 0f
                    tRad = 0.5f
                    tBright = 0.42f
                    tSpin = 0.2f // v mirovanju se mreza pocasi vrti
                    tAmp = 0f
                }
            }
            rad = follow(rad, tRad, k)
            bright = follow(bright, tBright, k)
            amp = follow(amp, tAmp, k)
            lvl = follow(lvl, tLvl, kFast)
            spin += (tSpin - spin) * k
            rot += spin * dt
        }
        press = follow(press, if (pressed) 0.94f else 1f, kFast)
        micA = follow(micA, if (state == IDLE && !inIntro) 1f else 0f, kFast)
        stopA = follow(stopA, if (state == LISTEN) 1f else 0f, kFast)

        val cx = width / 2f
        val cy = height / 2f

        // ---- sij okoli gumba
        if (!plain) {
            c.save()
            val auraScale = 0.82f + lvl * 0.3f
            c.scale(auraScale, auraScale, cx, cy)
            aura.alpha = (255 * (0.5f + lvl * 0.5f)).toInt().coerceIn(0, 255)
            c.drawCircle(cx, cy, orbR * 1.75f, aura)
            c.restore()
        }

        // ---- krog ob odprtju in ob shranjevanju
        if (ringAt != 0L) {
            val p = (now - ringAt) / 900f
            if (p >= 1f) ringAt = 0L
            else if (p >= 0f) {
                val e = 1f - (1f - p).pow(3)
                ring.alpha = (230 * (1f - e)).toInt().coerceIn(0, 255)
                c.drawCircle(cx, cy, orbR * (0.6f + 1.3f * e), ring)
            }
        }

        c.save()
        c.scale(press, press, cx, cy)

        // ---- steklo
        c.drawCircle(cx, cy, orbR, base)
        c.drawCircle(cx, cy, orbR, glass)
        glow.alpha = (255 * (0.25f + lvl * 0.6f)).toInt().coerceIn(0, 255)
        c.drawCircle(cx, cy, orbR, glow)

        // ---- krogla iz pik
        val cr = cos(rot)
        val sr = sin(rot)
        val tiltC = cos(morph * 0.55f)
        val tiltS = sin(morph * 0.55f)
        for (i in 0 until N) {
            val wob = 1f + amp * (0.55f * sin(i * 1.7f + py[i] * 5f + clock * 5.2f) +
                0.45f * sin(px[i] * 4f + pz[i] * 3f + clock * 3.1f))
            var x = px[i] * wob
            var y = py[i] * wob
            var z = pz[i] * wob
            var shimmer = 1f
            if (morph > 0.001f) {
                // obroca zgoraj in spodaj krozita v eno smer, srednji v drugo; po vsakem potuje svetlejsi lok
                val mid = bandY[i] == 0f
                val th = theta[i] + morph * clock * (if (mid) 1.4f else -0.9f)
                x += (cos(th) * bandR[i] - x) * morph
                y += (bandY[i] - y) * morph
                z += (sin(th) * bandR[i] - z) * morph
                val wv = 0.5f + 0.5f * sin(th - clock * (if (mid) -3.2f else 3.2f))
                shimmer = 1f - morph * (1f - (0.3f + 0.7f * wv * wv))
            }
            val x1 = x * cr + z * sr
            val zr = -x * sr + z * cr
            // med urejanjem je pogled rahlo nagnjen, da so obroci videti kot elipse
            val y1 = y * tiltC - zr * tiltS
            val z1 = y * tiltS + zr * tiltC
            val f = 2.8f / (2.8f - z1)
            val dep = ((z1 + 1.3f) / 2.3f).coerceIn(0f, 1.2f)
            val a = ((0.12f + 0.88f * dep) * bright * shimmer).coerceIn(0f, 1f)
            dot.color = Color.argb(
                (255 * a).toInt(),
                (110 + 110 * dep * bright).toInt().coerceIn(0, 255),
                (215 + 30 * dep).toInt().coerceIn(0, 255),
                (222 + 25 * dep).toInt().coerceIn(0, 255)
            )
            c.drawCircle(
                cx + x1 * f * rad * orbR, cy + y1 * f * rad * orbR,
                (0.55f + 1.15f * dep) * f * d * (0.8f + bright * 0.35f) * (1f - morph * 0.3f), dot
            )
        }

        // ---- odsev zgoraj levo
        c.save()
        c.translate(-orbR * 0.2f, -orbR * 0.58f)
        c.rotate(-18f, cx, cy)
        c.scale(1f, 0.6f, cx, cy)
        c.drawCircle(cx, cy, orbR * 0.5f, spec)
        c.restore()

        // ---- svetel rob
        c.drawCircle(cx, cy, orbR - 0.65f * d, rim)

        // ---- mikrofon (mirovanje) in kvadrat za konec (med govorom)
        if (micA > 0.01f) {
            val s = 0.5f + 0.5f * micA
            glyph.alpha = (255 * micA).toInt()
            stroke.alpha = (255 * micA).toInt()
            stroke.strokeWidth = 3.6f * d * s
            val bw = 6.2f * d * s
            rect.set(cx - bw, cy - 19f * d * s, cx + bw, cy + 4f * d * s)
            c.drawRoundRect(rect, bw, bw, glyph)
            rect.set(cx - 14.5f * d * s, cy - 12f * d * s, cx + 14.5f * d * s, cy + 13f * d * s)
            c.drawArc(rect, 0f, 180f, false, stroke)
            c.drawLine(cx, cy + 13f * d * s, cx, cy + 20f * d * s, stroke)
        }
        if (stopA > 0.01f) {
            val s = 0.5f + 0.5f * stopA
            glyph.alpha = (242 * stopA).toInt()
            val h = 13f * d * s
            rect.set(cx - h, cy - h, cx + h, cy + h)
            c.drawRoundRect(rect, 8f * d * s, 8f * d * s, glyph)
        }
        c.restore()

        // Risemo naprej, dokler je zaslon viden: v mirovanju se mreza pocasi vrti.
        postInvalidateOnAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            last = 0L
            invalidate()
        }
    }
}
