package si.foqs.diktat

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Koledar na telefonu (isti, ki ga kaze aplikacija Koledar in se sinhronizira z Google koledarjem).
 * Vse se zgodi na telefonu: dogodki ne gredo na noben streznik. Pomocnik samo pove, kaj narediti,
 * aplikacija pa to naredi sele, ko uporabnik potrdi.
 */
object Cal {

    /** En dogodek v koledarju (ena ponovitev, ce se dogodek ponavlja). */
    class Ev(
        val id: Long,
        val title: String,
        val begin: Long,
        val end: Long,
        val allDay: Boolean,
        val location: String,
        val repeats: Boolean
    )

    fun allowed(c: Context): Boolean =
        c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            c.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Koledar, v katerega pisemo: glavni Google koledar, sicer prvi, v katerega se sme pisati. */
    fun targetId(c: Context): Long? {
        val proj = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.OWNER_ACCOUNT,
            CalendarContract.Calendars.IS_PRIMARY
        )
        val sel = CalendarContract.Calendars.VISIBLE + "=1 AND " +
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL + ">=" + CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR
        var best: Long? = null
        var bestScore = -1
        try {
            c.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, proj, sel, null, null)?.use { cur ->
                while (cur.moveToNext()) {
                    val id = cur.getLong(0)
                    val type = cur.getString(1) ?: ""
                    val acc = cur.getString(2) ?: ""
                    val owner = cur.getString(3) ?: ""
                    val primary = !cur.isNull(4) && cur.getInt(4) == 1
                    var score = 0
                    if (type == "com.google") score += 4
                    if (primary) score += 2
                    if (acc.isNotEmpty() && acc == owner) score += 1
                    if (score > bestScore) {
                        bestScore = score
                        best = id
                    }
                }
            }
        } catch (_: Exception) {
        }
        return best
    }

    /** Doda dogodek. Vrne njegov ID ali null. */
    fun add(c: Context, title: String, begin: Long, end: Long, allDay: Boolean, location: String): Long? {
        val cal = targetId(c) ?: return null
        val v = ContentValues()
        v.put(CalendarContract.Events.CALENDAR_ID, cal)
        v.put(CalendarContract.Events.TITLE, title)
        if (location.isNotEmpty()) v.put(CalendarContract.Events.EVENT_LOCATION, location)
        if (allDay) {
            v.put(CalendarContract.Events.ALL_DAY, 1)
            v.put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            v.put(CalendarContract.Events.DTSTART, utcMidnight(begin))
            v.put(CalendarContract.Events.DTEND, utcMidnight(begin) + DAY)
        } else {
            v.put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            v.put(CalendarContract.Events.DTSTART, begin)
            v.put(CalendarContract.Events.DTEND, end)
        }
        return try {
            val uri = c.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v) ?: return null
            ContentUris.parseId(uri)
        } catch (_: Exception) {
            null
        }
    }

    /** Dogodki med from in to (milisekunde), po vrsti. */
    fun between(c: Context, from: Long, to: Long): List<Ev> {
        val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(b, from)
        ContentUris.appendId(b, to)
        val proj = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.RRULE,
            CalendarContract.Instances.STATUS
        )
        val out = ArrayList<Ev>()
        try {
            c.contentResolver.query(b.build(), proj, CalendarContract.Instances.VISIBLE + "=1", null,
                CalendarContract.Instances.BEGIN + " ASC")?.use { cur ->
                while (cur.moveToNext()) {
                    val status = if (cur.isNull(7)) 0 else cur.getInt(7)
                    if (status == CalendarContract.Events.STATUS_CANCELED) continue
                    val allDay = !cur.isNull(4) && cur.getInt(4) == 1
                    var begin = cur.getLong(2)
                    var end = cur.getLong(3)
                    if (allDay) {
                        // celodnevni dogodki so shranjeni v UTC: prevedemo na lokalni dan
                        begin = localFromUtcDay(begin)
                        end = localFromUtcDay(end)
                    }
                    out.add(
                        Ev(
                            cur.getLong(0), cur.getString(1) ?: "(brez naslova)", begin, end, allDay,
                            cur.getString(5) ?: "", !cur.isNull(6) && (cur.getString(6) ?: "").isNotEmpty()
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        // celodnevni na vrh dneva
        return out.sortedWith(compareBy<Ev>({ dayKey(it.begin) }, { if (it.allDay) 0 else 1 }, { it.begin }))
    }

    /**
     * Najde dogodke, katerih ime se ujema s kljucnimi besedami ("Tjaša pijača").
     * Ce je dan znan, isce samo na ta dan, sicer od vceraj do 60 dni naprej. Najboljsi zadetki prvi.
     */
    fun find(c: Context, words: String, day: Long): List<Ev> {
        val from: Long
        val to: Long
        if (day > 0L) {
            from = startOfDay(day)
            to = from + DAY
        } else {
            from = startOfDay(System.currentTimeMillis()) - DAY
            to = from + 62L * DAY
        }
        val keys = stems(words)
        val all = between(c, from, to)
        if (keys.isEmpty()) return if (day > 0L) all else emptyList()
        val scored = ArrayList<Pair<Ev, Int>>()
        for (e in all) {
            val t = stems(e.title)
            var s = 0
            for (k in keys) if (t.any { it.startsWith(k) || k.startsWith(it) }) s++
            if (s > 0) scored.add(Pair(e, s))
        }
        val now = System.currentTimeMillis()
        return scored.sortedWith(compareBy<Pair<Ev, Int>>({ -it.second }, { Math.abs(it.first.begin - now) }))
            .map { it.first }
    }

    /** Premakne dogodek. Ponavljajocih se ne premika (premaknila bi se cela serija). */
    fun move(c: Context, e: Ev, begin: Long, end: Long, allDay: Boolean): Boolean {
        if (e.repeats) return false
        val v = ContentValues()
        if (allDay) {
            v.put(CalendarContract.Events.ALL_DAY, 1)
            v.put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            v.put(CalendarContract.Events.DTSTART, utcMidnight(begin))
            v.put(CalendarContract.Events.DTEND, utcMidnight(begin) + DAY)
        } else {
            v.put(CalendarContract.Events.ALL_DAY, 0)
            v.put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            v.put(CalendarContract.Events.DTSTART, begin)
            v.put(CalendarContract.Events.DTEND, end)
        }
        return try {
            c.contentResolver.update(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id), v, null, null) > 0
        } catch (_: Exception) {
            false
        }
    }

    /** Izbrise dogodek. Ponavljajocih ne brise (izbrisala bi se cela serija). */
    fun delete(c: Context, id: Long, repeats: Boolean): Boolean {
        if (repeats) return false
        return try {
            c.contentResolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), null, null) > 0
        } catch (_: Exception) {
            false
        }
    }

    // ---------------------------------------------------------------- cas in besedilo

    const val DAY = 86_400_000L
    private val DAYS = arrayOf("nedelja", "ponedeljek", "torek", "sreda", "četrtek", "petek", "sobota")
    private val MONTHS_G = arrayOf(
        "januarja", "februarja", "marca", "aprila", "maja", "junija",
        "julija", "avgusta", "septembra", "oktobra", "novembra", "decembra"
    )

    fun startOfDay(ms: Long): Long {
        val k = Calendar.getInstance()
        k.timeInMillis = ms
        k.set(Calendar.HOUR_OF_DAY, 0)
        k.set(Calendar.MINUTE, 0)
        k.set(Calendar.SECOND, 0)
        k.set(Calendar.MILLISECOND, 0)
        return k.timeInMillis
    }

    private fun dayKey(ms: Long): Long {
        val k = Calendar.getInstance()
        k.timeInMillis = ms
        return k.get(Calendar.YEAR) * 1000L + k.get(Calendar.DAY_OF_YEAR)
    }

    private fun utcMidnight(localMs: Long): Long {
        val l = Calendar.getInstance()
        l.timeInMillis = localMs
        val u = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        u.clear()
        u.set(l.get(Calendar.YEAR), l.get(Calendar.MONTH), l.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
        return u.timeInMillis
    }

    private fun localFromUtcDay(utcMs: Long): Long {
        val u = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        u.timeInMillis = utcMs
        val l = Calendar.getInstance()
        l.clear()
        l.set(u.get(Calendar.YEAR), u.get(Calendar.MONTH), u.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
        return l.timeInMillis
    }

    /** "2026-01-15" in "19:30" v milisekunde (lokalni cas). Brez ure: polnoc. 0 pri napaki. */
    fun at(date: String, time: String): Long {
        val d = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$").find(date) ?: return 0L
        val k = Calendar.getInstance()
        k.clear()
        k.set(d.groupValues[1].toInt(), d.groupValues[2].toInt() - 1, d.groupValues[3].toInt(), 0, 0, 0)
        val t = Regex("^(\\d{1,2}):(\\d{2})$").find(time)
        if (t != null) {
            k.set(Calendar.HOUR_OF_DAY, t.groupValues[1].toInt().coerceIn(0, 23))
            k.set(Calendar.MINUTE, t.groupValues[2].toInt().coerceIn(0, 59))
        }
        return k.timeInMillis
    }

    /** Ura in minuta iz "19:30" na danem dnevu. */
    fun withTime(dayMs: Long, time: String): Long {
        val t = Regex("^(\\d{1,2}):(\\d{2})$").find(time) ?: return dayMs
        val k = Calendar.getInstance()
        k.timeInMillis = dayMs
        k.set(Calendar.HOUR_OF_DAY, t.groupValues[1].toInt().coerceIn(0, 23))
        k.set(Calendar.MINUTE, t.groupValues[2].toInt().coerceIn(0, 59))
        k.set(Calendar.SECOND, 0)
        k.set(Calendar.MILLISECOND, 0)
        return k.timeInMillis
    }

    /** Dan v drugem datumu, ura ostane ista. */
    fun withDate(ms: Long, date: String): Long {
        val d = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$").find(date) ?: return ms
        val k = Calendar.getInstance()
        k.timeInMillis = ms
        k.set(d.groupValues[1].toInt(), d.groupValues[2].toInt() - 1, d.groupValues[3].toInt())
        return k.timeInMillis
    }

    private fun diffDays(ms: Long): Long = (startOfDay(ms) - startOfDay(System.currentTimeMillis()) + DAY / 2) / DAY

    /** "danes", "jutri" ali "petek, 15. 1." */
    fun dayText(ms: Long): String {
        val k = Calendar.getInstance()
        k.timeInMillis = ms
        val dd = diffDays(ms)
        if (dd == 0L) return "danes"
        if (dd == 1L) return "jutri"
        if (dd == -1L) return "včeraj"
        return DAYS[k.get(Calendar.DAY_OF_WEEK) - 1] + ", " + k.get(Calendar.DAY_OF_MONTH) + ". " + (k.get(Calendar.MONTH) + 1) + "."
    }

    /** Za glas: "jutri", "v petek, 15. januarja" */
    fun daySpoken(ms: Long): String {
        val k = Calendar.getInstance()
        k.timeInMillis = ms
        val dd = diffDays(ms)
        if (dd == 0L) return "danes"
        if (dd == 1L) return "jutri"
        val dn = DAYS[k.get(Calendar.DAY_OF_WEEK) - 1]
        val pre = if (dn == "sreda" || dn == "sobota" || dn == "nedelja") "v " + dn.dropLast(1) + "o" else "v " + dn
        return pre + ", " + k.get(Calendar.DAY_OF_MONTH) + ". " + MONTHS_G[k.get(Calendar.MONTH)]
    }

    fun clock(ms: Long): String {
        val k = Calendar.getInstance()
        k.timeInMillis = ms
        return String.format(Locale.US, "%d:%02d", k.get(Calendar.HOUR_OF_DAY), k.get(Calendar.MINUTE))
    }

    /** Za glas: "19.30" (tako se v slovenscini bere ura). */
    fun clockSpoken(ms: Long): String {
        val k = Calendar.getInstance()
        k.timeInMillis = ms
        return String.format(Locale.US, "%d.%02d", k.get(Calendar.HOUR_OF_DAY), k.get(Calendar.MINUTE))
    }

    /** "petek, 15. 1., 19:30 do 21:00" ali "petek, 15. 1., ves dan" */
    fun spanText(begin: Long, end: Long, allDay: Boolean): String {
        val d = dayText(begin).replaceFirstChar { it.uppercase() }
        if (allDay) return "$d, ves dan"
        return d + ", " + clock(begin) + " do " + clock(end)
    }

    fun spanSpoken(begin: Long, allDay: Boolean): String {
        if (allDay) return daySpoken(begin) + ", ves dan"
        return daySpoken(begin) + " ob " + clockSpoken(begin)
    }

    /** 1 dogodek, 2 dogodka, 3 dogodki, 5 dogodkov */
    fun countText(n: Int): String {
        val m = n % 100
        return n.toString() + " " + when {
            m == 1 -> "dogodek"
            m == 2 -> "dogodka"
            m == 3 || m == 4 -> "dogodki"
            else -> "dogodkov"
        }
    }

    private fun stems(s: String): List<String> {
        val t = s.lowercase(Locale.ROOT)
            .replace('č', 'c').replace('š', 's').replace('ž', 'z').replace('ć', 'c').replace('đ', 'd')
        return t.split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }.map { if (it.length > 4) it.substring(0, 4) else it }
    }
}
