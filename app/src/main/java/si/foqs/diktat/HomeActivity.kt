package si.foqs.diktat

import android.Manifest
import android.app.Activity
import android.app.DatePickerDialog
import android.app.Dialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar
import kotlin.math.abs

/**
 * Glavni zaslon aplikacije: en gumb, s katerim poves, kar imas v mislih, in zavihek z zapiski.
 * Iz nareka nastanejo opravila, opomniki in zapiski. Shranjeni so samo na telefonu.
 * Poteg levo odpre nastavitve diktata.
 */
class HomeActivity : Activity() {

    companion object {
        const val EXTRA_NOTE = "note"
        const val EXTRA_FROM_HOME = "fromHome"
        const val EXTRA_RECORD = "record"
    }

    private val bg = 0xFF0B090A.toInt()
    private val teal = 0xFF46BEC5.toInt()
    private val ink = 0xFF0B2B2D.toInt()
    private val mut = 0xFFA39C9D.toInt()
    private val dim = 0xFF6F6869.toInt()

    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Float): Int = (v * density + 0.5f).toInt()

    private lateinit var root: FrameLayout
    private lateinit var head: View
    private lateinit var orb: OrbView
    private lateinit var label: TextView
    private lateinit var live: TextView
    private lateinit var sheet: SheetLayout
    private lateinit var scroll: ScrollView
    private lateinit var list: LinearLayout
    private lateinit var count: TextView
    private lateinit var fling: GestureDetector

    private val main = Handler(Looper.getMainLooper())
    private var mine = false       // narek je sprozil ta zaslon
    private var busy = false       // streznik ureja zapis
    private var askedNotif = false
    private var placed = false
    private var withIntro = false
    private val fresh = HashSet<Long>()
    private var showDone = false   // ali je razdelek Opravljeno razprt
    private var detail: Dialog? = null
    private var card: Dialog? = null         // kartica pomocnika (koledar)
    private var askText = ""                 // narek, na katerega pomocnik caka odgovor
    private var askQuestion = ""             // vprasanje pomocnika
    private var askAt = 0L
    private var calPending: (() -> Unit)? = null // ukaz, ki caka na dovoljenje za koledar
    private val onChange: () -> Unit = { renderState() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = 0xFF1E1A1B.toInt()

        if (!Account.loggedIn(this)) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        // Iz widgeta (tap na gumb) zacnemo narek takoj, brez otvoritve.
        val record = savedInstanceState == null && intent?.getBooleanExtra(EXTRA_RECORD, false) == true
        withIntro = savedInstanceState == null && !record

        root = FrameLayout(this).apply { setBackgroundColor(bg) }
        setContentView(root)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(20f), 0, dp(196f))
        }
        root.addView(col, FrameLayout.LayoutParams(-1, -1))

        // ---- glava: datum, naslov in znacka, ki pelje na nastavitve diktata
        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(24f), 0, dp(20f), 0)
        }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(txt(today(), 13f, mut, false))
        titles.addView(txt("Kaj imaš v mislih?", 24f, Color.WHITE, true))
        headRow.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        val chip = txt("Diktat  ›", 13f, mut, true).apply {
            gravity = Gravity.CENTER
            background = round(0x12FFFFFF, 999f)
            setPadding(dp(13f), 0, dp(13f), 0)
            setOnClickListener { openDiktat() }
        }
        headRow.addView(chip, LinearLayout.LayoutParams(-2, dp(32f)).apply { topMargin = dp(4f) })
        head = headRow
        col.addView(headRow)

        col.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))

        // ---- gumb
        orb = OrbView(this)
        orb.plain = true // sij rise AuraView cez cel zaslon, ne gumb sam
        orb.setOnClickListener { micTap() }
        val aura = AuraView(this, orb)
        root.addView(aura, 0, FrameLayout.LayoutParams(-1, -1))
        col.addView(orb, LinearLayout.LayoutParams(dp(310f), dp(310f)).apply { gravity = Gravity.CENTER_HORIZONTAL })

        label = txt("Tapni in povej", 15f, mut, false).apply { gravity = Gravity.CENTER }
        col.addView(label, LinearLayout.LayoutParams(-1, -2).apply { topMargin = -dp(40f) })

        live = txt("", 18f, Color.WHITE, false).apply {
            gravity = Gravity.CENTER
            maxLines = 4
            setPadding(dp(28f), 0, dp(28f), 0)
            visibility = View.INVISIBLE
        }
        col.addView(live, LinearLayout.LayoutParams(-1, dp(104f)).apply { topMargin = dp(14f) })

        col.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))

        // ---- zavihek z zapiski
        sheet = SheetLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            peek = dp(196f)
            val r = dp(28f).toFloat()
            background = GradientDrawable().apply {
                setColor(0xF51E1A1B.toInt())
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(dp(1f), 0x29FFFFFF)
            }
        }
        val grab = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(10f), dp(22f), dp(8f))
        }
        grab.addView(View(this).apply { background = round(0x38FFFFFF, 2f) },
            LinearLayout.LayoutParams(dp(40f), dp(4f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12f)
            })
        val grabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        grabRow.addView(txt("Tvoji zapiski", 16f, Color.WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
        count = txt("", 13f, mut, false)
        grabRow.addView(count)
        grab.addView(grabRow)
        sheet.header = grab
        sheet.addView(grab)
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), 0, dp(10f), dp(22f))
        }
        scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(list)
        }
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(sheet, FrameLayout.LayoutParams(-1, dp(500f), Gravity.BOTTOM))

        // Visina zavihka je 82 % zaslona. Ob prvi postavitvi je skrit spodaj in se dvigne po otvoritvi.
        root.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val h = ((bottom - top) * 0.82f).toInt()
            val lp = sheet.layoutParams
            if (h > 0 && lp.height != h) {
                lp.height = h
                sheet.layoutParams = lp
                sheet.post {
                    if (!placed) {
                        placed = true
                        sheet.translationY = h.toFloat()
                        main.postDelayed({ if (!mine && !busy) sheet.settle(false) }, if (withIntro) 1300L else 0L)
                    } else if (!mine && !busy) {
                        sheet.settle(sheet.open, false)
                    }
                }
            }
        }

        fling = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null || mine || busy || sheet.dragging) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (dx < -dp(70f) && abs(dx) > abs(dy) * 1.5f && velocityX < -600f) {
                    openDiktat()
                    return true
                }
                return false
            }
        })

        if (withIntro) {
            // Otvoritev "Vzig": gumb se pojavi, krogla se razpre, nato pridejo naslov in napis.
            orb.alpha = 0f
            orb.scaleX = 0.72f
            orb.scaleY = 0.72f
            orb.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(1100)
                .setInterpolator(DecelerateInterpolator(2.2f)).start()
            orb.playIntro()
            aura.alpha = 0f
            aura.animate().alpha(1f).setDuration(1600).setInterpolator(DecelerateInterpolator(1.6f)).start()
            rise(head, 950L)
            rise(label, 1450L)
        }
        renderList()
        handleIntent(intent)
        if (record) {
            intent?.removeExtra(EXTRA_RECORD)
            main.postDelayed({ if (!isFinishing && !isDestroyed && !mine && !busy) micTap() }, 450L)
        }
    }

    /** Tap na obvestilo opomnika odpre ta zapis. */
    private fun handleIntent(i: Intent?) {
        val id = i?.getLongExtra(EXTRA_NOTE, 0L) ?: 0L
        if (id == 0L) return
        i?.removeExtra(EXTRA_NOTE)
        val n = Notes.find(this, id) ?: return
        main.postDelayed({ if (!isFinishing && !isDestroyed) showDetail(n) }, 350L)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::fling.isInitialized) fling.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        if (!::root.isInitialized) return
        Dictation.addListener(onChange)
        renderList()
        NotesWidget.refresh(this) // "Danes" in "Jutri" na widgetu ostaneta tocna
        Account.prefetch(this)
    }

    override fun onPause() {
        if (::root.isInitialized) {
            Dictation.removeListener(onChange)
            // Narek, ki bi se koncal brez zaslona, zavrzemo.
            if (mine) {
                mine = false
                if (Dictation.state == Dictation.State.LISTENING) {
                    Dictation.capture = { _ -> }
                    Dictation.toggle(this)
                } else {
                    Dictation.capture = null
                }
                toIdle("Tapni in povej")
            }
        }
        super.onPause()
    }

    override fun onDestroy() {
        card?.dismiss()
        card = null
        Voice.cancel()
        super.onDestroy()
    }

    private fun openDiktat() {
        if (mine || busy) return
        startActivity(Intent(this, SettingsActivity::class.java).putExtra(EXTRA_FROM_HOME, true))
        overridePendingTransition(R.anim.in_right, R.anim.out_left)
    }

    // ---------------------------------------------------------------- narek

    private fun micTap() {
        if (busy) return
        if (mine) {
            if (Dictation.state == Dictation.State.LISTENING) Dictation.toggle(this)
            return
        }
        val need = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 && !askedNotif &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askedNotif = true
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (need.isNotEmpty()) {
            requestPermissions(need.toTypedArray(), 7)
            return
        }
        if (Dictation.state == Dictation.State.LISTENING || Dictation.state == Dictation.State.FINISHING) {
            Toast.makeText(this, "Počakaj, da se trenutni narek konča", Toast.LENGTH_SHORT).show()
            return
        }
        mine = true
        detail?.dismiss()
        closeCard()
        Voice.cancel()
        Dictation.capture = { raw -> gotRaw(raw) }
        orb.state = OrbView.LISTEN
        label.text = "Poslušam ... tapni za konec"
        label.setTextColor(teal)
        live.text = ""
        live.alpha = 1f
        live.visibility = View.VISIBLE
        sheet.hide()
        Dictation.toggle(this)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (code == 8) {
            val go = calPending
            calPending = null
            if (Cal.allowed(this)) go?.invoke()
            else showCard("Koledar", "Brez dostopa do koledarja tega ne morem", "Dovoli dostop do koledarja, ko te telefon vpraša, ali v Nastavitve, Aplikacije, foqs. diktat, Dovoljenja.", listOf(Btn("V redu", true) { closeCard() }))
            return
        }
        if (code != 7) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            micTap()
        } else {
            label.text = "Brez mikrofona ne morem poslušati"
        }
    }

    private fun toIdle(text: String) {
        orb.state = OrbView.IDLE
        label.text = text
        label.setTextColor(mut)
        live.visibility = View.INVISIBLE
        if (placed) sheet.settle(false)
    }

    private fun renderState() {
        if (!mine) return
        when (Dictation.state) {
            Dictation.State.LISTENING -> {
                orb.state = OrbView.LISTEN
                live.text = tail(Dictation.liveText)
            }
            Dictation.State.FINISHING -> {
                orb.state = OrbView.PROC
                label.text = "Urejam ..."
                label.setTextColor(mut)
                live.alpha = 0.45f
            }
            Dictation.State.ERROR -> {
                mine = false
                Dictation.capture = null
                toIdle(if (Dictation.message.isNotEmpty()) Dictation.message else "Ni šlo, poskusi znova")
            }
            else -> {}
        }
    }

    /** Surov prepis je tu: pomocnik odloci, ali je zapisek ali ukaz za koledar. */
    private fun gotRaw(raw: String) {
        if (!mine) return
        mine = false
        live.text = tail(raw)
        live.alpha = 0.45f
        // Odgovor na vprasanje pomocnika: zraven gre prvotni narek in vprasanje.
        val answer = askQuestion.isNotEmpty() && System.currentTimeMillis() - askAt < 5L * 60_000L
        val prevT = if (answer) askText else ""
        val prevQ = if (answer) askQuestion else ""
        clearAsk()
        runAssist(raw, "auto", prevT, prevQ)
    }

    private fun runAssist(raw: String, mode: String, prevT: String, prevQ: String) {
        busy = true
        orb.state = OrbView.PROC
        label.text = "Urejam ..."
        label.setTextColor(mut)
        val app = applicationContext
        Thread({
            val a: Account.Assist? = try { Account.assist(app, raw, mode, prevT, prevQ) } catch (_: Exception) { null }
            if (a == null || a.kind == "notes") {
                // Zapiski: kot prej. Brez povezave se narek shrani kot navaden zapisek, nic se ne izgubi.
                val notes = a?.notes
                val made = if (notes == null || notes.isEmpty()) listOf(Notes.fallback(raw)) else notes
                Notes.add(app, made)
                for (n in made) Reminders.schedule(app, n)
                main.post {
                    busy = false
                    if (!isFinishing && !isDestroyed) showSaved(made)
                }
                return@Thread
            }
            main.post {
                busy = false
                if (!isFinishing && !isDestroyed) {
                    toIdle("Tapni in povej")
                    handleCal(raw, prevT, a)
                }
            }
        }, "diktat-zapisek").start()
    }

    private fun showSaved(made: List<Note>) {
        fresh.clear()
        for (n in made) fresh.add(n.id)
        orb.state = OrbView.IDLE
        orb.burst()
        label.text = "Tapni in povej"
        label.setTextColor(mut)
        live.visibility = View.INVISIBLE
        renderList()
        scroll.scrollTo(0, 0)
        sheet.settle(true)
        main.postDelayed({ fresh.clear() }, 1600L)
    }

    // ---------------------------------------------------------------- pomocnik za koledar

    private class Btn(val label: String, val primary: Boolean, val onTap: () -> Unit)

    private fun say(t: String) = Voice.say(this, t)

    private fun clearAsk() {
        askText = ""
        askQuestion = ""
        askAt = 0L
    }

    /** Pomocnik nekaj vprasa. Odgovor je naslednji narek (gumb Odgovori ali tap na krog). */
    private fun ask(original: String, q: String) {
        askText = original
        askQuestion = q
        askAt = System.currentTimeMillis()
        label.text = "Tapni in odgovori"
        label.setTextColor(teal)
        showCard("Vprašanje", q, "", listOf(
            Btn("Prekliči", false) {
                clearAsk()
                closeCard()
                toIdle("Tapni in povej")
            },
            Btn("Odgovori", true) {
                closeCard()
                micTap()
            }
        ))
        say(q)
    }

    private fun handleCal(raw: String, prevT: String, a: Account.Assist) {
        val original = if (prevT.isNotEmpty()) prevT + "\n" + raw else raw
        if (a.kind == "unclear") {
            showCard("Koledar ali zapisek?", tail(raw), "Ne vem čisto, kaj želiš. Izberi in uredim.", listOf(
                Btn("Zapisek", false) {
                    closeCard()
                    runAssist(raw, "notes", "", "")
                },
                Btn("Koledar", true) {
                    closeCard()
                    runAssist(raw, "calendar", "", "")
                }
            ))
            say("Je to za koledar ali zapisek?")
            return
        }
        val cmd = a.cal ?: return
        if (a.question.isNotEmpty()) {
            ask(original, a.question)
            return
        }
        if (!Cal.allowed(this)) {
            calPending = { handleCal(raw, prevT, a) }
            requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR), 8)
            return
        }
        when (cmd.action) {
            "add" -> confirmAdd(cmd, original)
            "list" -> showAgenda(cmd)
            "move", "delete" -> findEvent(cmd, original)
        }
    }

    private fun nextDay(ms: Long): Long {
        val k = Calendar.getInstance()
        k.timeInMillis = ms
        k.add(Calendar.DAY_OF_MONTH, 1)
        return k.timeInMillis
    }

    private fun confirmAdd(cmd: Account.CalCmd, original: String) {
        val now = System.currentTimeMillis()
        val allDay = cmd.allDay
        if (!allDay && cmd.time.isEmpty()) {
            ask(original, "Ob kateri uri?")
            return
        }
        var day = if (cmd.date.isNotEmpty()) Cal.at(cmd.date, "") else 0L
        if (day == 0L) {
            day = Cal.startOfDay(now)
            if (!allDay && Cal.withTime(day, cmd.time) <= now) day = nextDay(day)
        }
        val begin = if (allDay) day else Cal.withTime(day, cmd.time)
        val end = if (allDay) nextDay(day) else begin + cmd.minutes * 60_000L
        val title = if (cmd.title.isNotEmpty()) cmd.title else "Dogodek"
        val where = if (cmd.location.isNotEmpty()) "\n" + cmd.location else ""
        showCard("Dodam v koledar?", title, Cal.spanText(begin, end, allDay) + where, listOf(
            Btn("Prekliči", false) { closeCard() },
            Btn("Dodaj", true) {
                closeCard()
                val app = applicationContext
                Thread({
                    val id = Cal.add(app, title, begin, end, allDay, cmd.location)
                    main.post {
                        if (isFinishing || isDestroyed) return@post
                        if (id == null) {
                            showCard("Ni šlo", title, "Na telefonu nisem našel koledarja, v katerega lahko pišem.", listOf(Btn("V redu", true) { closeCard() }))
                            return@post
                        }
                        orb.burst()
                        label.text = "Dodano v koledar"
                        label.setTextColor(teal)
                        main.postDelayed({ if (!mine && !busy && askQuestion.isEmpty()) toIdle("Tapni in povej") }, 4000L)
                        showCard("Dodano v koledar", title, Cal.spanText(begin, end, allDay) + where, listOf(
                            Btn("Razveljavi", false) {
                                closeCard()
                                Thread({ Cal.delete(app, id, false) }, "diktat-koledar").start()
                                Toast.makeText(this, "Razveljavljeno", Toast.LENGTH_SHORT).show()
                                toIdle("Tapni in povej")
                            },
                            Btn("V redu", true) { closeCard() }
                        ))
                        say("Dodano v koledar.")
                    }
                }, "diktat-koledar").start()
            }
        ))
        say("Dodam v koledar: " + title + ", " + Cal.spanSpoken(begin, allDay) + "?")
    }

    private fun showAgenda(cmd: Account.CalCmd) {
        val today = Cal.startOfDay(System.currentTimeMillis())
        val from = if (cmd.from.isNotEmpty()) Cal.at(cmd.from, "") else today
        var last = if (cmd.to.isNotEmpty()) Cal.at(cmd.to, "") else if (cmd.from.isNotEmpty()) from else nextDay(today)
        if (last < from) last = from
        val app = applicationContext
        Thread({
            val evs = Cal.between(app, from, nextDay(last))
            main.post {
                if (isFinishing || isDestroyed) return@post
                val one = last == from
                val head = if (one) Cal.dayText(from).replaceFirstChar { it.uppercase() }
                else Cal.dayText(from).replaceFirstChar { it.uppercase() } + " do " + Cal.dayText(last)
                val sb = StringBuilder()
                var lastDay = -1L
                for (e in evs) {
                    val d = Cal.startOfDay(e.begin)
                    if (!one && d != lastDay) {
                        if (sb.isNotEmpty()) sb.append("\n")
                        sb.append(Cal.dayText(e.begin).replaceFirstChar { it.uppercase() }).append("\n")
                        lastDay = d
                    }
                    sb.append(if (e.allDay) "ves dan" else Cal.clock(e.begin)).append("   ").append(e.title).append("\n")
                }
                val body = if (evs.isEmpty()) "V koledarju ni ničesar." else sb.toString().trimEnd()
                showCard(Cal.countText(evs.size), head, body, listOf(Btn("V redu", true) { closeCard() }))
                val period = if (one) Cal.daySpoken(from).replaceFirstChar { it.uppercase() } else "V tem obdobju"
                if (evs.isEmpty()) say("$period nimaš ničesar v koledarju.")
                else {
                    val parts = StringBuilder("$period imaš " + Cal.countText(evs.size) + ".")
                    for (e in evs.take(6)) {
                        parts.append(" ")
                        if (!one) parts.append(Cal.daySpoken(e.begin).replaceFirstChar { it.uppercase() }).append(", ")
                        parts.append(if (e.allDay) "ves dan" else "ob " + Cal.clockSpoken(e.begin)).append(": ").append(e.title).append(".")
                    }
                    say(parts.toString())
                }
            }
        }, "diktat-koledar").start()
    }

    private fun findEvent(cmd: Account.CalCmd, original: String) {
        val day = if (cmd.findDate.isNotEmpty()) Cal.at(cmd.findDate, "") else 0L
        val app = applicationContext
        Thread({
            val found = Cal.find(app, cmd.find, day)
            main.post {
                if (isFinishing || isDestroyed) return@post
                when {
                    found.isEmpty() -> {
                        val where = if (day > 0L) "Na ta dan (" + Cal.dayText(day) + ") ga ni." else "V naslednjih dveh mesecih ni dogodka s tem imenom."
                        showCard("Ne najdem", if (cmd.find.isNotEmpty()) cmd.find else "Dogodek", where, listOf(Btn("V redu", true) { closeCard() }))
                        say("Tega dogodka ne najdem.")
                    }
                    found.size == 1 -> confirmEvent(cmd, found[0], original)
                    else -> {
                        val rows = ArrayList<Pair<String, () -> Unit>>()
                        for (e in found.take(5)) {
                            val pick: () -> Unit = {
                                closeCard()
                                confirmEvent(cmd, e, original)
                            }
                            rows.add(Pair(e.title + "\n" + Cal.spanText(e.begin, e.end, e.allDay), pick))
                        }
                        showCard("Kateri?", "Našel sem več dogodkov", "Tapni pravega.", listOf(Btn("Prekliči", false) { closeCard() }), rows)
                        say("Našel sem več dogodkov. Kateri?")
                    }
                }
            }
        }, "diktat-koledar").start()
    }

    private fun confirmEvent(cmd: Account.CalCmd, e: Cal.Ev, original: String) {
        val app = applicationContext
        val was = Cal.spanText(e.begin, e.end, e.allDay)
        if (e.repeats) {
            showCard("Ponavljajoč dogodek", e.title,
                "Ponavljajočih dogodkov še ne premikam in ne brišem, ker bi se spremenila cela serija. To naredi v aplikaciji Koledar.",
                listOf(Btn("V redu", true) { closeCard() }))
            say("To je ponavljajoč dogodek. Tega še ne znam spremeniti.")
            return
        }
        if (cmd.action == "delete") {
            showCard("Izbrišem iz koledarja?", e.title, was, listOf(
                Btn("Prekliči", false) { closeCard() },
                Btn("Izbriši", true) {
                    closeCard()
                    Thread({
                        val ok = Cal.delete(app, e.id, false)
                        main.post {
                            if (isFinishing || isDestroyed) return@post
                            if (ok) {
                                showCard("Izbrisano", e.title, was, listOf(Btn("V redu", true) { closeCard() }))
                                say("Izbrisano.")
                            } else {
                                showCard("Ni šlo", e.title, "Tega dogodka ne morem izbrisati. Morda je v koledarju, kamor ne smem pisati.", listOf(Btn("V redu", true) { closeCard() }))
                            }
                        }
                    }, "diktat-koledar").start()
                }
            ))
            say("Izbrišem iz koledarja: " + e.title + ", " + Cal.spanSpoken(e.begin, e.allDay) + "?")
            return
        }
        // premik
        if (cmd.newDate.isEmpty() && cmd.newTime.isEmpty() && cmd.newMinutes <= 0) {
            ask(original, "Kam naj prestavim " + e.title + "?")
            return
        }
        var nb = e.begin
        if (cmd.newDate.isNotEmpty()) nb = Cal.withDate(nb, cmd.newDate)
        val allDay = e.allDay && cmd.newTime.isEmpty()
        if (cmd.newTime.isNotEmpty()) nb = Cal.withTime(nb, cmd.newTime)
        val dur = when {
            cmd.newMinutes > 0 -> cmd.newMinutes * 60_000L
            e.allDay && !allDay -> 60L * 60_000L
            else -> e.end - e.begin
        }
        val ne = if (allDay) nextDay(nb) else nb + dur
        val now = Cal.spanText(nb, ne, allDay)
        showCard("Premaknem?", e.title, "Zdaj: $was\nNovo: $now", listOf(
            Btn("Prekliči", false) { closeCard() },
            Btn("Premakni", true) {
                closeCard()
                Thread({
                    val ok = Cal.move(app, e, nb, ne, allDay)
                    main.post {
                        if (isFinishing || isDestroyed) return@post
                        if (!ok) {
                            showCard("Ni šlo", e.title, "Tega dogodka ne morem premakniti. Morda je v koledarju, kamor ne smem pisati.", listOf(Btn("V redu", true) { closeCard() }))
                            return@post
                        }
                        showCard("Premaknjeno", e.title, now, listOf(
                            Btn("Razveljavi", false) {
                                closeCard()
                                Thread({ Cal.move(app, e, e.begin, e.end, e.allDay) }, "diktat-koledar").start()
                                Toast.makeText(this, "Razveljavljeno", Toast.LENGTH_SHORT).show()
                            },
                            Btn("V redu", true) { closeCard() }
                        ))
                        say("Premaknjeno na " + Cal.spanSpoken(nb, allDay).removePrefix("v ") + ".")
                    }
                }, "diktat-koledar").start()
            }
        ))
        say("Premaknem " + e.title + " na " + Cal.spanSpoken(nb, allDay).removePrefix("v ") + "?")
    }

    private fun closeCard() {
        card?.dismiss()
        card = null
    }

    /**
     * Kartica pomocnika spodaj: kaj je razumel, in gumbi. kicker je mala turkizna vrstica nad naslovom.
     * rows: izbira med vec dogodki (tap izbere).
     */
    private fun showCard(kicker: String, title: String, body: String, buttons: List<Btn>,
                         rows: List<Pair<String, () -> Unit>> = emptyList()) {
        closeCard()
        detail?.dismiss()
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val r = dp(26f).toFloat()
        val p = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xFF201C1D.toInt())
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(dp(1f), 0x33FFFFFF)
            }
            setPadding(dp(22f), dp(22f), dp(22f), dp(24f))
        }
        p.addView(txt(kicker, 13f, teal, true))
        p.addView(txt(title, 21f, Color.WHITE, true), top(6f))
        if (body.isNotEmpty()) p.addView(txt(body, 15.5f, 0xFFE4E0E1.toInt(), false), top(10f))
        for (row in rows) {
            val t = txt(row.first, 15f, Color.WHITE, false).apply {
                background = round(0x14FFFFFF, 14f)
                setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                setOnClickListener { row.second() }
            }
            p.addView(t, top(8f))
        }
        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((i, b) in buttons.withIndex()) {
            line.addView(pill(b.label, b.primary) { b.onTap() },
                LinearLayout.LayoutParams(0, dp(50f), 1f).apply { if (i > 0) leftMargin = dp(8f) })
        }
        p.addView(line, top(20f))
        val sv = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(p)
        }
        d.setContentView(sv)
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.BOTTOM)
            w.attributes.windowAnimations = android.R.style.Animation_InputMethod
        }
        d.setOnDismissListener { if (card === d) card = null }
        card = d
        d.show()
    }

    // ---------------------------------------------------------------- seznam

    private fun renderList() {
        val all = Notes.all(this)
        var open = 0
        for (n in all) if (!n.done && n.type != Notes.NOTE) open++
        count.text = open.toString() + " odprt" + when (open) {
            1 -> "o"
            2 -> "i"
            3, 4 -> "a"
            else -> "ih"
        }
        list.removeAllViews()
        if (all.isEmpty()) {
            list.addView(txt("Tukaj še ni nič. Tapni gumb in povej.", 14f, dim, false).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(18f), 0, 0)
            })
            return
        }
        val openL = all.filter { !it.done }
        val doneL = all.filter { it.done }.sortedByDescending { it.doneAt }
        if (openL.isEmpty()) {
            list.addView(txt("Vse je narejeno. Tapni gumb in povej, kaj je naslednje.", 14f, dim, false).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(18f), 0, dp(10f))
            })
        }
        var i = 0
        for (n in openL) {
            val row = rowView(n)
            list.addView(row)
            if (fresh.contains(n.id)) {
                row.alpha = 0f
                row.translationY = dp(22f).toFloat()
                row.animate().alpha(1f).translationY(0f).setStartDelay(120L + i * 110L).setDuration(600)
                    .setInterpolator(DecelerateInterpolator(2f)).start()
                i++
            }
        }
        if (doneL.isEmpty()) return
        // Opravljeno: zlozen razdelek na dnu. Tap ga razpre. Po 3 dneh se zapisi izbrisejo sami.
        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(14f), dp(12f), dp(10f))
            setOnClickListener {
                showDone = !showDone
                renderList()
            }
        }
        headRow.addView(txt("Opravljeno (" + doneL.size + ")", 13.5f, mut, true), LinearLayout.LayoutParams(0, -2, 1f))
        headRow.addView(txt(if (showDone) "Skrij" else "Pokaži", 13f, teal, true))
        list.addView(View(this).apply { setBackgroundColor(0x14FFFFFF) },
            LinearLayout.LayoutParams(-1, dp(1f)).apply { topMargin = dp(8f) })
        list.addView(headRow)
        if (!showDone) return
        list.addView(txt("Izbrišejo se sami po 3 dneh. Tap na kljukico zapis vrne.", 12.5f, dim, false).apply {
            setPadding(dp(12f), 0, dp(12f), dp(4f))
        })
        for (n in doneL) list.addView(rowView(n))
    }

    /** Kljukica: krogec se napolni, naslov se precrta, vrstica odleti in se zapre. */
    private fun completeRow(n: Note, row: View, ck: CheckView, title: TextView) {
        ck.isClickable = false
        row.isClickable = false
        Notes.setDone(n, true)
        Notes.save(this)
        Reminders.schedule(this, n)
        Reminders.cancel(this, n.id)
        ck.playDone()
        title.setTextColor(dim)
        title.paintFlags = title.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        main.postDelayed({
            if (!isFinishing && !isDestroyed && row.parent != null) {
                row.animate().alpha(0f).translationX(dp(40f).toFloat()).setDuration(240)
                    .setInterpolator(DecelerateInterpolator(1.5f))
                    .withEndAction {
                        val va = android.animation.ValueAnimator.ofInt(row.height, 0)
                        va.duration = 200
                        va.addUpdateListener { a ->
                            val lp = row.layoutParams
                            if (lp != null) {
                                lp.height = a.animatedValue as Int
                                row.layoutParams = lp
                            }
                        }
                        va.start()
                        // seznam na novo, ko se vrstica zapre (casovnik, da ne visi na animaciji)
                        main.postDelayed({ if (!isFinishing && !isDestroyed) renderList() }, 230)
                    }.start()
            }
        }, 480)
    }

    private fun rowView(n: Note): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
            setOnClickListener { showDetail(n) }
        }
        val ck = CheckView(this, n.type == Notes.NOTE, n.done)
        row.addView(ck, LinearLayout.LayoutParams(dp(26f), dp(26f)))
        val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = txt(n.title, 15.5f, if (n.done) dim else if (fresh.contains(n.id)) teal else Color.WHITE, true)
        if (n.type != Notes.NOTE) {
            ck.setOnClickListener {
                if (n.done) {
                    // vrni med odprte
                    Notes.setDone(n, false)
                    Notes.save(this)
                    Reminders.schedule(this, n)
                    renderList()
                } else {
                    completeRow(n, row, ck, title)
                }
            }
        }
        if (n.done) title.paintFlags = title.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        tx.addView(title)
        tx.addView(txt(Notes.typeLabel(n), 12.5f, mut, false))
        row.addView(tx, LinearLayout.LayoutParams(0, -2, 1f).apply {
            leftMargin = dp(13f)
            rightMargin = dp(10f)
        })
        val w = Notes.whenText(n)
        if (w.isNotEmpty()) {
            row.addView(txt(w, 12.5f, if (n.done) dim else teal, true).apply {
                gravity = Gravity.CENTER
                background = round(if (n.done) 0x0FFFFFFF else 0x2446BEC5, 999f)
                setPadding(dp(10f), 0, dp(10f), 0)
            }, LinearLayout.LayoutParams(-2, dp(28f)))
        }
        return row
    }

    // ---------------------------------------------------------------- podrobnosti zapisa

    private fun showDetail(n: Note) {
        detail?.dismiss()
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val r = dp(26f).toFloat()
        val p = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xFF201C1D.toInt())
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(dp(1f), 0x33FFFFFF)
            }
            setPadding(dp(22f), dp(22f), dp(22f), dp(24f))
        }
        p.addView(txt(Notes.typeLabel(n), 13f, teal, true))
        p.addView(txt(n.title, 21f, Color.WHITE, true), top(6f))

        if (n.type != Notes.NOTE) {
            val w = Notes.whenText(n)
            val whenBtn = txt(if (w.isEmpty()) "Dodaj datum in uro" else if (n.hasTime) w else "$w, dodaj uro", 13.5f, teal, true).apply {
                gravity = Gravity.CENTER
                background = round(0x2446BEC5, 999f)
                setPadding(dp(13f), 0, dp(13f), 0)
                setOnClickListener { pickWhen(n) }
            }
            p.addView(whenBtn, LinearLayout.LayoutParams(-2, dp(34f)).apply { topMargin = dp(12f) })
        }

        val hasLengths = n.s.isNotEmpty() && n.d.isNotEmpty()
        val body = txt("", 15.5f, 0xFFE4E0E1.toInt(), false).apply { setTextIsSelectable(true) }
        if (hasLengths) {
            val keys = arrayOf("k", "s", "d")
            val names = arrayOf("Kratko", "Srednje", "Dolgo")
            val seg = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                background = round(0x4D000000, 13f)
                setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
            }
            val tabs = ArrayList<TextView>()
            var cur = Prefs.noteLen(this)
            val paint = {
                for (j in tabs.indices) {
                    val on = keys[j] == cur
                    tabs[j].background = round(if (on) 0x1FFFFFFF else 0x00000000, 10f)
                    tabs[j].setTextColor(if (on) Color.WHITE else mut)
                }
                body.text = when (cur) {
                    "k" -> if (n.k.isNotEmpty()) n.k else n.s
                    "d" -> n.d
                    else -> n.s
                }
            }
            for (j in keys.indices) {
                val t = txt(names[j], 13f, mut, true).apply { gravity = Gravity.CENTER }
                val key = keys[j]
                t.setOnClickListener {
                    cur = key
                    paint()
                }
                tabs.add(t)
                seg.addView(t, LinearLayout.LayoutParams(0, dp(36f), 1f))
            }
            p.addView(seg, top(14f))
            paint()
            p.addView(body, top(14f))
        } else if (n.k.isNotEmpty()) {
            body.text = n.k
            p.addView(body, top(14f))
        }

        p.addView(View(this).apply { setBackgroundColor(0x14FFFFFF) },
            LinearLayout.LayoutParams(-1, dp(1f)).apply { topMargin = dp(16f) })
        p.addView(txt("Izvirni narek", 12.5f, mut, true), top(12f))
        p.addView(txt(n.raw, 13.5f, dim, false).apply { setTextIsSelectable(true) }, top(3f))

        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(pill("Izbriši", false) {
            Reminders.cancel(this, n.id)
            Notes.remove(this, n.id)
            d.dismiss()
            renderList()
        }, LinearLayout.LayoutParams(0, dp(50f), 1f))
        val right = if (n.type == Notes.NOTE) pill("Zapri", true) { d.dismiss() }
        else pill(if (n.done) "Vrni med odprte" else "Opravljeno", true) {
            Notes.setDone(n, !n.done)
            Notes.save(this)
            Reminders.schedule(this, n)
            if (n.done) Reminders.cancel(this, n.id)
            d.dismiss()
            renderList()
        }
        btns.addView(right, LinearLayout.LayoutParams(0, dp(50f), 1f).apply { leftMargin = dp(8f) })
        p.addView(btns, top(20f))

        val sv = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(p)
        }
        d.setContentView(sv)
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.BOTTOM)
            w.attributes.windowAnimations = android.R.style.Animation_InputMethod
        }
        detail = d
        d.show()
    }

    /** Izbira datuma in ure. Opravilo z uro postane opomnik. */
    private fun pickWhen(n: Note) {
        val c = Calendar.getInstance()
        if (n.at > 0L) c.timeInMillis = n.at
        else {
            c.set(Calendar.HOUR_OF_DAY, Prefs.noteHour(this))
            c.set(Calendar.MINUTE, 0)
        }
        DatePickerDialog(this, { _, y, m, day ->
            TimePickerDialog(this, { _, h, min ->
                val out = Calendar.getInstance()
                out.set(y, m, day, h, min, 0)
                out.set(Calendar.MILLISECOND, 0)
                n.at = out.timeInMillis
                n.hasTime = true
                n.type = Notes.REM
                Notes.setDone(n, false)
                Notes.save(this)
                Reminders.schedule(this, n)
                renderList()
                if (!isFinishing && !isDestroyed) showDetail(n)
            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), true).show()
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }

    // ---------------------------------------------------------------- drobni gradniki

    /** Zadnji del besedila, ki se gre v stiri vrstice (od meje med besedami naprej). */
    private fun tail(s: String): String {
        val t = s.trim()
        if (t.length <= 130) return t
        val cut = t.substring(t.length - 130)
        val sp = cut.indexOf(' ')
        return "... " + (if (sp in 0..30) cut.substring(sp + 1) else cut)
    }

    private fun today(): String {
        val c = Calendar.getInstance()
        val days = arrayOf("Nedelja", "Ponedeljek", "Torek", "Sreda", "Četrtek", "Petek", "Sobota")
        val months = arrayOf("januar", "februar", "marec", "april", "maj", "junij", "julij", "avgust",
            "september", "oktober", "november", "december")
        return days[c.get(Calendar.DAY_OF_WEEK) - 1] + ", " + c.get(Calendar.DAY_OF_MONTH) + ". " + months[c.get(Calendar.MONTH)]
    }

    private fun rise(v: View, delay: Long) {
        v.alpha = 0f
        v.translationY = dp(8f).toFloat()
        v.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(700)
            .setInterpolator(DecelerateInterpolator(2f)).start()
    }

    private fun top(v: Float): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(v) }

    private fun round(color: Int, radiusDp: Float): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun txt(s: String, size: Float, color: Int, bold: Boolean): TextView = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        setLineSpacing(0f, 1.25f)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun pill(label: String, primary: Boolean, onTap: () -> Unit): TextView =
        txt(label, 14.5f, if (primary) ink else Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = round(if (primary) teal else 0x14FFFFFF, 15f)
            setOnClickListener { onTap() }
        }
}

/**
 * Sij v ozadju glavnega zaslona: turkizen za gumbom (diha z glasom) in vijolicen spodaj levo.
 * Risan je cez cel zaslon, zato ni odrezan na okvir gumba.
 */
class AuraView(ctx: Context, private val orb: OrbView) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val tealR = 270f * d
    private val violetR = 210f * d
    private val teal = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = android.graphics.RadialGradient(
            0f, 0f, tealR,
            intArrayOf(0x8C46BEC5.toInt(), 0x3346BEC5, 0x0046BEC5), floatArrayOf(0f, 0.45f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
    }
    private val violet = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = android.graphics.RadialGradient(
            0f, 0f, violetR,
            intArrayOf(0x52566EDC, 0x00566EDC), floatArrayOf(0f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
    }
    private val a = IntArray(2)
    private val b = IntArray(2)

    override fun onDraw(c: Canvas) {
        // vijolicen sij spodaj levo
        c.save()
        c.translate(width * 0.2f, height * 0.78f)
        c.drawCircle(0f, 0f, violetR, violet)
        c.restore()

        // turkizen sij tocno za gumbom
        orb.getLocationInWindow(a)
        getLocationInWindow(b)
        val cx = a[0] - b[0] + orb.width / 2f
        val cy = a[1] - b[1] + orb.height / 2f
        val lvl = orb.level
        val s = 0.82f + lvl * 0.3f
        c.save()
        c.translate(cx, cy)
        c.scale(s, s)
        teal.alpha = (255 * (0.6f + lvl * 0.4f)).toInt().coerceIn(0, 255)
        c.drawCircle(0f, 0f, tealR, teal)
        c.restore()

        postInvalidateOnAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) invalidate()
    }
}

/** Krogec za kljukico (opravila in opomniki) ali ploscica s crticami (zapisek). */
class CheckView(ctx: Context, private val note: Boolean, private var done: Boolean) : View(ctx) {
    private var prog = 1f

    /** Kljukica se napolni z rahlim odbojem (0,3 s). */
    fun playDone() {
        done = true
        prog = 0f
        val va = android.animation.ValueAnimator.ofFloat(0f, 1f)
        va.duration = 300
        va.interpolator = android.view.animation.OvershootInterpolator(2.2f)
        va.addUpdateListener { a ->
            prog = a.animatedValue as Float
            invalidate()
        }
        va.start()
    }

    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val path = Path()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        if (note) {
            p.style = Paint.Style.FILL
            p.color = 0x14FFFFFF
            r.set(0f, 0f, w, h)
            c.drawRoundRect(r, 9f * d, 9f * d, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.7f * d
            p.color = 0xFFA39C9D.toInt()
            c.drawLine(cx - 5f * d, cy - 4f * d, cx + 5f * d, cy - 4f * d, p)
            c.drawLine(cx - 5f * d, cy, cx + 5f * d, cy, p)
            c.drawLine(cx - 5f * d, cy + 4f * d, cx + 1f * d, cy + 4f * d, p)
            return
        }
        val rad = minOf(cx, cy) - 1f * d
        if (done) {
            val k = prog.coerceIn(0f, 1.25f)
            if (k < 1f) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.6f * d
                p.color = 0x3DFFFFFF
                c.drawCircle(cx, cy, rad, p)
            }
            c.save()
            c.scale(k, k, cx, cy)
            p.style = Paint.Style.FILL
            p.color = 0xFF46BEC5.toInt()
            c.drawCircle(cx, cy, rad, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 2f * d
            p.color = 0xFF0B2B2D.toInt()
            path.reset()
            path.moveTo(cx - 4.5f * d, cy + 0.3f * d)
            path.lineTo(cx - 1.3f * d, cy + 3.4f * d)
            path.lineTo(cx + 4.8f * d, cy - 3.2f * d)
            c.drawPath(path, p)
            c.restore()
        } else {
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.6f * d
            p.color = 0x3DFFFFFF
            c.drawCircle(cx, cy, rad, p)
        }
    }
}

/**
 * Zavihek z zapiski. Zaprt kaze glavo in prva dva zapisa, s potegom gor se odpre, s potegom dol zapre.
 * Tap na glavo ga preklopi. Ko je odprt, se seznam v njem drsa normalno.
 */
class SheetLayout(ctx: Context) : LinearLayout(ctx) {
    var open = false
    var peek = 0
    var header: View? = null
    var dragging = false
        private set

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val dens = resources.displayMetrics.density
    private var downY = 0f
    private var startT = 0f
    private var inHeader = false
    private var vt: VelocityTracker? = null

    private fun closedY(): Float = (height - peek).toFloat().coerceAtLeast(0f)

    fun settle(o: Boolean, smooth: Boolean = true) {
        open = o
        moveTo(if (o) 0f else closedY(), smooth)
    }

    fun hide() {
        open = false
        moveTo(height.toFloat(), true)
    }

    private fun moveTo(y: Float, smooth: Boolean) {
        animate().cancel()
        if (smooth) animate().translationY(y).setDuration(480).setInterpolator(DecelerateInterpolator(2.2f)).start()
        else translationY = y
    }

    private fun begin(e: MotionEvent) {
        downY = e.rawY
        startT = translationY
        dragging = false
        inHeader = e.y < (header?.height ?: 0)
        vt?.recycle()
        vt = VelocityTracker.obtain()
    }

    private fun canDrag(): Boolean = !open || inHeader

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(e)
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(e.rawY - downY) > slop && canDrag()) {
                    dragging = true
                    animate().cancel()
                    startT = translationY
                    downY = e.rawY
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                begin(e)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                if (!dragging && abs(e.rawY - downY) > slop && canDrag()) {
                    dragging = true
                    animate().cancel()
                    startT = translationY
                    downY = e.rawY
                }
                if (dragging) {
                    translationY = (startT + e.rawY - downY).coerceIn(-12f * dens, closedY() + 24f * dens)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val t = vt
                var v = 0f
                if (t != null) {
                    t.addMovement(e)
                    t.computeCurrentVelocity(1000)
                    v = t.yVelocity
                    t.recycle()
                    vt = null
                }
                if (dragging) {
                    dragging = false
                    settle(v < -900f || (v <= 900f && translationY < closedY() / 2f))
                } else if (e.actionMasked == MotionEvent.ACTION_UP && inHeader) {
                    settle(!open)
                }
                return true
            }
        }
        return super.onTouchEvent(e)
    }
}
