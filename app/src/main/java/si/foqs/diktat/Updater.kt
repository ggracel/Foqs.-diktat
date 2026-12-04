package si.foqs.diktat

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Posodobitve iz aplikacije. Pogleda zadnji Release na GitHubu, prenese APK
 * in odpre Androidovo okno za posodobitev. Tihe namestitve Android ne dovoli.
 */
object Updater {

    private const val API = "https://api.github.com/repos/ggracel/Foqs.-diktat/releases/latest"
    private const val AGENT = "foqs-diktat"

    /** Nova verzija: stevilka builda, ime verzije (npr. 0.10) in do tri vrstice novosti. */
    class News(val build: Int, val version: String, val notes: List<String>) {
        fun label(): String = if (version.isNotEmpty()) version else "build $build"
    }

    private fun up(c: Context) = c.getSharedPreferences("updates", Context.MODE_PRIVATE)

    /** Zadnja izdaja, kot smo jo nazadnje videli na GitHubu (tudi ce jo ze imamo). Brez omrezja. */
    fun latestNews(c: Context): News? {
        val p = up(c)
        val b = p.getInt("build", 0)
        if (b <= 0) return null
        val notes = (p.getString("notes", "") ?: "").split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        return News(b, p.getString("version", "") ?: "", notes)
    }

    /** Novejsa verzija od namescene, ce jo poznamo. null: nic novega. Brez omrezja. */
    fun pending(c: Context): News? {
        val n = latestNews(c) ?: return null
        return if (n.build > currentBuild(c)) n else null
    }

    /** Okno z novostmi se za vsako verzijo pokaze samo enkrat. */
    fun sheetSeen(c: Context): Int = up(c).getInt("sheet", 0)
    fun setSheetSeen(c: Context, build: Int) = up(c).edit().putInt("sheet", build).apply()

    /** Opis izdaje: prva vrstica je verzija, naslednje (najvec tri) so novosti. */
    private fun remember(c: Context, build: Int, body: String) {
        val lines = body.replace("\r", "").split("\n").map { it.trim().removePrefix("- ").trim() }
            .filter { it.isNotEmpty() }
        val version = if (lines.isNotEmpty() && lines[0].length <= 12 && lines[0][0].isDigit()) lines[0] else ""
        val notes = (if (version.isNotEmpty()) lines.drop(1) else lines).take(3)
        up(c).edit().putInt("build", build).putString("version", version)
            .putString("notes", notes.joinToString("\n")).apply()
    }

    /**
     * Tiho preverjanje v ozadju, ko tapnes v polje za besedilo. Prijavljen uporabnik vprasa nas streznik
     * (najvec enkrat na 2 minuti), zato obvestilo o novi verziji pride kmalu po koncu gradnje.
     * Brez prijave ali ce streznik ne odgovori: neposredno GitHub, najvec enkrat na 3 ure.
     * Za vsako verzijo uporabnik dobi obvestilo samo enkrat.
     */
    fun background(c: Context) {
        val app = c.applicationContext
        val p = up(app)
        val now = System.currentTimeMillis()
        val logged = Account.loggedIn(app)
        val gap = if (logged) 2L * 60L * 1000L else 3L * 3600L * 1000L
        val last = p.getLong("bgAt", 0L)
        if (now >= last && now - last < gap) return
        p.edit().putLong("bgAt", now).apply()
        Thread({
            try {
                var latest = 0
                var notes = ""
                if (logged) {
                    val r = Account.latest(app)
                    if (r != null) {
                        latest = r.first
                        notes = r.second
                    }
                }
                val ghLast = p.getLong("ghAt", 0L)
                if (latest <= 0 && (now < ghLast || now - ghLast >= 3L * 3600L * 1000L)) {
                    p.edit().putLong("ghAt", now).apply()
                    val req = Request.Builder().url(API)
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", AGENT)
                        .build()
                    val body = client.newCall(req).execute().use { r ->
                        if (!r.isSuccessful) throw IOException("koda " + r.code)
                        r.body?.string() ?: ""
                    }
                    val o = JSONObject(body)
                    latest = o.optString("tag_name").substringAfter("build-", "0").toIntOrNull() ?: 0
                    notes = o.optString("body", "")
                }
                // Starejse stevilke od ze znane ne zapisemo (streznik je lahko za hip zadaj).
                if (latest > 0 && latest >= p.getInt("build", 0)) remember(app, latest, notes)
                val n = pending(app)
                if (n != null && p.getInt("notified", 0) < n.build) {
                    p.edit().putInt("notified", n.build).apply()
                    Notify.update(app, n)
                }
            } catch (_: Exception) {
                // brez povezave: poskusimo ob naslednjem tapu v polje
            }
        }, "diktat-update-bg").start()
    }

    @Volatile var text: String = ""
    @Volatile var busy: Boolean = false
    @Volatile var lastCheck: Long = 0L

    private val main = Handler(Looper.getMainLooper())
    private val listeners = ArrayList<() -> Unit>()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun addListener(l: () -> Unit) { main.post { if (!listeners.contains(l)) listeners.add(l) } }
    fun removeListener(l: () -> Unit) { main.post { listeners.remove(l) } }

    fun status(s: String, working: Boolean = false) {
        text = s
        busy = working
        main.post { for (l in ArrayList(listeners)) l() }
    }

    /** Stevilka builda te namestitve. GitHub jo ob gradnji vpise v versionCode (100 + build). */
    fun currentBuild(c: Context): Int = try {
        (c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode - 100L).toInt()
    } catch (_: Exception) {
        0
    }

    /** install = false: samo pogleda, ali je kaj novega. install = true: tudi prenese in ponudi namestitev. */
    fun check(c: Context, install: Boolean) {
        if (busy) return
        val app = c.applicationContext
        lastCheck = SystemClock.elapsedRealtime()
        status("Preverjam ...", true)
        Thread({
            try {
                val req = Request.Builder().url(API)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", AGENT)
                    .build()
                val body = client.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("GitHub je odgovoril s kodo " + r.code)
                    r.body?.string() ?: ""
                }
                val o = JSONObject(body)
                val latest = o.optString("tag_name").substringAfter("build-", "0").toIntOrNull() ?: 0
                var url = ""
                val assets = o.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        if (a.optString("name").endsWith(".apk")) url = a.optString("browser_download_url")
                    }
                }
                if (latest > 0) remember(app, latest, o.optString("body", ""))
                val cur = currentBuild(app)
                if (latest <= cur || url.isEmpty()) {
                    status("Imaš zadnjo verzijo (build $cur).")
                } else if (!install) {
                    status("Na voljo je build $latest (imaš $cur). Tapni Preveri posodobitve.")
                } else {
                    download(app, url, latest)
                }
            } catch (e: Exception) {
                status("Ni šlo: " + (e.message ?: "napaka povezave"))
            }
        }, "diktat-update").start()
    }

    private fun download(app: Context, url: String, build: Int) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(app.packageName)
        val id = installer.createSession(params)
        val session = installer.openSession(id)
        try {
            val req = Request.Builder().url(url).header("User-Agent", AGENT).build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw IOException("Prenos ni uspel, koda " + r.code)
                val b = r.body ?: throw IOException("Prazen prenos")
                val total = b.contentLength()
                session.openWrite("foqs-diktat.apk", 0, if (total > 0) total else -1L).use { out ->
                    val ins = b.byteStream()
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var last = 0L
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val now = SystemClock.uptimeMillis()
                        if (now - last > 200) {
                            last = now
                            val pct = if (total > 0) " " + (done * 100 / total) + " %" else ""
                            status("Prenašam build $build ...$pct", true)
                        }
                    }
                    session.fsync(out)
                }
            }
            val intent = Intent(app, InstallReceiver::class.java)
            var flags = PendingIntent.FLAG_UPDATE_CURRENT
            if (Build.VERSION.SDK_INT >= 31) flags = flags or PendingIntent.FLAG_MUTABLE
            val pending = PendingIntent.getBroadcast(app, id, intent, flags)
            status("Odpiram okno za posodobitev ...", true)
            session.commit(pending.intentSender)
        } catch (e: Exception) {
            try { session.abandon() } catch (_: Exception) {}
            throw e
        } finally {
            try { session.close() } catch (_: Exception) {}
        }
    }
}

/** Android sem sporoci, kaj se je zgodilo z namestitvijo. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
        when (st) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm: Intent? = i.getParcelableExtra(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try {
                        c.startActivity(confirm)
                        Updater.status("Potrdi posodobitev v oknu, ki se je odprlo.")
                    } catch (e: Exception) {
                        Updater.status("Okna za posodobitev ni bilo mogoče odpreti.")
                    }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.status("Posodobljeno.")
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.status("Posodobitev preklicana.")
            else -> {
                val msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ("koda $st")
                Updater.status("Namestitev ni uspela: $msg")
            }
        }
    }
}
