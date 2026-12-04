package si.foqs.diktat

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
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
        overlay = Overlay(this).also {
            it.attach()
            it.setKeyboard(keyboardTop())
        }
        // Storitev se je ravno zagnala (tudi po posodobitvi): tipkovnica je lahko ze odprta.
        watchKeyboard()
        Account.prefetch(this)
    }

    // Zaznavanje tipkovnice. Okno tipkovnice se v seznamu oken pojavi z zamikom (na Samsungu tudi
    // nekaj desetink sekunde po dogodku), en sam pogled ga zato lahko zgresi in mikrofon se ne pokaze.
    // Zato po vsakem dogodku gledamo veckrat zapored: vsakih 200 ms, se 2,4 sekunde po zadnjem dogodku.
    private var burstUntil = 0L
    private var polling = false
    private var misses = 0
    private val poll = object : Runnable {
        override fun run() {
            val top = keyboardTop()
            if (top >= 0) {
                misses = 0
                overlay?.setKeyboard(top)
            } else {
                // Skrijemo sele po dveh zaporednih pogledih brez tipkovnice, da mikrofon ne utripa,
                // ko se okna med odpiranjem za hip preuredijo.
                misses++
                if (misses >= 2) overlay?.setKeyboard(-1)
            }
            if (SystemClock.uptimeMillis() < burstUntil || misses == 1) {
                main.postDelayed(this, 200)
            } else {
                polling = false
            }
        }
    }

    private fun watchKeyboard() {
        burstUntil = SystemClock.uptimeMillis() + 2400L
        if (!polling) {
            polling = true
            main.postDelayed(poll, 90)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Vsebine dogodka ne beremo. Sluzi samo kot znak, da se je na zaslonu nekaj premaknilo
        // (novo okno, tap v polje), zato je cas, da pogledamo, ali je tipkovnica odprta.
        val t = event?.eventType ?: return
        if (t == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
            t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            t == AccessibilityEvent.TYPE_VIEW_FOCUSED ||
            t == AccessibilityEvent.TYPE_VIEW_CLICKED
        ) {
            watchKeyboard()
        }
    }

    /** Zgornji rob tipkovnice v pikslih. -1 pomeni, da tipkovnica ni odprta. */
    fun keyboardTop(): Int {
        try {
            val r = Rect()
            for (w in windows) {
                if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                    w.getBoundsInScreen(r)
                    return maxOf(0, r.top)
                }
            }
        } catch (_: Exception) {
        }
        return -1
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        main.removeCallbacks(poll)
        polling = false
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
        if (n == null || !n.isEditable) return null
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
