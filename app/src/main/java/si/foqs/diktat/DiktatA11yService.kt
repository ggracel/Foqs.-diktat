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
        Account.prefetch(this)
    }

    // Preverjanje tipkovnice: najvec enkrat na 120 ms, a vedno pride na vrsto.
    // Prej se je ob vsakem novem dogodku prestavilo naprej. Aplikacija, ki dogodke posilja neprekinjeno
    // (na primer med izpisovanjem odgovora), je tako preverjanje odlagala v nedogled in mikrofon se ni pokazal.
    private var checkQueued = false
    private var eventsSinceCheck = false
    private val checkKeyboard = object : Runnable {
        override fun run() {
            val again = eventsSinceCheck
            eventsSinceCheck = false
            overlay?.setKeyboard(keyboardTop())
            if (again) {
                // okna so se med cakanjem se spreminjala: se en pogled, da ujamemo koncno stanje
                main.postDelayed(this, 160)
            } else {
                checkQueued = false
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val t = event?.eventType ?: return
        if (t == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
            t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        ) {
            // Okna se ob odpiranju tipkovnice spremenijo veckrat zapored, zato pocakamo trenutek.
            if (checkQueued) {
                eventsSinceCheck = true
            } else {
                checkQueued = true
                eventsSinceCheck = false
                main.postDelayed(checkKeyboard, 120)
            }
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
