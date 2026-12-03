package si.foqs.diktat

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Prijavno okno. Pokaze se, ko uporabnik ni prijavljen.
 * Isti videz kot prijava pri ostalih foqs. aplikacijah: crno ozadje, pravi logotip,
 * moder glavni gumb, obroci ob vstopu. Animacije stecejo enkrat, ozadje potem miruje.
 */
class LoginActivity : Activity() {

    private val bg = 0xFF0F0D0E.toInt()
    private val panel = 0xFF1A1718.toInt()
    private val line = 0xFF2D2829.toInt()
    private val teal = 0xFF46BEC5.toInt()
    private val mut = 0xFFA39C9D.toInt()
    private val red = 0xFFF07A7A.toInt()

    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Float): Int = (v * density + 0.5f).toInt()

    private lateinit var rings: RingsView
    private lateinit var logo: ImageView
    private lateinit var tagline: TextView
    private lateinit var card: LinearLayout
    private lateinit var title: TextView
    private lateinit var nameField: EditText
    private lateinit var emailField: EditText
    private lateinit var passField: EditText
    private lateinit var goBtn: TextView
    private lateinit var status: TextView
    private lateinit var switchBtn: TextView
    private lateinit var ownKeyBtn: TextView

    private var signUp = false
    private var busy = false
    private var nameAnim: ValueAnimator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val root = FrameLayout(this)
        root.setBackgroundColor(bg)
        rings = RingsView(this)
        root.addView(rings, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(26f), dp(72f), dp(26f), dp(36f))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(col)
        }
        root.addView(scroll, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        setContentView(root)

        logo = ImageView(this).apply {
            setImageResource(R.drawable.foqs_logo)
            adjustViewBounds = true
        }
        col.addView(logo, LinearLayout.LayoutParams(dp(128f), ViewGroup.LayoutParams.WRAP_CONTENT))

        tagline = text("diktat", 12f, mut, false).apply {
            letterSpacing = 0.32f
            isAllCaps = true
            gravity = Gravity.CENTER
        }
        col.addView(tagline, gap(10f))

        card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box(panel, line, 22f)
            setPadding(dp(20f), dp(22f), dp(20f), dp(20f))
        }
        col.addView(card, gap(44f))

        title = text("Prijava", 21f, Color.WHITE, true)
        card.addView(title)
        card.addView(text("Ena prijava za vse foqs. aplikacije.", 14f, mut, false), gap(4f))

        nameField = field("Ime", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val nlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
        nlp.topMargin = 0
        nameField.alpha = 0f
        card.addView(nameField, nlp)

        emailField = field(
            "E-naslov", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        )
        card.addView(emailField, gap(18f))
        passField = field("Geslo", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        passField.imeOptions = EditorInfo.IME_ACTION_DONE
        passField.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_DONE) {
                submit()
                true
            } else {
                false
            }
        }
        card.addView(passField, gap(10f))

        goBtn = text("Prijava", 16f, 0xFF0B2B2D.toInt(), true).apply {
            gravity = Gravity.CENTER
            background = box(teal, teal, 14f)
            setOnClickListener { submit() }
        }
        card.addView(goBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54f)).apply {
            topMargin = dp(16f)
        })

        status = text("", 13.5f, red, false).apply { gravity = Gravity.CENTER }
        card.addView(status, gap(10f))

        switchBtn = text("Nimam računa, ustvari ga", 14.5f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(12f), 0, dp(12f))
            setOnClickListener { toggleMode() }
        }
        col.addView(switchBtn, gap(18f))

        ownKeyBtn = text("Imam svoj Soniox ključ", 13.5f, mut, false).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10f), 0, dp(10f))
            setOnClickListener {
                startActivity(Intent(this@LoginActivity, SettingsActivity::class.java)
                    .putExtra(SettingsActivity.EXTRA_NO_LOGIN, true))
                finish()
            }
        }
        col.addView(ownKeyBtn, gap(2f))

        playIntro()
    }

    // ---------------------------------------------------------------- animacije

    /** Vstop: obroci, logotip, napis, kartica in polja drug za drugim. Stece enkrat. */
    private fun playIntro() {
        val up = dp(26f).toFloat()
        rings.play(false)

        logo.alpha = 0f
        logo.scaleX = 0.72f
        logo.scaleY = 0.72f
        logo.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(120).setDuration(620)
            .setInterpolator(OvershootInterpolator(1.3f)).start()

        tagline.alpha = 0f
        tagline.translationY = up / 2
        tagline.animate().alpha(1f).translationY(0f).setStartDelay(380).setDuration(480)
            .setInterpolator(DecelerateInterpolator(2f)).start()

        card.alpha = 0f
        card.translationY = up * 1.6f
        card.scaleX = 0.96f
        card.scaleY = 0.96f
        card.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setStartDelay(520)
            .setDuration(560).setInterpolator(DecelerateInterpolator(2.2f)).start()

        val staggered = listOf<View>(emailField, passField, goBtn)
        for ((i, v) in staggered.withIndex()) {
            v.alpha = 0f
            v.translationY = up
            v.animate().alpha(1f).translationY(0f).setStartDelay(700L + i * 90L).setDuration(460)
                .setInterpolator(DecelerateInterpolator(2f)).start()
        }
        for ((i, v) in listOf<View>(switchBtn, ownKeyBtn).withIndex()) {
            v.alpha = 0f
            v.animate().alpha(1f).setStartDelay(1050L + i * 90L).setDuration(420).start()
        }
    }

    /** Preklop med prijavo in novim racunom: polje Ime se gladko odpre ali zapre. */
    private fun toggleMode() {
        if (busy) return
        signUp = !signUp
        status.text = ""
        crossfade(title, if (signUp) "Nov račun" else "Prijava")
        crossfade(goBtn, if (signUp) "Ustvari račun" else "Prijava")
        crossfade(switchBtn, if (signUp) "Že imam račun" else "Nimam računa, ustvari ga")

        val full = dp(52f)
        val from = nameField.layoutParams.height.coerceAtLeast(0)
        val to = if (signUp) full else 0
        nameAnim?.cancel()
        nameAnim = ValueAnimator.ofInt(from, to).apply {
            duration = 320
            interpolator = DecelerateInterpolator(2f)
            addUpdateListener {
                val h = it.animatedValue as Int
                val lp = nameField.layoutParams as LinearLayout.LayoutParams
                lp.height = h
                lp.topMargin = (dp(18f) * h / full)
                nameField.layoutParams = lp
                nameField.alpha = h.toFloat() / full
            }
            start()
        }
        // razmik nad e-naslovom se ob odprtem imenu zmanjsa, da je ritem enak
        val elp = emailField.layoutParams as LinearLayout.LayoutParams
        elp.topMargin = dp(if (signUp) 10f else 18f)
        emailField.layoutParams = elp
        if (signUp) nameField.requestFocus()
    }

    private fun crossfade(v: TextView, s: String) {
        v.animate().alpha(0f).setDuration(110).withEndAction {
            v.text = s
            v.animate().alpha(1f).setDuration(180).start()
        }.start()
    }

    private fun shake() {
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 420
        a.addUpdateListener {
            val t = it.animatedValue as Float
            card.translationX = (Math.sin(t * Math.PI * 5.0) * (1f - t) * dp(10f)).toFloat()
        }
        a.start()
    }

    // ---------------------------------------------------------------- prijava

    private fun submit() {
        if (busy) return
        val name = nameField.text.toString().trim()
        val email = emailField.text.toString().trim()
        val pass = passField.text.toString()
        if (email.isEmpty() || pass.isEmpty() || (signUp && name.isEmpty())) {
            fail("Izpolni vsa polja.")
            return
        }
        busy = true
        status.setTextColor(mut)
        status.text = ""
        goBtn.animate().scaleX(0.97f).scaleY(0.97f).alpha(0.6f).setDuration(140).start()
        crossfade(goBtn, "Trenutek ...")
        val up = signUp
        val app = applicationContext
        Thread({
            val r = if (up) Account.signUp(app, name, email, pass) else Account.signIn(app, email, pass)
            if (r.ok) Account.refresh(app)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (r.ok) success() else {
                    busy = false
                    goBtn.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(160).start()
                    crossfade(goBtn, if (signUp) "Ustvari račun" else "Prijava")
                    fail(r.message)
                }
            }
        }, "diktat-login").start()
    }

    private fun fail(msg: String) {
        status.setTextColor(red)
        status.text = msg
        status.alpha = 0f
        status.animate().alpha(1f).setDuration(200).start()
        shake()
    }

    /** Uspeh: gumb postane kljukica, obroci se razprejo se enkrat, nato naprej. */
    private fun success() {
        Dictation.buzz(this, true)
        goBtn.animate().cancel()
        goBtn.text = "✓"
        goBtn.textSize = 22f
        goBtn.alpha = 1f
        goBtn.scaleX = 0.6f
        goBtn.scaleY = 0.6f
        goBtn.animate().scaleX(1f).scaleY(1f).setDuration(360)
            .setInterpolator(OvershootInterpolator(2.4f)).start()
        rings.play(true)
        if (!Account.member) {
            status.setTextColor(0xFFF0B45A.toInt())
            status.text = "Prijava uspela. Dostop do diktata ti mora še odobriti Gašper."
        }
        val wait = if (Account.member) 760L else 2600L
        card.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            card.animate().alpha(0f).translationY(-dp(18f).toFloat()).setDuration(240).withEndAction {
                startActivity(Intent(this, GuideActivity::class.java))
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
                finish()
            }.start()
            logo.animate().alpha(0f).setDuration(240).start()
            tagline.animate().alpha(0f).setDuration(200).start()
            switchBtn.animate().alpha(0f).setDuration(160).start()
            ownKeyBtn.animate().alpha(0f).setDuration(160).start()
        }, wait)
    }

    // ---------------------------------------------------------------- gradniki

    private fun gap(top: Float): LinearLayout.LayoutParams {
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = dp(top)
        return lp
    }

    private fun box(fill: Int, stroke: Int, radius: Float): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radius).toFloat()
        setColor(fill)
        setStroke(dp(1f), stroke)
    }

    private fun text(s: String, size: Float, color: Int, bold: Boolean): TextView =
        TextView(this).apply {
            setText(s)
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    /** Polje, ki ob fokusu dobi moder rob. */
    private fun field(hintText: String, type: Int): EditText {
        val shape = box(0xFF141112.toInt(), line, 14f)
        return EditText(this).apply {
            hint = hintText
            setHintTextColor(0xFF6F6869.toInt())
            setTextColor(Color.WHITE)
            textSize = 15.5f
            inputType = type
            isSingleLine = true
            background = shape
            setPadding(dp(16f), 0, dp(16f), 0)
            minHeight = dp(52f)
            setOnFocusChangeListener { _, has ->
                shape.setStroke(dp(if (has) 1.6f else 1f), if (has) teal else line)
            }
        }
    }
}

/** Ozadje prijave: mehak moder sij in trije obroci, ki se ob vstopu razprejo in umirijo. */
class RingsView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * d
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private var p = 0f          // 0..1 potek animacije
    private var burst = false   // drugi val ob uspesni prijavi
    private var anim: ValueAnimator? = null
    private var glowSize = 0f

    fun play(success: Boolean) {
        burst = success
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (success) 900 else 1700
            interpolator = DecelerateInterpolator(if (success) 1.6f else 2.4f)
            addUpdateListener {
                p = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        glowSize = w * 0.95f
        if (glowSize > 0f) {
            glow.shader = RadialGradient(
                w / 2f, 96f * d, glowSize,
                intArrayOf(0x3346BEC5, 0x1246BEC5, 0x0046BEC5),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = 96f * d
        // sij se ob vstopu pojavi in ostane, brez utripanja
        glow.alpha = if (burst) 255 else (255 * minOf(1f, p * 1.4f)).toInt()
        c.drawCircle(cx, cy, glowSize, glow)

        val maxR = width * 0.9f
        for (i in 0 until 3) {
            // vsak obroc zacne malo kasneje
            val t = ((p - i * 0.14f) / (1f - i * 0.14f)).coerceIn(0f, 1f)
            if (t <= 0f) continue
            val base = 46f * d + i * 34f * d
            val r = base + (maxR - base) * t * (if (burst) 1f else 0.5f + i * 0.12f)
            val fade = if (burst) 1f - t else 1f - t * (0.62f - i * 0.1f)
            val a = (150 * fade * (1f - i * 0.22f)).toInt().coerceIn(0, 255)
            ring.color = Color.argb(a, 0x46, 0xBE, 0xC5)
            c.drawCircle(cx, cy, r, ring)
        }
    }
}
