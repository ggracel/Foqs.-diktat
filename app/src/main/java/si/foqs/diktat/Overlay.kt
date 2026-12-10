package si.foqs.diktat

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.math.abs

private const val TEAL = 0xFF46BEC5.toInt()
private const val INK = 0xF20A0909.toInt()

/** Kapsula na vrhu zaslona in plavajoc mikrofon. Oboje rise storitev za dostopnost. */
class Overlay(private val svc: DiktatA11yService) {

    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private val d = svc.resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * d + 0.5f).toInt()

    // kapsula
    private var pillHost: FrameLayout? = null
    private var pill: LinearLayout? = null
    private var wave: WaveView? = null
    private var spinner: ProgressBar? = null
    private var check: TextView? = null
    private var label: TextView? = null
    private var ticker: TickerView? = null
    private var tickerAnim: ValueAnimator? = null
    private var pillBg: GradientDrawable? = null
    private var shownState: Dictation.State = Dictation.State.IDLE

    // plavajoc mikrofon
    private var bubble: BubbleView? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var kbTop = -1
    private var inputOn = false
    private var lastKb = -2

    private val onChange: () -> Unit = { render() }

    private val tick = object : Runnable {
        override fun run() {
            if (Dictation.state == Dictation.State.LISTENING) {
                wave?.push(Dictation.level)
                main.postDelayed(this, 60)
            }
        }
    }

    private val hideRunnable = Runnable {
        if (Dictation.state == Dictation.State.DONE ||
            Dictation.state == Dictation.State.COPIED ||
            Dictation.state == Dictation.State.ERROR
        ) {
            Dictation.set(Dictation.State.IDLE)
        }
    }

    fun attach() {
        Dictation.addListener(onChange)
        refreshBubble()
        render()
    }

    fun detach() {
        Dictation.removeListener(onChange)
        main.removeCallbacksAndMessages(null)
        removePill(false)
        removeBubble(true)
    }

    // ------------------------------------------------------------- kapsula

    private fun render() {
        val s = Dictation.state
        refreshBubble()
        bubble?.setActive(s == Dictation.State.LISTENING)

        if (s == Dictation.State.IDLE || (Dictation.capture != null && s != Dictation.State.ERROR)) {
            shownState = Dictation.State.IDLE
            removePill(true)
            return
        }
        ensurePill()
        val stateChanged = s != shownState
        shownState = s

        when (s) {
            Dictation.State.LISTENING -> {
                wave?.visibility = View.VISIBLE
                spinner?.visibility = View.GONE
                check?.visibility = View.GONE
                if (stateChanged) ticker?.reset()
                val live = Dictation.liveText
                if (live.isBlank()) {
                    showLabel()
                    label?.text = "Poslušam"
                    label?.setTextColor(0xFF9A9596.toInt())
                } else {
                    showTicker()
                    ticker?.setText(live, Dictation.liveFinal)
                }
                pillBg?.setStroke(dp(1.2f), 0x9946BEC5.toInt())
                if (stateChanged) {
                    main.removeCallbacks(hideRunnable)
                    main.removeCallbacks(tick)
                    main.post(tick)
                }
            }
            Dictation.State.FINISHING -> {
                wave?.visibility = View.GONE
                spinner?.visibility = View.VISIBLE
                check?.visibility = View.GONE
                showLabel()
                label?.text = "Vpisujem"
                label?.setTextColor(Color.WHITE)
                pillBg?.setStroke(dp(1f), 0xFF2F3B3C.toInt())
            }
            Dictation.State.DONE, Dictation.State.COPIED -> {
                wave?.visibility = View.GONE
                spinner?.visibility = View.GONE
                check?.visibility = View.VISIBLE
                check?.text = "✓"
                check?.setTextColor(TEAL)
                showLabel()
                label?.text = if (s == Dictation.State.DONE) "Vpisano" else "Kopirano, prilepi"
                label?.setTextColor(Color.WHITE)
                pillBg?.setStroke(dp(1.2f), TEAL)
                if (stateChanged) {
                    pop(check)
                    main.removeCallbacks(hideRunnable)
                    main.postDelayed(hideRunnable, if (s == Dictation.State.DONE) 1200 else 2600)
                }
            }
            Dictation.State.ERROR -> {
                wave?.visibility = View.GONE
                spinner?.visibility = View.GONE
                check?.visibility = View.VISIBLE
                check?.text = "!"
                check?.setTextColor(0xFFF07A7A.toInt())
                showLabel()
                label?.text = Dictation.message.ifEmpty { "Napaka" }
                label?.setTextColor(Color.WHITE)
                pillBg?.setStroke(dp(1.2f), 0xFFF07A7A.toInt())
                if (stateChanged) {
                    main.removeCallbacks(hideRunnable)
                    main.postDelayed(hideRunnable, 3200)
                }
            }
            else -> {}
        }
    }

    private fun showLabel() {
        tickerAnim?.cancel()
        tickerAnim = null
        val tk = ticker
        if (tk != null && tk.visibility != View.GONE) {
            tk.visibility = View.GONE
            tk.layoutParams.width = 0
        }
        label?.visibility = View.VISIBLE
    }

    /** Ko pride prva beseda, se kapsula gladko razsiri in naredi prostor za izpis. */
    private fun showTicker() {
        val tk = ticker ?: return
        if (tk.visibility == View.VISIBLE) return
        label?.visibility = View.GONE
        tk.visibility = View.VISIBLE
        val full = dp(232f)
        tickerAnim?.cancel()
        tickerAnim = ValueAnimator.ofInt(dp(70f), full).apply {
            duration = 340
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener {
                tk.layoutParams.width = it.animatedValue as Int
                tk.requestLayout()
            }
            start()
        }
    }

    private fun pop(v: View?) {
        v ?: return
        v.scaleX = 0.3f
        v.scaleY = 0.3f
        v.animate().scaleX(1f).scaleY(1f).setDuration(280)
            .setInterpolator(OvershootInterpolator(2.2f)).start()
    }

    private fun ensurePill() {
        if (pillHost != null) return
        val ctx = svc

        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(24f).toFloat()
            setColor(INK)
            setStroke(dp(1f), 0xFF2F3B3C.toInt())
        }
        pillBg = bg

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            setPadding(dp(14f), dp(10f), dp(16f), dp(10f))
            elevation = dp(8f).toFloat()
        }

        val w = WaveView(ctx)
        row.addView(w, LinearLayout.LayoutParams(dp(34f), dp(22f)))
        wave = w

        val sp = ProgressBar(ctx).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(TEAL)
            visibility = View.GONE
        }
        row.addView(sp, LinearLayout.LayoutParams(dp(20f), dp(20f)))
        spinner = sp

        val ck = TextView(ctx).apply {
            textSize = 16f
            setTextColor(TEAL)
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        row.addView(ck, LinearLayout.LayoutParams(dp(20f), dp(22f)))
        check = ck

        val tv = TextView(ctx).apply {
            textSize = 13.5f
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.START
            maxWidth = dp(230f)
            setLineSpacing(0f, 1.1f)
        }
        val tlp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        )
        tlp.marginStart = dp(10f)
        row.addView(tv, tlp)
        label = tv

        val tk = TickerView(ctx)
        tk.visibility = View.GONE
        val klp = LinearLayout.LayoutParams(0, dp(24f))
        klp.marginStart = dp(10f)
        row.addView(tk, klp)
        ticker = tk

        // Tap na kapsulo med snemanjem ustavi in vpise.
        row.setOnClickListener {
            if (Dictation.state == Dictation.State.LISTENING) Dictation.toggle(svc)
        }

        val host = FrameLayout(ctx)
        host.setPadding(dp(12f), dp(12f), dp(12f), dp(16f))
        host.clipToPadding = false
        host.clipChildren = false
        host.addView(
            row,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.y = dp(44f)

        try {
            wm.addView(host, lp)
        } catch (e: Exception) {
            return
        }
        pillHost = host
        pill = row

        row.alpha = 0f
        row.scaleX = 0.82f
        row.scaleY = 0.82f
        row.translationY = -dp(36f).toFloat()
        row.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
            .setDuration(300).setInterpolator(OvershootInterpolator(1.4f)).start()
        // Varovalka: ce sistem animacijo ustavi, trak vseeno pokazemo.
        main.postDelayed({
            if (pill === row && row.alpha < 1f) {
                row.animate().cancel()
                row.alpha = 1f
                row.scaleX = 1f
                row.scaleY = 1f
                row.translationY = 0f
            }
        }, 380)
    }

    private fun removePill(animated: Boolean) {
        val host = pillHost ?: return
        val row = pill
        pillHost = null
        pill = null
        wave = null
        spinner = null
        check = null
        label = null
        ticker = null
        tickerAnim?.cancel()
        tickerAnim = null
        pillBg = null
        main.removeCallbacks(tick)
        val remove = Runnable {
            try { wm.removeView(host) } catch (_: Exception) {}
        }
        if (animated && row != null) {
            row.animate().alpha(0f).translationY(-dp(26f).toFloat()).scaleX(0.9f).scaleY(0.9f)
                .setDuration(190).withEndAction(remove).start()
            main.postDelayed(remove, 280)
        } else {
            remove.run()
        }
    }

    // ------------------------------------------------------------- plavajoc mikrofon

    /** Klice storitev, ko se tipkovnica odpre ali zapre. top = -1: zaprta. */
    fun setKeyboard(top: Int) {
        // Tipkovnica se je odprla: verjetno bo kdo diktiral, zato kljuc pripravimo vnaprej.
        if (top >= 0 && kbTop < 0) Account.prefetch(svc)
        kbTop = top
        // Zapomnimo si, kje je tipkovnica obicajno, da mikrofon sedi na istem mestu tudi, ko je zaprta.
        if (top >= svc.resources.displayMetrics.heightPixels / 4) {
            if (lastKb == -2) lastKb = Prefs.lastKb(svc)
            if (top != lastKb) {
                lastKb = top
                Prefs.setLastKb(svc, top)
            }
        }
        refreshBubble()
    }

    /** Klice storitev: ali je kurzor v polju za tekst. Mikrofon se pokaze ze takrat, tudi brez tipkovnice. */
    fun setInput(on: Boolean) {
        if (on == inputOn) return
        if (on) Account.prefetch(svc)
        inputOn = on
        refreshBubble()
    }

    fun refreshBubble() {
        val onlyKb = Prefs.bubbleKb(svc)
        val want = Prefs.bubble(svc) &&
            (!onlyKb || kbTop >= 0 || inputOn || Dictation.state == Dictation.State.LISTENING)
        if (!want) {
            removeBubble()
            return
        }
        val fresh = bubble == null
        addBubble()
        placeAboveKeyboard()
        if (fresh) {
            // Prihod "Krog": tanek turkizen krog se razsiri, iz njega zraste gumb.
            val b = bubble
            val lp = bubbleLp
            if (b != null && lp != null) {
                b.appear()
                ringAt(lp.x + lp.width / 2, lp.y + lp.height / 2)
            }
        }
    }

    /** Enkraten krog okoli mesta, kjer se pojavi mikrofon. Svoje okno, ki ne lovi dotikov. */
    private fun ringAt(cx: Int, cy: Int) {
        val size = dp(92f)
        val v = RingFx(svc)
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = cx - size / 2
        lp.y = cy - size / 2
        try {
            wm.addView(v, lp)
        } catch (e: Exception) {
            return
        }
        v.play { try { wm.removeView(v) } catch (_: Exception) {} }
    }

    /** Dokler mikrofona nisi sam prestavil, sedi desno nad vrstico za vnos. */
    private fun placeAboveKeyboard() {
        val b = bubble ?: return
        val lp = bubbleLp ?: return
        if (!Prefs.bubbleKb(svc) || Prefs.bubbleX(svc) >= 0) return
        val dm = svc.resources.displayMetrics
        // Tipkovnica zaprta (polje je samo izbrano): vzamemo zadnji znani rob, da mikrofon ne skace.
        var ref = kbTop
        if (ref < 0) {
            if (lastKb == -2) lastKb = Prefs.lastKb(svc)
            ref = lastKb
        }
        // Nekatere tipkovnice javijo okno cez cel zaslon. Takrat roba ne poznamo.
        if (ref < dm.heightPixels / 4) return
        val size = dp(48f)
        val x = dm.widthPixels - size - dp(8f)
        // 72 dp nad tipkovnico: nad vrstico za vnos, da ne prekrije gumba Poslji.
        val y = (ref - size - dp(72f)).coerceAtLeast(0)
        if (lp.x == x && lp.y == y) return
        lp.x = x
        lp.y = y
        try { wm.updateViewLayout(b, lp) } catch (_: Exception) {}
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addBubble() {
        if (bubble != null) return
        val size = dp(48f)
        val b = BubbleView(svc)
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        val dm = svc.resources.displayMetrics
        val sx = Prefs.bubbleX(svc)
        val sy = Prefs.bubbleY(svc)
        lp.x = if (sx >= 0) sx.coerceIn(0, maxOf(0, dm.widthPixels - size)) else dm.widthPixels - size - dp(6f)
        lp.y = if (sy >= 0) sy.coerceIn(0, maxOf(0, dm.heightPixels - size)) else (dm.heightPixels * 0.42f).toInt()

        val slop = ViewConfiguration.get(svc).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var longFired = false
        val longPress = Runnable {
            if (!moved) {
                longFired = true
                Dictation.buzz(svc, false)
                openSettings()
            }
        }

        b.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = lp.x
                    startY = lp.y
                    moved = false
                    longFired = false
                    main.postDelayed(longPress, 550)
                    Diag.log("dotik mikrofona")
                    b.animate().scaleX(0.9f).scaleY(0.9f).setDuration(90).start()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!moved && (abs(dx) > slop || abs(dy) > slop)) {
                        moved = true
                        main.removeCallbacks(longPress)
                    }
                    if (moved) {
                        val m = svc.resources.displayMetrics
                        lp.x = (startX + dx.toInt()).coerceIn(0, maxOf(0, m.widthPixels - size))
                        lp.y = (startY + dy.toInt()).coerceIn(0, maxOf(0, m.heightPixels - size))
                        try { wm.updateViewLayout(b, lp) } catch (_: Exception) {}
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(longPress)
                    b.animate().scaleX(1f).scaleY(1f).setDuration(160)
                        .setInterpolator(OvershootInterpolator(2f)).start()
                    if (moved) {
                        Prefs.setBubblePos(svc, lp.x, lp.y)
                    } else if (!longFired && e.actionMasked == MotionEvent.ACTION_UP) {
                        trigger()
                    }
                }
            }
            true
        }

        try {
            wm.addView(b, lp)
        } catch (e: Exception) {
            Diag.log("mikrofona NI BILO MOGOCE dodati: " + e)
            return
        }
        bubble = b
        bubbleLp = lp
        Diag.log("mikrofon POKAZAN na " + lp.x + "," + lp.y + " (tipkovnica=" + kbTop + " polje=" + inputOn + ")")
        b.setActive(Dictation.state == Dictation.State.LISTENING)
        // Preverba: ali je gumb po prihodu res na zaslonu. Ce animacija obtici, ga pokazemo na silo.
        main.postDelayed({
            if (bubble === b) {
                val before = b.shownAmount()
                b.ensureShown()
                Diag.log(
                    "preverba: pripet=" + b.isAttachedToWindow + " viden=" + b.isShown + " okno=" + b.windowVisibility +
                        " velikost=" + b.width + "x" + b.height + " prikaz=" + before
                )
            }
        }, 800)
    }

    /** now = true: brez animacije (storitev se ustavlja). Sicer se gumb skrci v piko in sele nato odstrani. */
    private fun removeBubble(now: Boolean = false) {
        val b = bubble ?: return
        bubble = null
        bubbleLp = null
        Diag.log("mikrofon skrit (tipkovnica=" + kbTop + " polje=" + inputOn + ")")
        b.setOnTouchListener(null)
        if (now) {
            b.cancelAnim()
            try { wm.removeView(b) } catch (_: Exception) {}
        } else {
            b.vanish { try { wm.removeView(b) } catch (_: Exception) {} }
        }
    }

    private fun trigger() {
        Diag.log("tap na mikrofon")
        if (Dictation.state == Dictation.State.LISTENING) {
            Dictation.toggle(svc)
            return
        }
        // Snemanje mora zaceti aplikacija v ospredju, zato gre prek nevidnega sprozilca.
        try {
            svc.startActivity(
                Intent(svc, TriggerActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(TriggerActivity.EXTRA_FORCE, true)
            )
        } catch (_: Exception) {
        }
    }

    private fun openSettings() {
        try {
            svc.startActivity(
                Intent(svc, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }
}

/** Valovi glasu: visina stolpcev sledi dejanski glasnosti mikrofona. */
class WaveView(ctx: Context) : View(ctx) {
    private val bars = FloatArray(7)
    private val shown = FloatArray(7)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEAL }
    private val r = RectF()

    fun push(level: Float) {
        for (i in 0 until bars.size - 1) bars[i] = bars[i + 1]
        bars[bars.size - 1] = level
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val n = bars.size
        val w = width.toFloat()
        val h = height.toFloat()
        val bw = w / (n * 2 - 1)
        for (i in 0 until n) {
            // mehko sledenje, da stolpci ne skacejo
            shown[i] += (bars[i] - shown[i]) * 0.55f
            val edge = if (i == 0 || i == n - 1) 0.6f else 1f
            val bh = maxOf(bw, h * (0.18f + 0.82f * shown[i]) * edge)
            val x = i * bw * 2
            r.set(x, (h - bh) / 2f, x + bw, (h + bh) / 2f)
            c.drawRoundRect(r, bw / 2f, bw / 2f, paint)
        }
    }
}

/** Okrogel gumb z mikrofonom. Tap: zacni ali ustavi. Dolg pritisk: nastavitve. Vlecenje: premik. */
class BubbleView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INK }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.3f * d
        color = 0x9946BEC5.toInt()
    }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEAL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * d
        strokeCap = Paint.Cap.ROUND
        color = TEAL
    }
    private val r = RectF()
    private var active = false

    // Prihod in odhod: 0 = neviden, skrcen v piko; 1 = gumb v polni velikosti.
    // NAMENOMA brez sistemskih animatorjev: ko aplikacija nima odprtega zaslona, jih sistem lahko ustavi,
    // gumb pa je potem obtical neviden (aplikacija je mislila, da je pokazan). Zdaj velikost racunamo iz ure,
    // konec pa vedno potrdi navaden casovnik. Tudi v najslabsem primeru je gumb viden.
    private var show = 1f
    private var from = 1f
    private var to = 1f
    private var t0 = 0L
    private var dur = 0L
    private var delay = 0L
    private val hnd = Handler(Looper.getMainLooper())
    private var endCb: Runnable? = null

    fun cancelAnim() {
        val e = endCb
        if (e != null) hnd.removeCallbacks(e)
        endCb = null
        dur = 0L
    }

    private fun current(): Float {
        if (dur <= 0L) return show
        val e = android.os.SystemClock.uptimeMillis() - t0 - delay
        if (e <= 0L) return from
        if (e >= dur) {
            show = to
            dur = 0L
            return show
        }
        val x = e.toFloat() / dur.toFloat()
        val k = 1f - (1f - x) * (1f - x)
        return from + (to - from) * k
    }

    fun shownAmount(): Float = current()

    /** Varovalka: gumb v polni velikosti, takoj. */
    fun ensureShown() {
        cancelAnim()
        show = 1f
        invalidate()
    }

    /** Gumb zraste (0,34 s). Zacne ze napol viden, da nikoli ne obtici neviden. */
    fun appear() {
        cancelAnim()
        from = 0.45f
        to = 1f
        show = 0.45f
        delay = 60L
        dur = 340L
        t0 = android.os.SystemClock.uptimeMillis()
        invalidate()
        val e = Runnable {
            endCb = null
            dur = 0L
            show = 1f
            invalidate()
        }
        endCb = e
        hnd.postDelayed(e, 450L)
    }

    /** Gumb se skrci v piko (0,22 s), nato klice done. Konec sprozi casovnik, ne animacija. */
    fun vanish(done: () -> Unit) {
        val cur = current()
        cancelAnim()
        from = cur
        to = 0f
        show = cur
        delay = 0L
        dur = 220L
        t0 = android.os.SystemClock.uptimeMillis()
        invalidate()
        val e = Runnable {
            endCb = null
            dur = 0L
            show = 0f
            done()
        }
        endCb = e
        hnd.postDelayed(e, 240L)
    }

    fun setActive(a: Boolean) {
        if (a == active) return
        active = a
        fill.color = if (a) TEAL else INK
        glyph.color = if (a) 0xFF0B2B2D.toInt() else TEAL
        line.color = glyph.color
        ring.color = if (a) TEAL else 0x9946BEC5.toInt()
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val rad = minOf(cx, cy) - 2f * d
        val t = current().coerceIn(0f, 1f)
        if (dur > 0L) postInvalidateOnAnimation()
        if (t <= 0.001f) return
        val animating = t < 0.999f
        if (animating) {
            c.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (255 * t).toInt())
            val sc = 0.25f + 0.75f * t
            c.scale(sc, sc, cx, cy)
        }
        c.drawCircle(cx, cy, rad, fill)
        c.drawCircle(cx, cy, rad, ring)
        // telo mikrofona
        val mw = 4.2f * d
        r.set(cx - mw, cy - 10f * d, cx + mw, cy + 2.5f * d)
        c.drawRoundRect(r, mw, mw, glyph)
        // lok in nogica
        r.set(cx - 7.5f * d, cy - 6f * d, cx + 7.5f * d, cy + 7f * d)
        c.drawArc(r, 0f, 180f, false, line)
        c.drawLine(cx, cy + 7f * d, cx, cy + 11f * d, line)
        if (animating) c.restore()
    }
}

/** Enkraten tanek krog, ki se razsiri in izgine (0,62 s). Narise se enkrat, nic se ne ponavlja. */
class RingFx(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * d
        color = TEAL
    }
    private var t = 0f
    private var t0 = 0L
    private val hnd = Handler(Looper.getMainLooper())

    /** Krog tece po uri. Okno vedno odstrani casovnik, tudi ce se risanje ustavi. */
    fun play(done: () -> Unit) {
        t0 = android.os.SystemClock.uptimeMillis()
        invalidate()
        hnd.postDelayed({ done() }, 680L)
    }

    override fun onDraw(c: Canvas) {
        if (t0 > 0L) {
            val x = ((android.os.SystemClock.uptimeMillis() - t0) / 620f).coerceIn(0f, 1f)
            t = 1f - (1f - x) * (1f - x)
            if (x < 1f) postInvalidateOnAnimation()
        }
        val base = 22f * d
        val rad = base * (0.4f + 1.35f * t)
        val a = if (t < 0.25f) t / 0.25f * 0.8f else 0.8f * (1f - (t - 0.25f) / 0.75f)
        p.alpha = (255 * a.coerceIn(0f, 1f)).toInt()
        c.drawCircle(width / 2f, height / 2f, rad, p)
    }
}
