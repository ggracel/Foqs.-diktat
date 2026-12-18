package si.foqs.diktat

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator

/** Nastavitve, shranjene samo na telefonu. */
object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("diktat", Context.MODE_PRIVATE)

    fun live(c: Context): Boolean = sp(c).getBoolean("live", false)
    fun setLive(c: Context, v: Boolean) = sp(c).edit().putBoolean("live", v).apply()

    fun bubble(c: Context): Boolean = sp(c).getBoolean("bubble", true)
    fun setBubble(c: Context, v: Boolean) = sp(c).edit().putBoolean("bubble", v).apply()

    /** Mikrofon se pokaze samo, ko je odprta tipkovnica. */
    fun bubbleKb(c: Context): Boolean = sp(c).getBoolean("bubbleKb", true)
    fun setBubbleKb(c: Context, v: Boolean) = sp(c).edit().putBoolean("bubbleKb", v).apply()

    /** Zadnji znani zgornji rob tipkovnice: tja postavimo mikrofon, ko je polje izbrano, tipkovnica pa zaprta. */
    fun lastKb(c: Context): Int = sp(c).getInt("lastKb", -1)
    fun setLastKb(c: Context, v: Int) = sp(c).edit().putInt("lastKb", v).apply()

    /** Zapiski: opomniki z obvestilom, privzeta dolzina ("k", "s", "d") in ura, ce je uporabnik ne pove. */
    fun reminders(c: Context): Boolean = sp(c).getBoolean("reminders", true)
    fun setReminders(c: Context, v: Boolean) = sp(c).edit().putBoolean("reminders", v).apply()
    fun noteLen(c: Context): String = sp(c).getString("noteLen", "s") ?: "s"
    fun setNoteLen(c: Context, v: String) = sp(c).edit().putString("noteLen", v).apply()
    fun noteHour(c: Context): Int = sp(c).getInt("noteHour", 9)
    fun setNoteHour(c: Context, v: Int) = sp(c).edit().putInt("noteHour", v).apply()

    /** Pomocnik odgovor tudi pove na glas (Soniox). Izbran glas: id ali prazno (privzeti). */
    fun voiceOn(c: Context): Boolean = sp(c).getBoolean("voiceOn", false)
    fun setVoiceOn(c: Context, v: Boolean) = sp(c).edit().putBoolean("voiceOn", v).apply()
    fun voiceId(c: Context): String = sp(c).getString("voiceId", "") ?: ""
    fun setVoiceId(c: Context, v: String) = sp(c).edit().putString("voiceId", v).apply()

    fun haptics(c: Context): Boolean = sp(c).getBoolean("haptics", true)
    fun setHaptics(c: Context, v: Boolean) = sp(c).edit().putBoolean("haptics", v).apply()

    /** Diktiranje se konca samo, ko uporabnik utihne. Izklopljeno: konca ga z drugim pritiskom. */
    fun autoStop(c: Context): Boolean = sp(c).getBoolean("autoStop", false)
    fun setAutoStop(c: Context, v: Boolean) = sp(c).edit().putBoolean("autoStop", v).apply()

    /** Koliko sekund tisine pomeni konec (1.5, 2 ali 3). */
    fun autoPause(c: Context): Float = sp(c).getFloat("autoPause", 2f)
    fun setAutoPause(c: Context, v: Float) = sp(c).edit().putFloat("autoPause", v).apply()

    /**
     * Slog zapisa: "none" (surov prepis), "casual" (pogovorno) ali "formal" (formalno).
     * Pri slogu gre besedilo po koncu diktiranja se skozi jezikovni model. Privzeto izklopljeno.
     */
    fun style(c: Context): String = sp(c).getString("style", "none") ?: "none"
    fun setStyle(c: Context, v: String) = sp(c).edit().putString("style", v).apply()

    /** Po uspesnem vpisu pocisti odlozisce, da tekst ne ostane tam. */
    fun clearClip(c: Context): Boolean = sp(c).getBoolean("clearClip", false)
    fun setClearClip(c: Context, v: Boolean) = sp(c).edit().putBoolean("clearClip", v).apply()

    /** Vodic: uporabnik je potrdil nastavitev stranskega gumba oziroma opravil prvi preizkus. */
    fun sideDone(c: Context): Boolean = sp(c).getBoolean("sideDone", false)
    fun setSideDone(c: Context, v: Boolean) = sp(c).edit().putBoolean("sideDone", v).apply()
    fun tested(c: Context): Boolean = sp(c).getBoolean("tested", false)
    fun setTested(c: Context, v: Boolean) = sp(c).edit().putBoolean("tested", v).apply()

    /** Soniox kljuc pride samo s streznika, zato je pogoj prijava s foqs. racunom. */
    fun hasKeySource(c: Context): Boolean = Account.loggedIn(c)

    /** Stare verzije so imele lasten kljuc shranjen na telefonu. Ni vec v uporabi, zato ga pobrisemo. */
    fun dropOldKey(c: Context) {
        val p = sp(c)
        if (p.contains("key") || p.contains("region")) p.edit().remove("key").remove("region").apply()
    }

    fun bubbleX(c: Context): Int = sp(c).getInt("bx", -1)
    fun bubbleY(c: Context): Int = sp(c).getInt("by", -1)
    fun setBubblePos(c: Context, x: Int, y: Int) =
        sp(c).edit().putInt("bx", x).putInt("by", y).apply()
}

/** Skupno stanje diktiranja. Bereta ga kapsula in zaslon z nastavitvami. */
object Dictation {
    enum class State { IDLE, LISTENING, FINISHING, DONE, COPIED, ERROR }

    @Volatile var state: State = State.IDLE
    @Volatile var level: Float = 0f
    @Volatile var preview: String = ""
    /** Celoten prepis v zivo in koliko znakov od zacetka je ze dokoncnih. */
    @Volatile var liveText: String = ""
    @Volatile var liveFinal: Int = 0
    @Volatile var message: String = ""
    /**
     * Preizkus sloga v nastavitvah: ce je nastavljeno, se naslednji narek ne vpise nikamor,
     * ampak gre surov prepis temu klicatelju (enkrat, na glavni niti).
     */
    @Volatile var capture: ((String) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private val listeners = ArrayList<() -> Unit>()

    fun addListener(l: () -> Unit) { main.post { if (!listeners.contains(l)) listeners.add(l) } }
    fun removeListener(l: () -> Unit) { main.post { listeners.remove(l) } }

    fun set(s: State, msg: String = "") {
        state = s
        message = msg
        notifyUi()
    }

    fun notifyUi() {
        main.post { for (l in ArrayList(listeners)) l() }
    }

    /** Prvi klic zacne snemanje, drugi ga ustavi in vpise tekst. */
    fun toggle(c: Context) {
        when (state) {
            State.LISTENING -> RecordService.instance?.stopDictation()
            State.FINISHING -> { /* pocakamo, da se zakljuci */ }
            else -> {
                val i = Intent(c, RecordService::class.java).setAction(RecordService.ACTION_START)
                try {
                    c.startForegroundService(i)
                } catch (e: Exception) {
                    set(State.ERROR, "Ne morem zagnati snemanja")
                }
            }
        }
    }

    fun buzz(c: Context, double: Boolean) {
        if (!Prefs.haptics(c)) return
        try {
            val v = c.getSystemService(Vibrator::class.java) ?: return
            val effect = if (double)
                VibrationEffect.createWaveform(longArrayOf(0, 25, 70, 25), -1)
            else
                VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE)
            v.vibrate(effect)
        } catch (_: Exception) {
        }
    }
}
