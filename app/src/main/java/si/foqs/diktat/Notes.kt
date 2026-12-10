package si.foqs.diktat

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.Locale

/**
 * En zapis: opravilo, opomnik (ima uro) ali zapisek.
 * at: cas v milisekundah (0 = brez datuma). hasTime: ali je povedana tudi ura.
 * k, s, d: kratka, srednja in dolga oblika besedila. raw: izvirni narek.
 * doneAt: kdaj je bil odkljukan. Odkljukani ostanejo se 3 dni med opravljenimi, nato se izbrisejo sami.
 */
class Note(
    val id: Long,
    var type: String,
    var title: String,
    var at: Long,
    var hasTime: Boolean,
    var k: String,
    var s: String,
    var d: String,
    val raw: String,
    var done: Boolean,
    val created: Long,
    var doneAt: Long = 0L
)

/**
 * Zapiski so shranjeni samo na telefonu, v zasebni mapi aplikacije, loceno za vsak racun.
 * Na streznik ne gredo. Kdor se na istem telefonu prijavi z drugim racunom, vidi svoje.
 */
object Notes {
    const val TASK = "task"
    const val REM = "rem"
    const val NOTE = "note"

    private val lock = Any()
    private var cache: ArrayList<Note>? = null
    private var cacheFor = ""
    private var seq = 0
    private var dirty = false

    /** Koliko casa odkljukan zapis ostane med opravljenimi. */
    const val KEEP_DONE_MS = 3L * 24L * 3600L * 1000L

    /** Odkljuka ali vrne zapis. Vedno prek te funkcije, da se zabelezi cas. */
    fun setDone(n: Note, v: Boolean) {
        n.done = v
        n.doneAt = if (v) System.currentTimeMillis() else 0L
    }

    /** Izbrise opravljene, starejse od 3 dni. Klice se ob vsakem branju. */
    private fun purge(c: Context, l: ArrayList<Note>) {
        val now = System.currentTimeMillis()
        var changed = dirty
        val it = l.iterator()
        while (it.hasNext()) {
            val n = it.next()
            if (n.done && n.doneAt > 0L && now - n.doneAt > KEEP_DONE_MS) {
                it.remove()
                changed = true
            }
        }
        if (changed) {
            dirty = false
            store(c, l)
        }
    }

    private fun fileName(c: Context): String {
        val who = Account.email(c).trim().lowercase(Locale.ROOT)
        val key = if (who.isEmpty()) "lokalno" else Integer.toHexString(who.hashCode())
        return "zapiski-$key.json"
    }

    private fun load(c: Context): ArrayList<Note> {
        val name = fileName(c)
        val have = cache
        if (have != null && cacheFor == name) return have
        val out = ArrayList<Note>()
        try {
            val f = File(c.filesDir, name)
            if (f.exists()) {
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    out.add(
                        Note(
                            o.optLong("id"), o.optString("type", NOTE), o.optString("title"),
                            o.optLong("at"), o.optBoolean("hasTime"),
                            o.optString("k"), o.optString("s"), o.optString("d"), o.optString("raw"),
                            o.optBoolean("done"), o.optLong("created"), o.optLong("doneAt")
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        // Zapisi, odkljukani pred to razlicico, nimajo casa: stejemo od zdaj.
        val now = System.currentTimeMillis()
        for (n in out) if (n.done && n.doneAt <= 0L) {
            n.doneAt = now
            dirty = true
        }
        cache = out
        cacheFor = name
        return out
    }

    private fun store(c: Context, list: List<Note>) {
        try {
            val arr = JSONArray()
            for (n in list) {
                arr.put(
                    JSONObject().put("id", n.id).put("type", n.type).put("title", n.title)
                        .put("at", n.at).put("hasTime", n.hasTime)
                        .put("k", n.k).put("s", n.s).put("d", n.d).put("raw", n.raw)
                        .put("done", n.done).put("created", n.created).put("doneAt", n.doneAt)
                )
            }
            val tmp = File(c.filesDir, fileName(c) + ".tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(File(c.filesDir, fileName(c)))
        } catch (_: Exception) {
        }
        // vsaka sprememba zapiskov osvezi tudi widget na domacem zaslonu
        NotesWidget.refresh(c)
    }

    fun newId(): Long = synchronized(lock) {
        seq = (seq + 1) % 100
        System.currentTimeMillis() * 100L + seq
    }

    /** Vsi zapisi, najnovejsi zgoraj. */
    fun all(c: Context): List<Note> = synchronized(lock) {
        val l = load(c.applicationContext)
        purge(c.applicationContext, l)
        ArrayList(l).sortedByDescending { it.created * 1000L + (it.id % 100L) }
    }

    fun find(c: Context, id: Long): Note? = synchronized(lock) {
        load(c.applicationContext).firstOrNull { it.id == id }
    }

    fun add(c: Context, notes: List<Note>) = synchronized(lock) {
        val l = load(c.applicationContext)
        l.addAll(notes)
        store(c.applicationContext, l)
    }

    /** Shrani spremembe na zapisih, ki jih je klicatelj dobil iz all() ali find(). */
    fun save(c: Context) = synchronized(lock) {
        store(c.applicationContext, load(c.applicationContext))
    }

    fun remove(c: Context, id: Long) = synchronized(lock) {
        val l = load(c.applicationContext)
        val it = l.iterator()
        while (it.hasNext()) if (it.next().id == id) it.remove()
        store(c.applicationContext, l)
    }

    /** Ce streznik ne odgovori, se narek shrani kot navaden zapisek. Nic se ne izgubi. */
    fun fallback(raw: String): Note {
        val words = raw.trim().split(Regex("\\s+"))
        val title = words.take(6).joinToString(" ").trimEnd('.', ',', ';', ':') + (if (words.size > 6) " ..." else "")
        return Note(newId(), NOTE, title, 0L, false, raw.trim(), "", "", raw.trim(), false, System.currentTimeMillis())
    }

    fun typeLabel(n: Note): String = when (n.type) {
        TASK -> "Opravilo"
        REM -> "Opomnik"
        else -> "Zapisek"
    }

    private fun dayIndex(c: Calendar): Long {
        val t = c.timeInMillis + c.timeZone.getOffset(c.timeInMillis)
        return Math.floorDiv(t, 86400000L)
    }

    /** "Danes 18:00", "Jutri", "čet. 12:00" ali "14. 12.". Prazno, ce zapis nima datuma. */
    fun whenText(n: Note): String {
        if (n.at <= 0L) return ""
        val now = Calendar.getInstance()
        val c = Calendar.getInstance()
        c.timeInMillis = n.at
        val diff = dayIndex(c) - dayIndex(now)
        val days = arrayOf("ned.", "pon.", "tor.", "sre.", "čet.", "pet.", "sob.")
        val day = when {
            diff == 0L -> "Danes"
            diff == 1L -> "Jutri"
            diff == -1L -> "Včeraj"
            diff in 2L..6L -> days[c.get(Calendar.DAY_OF_WEEK) - 1]
            else -> c.get(Calendar.DAY_OF_MONTH).toString() + ". " + (c.get(Calendar.MONTH) + 1) + "."
        }
        if (!n.hasTime) return day
        return day + " " + String.format(Locale.US, "%d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
    }
}
