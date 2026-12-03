package si.foqs.diktat

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Vodic za prvo nastavitev. Pet korakov, vedno je odprt samo tisti, ki je na vrsti.
 * Vsak korak ima gumb, ki odpre tocno pravo stran v nastavitvah telefona,
 * ob vrnitvi vodic sam zazna, da je korak narejen.
 */
class GuideActivity : Activity() {

    private val bg = 0xFF0F0D0E.toInt()
    private val panel = 0xFF1A1718.toInt()
    private val line = 0xFF2D2829.toInt()
    private val teal = 0xFF46BEC5.toInt()
    private val mut = 0xFFA39C9D.toInt()
    private val soft = 0xFFCFC9CA.toInt()

    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Float): Int = (v * density + 0.5f).toInt()

    private lateinit var col: LinearLayout
    private var lastStep = -1

    // vnosi prezivijo ponovni izris
    private var inTest = ""

    private val onChange: () -> Unit = { render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(28f), dp(22f), dp(40f))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
            addView(col)
        })
    }

    override fun onResume() {
        super.onResume()
        Dictation.addListener(onChange)
        render()
    }

    override fun onPause() {
        Dictation.removeListener(onChange)
        super.onPause()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        render()
    }

    // ---------------------------------------------------------------- stanje korakov

    private fun micOk() =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun done(step: Int): Boolean = when (step) {
        0 -> Prefs.hasKeySource(this)
        1 -> micOk()
        2 -> DiktatA11yService.instance != null
        3 -> Prefs.sideDone(this)
        else -> Prefs.tested(this)
    }

    private fun current(): Int {
        for (i in 0 until 5) if (!done(i)) return i
        return 5
    }

    // ---------------------------------------------------------------- izris

    private fun render() {
        val cur = current()
        // Med diktiranjem v testnem polju zaslona ne risemo znova, da polje ne izgubi kurzorja.
        if (cur == lastStep && cur == 4 && col.childCount > 0) return
        lastStep = cur
        col.removeAllViews()

        col.addView(txt("foqs. diktat", 24f, Color.WHITE, true))
        col.addView(
            txt(if (cur < 5) "Nastavitev v petih korakih" else "Vse je nared", 14.5f, mut, false),
            gap(4f)
        )

        // vrstica napredka
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 0 until 5) {
            val seg = View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(3f).toFloat()
                    setColor(if (i < cur) teal else if (i == cur) 0x8846BEC5.toInt() else line)
                }
            }
            val lp = LinearLayout.LayoutParams(0, dp(5f), 1f)
            if (i > 0) lp.marginStart = dp(5f)
            bar.addView(seg, lp)
        }
        col.addView(bar, gap(18f))

        val titles = arrayOf(
            "Prijava", "Mikrofon", "Vpis v druge aplikacije", "Stranski gumb", "Preizkus"
        )
        for (i in 0 until 5) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = box(panel, if (i == cur) teal else line)
                setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
                alpha = if (i > cur) 0.45f else 1f
            }
            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val mark = txt(if (i < cur || done(i)) "✓" else (i + 1).toString(), 13f,
                if (i < cur || done(i)) 0xFF0B2B2D.toInt() else Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (i < cur || done(i)) teal else 0xFF2A2627.toInt())
                }
            }
            head.addView(mark, LinearLayout.LayoutParams(dp(26f), dp(26f)))
            val t = txt(titles[i], 16.5f, Color.WHITE, true)
            val tl = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            tl.marginStart = dp(12f)
            head.addView(t, tl)
            card.addView(head)
            if (i == cur) {
                when (i) {
                    0 -> stepLogin(card)
                    1 -> stepMic(card)
                    2 -> stepAccess(card)
                    3 -> stepSide(card)
                    4 -> stepTest(card)
                }
            }
            col.addView(card, gap(if (i == 0) 20f else 10f))
        }

        if (cur == 5) {
            col.addView(
                txt(
                    "V katerikoli aplikaciji tapni v polje za tekst in dvakrat pritisni stranski gumb ali tapni plavajoč mikrofon. Povej, kar hočeš napisati, in pritisni še enkrat.",
                    15f, soft, false
                ), gap(22f)
            )
            col.addView(button("Odpri nastavitve", true) {
                startActivity(Intent(this, SettingsActivity::class.java))
                finish()
            }, gap(18f))
            col.addView(button("Zapri", false) { finish() }, gap(8f))
        } else {
            col.addView(button("Nastavitve brez vodiča", false) {
                startActivity(Intent(this, SettingsActivity::class.java))
            }, gap(26f))
        }
    }

    // ---------------------------------------------------------------- koraki

    private fun stepLogin(card: LinearLayout) {
        card.addView(
            txt("Prijavi se s foqs. računom. Ključa ti ni treba vpisovati, pride sam.", 14.5f, soft, false),
            gap(12f)
        )
        card.addView(button("Odpri prijavo", true) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
        }, gap(12f))
    }

    private fun stepMic(card: LinearLayout) {
        card.addView(
            txt("Tapni gumb in v oknu izberi \"Med uporabo aplikacije\". Dovoli tudi obvestila.", 14.5f, soft, false),
            gap(12f)
        )
        card.addView(button("Dovoli mikrofon", true) {
            val list = ArrayList<String>()
            list.add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(list.toTypedArray(), 1)
        }, gap(12f))
        card.addView(
            txt("Če se okno ne pokaže, ker si prej zavrnil: tapni spodnji gumb in pri Dovoljenja vklopi Mikrofon.", 12.5f, mut, false),
            gap(10f)
        )
        card.addView(button("Odpri podatke o aplikaciji", false) { openAppInfo() }, gap(8f))
    }

    private fun stepAccess(card: LinearLayout) {
        card.addView(
            txt("To dovoljenje aplikacija rabi, da tekst vpiše tja, kjer je kurzor. Vsebine zaslona ne bere in ne shranjuje.", 14.5f, soft, false),
            gap(12f)
        )
        card.addView(txt("A", 12f, teal, true), gap(14f))
        card.addView(
            txt("Tapni gumb, izberi Nameščene aplikacije, tapni foqs. diktat in vklopi stikalo.", 14.5f, Color.WHITE, false),
            gap(2f)
        )
        card.addView(button("Odpri dostopnost", true) { openAccessibility() }, gap(10f))

        card.addView(txt("B  ·  samo če piše, da je nastavitev omejena", 12f, teal, true), gap(18f))
        card.addView(
            txt("Zapri opozorilo in tapni spodnji gumb. Tam zgoraj desno tapni tri pikice in izberi Dovoli omejene nastavitve. Potem ponovi korak A.", 14.5f, Color.WHITE, false),
            gap(2f)
        )
        card.addView(button("Odpri podatke o aplikaciji", false) { openAppInfo() }, gap(10f))
        card.addView(
            txt("Treh pikic ni? Preveri, da je v Nastavitve - Varnost in zasebnost izklopljeno Samodejno blokiranje.", 12.5f, mut, false),
            gap(10f)
        )
    }

    private fun stepSide(card: LinearLayout) {
        card.addView(
            txt("Dvojni pritisk stranskega gumba bo začel in ustavil diktiranje.", 14.5f, soft, false),
            gap(12f)
        )
        card.addView(
            txt("Nastavitve - Napredne funkcije - Stranski gumb - Dvojni pritisk - Odpri aplikacijo - foqs. diktat", 14.5f, Color.WHITE, true),
            gap(10f)
        )
        card.addView(button("Odpri nastavitve telefona", true) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
            }
        }, gap(12f))
        card.addView(button("Nastavil sem", false) {
            Prefs.setSideDone(this, true)
            render()
        }, gap(8f))
        card.addView(button("Preskoči, uporabljal bom plavajoč mikrofon", false) {
            Prefs.setSideDone(this, true)
            render()
        }, gap(8f))
    }

    private fun stepTest(card: LinearLayout) {
        card.addView(
            txt("Tapni v polje, tapni Začni diktirati, povej en stavek in tapni Ustavi.", 14.5f, soft, false),
            gap(12f)
        )
        val f = field(
            "Tukaj se bo pokazal tekst",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            inTest
        ).apply {
            isSingleLine = false
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
        }
        card.addView(f, gap(12f))
        val b = button("Začni diktirati", true) {
            f.requestFocus()
            Dictation.toggle(this)
        }
        card.addView(b, gap(8f))
        val note = txt("", 13f, mut, false)
        card.addView(note, gap(8f))
        // gumb in opomba sledita stanju brez ponovnega izrisa celega zaslona
        val watch = object : Runnable {
            override fun run() {
                if (lastStep != 4 || isFinishing || isDestroyed) return
                when (Dictation.state) {
                    Dictation.State.LISTENING -> { b.text = "Ustavi in vpiši"; note.text = "Poslušam ..." }
                    Dictation.State.FINISHING -> { b.text = "Vpisujem ..."; note.text = "" }
                    Dictation.State.ERROR -> { b.text = "Začni diktirati"; note.text = "Napaka: " + Dictation.message }
                    else -> { b.text = "Začni diktirati" }
                }
                if (Prefs.tested(this@GuideActivity)) {
                    lastStep = -1
                    render()
                    return
                }
                b.postDelayed(this, 300)
            }
        }
        b.post(watch)
    }

    // ---------------------------------------------------------------- odpiranje nastavitev

    private fun openAccessibility() {
        try {
            // Dodatka prosita nastavitve, naj oznacijo naso storitev. Kjer tega ne podpirajo, ne skodi.
            val comp = packageName + "/" + DiktatA11yService::class.java.name
            val i = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            val args = Bundle()
            args.putString(":settings:fragment_args_key", comp)
            i.putExtra(":settings:fragment_args_key", comp)
            i.putExtra(":settings:show_fragment_args", args)
            startActivity(i)
        } catch (_: Exception) {
            Toast.makeText(this, "Odpri Nastavitve - Dostopnost", Toast.LENGTH_LONG).show()
        }
    }

    private fun openAppInfo() {
        try {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- gradniki

    private fun gap(top: Float): LinearLayout.LayoutParams {
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = dp(top)
        return lp
    }

    private fun box(fill: Int, stroke: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(14f).toFloat()
        setColor(fill)
        setStroke(dp(1f), stroke)
    }

    private fun txt(s: String, size: Float, color: Int, bold: Boolean): TextView =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            setLineSpacing(0f, 1.2f)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun field(hintText: String, type: Int, value: String): EditText = EditText(this).apply {
        hint = hintText
        setHintTextColor(0xFF6F6869.toInt())
        setTextColor(Color.WHITE)
        textSize = 15f
        inputType = type
        background = box(0xFF141112.toInt(), line)
        setPadding(dp(14f), dp(13f), dp(14f), dp(13f))
        setText(value)
    }

    private fun button(label: String, primary: Boolean, onTap: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (primary) 0xFF0B2B2D.toInt() else Color.WHITE)
            background = if (primary) box(teal, teal) else box(0xFF2A2627.toInt(), line)
            stateListAnimator = null
            minHeight = dp(50f)
            setOnClickListener { onTap() }
        }
}
