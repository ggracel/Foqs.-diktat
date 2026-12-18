package si.foqs.diktat

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.res.ColorStateList
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** Edini pravi zaslon aplikacije: dovoljenja, kljuc, stikala in testno polje. */
private const val VOICE_SAMPLE =
    "Dodano v koledar: pijača s Tjašo, v petek, 15. januarja, ob 19.30. Jutri imaš dva dogodka. Ob 10.00 zobozdravnik, ob 18.00 trening."
private const val VOICE_SAMPLE_SHORT = "Živjo, tako zvenim. Dodano v koledar: pijača s Tjašo, v petek ob 19.30."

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
    private lateinit var alwaysRow: TextView
    private lateinit var accRow: TextView
    private lateinit var accBtn: Button
    private lateinit var uServer: TextView
    private lateinit var peopleHead: TextView
    private lateinit var peopleBox: LinearLayout
    private lateinit var peopleAdd: View
    private lateinit var peopleField: EditText
    private var peopleBusy = false
    private lateinit var testBtn: Button

    // preizkus sloga: en narek, izpis v obeh slogih
    private lateinit var cmpBtn: Button
    private lateinit var cmpLive: TextView
    private lateinit var cmpBox: LinearLayout
    private var cmpActive = false
    private var cmpBusy = false
    private var cmpGen = 0
    private var repaintStyle: (() -> Unit)? = null
    private lateinit var statusLine: TextView
    private lateinit var updLine: TextView
    private lateinit var updBtn: Button

    private val onUpdate: () -> Unit = {
        renderUpdate()
        maybeShowUpdateSheet(false)
    }

    // okno z novostmi nove verzije
    private var sheet: Dialog? = null
    private var sheetBtn: Button? = null
    private var sheetNote: TextView? = null
    private var sheetStarted = false

    private lateinit var tabSettings: TextView
    private lateinit var tabUsage: TextView
    private lateinit var tabPrivacy: TextView
    private lateinit var pageSettings: View
    private lateinit var pageUsage: View
    private lateinit var pagePrivacy: View
    private var currentTab = 0

    private lateinit var uMonthTime: TextView
    private lateinit var uMonthCost: TextView
    private lateinit var uToday: TextView
    private lateinit var uWeek: TextView
    private lateinit var uTotal: TextView
    private lateinit var uChart: DaysChart
    private lateinit var uBalance: TextView
    private lateinit var uBalanceNote: TextView
    private lateinit var uBalanceField: EditText

    private val onChange: () -> Unit = { renderState() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        Prefs.dropOldKey(this)
        // Brez prijave: najprej prijavno okno.
        if (!Account.loggedIn(this)) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(28f), dp(22f), dp(40f))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
            addView(root)
        }
        setContentView(scroll)

        // Prisli smo z glavnega zaslona (poteg levo): poteg desno ali tap na Zapiski pelje nazaj.
        fromHome = intent?.getBooleanExtra(HomeActivity.EXTRA_FROM_HOME, false) == true
        if (fromHome) {
            root.addView(txt("\u2039  Zapiski", 14.5f, teal, true).apply {
                setPadding(0, 0, dp(16f), dp(14f))
                setOnClickListener { finish() }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            swipe = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
                override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                    if (e1 == null || downOnSeek) return false
                    val dx = e2.x - e1.x
                    val dy = e2.y - e1.y
                    if (dx > dp(70f) && Math.abs(dx) > Math.abs(dy) * 1.5f && velocityX > 600f) {
                        finish()
                        return true
                    }
                    return false
                }
            })
        }
        root.addView(txt("foqs. diktat", 24f, Color.WHITE, true))
        root.addView(txt("Pritisneš gumb, poveš, tekst je v sporočilu.", 14.5f, mut, false), gap(4f))

        // --- zavihka
        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = box(panel, line)
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
        }
        tabSettings = tabButton("Nastavitve") { showTab(0) }
        tabUsage = tabButton("Poraba") { showTab(1) }
        tabPrivacy = tabButton("Zasebnost") { showTab(2) }
        tabs.addView(tabSettings, LinearLayout.LayoutParams(0, dp(42f), 1f))
        tabs.addView(tabUsage, LinearLayout.LayoutParams(0, dp(42f), 1f))
        tabs.addView(tabPrivacy, LinearLayout.LayoutParams(0, dp(42f), 1f))
        root.addView(tabs, gap(22f))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pageSettings = col
        root.addView(col)
        pageUsage = buildUsage()
        root.addView(pageUsage)
        pagePrivacy = buildPrivacy()
        root.addView(pagePrivacy)

        // Tap na obvestilo o novi prosnji odpre zavihek Poraba (samo lastnik).
        if (intent?.getIntExtra(Notify.EXTRA_TAB, 0) == 1 && Account.isAdminCached(this)) currentTab = 1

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
        alwaysRow = statusRow("Stalno delovanje") { askAlwaysOn() }
        col.addView(alwaysRow, gap(8f))
        col.addView(
            txt(
                "Da mikrofon ne izgine, ko aplikacije nekaj časa ne uporabljaš. V ozadju samo čaka na tipkovnico, zato porabi manj kot 1 % baterije na dan.",
                12.5f, mut, false
            ), gap(8f)
        )

        // --- 2. racun
        col.addView(section("2 · Račun"), gap(28f))
        accRow = txt("", 15f, Color.WHITE, false).apply {
            background = box(panel, line)
            setPadding(dp(16f), dp(15f), dp(16f), dp(15f))
        }
        col.addView(accRow, gap(8f))
        accBtn = button("", false) {
            // Odjava: nazaj na prijavno okno.
            Account.signOut(this)
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
        }
        col.addView(accBtn, gap(8f))
        col.addView(
            txt("Ena prijava za vse foqs. aplikacije.", 12.5f, mut, false),
            gap(8f)
        )

        // --- 3. stikala
        col.addView(section("3 · Obnašanje"), gap(28f))
        col.addView(toggle("Plavajoč mikrofon", "Majhen gumb ob robu zaslona. Dolg pritisk odpre te nastavitve.", Prefs.bubble(this)) {
            Prefs.setBubble(this, it)
            DiktatA11yService.instance?.refreshBubble()
        }, gap(8f))
        col.addView(toggle("Mikrofon samo ob pisanju", "Pokaže se, ko tapneš v polje za besedilo, in izgine, ko ga zapustiš. Izklopljeno: vedno na zaslonu.", Prefs.bubbleKb(this)) {
            Prefs.setBubbleKb(this, it)
            DiktatA11yService.instance?.refreshBubble()
        }, gap(8f))
        col.addView(toggle("Vpisuj sproti", "Besede se vpisujejo med govorom. Izklopljeno: vse naenkrat na koncu.", Prefs.live(this)) {
            Prefs.setLive(this, it)
        }, gap(8f))
        // slog zapisa: Brez / Pogovorno / Formalno
        val styleCard = card()
        styleCard.addView(txt("Slog zapisa", 15f, Color.WHITE, true))
        styleCard.addView(
            txt("Kako naj bo besedilo zapisano. S slogom se vpiše na koncu, ne sproti.", 12.5f, mut, false), gap(3f)
        )
        val styleSeg = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = box(0xFF141112.toInt(), line)
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
        }
        val styleNote = txt("", 12.5f, mut, false)
        val styleKeys = arrayOf("none", "casual", "formal")
        val styleLabels = arrayOf("Brez", "Pogovorno", "Formalno")
        val styleViews = ArrayList<TextView>()
        val paintStyle = {
            val cur = Prefs.style(this)
            for (i in styleViews.indices) styleTab(styleViews[i], styleKeys[i] == cur)
            styleNote.text = when (cur) {
                "casual" -> "Kot sporočilo prijatelju: tvoje besede ostanejo take, kot si jih rekel, manj ločil, brez pike na koncu. Besedilo gre za hip skozi jezikovni model."
                "formal" -> "Kot e-pošta stranki: knjižni zapis in polna ločila, pomen ostane isti. Besedilo gre za hip skozi jezikovni model."
                else -> "Besedilo se vpiše točno tako, kot je bilo prepoznano. Skozi dodaten model ne gre nič."
            }
        }
        for (i in styleKeys.indices) {
            val key = styleKeys[i]
            val t = tabButton(styleLabels[i]) {
                Prefs.setStyle(this, key)
                paintStyle()
            }
            t.textSize = 13.5f
            styleViews.add(t)
            styleSeg.addView(t, LinearLayout.LayoutParams(0, dp(40f), 1f))
        }
        styleCard.addView(styleSeg, gap(12f))
        styleCard.addView(styleNote, gap(10f))
        paintStyle()
        repaintStyle = paintStyle
        col.addView(styleCard, gap(8f))
        // preizkus sloga: poves enkrat, vidis Pogovorno in Formalno enega pod drugim
        val cmpCard = card()
        cmpCard.addView(txt("Preizkusi sloga", 15f, Color.WHITE, true))
        cmpCard.addView(
            txt("Povej stavek ali dva. Pokažem ti oba sloga, da ju primerjaš.", 12.5f, mut, false), gap(3f)
        )
        cmpBtn = button("Govori in primerjaj", true) { compareTap() }
        cmpCard.addView(cmpBtn, gap(12f))
        cmpLive = txt("", 14.5f, 0xFFD6D1D2.toInt(), false).apply { visibility = View.GONE }
        cmpCard.addView(cmpLive, gap(10f))
        cmpBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cmpCard.addView(cmpBox)
        col.addView(cmpCard, gap(8f))
        col.addView(toggle("Samodejno končaj, ko utihneš", "Ko nehaš govoriti, se besedilo vpiše samo. Izklopljeno: končaš z drugim pritiskom.", Prefs.autoStop(this)) {
            Prefs.setAutoStop(this, it)
        }, gap(8f))
        // premor pred koncem: drsnik od 1 do 6 sekund v korakih po pol sekunde, pod njim polje za preizkus
        val pauseCard = card()
        val pauseTitle = txt(pauseLabel(), 15f, Color.WHITE, true)
        pauseCard.addView(pauseTitle)
        pauseCard.addView(
            txt("Koliko tišine pomeni, da si končal. Daljši premor ti pusti več časa za razmislek sredi stavka.",
                12.5f, mut, false), gap(3f)
        )
        val pauseBar = SeekBar(this).apply {
            max = 10 // 0..10 pomeni 1,0 do 6,0 s
            progress = ((Prefs.autoPause(this@SettingsActivity) - 1f) * 2f + 0.5f).toInt().coerceIn(0, 10)
            progressTintList = ColorStateList.valueOf(teal)
            thumbTintList = ColorStateList.valueOf(teal)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    Prefs.setAutoPause(this@SettingsActivity, 1f + value * 0.5f)
                    pauseTitle.text = pauseLabel()
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        pauseCard.addView(pauseBar, gap(12f))
        val ends = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ends.addView(txt("1 s", 12f, mut, false), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        ends.addView(txt("6 s", 12f, mut, false))
        pauseCard.addView(ends, gap(2f))
        val pauseField = EditText(this).apply {
            hint = "Preizkus: tapni gumb, povej stavek in utihni"
            setHintTextColor(0xFF6F6869.toInt())
            setTextColor(Color.WHITE)
            textSize = 15f
            minLines = 2
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = box(0xFF141112.toInt(), line)
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }
        pauseCard.addView(pauseField, gap(14f))
        pauseCard.addView(button("Preizkusi premor", false) {
            if (!ready()) {
                Toast.makeText(this, "Najprej uredi dovoljenji in prijavo", Toast.LENGTH_SHORT).show()
            } else if (!Prefs.autoStop(this)) {
                Toast.makeText(this, "Najprej vklopi Samodejno končaj, ko utihneš", Toast.LENGTH_LONG).show()
            } else {
                pauseField.requestFocus()
                Dictation.toggle(this)
            }
        }, gap(8f))
        col.addView(pauseCard, gap(8f))
        col.addView(toggle("Po vpisu počisti odložišče", "Tekst po vpisu ne ostane v odložišču. Če vpis ne uspe, ostane, da ga prilepiš sam.", Prefs.clearClip(this)) {
            Prefs.setClearClip(this, it)
        }, gap(8f))
        col.addView(toggle("Vibracija", "Enkrat na začetku, dvakrat na koncu.", Prefs.haptics(this)) {
            Prefs.setHaptics(this, it)
        }, gap(8f))

        // --- zapiski (glavni zaslon z gumbom): svoj, jasno locen razdelek
        col.addView(section("Zapiski"), gap(28f))
        col.addView(txt("Velja za zaslon z gumbom, kjer poveš, kar imaš v mislih.", 12.5f, mut, false), gap(4f))
        col.addView(toggle("Opomniki", "Obvestilo ob uri, ki jo poveš.", Prefs.reminders(this)) {
            Prefs.setReminders(this, it)
            Reminders.rescheduleAll(this)
        }, gap(8f))
        val lenKeys = arrayOf("k", "s", "d")
        col.addView(choiceCard(
            "Privzeta dolžina zapiska", "Kako podrobno aplikacija pokaže daljše misli.",
            arrayOf("Kratko", "Srednje", "Dolgo"), lenKeys.indexOf(Prefs.noteLen(this))
        ) { Prefs.setNoteLen(this, lenKeys[it]) }, gap(8f))
        val hours = arrayOf(8, 9, 12)
        col.addView(choiceCard(
            "Ura, če je ne poveš", "\"Spomni me jutri\" pomeni jutri ob tej uri.",
            arrayOf("8:00", "9:00", "12:00"), hours.indexOf(Prefs.noteHour(this))
        ) { Prefs.setNoteHour(this, hours[it]) }, gap(8f))

        // --- pomocnik: glasovni odgovor (koledar)
        col.addView(toggle("Glasovni odgovor", "Pomočnik ti odgovor tudi pove na glas, v slovenščini.", Prefs.voiceOn(this)) {
            Prefs.setVoiceOn(this, it)
        }, gap(8f))
        val voiceLine = txt("", 13f, mut, false)
        val voiceBtn = button(voiceLabel(), false) {}
        voiceBtn.setOnClickListener { pickVoice(voiceBtn, voiceLine) }
        col.addView(voiceBtn, gap(8f))
        col.addView(button("Preizkusi glas", false) {
            voiceLine.text = "Nalagam glas ..."
            Voice.say(this, VOICE_SAMPLE, true) { err -> voiceLine.text = err }
        }, gap(8f))
        col.addView(voiceLine, gap(6f))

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
                Toast.makeText(this, "Najprej uredi dovoljenji in prijavo", Toast.LENGTH_SHORT).show()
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

        col.addView(button("Odpri vodič za nastavitev", false) {
            startActivity(Intent(this, GuideActivity::class.java))
        }, gap(28f))

        col.addView(section("Stranski gumb"), gap(28f))
        col.addView(
            txt(
                "Nastavitve telefona - Napredne funkcije - Stranski gumb - Dvojni pritisk - Odpri aplikacijo - foqs. diktat.",
                13.5f, 0xFFCFC9CA.toInt(), false
            ), gap(6f)
        )
        val versionLine = txt("Verzija " + versionName(), 12f, 0xFF6F6869.toInt(), false)
        // Dolg pritisk: predogled okna in obvestila o novi verziji (za preizkus, nic se ne namesti).
        versionLine.setOnLongClickListener {
            val n = Updater.latestNews(this) ?: Updater.News(
                Updater.currentBuild(this), "",
                listOf("Tu bodo tri kratke novosti nove verzije.")
            )
            Toast.makeText(this, "Predogled obvestila o posodobitvi", Toast.LENGTH_SHORT).show()
            Notify.update(applicationContext, n)
            showUpdateSheet(n, true)
            true
        }
        col.addView(versionLine, gap(26f))
    }

    override fun onResume() {
        super.onResume()
        Dictation.addListener(onChange)
        Updater.addListener(onUpdate)
        applyAdmin()
        showTab(currentTab)
        refresh()
        checkAdmin()
        renderUpdate()
        // Prisli smo s tapom na obvestilo o novi verziji: okno z novostmi se pokaze takoj.
        if (intent?.getBooleanExtra(Notify.EXTRA_UPDATE, false) == true) {
            intent?.removeExtra(Notify.EXTRA_UPDATE)
            Notify.cancelUpdate(this)
            maybeShowUpdateSheet(true)
        } else {
            maybeShowUpdateSheet(false)
        }
        // Tiho pogleda, ali je kaj novega, najvec enkrat na 10 minut.
        val since = SystemClock.elapsedRealtime() - Updater.lastCheck
        if (!Updater.busy && (Updater.lastCheck == 0L || since > 10 * 60 * 1000L)) {
            Updater.check(this, false)
        }
    }

    override fun onPause() {
        // okno z novostmi ne sme ostati odprto brez zaslona pod njim
        sheet?.dismiss()
        // preizkus sloga ne sme ostati napol odprt: narek, ki se konca brez zaslona, se zavrze
        if (cmpActive) {
            cmpActive = false
            if (Dictation.state == Dictation.State.LISTENING) {
                Dictation.capture = { _ -> }
                Dictation.toggle(this)
            } else {
                Dictation.capture = null
            }
            cmpLive.visibility = View.GONE
            cmpBtn.text = "Govori in primerjaj"
        }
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
        micOk() && DiktatA11yService.instance != null && Prefs.hasKeySource(this)

    /** Ali je aplikacija izvzeta iz varcevanja z baterijo (na Samsungu: Baterija - Neomejeno). */
    private fun alwaysOn(): Boolean = try {
        getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true
    } catch (_: Exception) {
        false
    }

    /** En tap: sistemsko okno "Dovoli". Ce ga telefon ne pozna, odpre podatke o aplikaciji. */
    private fun askAlwaysOn() {
        if (alwaysOn()) {
            Toast.makeText(this, "Že dovoljeno", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        } catch (_: Exception) {
            try {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                )
                Toast.makeText(this, "Baterija - izberi Neomejeno", Toast.LENGTH_LONG).show()
            } catch (_: Exception) {
            }
        }
    }

    private fun pauseLabel(): String {
        val half = (Prefs.autoPause(this) * 2f + 0.5f).toInt() // v polovicah sekunde
        val s = if (half % 2 == 0) (half / 2).toString() else (half / 2).toString() + ",5"
        return "Premor pred koncem: $s s"
    }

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
        mark(alwaysRow, "Stalno delovanje", alwaysOn())
        if (Account.loggedIn(this)) {
            if (Account.pending) {
                accRow.text = "\u25CB  " + Account.email(this) + ": čaka na odobritev"
                accRow.setTextColor(Color.WHITE)
            } else {
                accRow.text = "\u2713  Prijavljen: " + Account.email(this)
                accRow.setTextColor(teal)
            }
            accBtn.text = "Odjava"
        } else {
            accRow.text = "\u25CB  Nisi prijavljen"
            accRow.setTextColor(Color.WHITE)
            accBtn.text = "Prijava"
        }
        renderState()
    }

    private fun renderState() {
        if (Dictation.state == Dictation.State.IDLE || Dictation.state == Dictation.State.DONE ||
            Dictation.state == Dictation.State.COPIED
        ) {
            refreshUsage()
        }
        if (cmpActive) {
            when (Dictation.state) {
                Dictation.State.LISTENING -> {
                    val live = Dictation.liveText.trim()
                    cmpLive.text = if (live.isEmpty()) "Poslušam ..." else live
                }
                Dictation.State.ERROR -> {
                    cmpActive = false
                    Dictation.capture = null
                    cmpLive.text = "Napaka: " + Dictation.message
                    cmpBtn.text = "Govori in primerjaj"
                }
                else -> {}
            }
        }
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

    // ---------------------------------------------------------------- preizkus sloga

    private fun compareTap() {
        if (cmpBusy) return
        if (cmpActive) {
            // drugi pritisk konca narek
            if (Dictation.state == Dictation.State.LISTENING) Dictation.toggle(this)
            return
        }
        if (!ready()) {
            Toast.makeText(this, "Najprej uredi dovoljenji in prijavo", Toast.LENGTH_SHORT).show()
            return
        }
        if (Dictation.state == Dictation.State.LISTENING || Dictation.state == Dictation.State.FINISHING) {
            Toast.makeText(this, "Počakaj, da se trenutni narek konča", Toast.LENGTH_SHORT).show()
            return
        }
        cmpActive = true
        cmpBox.removeAllViews()
        cmpLive.text = "Poslušam ..."
        cmpLive.visibility = View.VISIBLE
        cmpBtn.text = "Končaj"
        currentFocus?.clearFocus()
        Dictation.capture = { raw -> runOnUiThread { compareGot(raw) } }
        Dictation.toggle(this)
    }

    /** Surov prepis je tu: v ozadju ga damo skozi oba sloga, enega za drugim. */
    private fun compareGot(raw: String) {
        if (!cmpActive) return
        cmpActive = false
        cmpBusy = true
        cmpBtn.isEnabled = false
        cmpBtn.alpha = 0.5f
        cmpBtn.text = "Govori in primerjaj"
        cmpLive.text = "Pripravljam oba sloga ..."
        val gen = ++cmpGen
        val app = applicationContext
        Thread({
            val casual = try { Account.restyle(app, raw, "casual") } catch (_: Exception) { null }
            val formal = try { Account.restyle(app, raw, "formal") } catch (_: Exception) { null }
            runOnUiThread {
                if (gen == cmpGen && !isFinishing && !isDestroyed) {
                    cmpBusy = false
                    cmpBtn.isEnabled = true
                    cmpBtn.alpha = 1f
                    cmpBtn.text = "Poskusi znova"
                    cmpLive.visibility = View.GONE
                    showCompare(raw, casual, formal)
                }
            }
        }, "diktat-compare").start()
    }

    private fun showCompare(raw: String, casual: String?, formal: String?) {
        cmpBox.removeAllViews()
        cmpBox.addView(compareBox("Kot si povedal", raw, null, null) {}, gap(12f))
        cmpBox.addView(compareBox("Pogovorno", casual, "casual", formal) { showCompare(raw, casual, formal) }, gap(10f))
        cmpBox.addView(compareBox("Formalno", formal, "formal", casual) { showCompare(raw, casual, formal) }, gap(10f))
        val foot = if (casual == null && formal == null)
            "Slog trenutno ni na voljo. Poskusi znova čez nekaj trenutkov."
        else "Obarvane besede so razlika med slogoma. Besedilo iz preizkusa se ne vpiše nikamor."
        cmpBox.addView(txt(foot, 12f, 0xFF6F6869.toInt(), false), gap(10f))
    }

    /** key == null: surov prepis (brez izbire). other: besedilo drugega sloga, za oznacitev razlik. */
    private fun compareBox(label: String, text: String?, key: String?, other: String?, onPick: () -> Unit): View {
        val selected = key != null && Prefs.style(this) == key
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box(if (key == null) 0x00000000 else 0xFF141112.toInt(), if (selected) teal else line)
            setPadding(dp(14f), dp(12f), dp(14f), dp(13f))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(
            TextView(this).apply {
                this.text = label.uppercase()
                textSize = 11.5f
                letterSpacing = 0.08f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (selected) teal else mut)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        if (selected) head.addView(txt("izbrano", 12f, teal, true))
        b.addView(head)
        if (text == null) {
            b.addView(txt("Tega sloga ni bilo mogoče pripraviti.", 14f, mut, false), gap(6f))
            return b
        }
        val shown: CharSequence = if (key != null && other != null) markDiff(text, other) else text
        val body = TextView(this).apply {
            textSize = if (key == null) 14.5f else 15.5f
            setTextColor(if (key == null) mut else Color.WHITE)
            setLineSpacing(0f, 1.25f)
            setText(shown)
        }
        b.addView(body, gap(6f))
        if (key != null && !selected) {
            b.addView(button("Uporabi ta slog", false) {
                Prefs.setStyle(this, key)
                repaintStyle?.invoke()
                onPick()
            }.apply { minHeight = dp(42f); textSize = 13.5f }, gap(10f))
        }
        return b
    }

    /** Rahlo obarva besede, ki jih v drugem slogu ni (brez locil in velikosti crk). */
    private fun markDiff(text: String, other: String): CharSequence {
        fun norm(w: String) = w.lowercase().trim { !it.isLetterOrDigit() }
        val have = HashSet<String>()
        for (w in other.split(Regex("\\s+"))) { val n = norm(w); if (n.isNotEmpty()) have.add(n) }
        val out = SpannableString(text)
        val m = Regex("\\S+").findAll(text)
        for (r in m) {
            val n = norm(r.value)
            if (n.isNotEmpty() && !have.contains(n)) {
                out.setSpan(
                    BackgroundColorSpan(0x3346BEC5), r.range.first, r.range.last + 1,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        return out
    }

    // ---------------------------------------------------------------- poraba

    private fun showTab(i: Int) {
        currentTab = i
        pageSettings.visibility = if (i == 0) View.VISIBLE else View.GONE
        pageUsage.visibility = if (i == 1) View.VISIBLE else View.GONE
        pagePrivacy.visibility = if (i == 2) View.VISIBLE else View.GONE
        styleTab(tabSettings, i == 0)
        styleTab(tabUsage, i == 1)
        styleTab(tabPrivacy, i == 2)
        if (i == 1) {
            refreshUsage()
            loadServer()
            loadPeople()
        }
    }

    private fun styleTab(t: TextView, on: Boolean) {
        t.background = if (on) box(teal, teal) else null
        t.setTextColor(if (on) 0xFF0B2B2D.toInt() else mut)
    }

    private fun tabButton(label: String, onTap: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 14.5f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setOnClickListener { onTap() }
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = box(panel, line)
        setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
    }

    private fun kv(label: String): Pair<View, TextView> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9f), 0, dp(9f))
        }
        row.addView(txt(label, 14.5f, 0xFFCFC9CA.toInt(), false),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val v = txt("", 14.5f, Color.WHITE, true)
        row.addView(v)
        return Pair(row, v)
    }

    private fun buildUsage(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        p.addView(section("Ta mesec"), gap(28f))
        val big = card()
        uMonthTime = txt("0 s", 30f, Color.WHITE, true)
        big.addView(uMonthTime)
        uMonthCost = txt("", 15f, teal, true)
        big.addView(uMonthCost, gap(2f))
        uChart = DaysChart(this)
        big.addView(uChart, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(96f)).apply {
            topMargin = dp(18f)
        })
        p.addView(big, gap(8f))

        val rows = card()
        val a = kv("Danes"); uToday = a.second; rows.addView(a.first)
        val b = kv("Zadnjih 7 dni"); uWeek = b.second; rows.addView(b.first)
        val t = kv("Skupaj"); uTotal = t.second; rows.addView(t.first)
        p.addView(rows, gap(8f))

        p.addView(section("Na foqs. računu ta mesec"), gap(28f))
        val srv = card()
        uServer = txt("", 15f, Color.WHITE, false)
        srv.addView(uServer)
        p.addView(srv, gap(8f))

        // --- ljudje in dostop (samo lastnik)
        peopleHead = section("Ljudje in dostop")
        p.addView(peopleHead, gap(28f))
        peopleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        p.addView(peopleBox)
        val add = card()
        add.addView(txt("Dodaj človeka vnaprej", 15f, Color.WHITE, true))
        add.addView(
            txt("Kdor se prijavi sam, se pojavi zgoraj kot prošnja. Tu ga lahko dodaš, še preden namesti aplikacijo.",
                12.5f, mut, false), gap(4f)
        )
        peopleField = EditText(this).apply {
            hint = "E-naslov"
            setHintTextColor(0xFF6F6869.toInt())
            setTextColor(Color.WHITE)
            textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            background = box(0xFF141112.toInt(), line)
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            isSingleLine = true
        }
        add.addView(peopleField, gap(12f))
        add.addView(button("Dodaj z dostopom", true) {
            val e = peopleField.text.toString().trim()
            if (!e.contains("@") || !e.contains(".")) {
                Toast.makeText(this, "Vpiši e-naslov", Toast.LENGTH_SHORT).show()
            } else {
                setPerson(e, true, 0.0) { peopleField.setText("") }
            }
        }, gap(8f))
        peopleAdd = add
        p.addView(add, gap(8f))
        peopleHead.visibility = View.GONE
        peopleBox.visibility = View.GONE
        peopleAdd.visibility = View.GONE

        p.addView(section("Stanje na Soniox računu"), gap(28f))
        val bal = card()
        uBalance = txt("", 22f, Color.WHITE, true)
        bal.addView(uBalance)
        uBalanceNote = txt("", 12.5f, mut, false)
        bal.addView(uBalanceNote, gap(4f))
        uBalanceField = EditText(this).apply {
            hint = "Stanje iz konzole v $, npr. 10,00"
            setHintTextColor(0xFF6F6869.toInt())
            setTextColor(Color.WHITE)
            textSize = 15f
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            background = box(0xFF141112.toInt(), line)
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            isSingleLine = true
        }
        bal.addView(uBalanceField, gap(14f))
        bal.addView(button("Shrani stanje", true) {
            val v = uBalanceField.text.toString().trim().replace(',', '.').toDoubleOrNull()
            if (v == null || v < 0) {
                Toast.makeText(this, "Vpiši znesek, npr. 10,00", Toast.LENGTH_SHORT).show()
            } else {
                Usage.setBalance(this, v)
                uBalanceField.setText("")
                refreshUsage()
            }
        }, gap(8f))
        bal.addView(button("Odpri Soniox konzolo", false) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.soniox.com")))
            } catch (_: Exception) {
            }
        }, gap(8f))
        p.addView(bal, gap(8f))

        p.addView(section("Kako to računam"), gap(28f))
        p.addView(
            txt(
                "Soniox za prepis v živo računa 0,12 $ na uro govora. Aplikacija šteje sekunde, ko je mikrofon odprt, in jih pomnoži s to ceno. To je ocena: pravi znesek je v Soniox konzoli pod Usage. Šteje samo diktiranje na tem telefonu. Če isti ključ uporablja še kdo, se njegova poraba tu ne vidi, na računu pa se pozna.",
                13f, mut, false
            ), gap(8f)
        )
        return p
    }

    /** Zasebnost v alinejah, da jo kdo preleti v desetih sekundah. */
    private fun buildPrivacy(): View {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        p.addView(section("Na kratko"), gap(28f))
        p.addView(txt("Kar poveš, ostane tvoje.", 21f, Color.WHITE, true), gap(8f))

        val points = arrayOf(
            arrayOf("Nič se ne shranjuje", "Aplikacija ne hrani ne zvoka ne besedila. Zgodovine diktiranja ni."),
            arrayOf("Nič se ne uporablja za učenje", "Tvoj govor in besedilo se ne uporabljata za učenje nobenega modela."),
            arrayOf("Nihče ne vidi, kaj si povedal", "Ne avtor aplikacije ne kdorkoli drug. Besedilo gre v polje, kamor diktiraš."),
            arrayOf("Zapiše se samo čas", "Strežnik ve le, koliko sekund si govoril ta mesec. Nikoli, kaj."),
            arrayOf("Mikrofon je odprt samo med diktiranjem", "Vklopi se ob pritisku in ugasne takoj, ko končaš."),
            arrayOf("Zapiski ostanejo na telefonu", "Opravila, opomniki in zapiski so shranjeni samo na tem telefonu. Narek gre za hip skozi jezikovni model, ki mu da naslov in uro. Na naših strežnikih se ne shrani."),
            arrayOf("Koledar ostane na telefonu", "Tvoji dogodki ne gredo na noben strežnik. Pomočnik iz nareka razbere, kaj želiš, telefon pa to naredi šele, ko potrdiš. Glasovni odgovor se ustvari za hip in se ne shrani."),
            arrayOf("Slog zapisa je tvoja izbira", "Privzeto je izklopljen. Če vklopiš Pogovorno ali Formalno, gre besedilo za hip skozi jezikovni model, ki ga preoblikuje. Na naših strežnikih se ne shrani."),
            arrayOf("Zaslona ne beremo", "Dovoljenje za dostopnost se uporabi samo za vpis besedila in prikaz kapsule.")
        )
        for (pt in points) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                background = box(panel, line)
                setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            }
            val dot = txt("\u2713", 13f, 0xFF0B2B2D.toInt(), true).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(teal)
                }
            }
            row.addView(dot, LinearLayout.LayoutParams(dp(24f), dp(24f)).apply { topMargin = dp(1f) })
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(txt(pt[0], 15.5f, Color.WHITE, true))
            texts.addView(txt(pt[1], 13.5f, mut, false), gap(2f))
            row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(14f)
            })
            p.addView(row, gap(8f))
        }

        p.addView(section("Podrobneje"), gap(28f))
        p.addView(
            txt(
                "Zvok med diktiranjem obdela Soniox. Po njihovi politiki zvoka in prepisa pri tem načinu ne hranijo in ju ne uporabljajo za učenje. Besedilo po vpisu ostane v aplikaciji, kamor si ga vpisal, in v odložišču telefona. Če nočeš, da ostane v odložišču, v Nastavitvah vklopi Po vpisu počisti odložišče. Če vklopiš slog zapisa, besedilo (ne zvoka) po koncu diktiranja obdela še jezikovni model Claude podjetja Anthropic. Pri nas se pri tem ne shrani in ne zapiše v dnevnik; kako z njim ravna Anthropic, določajo njihovi pogoji za API. Brez sloga tega koraka ni.",
                13.5f, mut, false
            ), gap(8f)
        )
        return p
    }

    private fun refreshUsage() {
        val month = Usage.month(this)
        uMonthTime.text = Usage.fmtTime(month)
        uMonthCost.text = "približno " + Usage.fmtMoney(Usage.cost(this, month))
        val days = Usage.lastDays(this, 14)
        uChart.set(days)
        var week = 0.0
        for (i in 7 until 14) week += days[i]
        val today = days[13]
        uToday.text = Usage.fmtTime(today) + "  ·  " + Usage.fmtMoney(Usage.cost(this, today))
        uWeek.text = Usage.fmtTime(week) + "  ·  " + Usage.fmtMoney(Usage.cost(this, week))
        val total = Usage.total(this)
        uTotal.text = Usage.fmtTime(total) + "  ·  " + Usage.fmtMoney(Usage.cost(this, total)) +
            "  ·  " + Usage.count(this) + "x"
        renderServer()
        val left = Usage.balanceLeft(this)
        if (left < 0) {
            uBalance.text = "Ni vpisano"
            uBalanceNote.text = "Odpri Soniox konzolo, poglej Balance in ga vpiši spodaj. Od takrat naprej odštevam porabo."
        } else {
            uBalance.text = "približno " + Usage.fmtMoney(left)
            val hours = if (Usage.price(this) > 0) left / Usage.price(this) else 0.0
            uBalanceNote.text = "Zadošča še za okoli " + hours.toInt() + " ur govora. Vpisano stanje: " +
                Usage.fmtMoney(Usage.balanceStart(this)) + "."
        }
    }

    private fun renderServer() {
        if (!Account.loggedIn(this)) {
            uServer.text = "Nisi prijavljen. Poraba se šteje samo na tem telefonu."
            return
        }
        if (Account.usedSeconds < 0) {
            uServer.text = "Nalagam ..."
        } else if (!Account.member) {
            uServer.text = "Tvoj račun še nima dostopa do diktata."
        } else {
            uServer.text = Usage.fmtTime(Account.usedSeconds) + " od " + Usage.fmtTime(Account.limitSeconds) +
                " na mesec"
        }
    }

    // ---------------------------------------------------------------- ljudje in dostop (samo lastnik)

    private fun loadPeople() {
        val admin = Account.isAdminCached(this)
        val vis = if (admin) View.VISIBLE else View.GONE
        peopleHead.visibility = vis
        peopleBox.visibility = vis
        peopleAdd.visibility = vis
        if (!admin) return
        if (peopleBox.childCount == 0) peopleBox.addView(txt("Nalagam ...", 14f, mut, false), gap(8f))
        val app = applicationContext
        Thread({
            val list = Account.people(app)
            runOnUiThread { if (!isFinishing && !isDestroyed) renderPeople(list) }
        }, "diktat-people").start()
    }

    private fun setPerson(email: String, enabled: Boolean, limitSeconds: Double, done: () -> Unit = {}) {
        if (peopleBusy) return
        peopleBusy = true
        peopleBox.alpha = 0.5f
        val app = applicationContext
        Thread({
            val res = Account.setPerson(app, email, enabled, limitSeconds)
            runOnUiThread {
                peopleBusy = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                peopleBox.alpha = 1f
                if (res.first != null) {
                    renderPeople(res.first)
                    done()
                } else {
                    Toast.makeText(this, res.second, Toast.LENGTH_LONG).show()
                }
            }
        }, "diktat-setperson").start()
    }

    private fun renderPeople(list: List<Account.Person>?) {
        peopleBox.removeAllViews()
        if (list == null) {
            peopleBox.addView(txt("Seznama ni bilo mogoče naložiti. Preveri povezavo.", 14f, mut, false), gap(8f))
            return
        }
        var waiting = 0
        for (p in list) if (p.pending) waiting++
        Account.pendingCount = waiting
        applyAdmin()
        if (waiting == 0) Notify.pending(applicationContext, 0, "")
        val me = Account.email(this).lowercase()
        for (p in list) {
            val c = card()
            if (p.pending) c.background = box(0xFF12292B.toInt(), teal)
            val title = if (p.name.isNotEmpty()) p.name else p.email
            c.addView(txt(title, 15.5f, Color.WHITE, true))
            if (p.name.isNotEmpty()) c.addView(txt(p.email, 12.5f, mut, false), gap(1f))
            val status = when {
                p.pending -> "Čaka na odobritev"
                !p.enabled -> "Izklopljen"
                !p.registered -> "Dodan, ni se še prijavil"
                else -> Usage.fmtTime(p.monthSeconds) + " ta mesec od " + Usage.fmtTime(p.limitSeconds) +
                    "  ·  skupaj " + Usage.fmtTime(p.totalSeconds)
            }
            c.addView(txt(status, 13.5f, if (p.pending) teal else 0xFFCFC9CA.toInt(), p.pending), gap(6f))
            if (p.email.lowercase() == me) {
                c.addView(txt("To si ti.", 12.5f, mut, false), gap(4f))
            } else {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                val half = { LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
                if (p.pending) {
                    row.addView(button("Odobri", true) { setPerson(p.email, true, 0.0) }, half())
                    row.addView(button("Zavrni", false) { setPerson(p.email, false, 0.0) },
                        half().apply { leftMargin = dp(8f) })
                } else if (p.enabled) {
                    val hours = (p.limitSeconds / 3600.0 + 0.5).toInt()
                    val next = if (hours < 20) 20 else if (hours < 50) 50 else 5
                    row.addView(button("Meja: $hours h", false) {
                        setPerson(p.email, true, next * 3600.0)
                    }, half())
                    row.addView(button("Izklopi", false) { setPerson(p.email, false, 0.0) },
                        half().apply { leftMargin = dp(8f) })
                } else {
                    row.addView(button("Vklopi", false) { setPerson(p.email, true, 0.0) }, half())
                }
                c.addView(row, gap(12f))
            }
            peopleBox.addView(c, gap(8f))
        }
        if (list.isEmpty()) peopleBox.addView(txt("Seznam je prazen.", 14f, mut, false), gap(8f))
    }

    /** Zavihek Poraba vidi samo lastnik aplikacije. Ostali imajo Nastavitve in Zasebnost. */
    private fun applyAdmin() {
        val admin = Account.isAdminCached(this)
        tabUsage.visibility = if (admin) View.VISIBLE else View.GONE
        // stevilka ob zavihku: koliko ljudi caka na odobritev
        tabUsage.text = if (admin && Account.pendingCount > 0) "Poraba (" + Account.pendingCount + ")" else "Poraba"
        if (!admin && currentTab == 1) showTab(0)
    }

    private fun checkAdmin() {
        val app = applicationContext
        Thread({
            Account.refresh(app)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    applyAdmin()
                    refresh()
                }
            }
        }, "diktat-admin").start()
    }

    private fun loadServer() {
        if (!Account.loggedIn(this)) return
        val app = applicationContext
        Thread({
            Account.refresh(app)
            runOnUiThread { if (!isFinishing && !isDestroyed) renderServer() }
        }, "diktat-me").start()
    }

    private fun renderUpdate() {
        updLine.text = Updater.text
        updBtn.isEnabled = !Updater.busy
        updBtn.alpha = if (Updater.busy) 0.5f else 1f
        // napredek prenosa je viden tudi v oknu z novostmi
        val sb = sheetBtn
        if (sb != null && sheetStarted) {
            if (Updater.busy) {
                sb.text = Updater.text
                sb.isEnabled = false
                sb.alpha = 0.75f
            } else {
                sb.text = "Posodobi zdaj"
                sb.isEnabled = true
                sb.alpha = 1f
                sheetNote?.text = Updater.text
            }
        }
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

    /** Kartica z naslovom in tremi izbirami, od katerih je ena oznacena. */
    private fun choiceCard(title: String, sub: String, labels: Array<String>, selected: Int, onPick: (Int) -> Unit): View {
        val c = card()
        c.addView(txt(title, 15f, Color.WHITE, true))
        c.addView(txt(sub, 12.5f, mut, false), gap(3f))
        val seg = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = box(0xFF141112.toInt(), line)
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
        }
        val views = ArrayList<TextView>()
        var cur = if (selected < 0) 1 else selected
        for (i in labels.indices) {
            val t = tabButton(labels[i]) {
                cur = i
                for (j in views.indices) styleTab(views[j], j == cur)
                onPick(i)
            }
            t.textSize = 13.5f
            views.add(t)
            seg.addView(t, LinearLayout.LayoutParams(0, dp(40f), 1f))
        }
        for (j in views.indices) styleTab(views[j], j == cur)
        c.addView(seg, gap(12f))
        return c
    }

    private var fromHome = false
    private var swipe: GestureDetector? = null
    private var downOnSeek = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (fromHome) {
            // Drsnik za premor se vlece vodoravno: tam potega desno ne stejemo kot "nazaj".
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                downOnSeek = hitsSeekBar(window.decorView, ev.rawX.toInt(), ev.rawY.toInt())
            }
            swipe?.onTouchEvent(ev)
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun hitsSeekBar(v: View, x: Int, y: Int): Boolean {
        if (v.visibility != View.VISIBLE) return false
        if (v is SeekBar) {
            val loc = IntArray(2)
            v.getLocationOnScreen(loc)
            return x >= loc[0] && x <= loc[0] + v.width && y >= loc[1] - dp(14f) && y <= loc[1] + v.height + dp(14f)
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) if (hitsSeekBar(v.getChildAt(i), x, y)) return true
        }
        return false
    }

    override fun finish() {
        super.finish()
        if (fromHome) overridePendingTransition(R.anim.in_left, R.anim.out_right)
    }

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

    // ---------------------------------------------------------------- okno z novostmi nove verzije

    /** Za vsako verzijo se pokaze enkrat. force: uporabnik je prisel z obvestila. */
    private fun maybeShowUpdateSheet(force: Boolean) {
        if (isFinishing || isDestroyed) return
        if (sheet?.isShowing == true) return
        val n = Updater.pending(this) ?: return
        if (!force && Updater.sheetSeen(this) >= n.build) return
        Updater.setSheetSeen(this, n.build)
        showUpdateSheet(n, false)
    }

    private fun startUpdateFromSheet() {
        if (!packageManager.canRequestPackageInstalls()) {
            Toast.makeText(
                this, "Vklopi Dovoli iz tega vira, pojdi nazaj in tapni Preveri posodobitve", Toast.LENGTH_LONG
            ).show()
            sheet?.dismiss()
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
                )
            } catch (_: Exception) {
            }
            return
        }
        sheetStarted = true
        Updater.check(this, true)
    }

    private fun showUpdateSheet(n: Updater.News, preview: Boolean) {
        sheet?.dismiss()
        sheetStarted = false
        val d = Dialog(this)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)

        val r = dp(26f).toFloat()
        val panelBg = GradientDrawable().apply {
            setColor(0xFF231F20.toInt())
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setStroke(dp(1f), 0xFF463F40.toInt())
        }
        val p = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = panelBg
            setPadding(dp(22f), dp(10f), dp(22f), dp(22f))
        }
        val grab = View(this).apply { background = box(0xFF463F40.toInt(), 0xFF463F40.toInt()) }
        p.addView(grab, LinearLayout.LayoutParams(dp(36f), dp(4f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(18f)
        })

        val badge = txt("NOVA VERZIJA", 10.5f, teal, true).apply {
            letterSpacing = 0.14f
            background = box(0x00000000, 0x7346BEC5)
            setPadding(dp(11f), dp(5f), dp(11f), dp(5f))
        }
        p.addView(badge, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        p.addView(txt("foqs. diktat " + n.label(), 21f, Color.WHITE, true), gap(12f))
        val cur = versionName().substringBefore(" ")
        val sub = if (preview) "Predogled. Tako bo videti, ko izide nova verzija."
        else "Imaš $cur. Posodobitev traja nekaj sekund."
        p.addView(txt(sub, 13.5f, mut, false), gap(4f))

        val rows = ArrayList<View>()
        for (note in n.notes) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val dot = txt("\u2713", 11f, 0xFF0B2B2D.toInt(), true).apply {
                gravity = Gravity.CENTER
                background = box(teal, teal)
            }
            row.addView(dot, LinearLayout.LayoutParams(dp(20f), dp(20f)).apply { topMargin = dp(1f) })
            // Prvi stavek (do prve pike) je naslov novosti in je krepek.
            val cut = note.indexOf(". ")
            val t = TextView(this).apply {
                textSize = 14.5f
                setTextColor(0xFFCFC9CA.toInt())
                setLineSpacing(0f, 1.2f)
                if (cut > 0) {
                    val sp = android.text.SpannableString(note)
                    sp.setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, cut + 1, 0)
                    sp.setSpan(android.text.style.ForegroundColorSpan(Color.WHITE), 0, cut + 1, 0)
                    text = sp
                } else {
                    text = note
                }
            }
            row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(11f)
            })
            p.addView(row, gap(if (rows.isEmpty()) 18f else 11f))
            rows.add(row)
        }

        val go = button(if (preview) "Zapri predogled" else "Posodobi zdaj", true) {
            if (preview) d.dismiss() else startUpdateFromSheet()
        }
        p.addView(go, gap(22f))
        val note = txt("", 12.5f, mut, false).apply { gravity = Gravity.CENTER }
        if (!preview) {
            val later = txt("Kasneje", 14f, mut, false).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(14f), 0, dp(4f))
                setOnClickListener { d.dismiss() }
            }
            p.addView(later)
            note.text = "Nastavitve in prijava ostanejo."
        }
        p.addView(note, gap(6f))

        d.setContentView(p)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setDimAmount(0.62f)
            // okno se pripelje od spodaj, enako kot tipkovnica
            attributes = attributes.apply { windowAnimations = android.R.style.Animation_InputMethod }
        }
        d.setOnDismissListener {
            if (sheet === d) {
                sheet = null
                sheetBtn = null
                sheetNote = null
            }
        }
        sheet = d
        sheetBtn = if (preview) null else go
        sheetNote = if (preview) null else note
        d.show()

        // novosti se pokazejo ena za drugo
        for (i in rows.indices) {
            val v = rows[i]
            v.alpha = 0f
            v.translationY = dp(8f).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(320L + i * 110L).setDuration(380L).start()
        }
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

    private fun voiceLabel(): String {
        val id = Prefs.voiceId(this)
        return "Glas: " + (if (id.isEmpty()) "privzeti" else id) + "  ›"
    }

    /** Seznam Soniox glasov. Ob izbiri glas takoj nekaj pove, da ga slisis. */
    private fun pickVoice(btn: Button, line: TextView) {
        line.text = "Nalagam seznam glasov ..."
        val app = applicationContext
        Thread({
            val list = try { Account.voices(app) } catch (_: Exception) { null }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (list == null) {
                    line.text = "Ni povezave. Poskusi znova."
                    return@runOnUiThread
                }
                if (list.isEmpty()) {
                    line.text = "Soniox trenutno ne vrne seznama glasov, uporabljam privzetega."
                    return@runOnUiThread
                }
                line.text = ""
                val names = list.map { v ->
                    val g = when (v.gender.lowercase()) {
                        "female" -> "ženski"
                        "male" -> "moški"
                        else -> v.gender
                    }
                    v.id + (if (g.isNotEmpty()) "  ·  $g" else "") + (if (v.description.isNotEmpty()) "\n" + v.description else "")
                }.toTypedArray()
                val cur = list.indexOfFirst { it.id == Prefs.voiceId(this) }
                android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Izberi glas")
                    .setSingleChoiceItems(names, cur) { dlg, which ->
                        Prefs.setVoiceId(this, list[which].id)
                        btn.text = voiceLabel()
                        dlg.dismiss()
                        line.text = "Nalagam glas ..."
                        Voice.say(this, VOICE_SAMPLE_SHORT, true) { err -> line.text = err }
                    }
                    .setNegativeButton("Zapri", null)
                    .show()
            }
        }, "diktat-glasovi").start()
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
