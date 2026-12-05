package si.foqs.diktat

import android.content.Context
import android.os.Build
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Dnevnik mikrofona. Belezi samo dogodke prikaza: kdaj je sistem javil polje za tekst, kdaj smo videli
 * tipkovnico, kdaj se je mikrofon pokazal ali skril, in morebitno sesutje. Besedila nikoli.
 * Zadnjih nekaj sto vrstic je v pomnilniku. Lastniku aplikacije se obcasno poslje na nas streznik,
 * da se da napako poiskati brez ugibanja. Ostalim uporabnikom se ne posilja nic.
 */
object Diag {
    private const val MAX = 400
    private val buf = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private var dirty = false
    @Volatile private var lastSent = 0L
    @Volatile private var sending = false

    @Synchronized
    fun log(s: String) {
        buf.addLast(fmt.format(Date()) + " " + s)
        while (buf.size > MAX) buf.removeFirst()
        dirty = true
    }

    /** Vrne dnevnik, ce je v njem kaj novega od zadnjega posiljanja, sicer null. */
    @Synchronized
    private fun takeIfDirty(): String? {
        if (!dirty) return null
        dirty = false
        return buf.joinToString("\n")
    }

    private fun sp(c: Context) = c.getSharedPreferences("diag", Context.MODE_PRIVATE)

    /** Sesutje zapisemo na disk, ker pomnilnik z njim izgine. Poslje se ob naslednjem zagonu. */
    fun crash(c: Context, e: Throwable) {
        try {
            val sb = StringBuilder()
            sb.append(fmt.format(Date())).append(" ").append(e.toString()).append("\n")
            var n = 0
            for (el in e.stackTrace) {
                sb.append("  at ").append(el.toString()).append("\n")
                if (++n >= 14) break
            }
            val cause = e.cause
            if (cause != null) sb.append("cause: ").append(cause.toString()).append("\n")
            val old = sp(c).getString("crash", "") ?: ""
            sp(c).edit().putString("crash", (sb.toString() + old).take(6000)).commit()
        } catch (_: Exception) {
        }
    }

    /** Lastnik: poslje dnevnik na streznik, najvec enkrat na 90 sekund in samo, ce je kaj novega. */
    fun maybeSend(c: Context) {
        val app = c.applicationContext
        if (!Account.isAdminCached(app) || !Account.loggedIn(app)) return
        val now = SystemClock.elapsedRealtime()
        if (sending || (lastSent != 0L && now - lastSent < 90_000L)) return
        val body = takeIfDirty() ?: return
        sending = true
        lastSent = now
        Thread({
            try {
                val crash = sp(app).getString("crash", "") ?: ""
                val head = "build " + Updater.currentBuild(app) + " | Android " + Build.VERSION.SDK_INT +
                    " | " + Build.MANUFACTURER + " " + Build.MODEL +
                    " | mikrofon=" + Prefs.bubble(app) + " samoObPisanju=" + Prefs.bubbleKb(app) +
                    " polozaj=" + Prefs.bubbleX(app) + "," + Prefs.bubbleY(app) +
                    " zadnjaTipkovnica=" + Prefs.lastKb(app)
                val text = head + "\n" + (if (crash.isNotEmpty()) "SESUTJA:\n$crash\n" else "") + "DNEVNIK:\n" + body
                if (Account.sendDiag(app, text) && crash.isNotEmpty()) {
                    sp(app).edit().remove("crash").apply()
                }
            } catch (_: Exception) {
            } finally {
                sending = false
            }
        }, "diktat-diag").start()
    }
}
