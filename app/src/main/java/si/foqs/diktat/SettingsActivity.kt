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
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** Edini pravi zaslon aplikacije: dovoljenja, kljuc, stikala in testno polje. */
class SettingsActivity : Activity() {

    private val bg = 0xFF0F0D0E.toInt()
    private val panel = 0xFF1A1718.toInt()
    private val line = 0xFF2D2829.toInt()
    private val teal = 0xFF46BEC5.toInt()
    private val mut = 0xFFA39C9D.toInt()

    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Float): Int = (v * density + 0.5f).toInt()

    private lateinit var micRow: TextView
    private lateinit var a11yRow: TextView
    private lateinit var keyRow: TextView
    private lateinit var keyField: EditText
    private lateinit var regionBtn: Button
    private lateinit var testBtn: Button
    private lateinit var statusLine: TextView
    private lateinit var updLine: TextView
    private lateinit var updBtn: Button

    private val onUpdate: () -> Unit = { renderUpdate() }

    private val onChange: () -> Unit = { renderState() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(28f), dp(22f), dp(40f))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
            addView(col)
        }
        setContentView(scroll)

        col.addView(txt("foqs. diktat", 24f, Color.WHITE, true))
        col.addView(txt("Pritisneš gumb, poveš, tekst je v sporočilu.", 14.5f, mut, false), gap(4f))

        // --- 1. dovoljenja
        col.addView(section("1 · Dovoljenja"), gap(28f))
        micRow = statusRow("Mikrofon") { askMic() }
        col.addView(micRow, gap(8f))
        a11yRow = statusRow("Vpis v druge aplikacije") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(
                this, "Nameščene aplikacije - foqs. diktat - vklopi", Toast.LENGTH_LONG
            ).show()
        }
        col.addView(a11yRow, gap(8f))
        col.addView(
            txt(
                "Če je stikalo sivo: Nastavitve - Aplikacije - foqs. diktat - tri pikice - Dovoli omejene nastavitve.",
                12.5f, mut, false
            ), gap(8f)
        )

        // --- 2. kljuc
        col.addView(section("2 · Soniox ključ"), gap(28f))
        keyField = EditText(this).apply {
            hint = "Prilepi ključ"
            setHintTextColor(0xFF6F6869.toInt())
            setTextColor(Color.WHITE)
            textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            background = box(panel, line)
            setPadding(dp(14f), dp(13f), dp(14f), dp(13f))
            isSingleLine = true
        }
        col.addView(keyField, gap(8f))
        col.addView(button("Shrani ključ", true) {
            val v = keyField.text.toString().trim()
            if (v.isEmpty()) {
                Toast.makeText(this, "Polje je prazno", Toast.LENGTH_SHORT).show()
            } else {
                Prefs.setKey(this, v)
                keyField.setText("")
                Toast.makeText(this, "Ključ shranjen", Toast.LENGTH_SHORT).show()
                refresh()
            }
        }, gap(8f))
        keyRow = txt("", 13f, mut, false)
        col.addView(keyRow, gap(8f))
        regionBtn = button("", false) {
            Prefs.setRegion(this, if (Prefs.region(this) == "us") "eu" else "us")
            refresh()
        }
        col.addView(regionBtn, gap(8f))
        col.addView(
            txt("Regija mora biti ista kot pri projektu v Soniox konzoli. Tvoj projekt je v ZDA.", 12.5f, mut, false),
            gap(6f)
        )

        // --- 3. stikala
        col.addView(section("3 · Obnašanje"), gap(28f))
        col.addView(toggle("Plavajoč mikrofon", "Majhen gumb ob robu zaslona. Dolg pritisk odpre te nastavitve.", Prefs.bubble(this)) {
            Prefs.setBubble(this, it)
            DiktatA11yService.instance?.refreshBubble()
        }, gap(8f))
        col.addView(toggle("Mikrofon samo ob tipkovnici", "Plavajoč mikrofon se pokaže, ko se odpre tipkovnica, in izgine z njo.", Prefs.bubbleKb(this)) {
            Prefs.setBubbleKb(this, it)
            DiktatA11yService.instance?.refreshBubble()
        }, gap(8f))
        col.addView(toggle("Vpisuj sproti", "Besede se vpisujejo med govorom. Izklopljeno: vse naenkrat na koncu.", Prefs.live(this)) {
            Prefs.setLive(this, it)
        }, gap(8f))
        col.addView(toggle("Vibracija", "Enkrat na začetku, dvakrat na koncu.", Prefs.haptics(this)) {
            Prefs.setHaptics(this, it)
        }, gap(8f))

        // --- 4. test
        col.addView(section("4 · Preizkus"), gap(28f))
        val testField = EditText(this).apply {
            hint = "Tapni sem, pritisni gumb spodaj in govori"
            setHintTextColor(0xFF6F6869.toInt())
            setTextColor(Color.WHITE)
            textSize = 15f
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = box(panel, line)
            setPadding(dp(14f), dp(13f), dp(14f), dp(13f))
        }
        col.addView(testField, gap(8f))
        testBtn = button("Začni diktirati", true) {
            if (!ready()) {
                Toast.makeText(this, "Najprej uredi točki 1 in 2", Toast.LENGTH_SHORT).show()
            } else {
                testField.requestFocus()
                Dictation.toggle(this)
            }
        }
        col.addView(testBtn, gap(8f))
        statusLine = txt("", 13f, mut, false)
        col.addView(statusLine, gap(8f))

        // --- 5. posodobitve
        col.addView(section("5 · Posodobitve"), gap(28f))
        updBtn = button("Preveri posodobitve", false) {
            if (!packageManager.canRequestPackageInstalls()) {
                Toast.makeText(
                    this, "Vklopi Dovoli iz tega vira, pojdi nazaj in tapni še enkrat", Toast.LENGTH_LONG
                ).show()
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName")
                        )
                    )
                } catch (_: Exception) {
                }
            } else {
                Updater.check(this, true)
            }
        }
        col.addView(updBtn, gap(8f))
        updLine = txt("", 13f, mut, false)
        col.addView(updLine, gap(8f))

        col.addView(section("Stranski gumb"), gap(28f))
        col.addView(
            txt(
                "Nastavitve telefona - Napredne funkcije - Stranski gumb - Dvojni pritisk - Odpri aplikacijo - foqs. diktat.",
                13.5f, 0xFFCFC9CA.toInt(), false
            ), gap(6f)
        )
        col.addView(
            txt("Verzija " + versionName(), 12f, 0xFF6F6869.toInt(), false), gap(26f)
        )
    }

    override fun onResume() {
        super.onResume()
        Dictation.addListener(onChange)
        Updater.addListener(onUpdate)
        refresh()
        renderUpdate()
        // Tiho pogleda, ali je kaj novega, najvec enkrat na 10 minut.
        val since = SystemClock.elapsedRealtime() - Updater.lastCheck
        if (!Updater.busy && (Updater.lastCheck == 0L || since > 10 * 60 * 1000L)) {
            Updater.check(this, false)
        }
    }

    override fun onPause() {
        Dictation.removeListener(onChange)
        Updater.removeListener(onUpdate)
        super.onPause()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        refresh()
    }

    // ---------------------------------------------------------------- stanje

    private fun micOk() =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun ready() =
        micOk() && DiktatA11yService.instance != null && Prefs.key(this).isNotEmpty()

    private fun askMic() {
        val list = ArrayList<String>()
        list.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        if (micOk() && Build.VERSION.SDK_INT < 33) return
        requestPermissions(list.toTypedArray(), 1)
    }

    private fun refresh() {
        mark(micRow, "Mikrofon", micOk())
        mark(a11yRow, "Vpis v druge aplikacije", DiktatA11yService.instance != null)
        val k = Prefs.key(this)
        keyRow.text = if (k.isEmpty()) "Ključ še ni shranjen."
        else "Shranjen ključ: ••••" + k.takeLast(4) + " (ostane samo na tem telefonu)"
        keyRow.setTextColor(if (k.isEmpty()) 0xFFF0B45A.toInt() else mut)
        regionBtn.text = if (Prefs.region(this) == "eu") "Regija: EU (tapni za ZDA)" else "Regija: ZDA (tapni za EU)"
        renderState()
    }

    private fun renderState() {
        when (Dictation.state) {
            Dictation.State.LISTENING -> {
                testBtn.text = "Ustavi in vpiši"
                statusLine.text = "Poslušam ..."
            }
            Dictation.State.FINISHING -> {
                testBtn.text = "Vpisujem ..."
                statusLine.text = ""
            }
            Dictation.State.ERROR -> {
                testBtn.text = "Začni diktirati"
                statusLine.text = "Napaka: " + Dictation.message
            }
            Dictation.State.COPIED -> {
                testBtn.text = "Začni diktirati"
                statusLine.text = "Vpis ni uspel, tekst je v odložišču."
            }
            else -> {
                testBtn.text = "Začni diktirati"
            }
        }
    }

    private fun renderUpdate() {
        updLine.text = Updater.text
        updBtn.isEnabled = !Updater.busy
        updBtn.alpha = if (Updater.busy) 0.5f else 1f
    }

    private fun mark(row: TextView, name: String, ok: Boolean) {
        row.text = if (ok) "✓  $name: dovoljeno" else "○  $name: tapni za vklop"
        row.setTextColor(if (ok) teal else Color.WHITE)
    }

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (_: Exception) {
        ""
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

    private fun section(s: String): TextView = TextView(this).apply {
        text = s.uppercase()
        textSize = 11.5f
        letterSpacing = 0.14f
        setTextColor(teal)
    }

    private fun statusRow(name: String, onTap: () -> Unit): TextView = TextView(this).apply {
        text = name
        textSize = 15f
        setTextColor(Color.WHITE)
        background = box(panel, line)
        setPadding(dp(16f), dp(15f), dp(16f), dp(15f))
        setOnClickListener { onTap() }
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

    private fun toggle(title: String, sub: String, on: Boolean, onSet: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = box(panel, line)
            setPadding(dp(16f), dp(13f), dp(12f), dp(13f))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(txt(title, 15f, Color.WHITE, false))
        texts.addView(txt(sub, 12.5f, mut, false))
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = Switch(this).apply {
            isChecked = on
            setOnCheckedChangeListener { _, v -> onSet(v) }
        }
        row.addView(sw)
        row.setOnClickListener { sw.isChecked = !sw.isChecked }
        return row
    }
}
