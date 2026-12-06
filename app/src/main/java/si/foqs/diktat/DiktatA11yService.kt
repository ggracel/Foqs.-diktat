package si.foqs.diktat

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Storitev za dostopnost. Dela samo dvoje:
 * 1. vpise prepisan tekst v polje, kjer je kurzor,
 * 2. pokaze kapsulo in plavajoc mikrofon nad drugimi aplikacijami.
 */
class DiktatA11yService : AccessibilityService() {

    companion object {
        @Volatile var instance: DiktatA11yService? = null
        private var crashLogInstalled = false

        private val clipHandler = Handler(Looper.getMainLooper())

        fun copy(c: Context, text: String) {
            try {
                val cm = c.getSystemService(ClipboardManager::class.java)
                cm.setPrimaryClip(ClipData.newPlainText("foqs. diktat", text))
            } catch (_: Exception) {
            }
        }

        /** Pocisti odlozisce cez dobro sekundo, ko je lepljenje ze koncano. */
        fun clearClipSoon(c: Context) {
            val app = c.applicationContext
            clipHandler.postDelayed({
                try {
                    app.getSystemService(ClipboardManager::class.java).clearPrimaryClip()
                } catch (_: Exception) {
                }
            }, 1200)
        }
    }

    private var overlay: Overlay? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        installCrashLog()
        Diag.log("storitev povezana")
        overlay = Overlay(this).also { it.attach() }
        try {
            val f = android.content.IntentFilter()
            f.addAction(Intent.ACTION_SCREEN_ON)
            f.addAction(Intent.ACTION_USER_PRESENT)
            registerReceiver(screenOn, f)
        } catch (_: Exception) {
        }
        // Storitev se je ravno zagnala (tudi po posodobitvi): polje je lahko ze izbrano.
        wake("zagon")
        Account.prefetch(this)
    }

    private fun installCrashLog() {
        if (crashLogInstalled) return
        crashLogInstalled = true
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        val app = applicationContext
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { Diag.crash(app, e) } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
    }

    // ---------------------------------------------------------------- kdaj pokazati mikrofon
    //
    // Pravilo: mikrofon je na zaslonu, ce drzi VSAJ ENO od trojega:
    //   1. sistem nam je javil, da se je zacel vnos v polje za tekst (DiktatInput, Android 13+),
    //   2. v oknu v ospredju je izbrano polje, v katero se da pisati (pogledamo sami),
    //   3. odprta je tipkovnica.
    // Skrije se sele, ko dvakrat zapored ne drzi nic od tega.
    //
    // Vsa vprasanja sistemu (seznam oken, izbrano polje) tecejo na LOCENI niti. Prej so tekla na glavni:
    // ko se odpira tipkovnica, sistem z odgovorom rad zamudi, glavna nit je takrat stala in mikrofon se
    // ni mogel narisati ravno v trenutku, ko bi se moral.
    private val watchThread = HandlerThread("diktat-watch").apply { start() }
    private val watch = Handler(watchThread.looper)
    private val power by lazy { getSystemService(PowerManager::class.java) }

    @Volatile private var imeInput = false     // signal 1
    @Volatile private var focusOn = false      // signal 2 (po zakasnitvi)
    @Volatile private var kbSeen = false       // signal 3 (po zakasnitvi)
    @Volatile private var burstUntil = 0L
    @Volatile private var lastKick = 0L
    private val scanLock = Any()
    private var scanning = false

    @Volatile private var events = 0
    @Volatile private var lastPkg = ""
    private var lastNote = 0L

    /** Za dnevnik: vrste oken na zaslonu in kaj je trenutno izbrano. Brez besedila. */
    private fun describeScreen(): String {
        val sb = StringBuilder("okna=")
        try {
            for (w in windows) sb.append(w.type).append(if (w.isFocused) "*" else "").append(' ')
        } catch (e: Exception) {
            sb.append("napaka ")
        }
        try {
            val n = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (n == null) sb.append("fokus=ni")
            else sb.append("fokus=").append(n.className).append(" urejanje=").append(n.isEditable)
                .append(" app=").append(n.packageName)
        } catch (e: Exception) {
            sb.append("fokus=napaka")
        }
        return sb.toString()
    }

    /** Ko se zaslon prizge ali odklene, pregled spet stece. */
    private val screenOn = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            wake("zaslon")
        }
    }

    private var kbMiss = 0
    private var focusMiss = 0
    private var shownKb = -2
    private var shownInput: Boolean? = null

    private val scan = object : Runnable {
        override fun run() {
            val t0 = SystemClock.uptimeMillis()
            val top = keyboardTop(true)
            val focus = try { hasInput() } catch (_: Exception) { false }
            val took = SystemClock.uptimeMillis() - t0
            if (took > 400) Diag.log("pogled je trajal $took ms")
            main.post { applyScan(top, focus) }

            val now = SystemClock.uptimeMillis()
            val burst = now < burstUntil
            val active = top >= 0 || focus || imeInput || kbSeen || focusOn
            val awake = try { power?.isInteractive != false } catch (_: Exception) { true }

            // Dnevnik za lastnika: ali dogodki sploh prihajajo in kaj vidimo, ko mikrofona ni.
            if (now - lastNote > 30_000L) {
                lastNote = now
                val ev = events
                events = 0
                if (ev > 0 || !active) {
                    Diag.log("zadnjih 30 s: dogodkov=" + ev + " zadnji=" + lastPkg +
                        (if (active) "" else " | prazno: " + describeScreen()))
                }
                Diag.maybeSend(applicationContext)
            }

            synchronized(scanLock) {
                if (awake) {
                    // Hitro po dogodku, zmerno, dokler je mikrofon na zaslonu, sicer pocasen stalni pregled.
                    // Stalni pregled je varovalka: tudi ce sistem dogodka ali signala o vnosu ne poslje,
                    // mikrofon pride najkasneje v dobri sekundi.
                    watch.postDelayed(this, if (burst) 200L else if (active) 450L else 1200L)
                } else {
                    scanning = false
                }
            }
        }
    }

    /** Nekaj se je zgodilo (dogodek, signal sistema): poglej zdaj in se nekaj casa glej pogosteje. */
    private fun wake(why: String) {
        val now = SystemClock.uptimeMillis()
        burstUntil = now + 2500L
        synchronized(scanLock) {
            if (!scanning) {
                scanning = true
                lastKick = now
                // dogodkov je prevec, da bi vsakega belezili: zapisemo samo zagon in signale sistema
                if (!why.startsWith("dogodek")) Diag.log("zbujen: $why")
                watch.postDelayed(scan, 40)
            } else if (now - lastKick > 300L) {
                // Ze gledamo: naslednji pogled prestavimo na takoj, a najvec enkrat na 0,3 s,
                // da ga aplikacije, ki posiljajo dogodke brez prestanka, ne odlagajo v nedogled.
                lastKick = now
                watch.removeCallbacks(scan)
                watch.postDelayed(scan, 40)
            }
        }
    }

    /** Na glavni niti: rezultat pogleda pretvori v prikaz. */
    private fun applyScan(top: Int, focus: Boolean) {
        if (top >= 0) {
            kbMiss = 0
            kbSeen = true
        } else if (++kbMiss >= 2) {
            kbSeen = false
        }
        if (focus) {
            focusMiss = 0
            focusOn = true
        } else if (++focusMiss >= 2) {
            focusOn = false
        }
        val kb = if (kbSeen) (if (top >= 0) top else shownKb.coerceAtLeast(0)) else -1
        val input = imeInput || focusOn
        if (kb != shownKb || input != shownInput) {
            Diag.log("stanje: tipkovnica=" + kb + " poljeSistem=" + imeInput + " poljePogled=" + focusOn)
            shownKb = kb
            shownInput = input
        }
        overlay?.setKeyboard(kb)
        overlay?.setInput(input)
    }

    /** Android 13+: sistem poklice to enkrat in nam potem javlja zacetek in konec vnosa. */
    override fun onCreateInputMethod(): InputMethod = DiktatInput(this) { on, info ->
        main.post {
            Diag.log("sistem: vnos " + (if (on) "ZACETEK " else "konec ") + info)
            if (on) {
                main.removeCallbacks(imeOff)
                imeInput = true
                // Ne cakamo na pogled: sistem je povedal, da je kurzor v polju, mikrofon gre takoj gor.
                overlay?.setInput(true)
            } else if (imeInput && !main.hasCallbacks(imeOff)) {
                // Izklop zakasnimo: ob posiljanju sporocila sistem vnos konca in takoj spet zacne.
                main.postDelayed(imeOff, 450)
            }
            wake("vnos")
        }
    }

    private val imeOff = Runnable {
        imeInput = false
        wake("konec vnosa")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Vsebine dogodka ne beremo. Sluzi samo kot znak, da se je na zaslonu nekaj premaknilo
        // (novo okno, tap v polje), zato je cas, da pogledamo, ali je tipkovnica odprta.
        val t = event?.eventType ?: return
        events++
        val pkg = event.packageName
        if (pkg != null) lastPkg = pkg.toString()
        if (t == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
            t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            t == AccessibilityEvent.TYPE_VIEW_FOCUSED ||
            t == AccessibilityEvent.TYPE_VIEW_CLICKED ||
            t == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED
        ) {
            wake("dogodek $t")
        }
    }

    /** Zgornji rob tipkovnice v pikslih. -1 pomeni, da tipkovnica ni odprta. */
    fun keyboardTop(fresh: Boolean = false): Int {
        if (fresh && Build.VERSION.SDK_INT >= 33) {
            // svez seznam oken namesto morda zastarelega iz predpomnilnika
            try { clearCache() } catch (_: Exception) {}
        }
        try {
            val r = Rect()
            for (w in windows) {
                if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                    w.getBoundsInScreen(r)
                    // okno brez visine pomeni skrito tipkovnico
                    if (r.height() <= 0) continue
                    return maxOf(0, r.top)
                }
            }
        } catch (_: Exception) {
        }
        return -1
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        try { watchThread.quitSafely() } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        Diag.log("storitev odklopljena")
        try { unregisterReceiver(screenOn) } catch (_: Exception) {}
        main.removeCallbacks(imeOff)
        watch.removeCallbacksAndMessages(null)
        synchronized(scanLock) { scanning = false }
        imeInput = false
        focusOn = false
        kbSeen = false
        overlay?.detach()
        overlay = null
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    fun refreshBubble() {
        main.post { overlay?.refreshBubble() }
    }

    /** Ali je trenutno kurzor v kaksnem polju za tekst. */
    fun hasInput(): Boolean = findInput() != null

    /** Ali je uporabnik na domacem zaslonu (tap na ikono tam odpre nastavitve). */
    fun onHomeScreen(): Boolean {
        return try {
            val home = packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_DEFAULT_ONLY
            )?.activityInfo?.packageName
            val cur = rootInActiveWindow?.packageName?.toString()
            home != null && cur != null && home == cur
        } catch (_: Exception) {
            false
        }
    }

    private fun findInput(): AccessibilityNodeInfo? {
        var n: AccessibilityNodeInfo? = null
        try {
            n = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        } catch (_: Exception) {
        }
        if (n == null) {
            try {
                n = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            } catch (_: Exception) {
            }
        }
        if (n == null) return null
        // Nekatere aplikacije polja ne oznacijo kot urejevalnega: takrat velja ime razreda.
        if (!n.isEditable && n.className?.toString()?.contains("EditText") != true) return null
        // Svojega testnega polja ne izlocamo, tujih oken pa tudi ne: vpisemo tja, kjer je kurzor.
        return n
    }

    /**
     * Vpise tekst pri kurzorju. Najprej poskusi prilepiti (deluje v najvec aplikacijah),
     * ce to ne gre, nastavi tekst polja neposredno.
     * smartSpace: ce pred kurzorjem ze stoji beseda, doda presledek.
     */
    fun insert(text: String, smartSpace: Boolean): Boolean {
        val node = findInput() ?: return false

        var cur = ""
        var start = -1
        var end = -1
        try {
            cur = if (node.isShowingHintText) "" else (node.text?.toString() ?: "")
            start = node.textSelectionStart
            end = node.textSelectionEnd
        } catch (_: Exception) {
        }
        if (start < 0 || start > cur.length) start = cur.length
        if (end < start || end > cur.length) end = start

        var toInsert = text
        if (smartSpace && start > 0 && start <= cur.length) {
            val before = cur[start - 1]
            if (!before.isWhitespace() && !text.startsWith(" ")) toInsert = " $text"
        }

        copy(this, toInsert)
        var ok = false
        try {
            ok = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } catch (_: Exception) {
        }

        if (!ok) {
            try {
                val nt = cur.substring(0, start) + toInsert + cur.substring(end)
                val b = Bundle()
                b.putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, nt
                )
                ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
                if (ok) {
                    val pos = start + toInsert.length
                    val sb = Bundle()
                    sb.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, pos)
                    sb.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, pos)
                    node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sb)
                }
            } catch (_: Exception) {
            }
        }
        return ok
    }
}
