package si.foqs.diktat

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import android.os.SystemClock
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * foqs. racun: ista prijava kot pri ostalih foqs. aplikacijah (Supabase).
 * Po prijavi streznik izda zacasen Soniox kljuc, zato pravega kljuca na telefonu ni.
 * Strezniku se sporoci samo stevilo sekund govora, nikoli besedilo.
 */
object Account {

    private const val BASE = "https://cgnihdlprjqpawvpznsw.supabase.co"

    // Javni (anon) kljuc. Namenjen je vgradnji v aplikacije, dostop omejujejo pravila v bazi.
    private const val ANON =
        "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImNnbmloZGxwcmpxcGF3dnB6bnN3Iiwicm9sZSI6ImFub24iLCJpYXQiOjE3ODU3ODAwODAsImV4cCI6MjEwMTM1NjA4MH0.HQgn-5op-0BYAMllyE3rbhwlLPILxvl1OVnqXau_33g"

    private val jsonType = "application/json".toMediaType()
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    // za glas: ustvarjanje posnetka lahko traja nekaj sekund
    private val slowClient: OkHttpClient by lazy {
        client.newBuilder().readTimeout(25, TimeUnit.SECONDS).build()
    }

    class Result(val ok: Boolean, val message: String)
    class KeyResult(val key: String, val host: String, val error: String)

    /** En clovek na lastnikovem seznamu. Vsebine diktiranja tu ni, samo sekunde. */
    class Person(
        val email: String,
        val name: String,
        val enabled: Boolean,
        val pending: Boolean,
        val limitSeconds: Double,
        val monthSeconds: Double,
        val totalSeconds: Double,
        val registered: Boolean
    )

    // zadnje znano stanje s streznika (za zavihek Poraba)
    @Volatile var usedSeconds: Double = -1.0
    @Volatile var limitSeconds: Double = -1.0
    @Volatile var member: Boolean = true
    @Volatile var isAdmin: Boolean = false

    // ta racun caka na lastnikovo odobritev
    @Volatile var pending: Boolean = false
    // samo pri lastniku: koliko ljudi caka na odobritev
    @Volatile var pendingCount: Int = 0
    @Volatile private var lastAdminPoll: Long = 0L

    @Volatile private var tempKey: String = ""
    @Volatile private var tempHost: String = ""
    @Volatile private var tempUntil: Long = 0L
    private val keyLock = Any()
    private val tokenLock = Any()

    private fun sp(c: Context) = c.getSharedPreferences("account", Context.MODE_PRIVATE)

    fun email(c: Context): String = sp(c).getString("email", "") ?: ""
    fun loggedIn(c: Context): Boolean = (sp(c).getString("refresh", "") ?: "").isNotEmpty()

    // ---------------------------------------------------------------- prijava (klici izven glavne niti)

    fun signIn(c: Context, email: String, password: String): Result {
        val body = JSONObject().put("email", email.trim()).put("password", password)
        return session(c, "$BASE/auth/v1/token?grant_type=password", body, email.trim())
    }

    fun signUp(c: Context, name: String, email: String, password: String): Result {
        val body = JSONObject().put("email", email.trim()).put("password", password)
            .put("data", JSONObject().put("name", name.trim()))
        return session(c, "$BASE/auth/v1/signup", body, email.trim())
    }

    private fun session(c: Context, url: String, body: JSONObject, email: String): Result {
        return try {
            val req = Request.Builder().url(url)
                .header("apikey", ANON)
                .post(body.toString().toRequestBody(jsonType))
                .build()
            client.newCall(req).execute().use { r ->
                val o = try { JSONObject(r.body?.string() ?: "{}") } catch (_: Exception) { JSONObject() }
                if (r.isSuccessful && o.optString("access_token").isNotEmpty()) {
                    save(c, o, email)
                    Result(true, "")
                } else if (r.isSuccessful) {
                    Result(false, "Račun je ustvarjen. Potrdi e-pošto in se prijavi.")
                } else {
                    Result(false, explain(o, r.code))
                }
            }
        } catch (e: Exception) {
            Result(false, "Ni povezave. Preveri internet.")
        }
    }

    private fun explain(o: JSONObject, code: Int): String {
        val ec = o.optString("error_code", o.optString("error", ""))
        val msg = o.optString("msg", o.optString("error_description", ""))
        return when {
            ec == "invalid_credentials" || msg.contains("Invalid login", true) -> "Napačen e-naslov ali geslo."
            ec == "user_already_exists" || msg.contains("already registered", true) ->
                "Ta e-naslov že ima račun. Izberi Prijava."
            ec == "weak_password" || msg.contains("Password should", true) -> "Geslo mora imeti vsaj 6 znakov."
            ec == "validation_failed" || msg.contains("valid email", true) -> "E-naslov ni veljaven."
            code == 429 -> "Preveč poskusov. Počakaj minuto."
            else -> "Ni šlo (koda $code)."
        }
    }

    private fun save(c: Context, o: JSONObject, email: String) {
        val expires = System.currentTimeMillis() + o.optLong("expires_in", 3600L) * 1000L
        sp(c).edit()
            .putString("access", o.optString("access_token"))
            .putString("refresh", o.optString("refresh_token"))
            .putLong("expires", expires)
            .putString("email", o.optJSONObject("user")?.optString("email", email) ?: email)
            .apply()
    }

    fun signOut(c: Context) {
        sp(c).edit().clear().apply()
        tempKey = ""
        tempUntil = 0L
        usedSeconds = -1.0
        limitSeconds = -1.0
        isAdmin = false
        pending = false
        pendingCount = 0
        Notify.pending(c, 0, "")
    }

    /** Veljaven zeton za streznik. Po potrebi ga obnovi. null: ni prijave ali ni povezave. */
    private fun accessToken(c: Context): String? {
        synchronized(tokenLock) {
            val p = sp(c)
            val access = p.getString("access", "") ?: ""
            if (access.isNotEmpty() && p.getLong("expires", 0L) - 60_000L > System.currentTimeMillis()) {
                return access
            }
            val refresh = p.getString("refresh", "") ?: ""
            if (refresh.isEmpty()) return null
            return try {
                val req = Request.Builder().url("$BASE/auth/v1/token?grant_type=refresh_token")
                    .header("apikey", ANON)
                    .post(JSONObject().put("refresh_token", refresh).toString().toRequestBody(jsonType))
                    .build()
                client.newCall(req).execute().use { r ->
                    val o = try { JSONObject(r.body?.string() ?: "{}") } catch (_: Exception) { JSONObject() }
                    if (r.isSuccessful && o.optString("access_token").isNotEmpty()) {
                        save(c, o, email(c))
                        o.optString("access_token")
                    } else {
                        // Zeton za obnovo ne velja vec: uporabnik se mora prijaviti znova.
                        if (r.code == 400 || r.code == 401) signOut(c)
                        null
                    }
                }
            } catch (e: Exception) {
                null
            }
        }
    }

    /** Klic edge funkcije diktat. Vrne (koda, odgovor). Koda 0: ni povezave ali ni prijave. */
    private fun call(c: Context, body: JSONObject, fn: String = "diktat", slow: Boolean = false): Pair<Int, JSONObject> {
        val token = accessToken(c) ?: return Pair(0, JSONObject())
        return try {
            val req = Request.Builder().url("$BASE/functions/v1/$fn")
                .header("apikey", ANON)
                .header("Authorization", "Bearer $token")
                .post(body.toString().toRequestBody(jsonType))
                .build()
            (if (slow) slowClient else client).newCall(req).execute().use { r ->
                val o = try { JSONObject(r.body?.string() ?: "{}") } catch (_: Exception) { JSONObject() }
                remember(c, o)
                Pair(r.code, o)
            }
        } catch (e: Exception) {
            Pair(0, JSONObject())
        }
    }

    private fun remember(c: Context, o: JSONObject) {
        if (o.has("used_seconds")) usedSeconds = o.optDouble("used_seconds", -1.0)
        if (o.has("limit_seconds")) limitSeconds = o.optDouble("limit_seconds", -1.0)
        if (o.has("member")) member = o.optBoolean("member", true)
        if (o.has("is_admin")) isAdmin = o.optBoolean("is_admin", false)
        if (o.has("pending")) pending = o.optBoolean("pending", false)
        if (o.has("pending_count")) {
            pendingCount = o.optInt("pending_count", 0)
            // Lastnik dobi obvestilo, ko nekdo nov caka na odobritev.
            // Odgovori s seznamom ljudi imena ne nosijo: tam se obvestilo samo umakne, ko nihce vec ne caka.
            if (pendingCount == 0 || o.has("pending_latest")) {
                Notify.pending(c.applicationContext, pendingCount, o.optString("pending_latest", ""))
            }
        }
    }

    /**
     * Ali je to lastnikov racun. O tem odloca streznik, aplikacija si odgovor samo zapomni,
     * da se zavihek Poraba pokaze takoj. Podatke o drugih ljudeh streznik da samo lastniku.
     */
    fun isAdminCached(c: Context): Boolean = sp(c).getBoolean("admin", false)

    // ---------------------------------------------------------------- Soniox kljuc

    /** Zacasen Soniox kljuc. Hrani se samo v pomnilniku in velja najvec eno uro. Klici izven glavne niti. */
    fun sonioxKey(c: Context): KeyResult {
        synchronized(keyLock) {
            if (tempKey.isNotEmpty() && tempUntil - 120_000L > System.currentTimeMillis()) {
                return KeyResult(tempKey, tempHost, "")
            }
            if (!loggedIn(c)) return KeyResult("", "", "Najprej se prijavi")
            val (code, o) = call(c, JSONObject().put("action", "key"))
            if (code == 200 && o.optString("api_key").isNotEmpty()) {
                tempKey = o.optString("api_key")
                tempHost = o.optString("host", "stt-rt.soniox.com")
                tempUntil = try {
                    Instant.parse(o.optString("expires_at")).toEpochMilli()
                } catch (_: Exception) {
                    System.currentTimeMillis() + 50 * 60 * 1000L
                }
                return KeyResult(tempKey, tempHost, "")
            }
            val msg = when {
                code == 0 && !loggedIn(c) -> "Prijava je potekla"
                code == 0 -> "Ni povezave s strežnikom"
                else -> o.optString("message", "Strežnik je zavrnil zahtevo ($code)")
            }
            return KeyResult("", "", msg)
        }
    }

    /** Kljuc pripravi vnaprej (ko se odpre tipkovnica), da prvi stavek ne caka. */
    fun prefetch(c: Context) {
        val app = c.applicationContext
        Updater.background(app)
        Diag.maybeSend(app)
        if (!loggedIn(app)) return
        pollAdmin(app)
        if (tempKey.isNotEmpty() && tempUntil - 120_000L > System.currentTimeMillis()) return
        Thread({ sonioxKey(app) }, "diktat-prefetch").start()
    }

    /** Lastnik: ob odprtju tipkovnice pogleda, ali kdo caka na odobritev. Najvec enkrat na 10 minut. */
    private fun pollAdmin(app: Context) {
        if (!isAdminCached(app)) return
        val now = SystemClock.elapsedRealtime()
        if (lastAdminPoll != 0L && now - lastAdminPoll < 10 * 60 * 1000L) return
        lastAdminPoll = now
        Thread({ refresh(app) }, "diktat-poll").start()
    }

    // ---------------------------------------------------------------- poraba

    /** Strezniku sporoci sekunde govora. Ce ne gre, jih shrani in poslje naslednjic. */
    fun report(c: Context, seconds: Double) {
        val app = c.applicationContext
        if (!loggedIn(app)) return
        Thread({
            val p = sp(app)
            val total = seconds + p.getFloat("pending", 0f).toDouble()
            if (total <= 0.0) return@Thread
            // najvec 1 ura na klic, ostanek pocaka
            val send = minOf(total, 3600.0)
            val (code, _) = call(app, JSONObject().put("action", "usage").put("seconds", send))
            val left = if (code == 200) total - send else total
            p.edit().putFloat("pending", left.toFloat()).apply()
        }, "diktat-report").start()
    }

    /** Osvezi stanje racuna (clanstvo, poraba, meja). Klici izven glavne niti. */
    fun refresh(c: Context): Boolean {
        if (!loggedIn(c)) return false
        val (code, _) = call(c, JSONObject().put("action", "me"))
        if (code == 200) sp(c).edit().putBoolean("admin", isAdmin).apply()
        return code == 200
    }

    // ---------------------------------------------------------------- slog zapisa

    /**
     * Besedilo preoblikuje v izbrani slog (casual ali formal). Klice se samo, ce je uporabnik slog vklopil.
     * null: ni slo (ni povezave, slog na strezniku ni nastavljen). Takrat se vpise surov prepis.
     * Klici izven glavne niti.
     */
    fun restyle(c: Context, text: String, style: String): String? {
        if (!loggedIn(c) || text.isBlank()) return null
        val (code, o) = call(c, JSONObject().put("action", "style").put("style", style).put("text", text))
        if (code != 200) return null
        val out = o.optString("text", "").trim()
        return if (out.isEmpty()) null else out
    }

    /**
     * Zadnja izdaja aplikacije, kot jo pozna nas streznik (ta GitHub vprasa najvec enkrat na minuto).
     * Vrne stevilko builda in opis izdaje. null: ni prijave, ni povezave ali streznik izdaje ne pozna.
     * Klici izven glavne niti.
     */
    fun latest(c: Context): Pair<Int, String>? {
        if (!loggedIn(c)) return null
        val (code, o) = call(c, JSONObject().put("action", "latest"))
        if (code != 200) return null
        val build = o.optInt("latest_build", 0)
        return if (build > 0) Pair(build, o.optString("latest_body", "")) else null
    }

    /**
     * Iz nareka naredi urejene zapise: naslov, vrsto, datum in uro. Besedilo gre za hip skozi jezikovni
     * model na strezniku in se tam ne shrani. null: ni prijave, ni povezave ali streznik ni uspel.
     * Klici izven glavne niti.
     */
    fun makeNotes(c: Context, raw: String): List<Note>? {
        if (!loggedIn(c) || raw.isBlank()) return null
        val nowCal = java.util.Calendar.getInstance()
        val now = nowCal.timeInMillis
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm", java.util.Locale.US)
        val days = arrayOf("nedelja", "ponedeljek", "torek", "sreda", "četrtek", "petek", "sobota")
        val hour = Prefs.noteHour(c)
        val body = JSONObject().put("text", raw.trim())
            .put("now", fmt.format(nowCal.time))
            .put("weekday", days[nowCal.get(java.util.Calendar.DAY_OF_WEEK) - 1])
            .put("default_time", String.format(java.util.Locale.US, "%02d:00", hour))
        val (code, o) = call(c, body, "diktat-zapiski")
        if (code != 200) return null
        val arr = o.optJSONArray("items") ?: return null
        return notesFrom(arr, raw, hour, now)
    }

    /** Zapisi iz odgovora streznika (polje items). */
    private fun notesFrom(arr: org.json.JSONArray, raw: String, hour: Int, now: Long): List<Note>? {
        val out = ArrayList<Note>()
        val dateRe = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")
        val timeRe = Regex("^(\\d{1,2}):(\\d{2})$")
        for (i in 0 until arr.length()) {
            val it = arr.optJSONObject(i) ?: continue
            val title = str(it, "title")
            if (title.isEmpty()) continue
            var type = when (str(it, "type")) {
                "reminder" -> Notes.REM
                "task" -> Notes.TASK
                else -> Notes.NOTE
            }
            val dm = dateRe.find(str(it, "date"))
            val tm = timeRe.find(str(it, "time"))
            var at = 0L
            var hasTime = false
            if (dm != null || tm != null) {
                val cal = java.util.Calendar.getInstance()
                if (dm != null) {
                    cal.set(dm.groupValues[1].toInt(), dm.groupValues[2].toInt() - 1, dm.groupValues[3].toInt())
                }
                if (tm != null) {
                    cal.set(java.util.Calendar.HOUR_OF_DAY, tm.groupValues[1].toInt().coerceIn(0, 23))
                    cal.set(java.util.Calendar.MINUTE, tm.groupValues[2].toInt().coerceIn(0, 59))
                    hasTime = true
                } else {
                    cal.set(java.util.Calendar.HOUR_OF_DAY, hour)
                    cal.set(java.util.Calendar.MINUTE, 0)
                    hasTime = type == Notes.REM
                }
                cal.set(java.util.Calendar.SECOND, 0)
                cal.set(java.util.Calendar.MILLISECOND, 0)
                // ura brez datuma, ki je danes ze mimo, pomeni jutri
                if (dm == null && cal.timeInMillis <= now) cal.add(java.util.Calendar.DAY_OF_MONTH, 1)
                at = cal.timeInMillis
            }
            if (type == Notes.REM && at == 0L) type = Notes.TASK
            if (type == Notes.TASK && hasTime) type = Notes.REM
            out.add(
                Note(
                    Notes.newId(), type, title, at, hasTime,
                    str(it, "short"), str(it, "medium"), str(it, "long"), raw.trim(), false, now
                )
            )
        }
        return if (out.isEmpty()) null else out
    }

    // ---------------------------------------------------------------- pomocnik: zapiski in koledar

    /** Ukaz za koledar, kot ga je razumel pomocnik. Prazni nizi in 0 pomenijo "ni povedano". */
    class CalCmd(
        val action: String,
        val title: String,
        val date: String,
        val time: String,
        val minutes: Int,
        val allDay: Boolean,
        val location: String,
        val from: String,
        val to: String,
        val find: String,
        val findDate: String,
        val newDate: String,
        val newTime: String,
        val newMinutes: Int
    )

    /** Odgovor pomocnika: kind je "notes", "calendar" ali "unclear". */
    class Assist(val kind: String, val notes: List<Note>?, val cal: CalCmd?, val question: String)

    /**
     * Narek gre skozi jezikovni model, ki odloci, ali je zapisek ali ukaz za koledar.
     * mode: "auto", "calendar" ali "notes" (ko uporabnik sam izbere). prevText in prevQuestion:
     * prvotni narek in vprasanje, na katero uporabnik zdaj odgovarja. null: ni povezave.
     * Klici izven glavne niti.
     */
    fun assist(c: Context, raw: String, mode: String = "auto", prevText: String = "", prevQuestion: String = ""): Assist? {
        if (!loggedIn(c) || raw.isBlank()) return null
        val nowCal = java.util.Calendar.getInstance()
        val now = nowCal.timeInMillis
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm", java.util.Locale.US)
        val days = arrayOf("nedelja", "ponedeljek", "torek", "sreda", "četrtek", "petek", "sobota")
        val hour = Prefs.noteHour(c)
        val body = JSONObject().put("text", raw.trim())
            .put("now", fmt.format(nowCal.time))
            .put("weekday", days[nowCal.get(java.util.Calendar.DAY_OF_WEEK) - 1])
            .put("default_time", String.format(java.util.Locale.US, "%02d:00", hour))
            .put("v", 2)
            .put("mode", mode)
        if (prevText.isNotBlank() && prevQuestion.isNotBlank()) {
            body.put("prev_text", prevText.trim()).put("prev_question", prevQuestion.trim())
        }
        val (code, o) = call(c, body, "diktat-zapiski", true)
        if (code != 200) return null
        val kind = o.optString("kind", "notes")
        if (kind == "calendar") {
            val j = o.optJSONObject("cal") ?: return Assist("unclear", null, null, "")
            val cmd = CalCmd(
                str(j, "action"), str(j, "title"), str(j, "date"), str(j, "time"),
                j.optInt("minutes", 60).coerceIn(5, 60 * 24 * 14), j.optBoolean("all_day", false), str(j, "location"),
                str(j, "from"), str(j, "to"), str(j, "find"), str(j, "find_date"),
                str(j, "new_date"), str(j, "new_time"), if (j.isNull("new_minutes")) 0 else j.optInt("new_minutes", 0)
            )
            return Assist("calendar", null, cmd, str(o, "question"))
        }
        if (kind == "unclear") return Assist("unclear", null, null, "")
        val arr = o.optJSONArray("items")
        val notes = if (arr == null) null else notesFrom(arr, raw, hour, now)
        return Assist("notes", notes, null, "")
    }

    /** Glas: besedilo v slovenski govor (mp3). Vrne (zvok, napaka). Klici izven glavne niti. */
    fun speech(c: Context, text: String, voice: String): Pair<ByteArray?, String> {
        val token = accessToken(c) ?: return Pair(null, "Najprej se prijavi")
        return try {
            val body = JSONObject().put("action", "say").put("text", text).put("voice", voice)
            val req = Request.Builder().url("$BASE/functions/v1/diktat-glas")
                .header("apikey", ANON)
                .header("Authorization", "Bearer $token")
                .post(body.toString().toRequestBody(jsonType))
                .build()
            slowClient.newCall(req).execute().use { r ->
                val type = r.header("Content-Type") ?: ""
                val bytes = r.body?.bytes()
                if (r.code == 200 && type.startsWith("audio") && bytes != null && bytes.isNotEmpty()) {
                    Pair(bytes, "")
                } else {
                    val msg = try { JSONObject(String(bytes ?: ByteArray(0))).optString("message", "") } catch (_: Exception) { "" }
                    Pair(null, if (msg.isNotEmpty()) msg else "Glas trenutno ni na voljo")
                }
            }
        } catch (_: Exception) {
            Pair(null, "Ni povezave")
        }
    }

    /**
     * Naslov in glave za predvajanje glasu neposredno s streznika: zvok pride sproti, zato se predvajanje
     * zacne takoj, tudi pri dolgem odgovoru. null: ni prijave. Klici izven glavne niti.
     */
    fun speechSource(c: Context, text: String, voice: String): Pair<android.net.Uri, Map<String, String>>? {
        val token = accessToken(c) ?: return null
        val uri = android.net.Uri.parse("$BASE/functions/v1/diktat-glas").buildUpon()
            .appendQueryParameter("text", text)
            .appendQueryParameter("voice", voice)
            .build()
        return Pair(uri, mapOf("apikey" to ANON, "Authorization" to "Bearer $token"))
    }

    /** Glas, ki ga ponuja Soniox: id, opis in spol. */
    class VoiceInfo(val id: String, val description: String, val gender: String)

    /** Seznam glasov. null: ni povezave. Klici izven glavne niti. */
    fun voices(c: Context): List<VoiceInfo>? {
        val (code, o) = call(c, JSONObject().put("action", "voices"), "diktat-glas")
        if (code != 200) return null
        val arr = o.optJSONArray("voices") ?: return emptyList()
        val out = ArrayList<VoiceInfo>()
        for (i in 0 until arr.length()) {
            val v = arr.optJSONObject(i) ?: continue
            val id = str(v, "id")
            if (id.isNotEmpty()) out.add(VoiceInfo(id, str(v, "description"), str(v, "gender")))
        }
        return out
    }

    private fun str(o: JSONObject, key: String): String = if (o.isNull(key)) "" else o.optString(key, "").trim()

    /** Lastnik: dnevnik mikrofona na streznik (samo dogodki prikaza, nikoli besedilo). */
    fun sendDiag(c: Context, text: String): Boolean {
        val (code, _) = call(c, JSONObject().put("action", "diag").put("text", text.takeLast(60000)))
        return code == 200
    }

    // ---------------------------------------------------------------- lastnik: ljudje in dostop

    /** Seznam ljudi z dostopom in prosenj. null: ni povezave ali ni pravic. Klici izven glavne niti. */
    fun people(c: Context): List<Person>? {
        val (code, o) = call(c, JSONObject().put("action", "admin_list"))
        return if (code == 200) parsePeople(o) else null
    }

    /** Odobri, vklopi, izklopi ali doda cloveka. limitSeconds <= 0: meja ostane, kot je. Vrne nov seznam. */
    fun setPerson(c: Context, email: String, enabled: Boolean, limitSeconds: Double): Pair<List<Person>?, String> {
        val body = JSONObject().put("action", "admin_set").put("email", email.trim()).put("enabled", enabled)
        if (limitSeconds > 0) body.put("limit_seconds", limitSeconds)
        val (code, o) = call(c, body)
        if (code == 200) return Pair(parsePeople(o), "")
        val msg = if (code == 0) "Ni povezave s strežnikom." else o.optString("message", "Ni šlo (koda $code).")
        return Pair(null, msg)
    }

    private fun parsePeople(o: JSONObject): List<Person> {
        val out = ArrayList<Person>()
        val arr = o.optJSONArray("people") ?: return out
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            out.add(
                Person(
                    p.optString("email"),
                    if (p.isNull("name")) "" else p.optString("name"),
                    p.optBoolean("enabled", false),
                    p.optBoolean("pending", false),
                    p.optDouble("monthly_limit_seconds", 0.0),
                    p.optDouble("month_seconds", 0.0),
                    p.optDouble("total_seconds", 0.0),
                    p.optBoolean("registered", false)
                )
            )
        }
        return out
    }
}
