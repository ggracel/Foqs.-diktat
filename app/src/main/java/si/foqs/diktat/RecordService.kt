package si.foqs.diktat

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/**
 * Snema mikrofon in ga v zivo posilja na Soniox.
 * Mikrofon se odpre sele ob zacetku in zapre takoj po koncu.
 */
class RecordService : Service() {

    companion object {
        const val ACTION_START = "si.foqs.diktat.START"
        private const val CHANNEL = "diktat"
        private const val RATE = 16000
        private const val MAX_MS = 5 * 60 * 1000L
        private const val MODEL = "stt-rt-v6"

        @Volatile var instance: RecordService? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            // Mrtvo povezavo (menjava Wi-Fi in mobilnih podatkov) opazimo v nekaj sekundah, ne sele cez minute.
            .pingInterval(4, TimeUnit.SECONDS)
            .build()
    }

    private var ws: WebSocket? = null
    private var audioThread: Thread? = null

    @Volatile private var recording = false
    private var wsOpen = false
    private var endRequested = false
    private var endSent = false
    private val pending = ArrayList<ByteArray>()

    private val finalText = StringBuilder()
    private var partial = ""
    private var liveInserted = 0
    private var liveBroken = false
    private var delivered = true
    private var session = 0
    @Volatile private var audioBytes = 0L
    @Volatile private var everOpen = false

    // Samodejni konec: kdaj se je prepis nazadnje spremenil in kdaj je bil mikrofon nazadnje glasen.
    @Volatile private var lastTextAt = 0L
    @Volatile private var lastLoudAt = 0L
    @Volatile private var heardText = false
    private var autoTick: Runnable? = null

    // Slog zapisa: po koncu diktiranja caka na preoblikovano besedilo s streznika.
    private var styling = false
    private var accountMode = false

    // Ponovna povezava sredi diktiranja: zvok, ki ga streznik se ni dokoncno prepisal, hranimo in posljemo znova.
    @Volatile private var connGen = 0
    private var reconnects = 0
    private var lastKey = ""
    private var lastHost = ""
    private val sent = java.util.ArrayDeque<ByteArray>()
    private var sentBase = 0L
    private var sentBytes = 0L
    private var sawEndMs = false
    private var liveFails = 0
    private var liveRetryAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onDestroy() {
        recording = false
        try { ws?.cancel() } catch (_: Exception) {}
        main.removeCallbacksAndMessages(null)
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!goForeground()) {
            Dictation.set(Dictation.State.ERROR, "Ni dovoljenja za mikrofon")
            stopSelf()
            return START_NOT_STICKY
        }
        if (styling) {
            // Besedilo se ravno preoblikuje v slog: novega diktiranja ne zacnemo, da se nic ne izgubi.
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_START && !recording && delivered) {
            begin()
        } else if (!recording && delivered) {
            finishService()
        }
        return START_NOT_STICKY
    }

    /** Podrobnosti o racunu pri ponudniku vidi samo lastnik. Ostali dobijo nevtralno sporocilo. */
    private fun ownerOnly(detail: String): String =
        if (Account.isAdminCached(applicationContext)) detail else "Diktiranje trenutno ni na voljo"

    private fun goForeground(): Boolean {
        return try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Diktiranje", NotificationManager.IMPORTANCE_LOW)
            )
            val n: Notification = Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("foqs. diktat posluša")
                .setOngoing(true)
                .build()
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            true
        } catch (e: Exception) {
            false
        }
    }

    // ---------------------------------------------------------------- zacetek

    private fun begin() {
        if (!Account.loggedIn(this)) {
            fail("Najprej se prijavi")
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            fail("Ni dovoljenja za mikrofon")
            return
        }

        session++
        val mySession = session
        synchronized(lock) {
            pending.clear()
            finalText.setLength(0)
            partial = ""
            wsOpen = false
            endRequested = false
            endSent = false
            sent.clear()
            sentBase = 0L
            sentBytes = 0L
            sawEndMs = false
        }
        reconnects = 0
        liveFails = 0
        liveRetryAt = 0L
        liveInserted = 0
        liveBroken = false
        audioBytes = 0L
        everOpen = false
        delivered = false
        recording = true
        Dictation.preview = ""
        Dictation.liveText = ""
        Dictation.liveFinal = 0
        Dictation.level = 0f
        Dictation.set(Dictation.State.LISTENING)
        Dictation.buzz(this, false)

        // Mikrofon zacne takoj, zvok se hrani, dokler povezava ne stece.
        audioThread = Thread({ recordLoop(mySession) }, "diktat-mic").also { it.start() }

        // Zacasen kljuc pride s streznika (obicajno je ze pripravljen, ker ga zahtevamo ob odprtju tipkovnice).
        accountMode = true
        val app = applicationContext
        Thread({
            val r = Account.sonioxKey(app)
            main.post {
                if (session != mySession || delivered) return@post
                if (r.key.isEmpty()) {
                    recording = false
                    fail(r.error)
                } else {
                    connect(mySession, r.key, r.host)
                }
            }
        }, "diktat-key").start()
        main.postDelayed({ if (session == mySession) stopDictation() }, MAX_MS)
        startAutoStop(mySession)
    }

    private fun connect(mySession: Int, key: String, host: String) {
        lastKey = key
        lastHost = host
        val gen = ++connGen
        val req = Request.Builder()
            .url("wss://$host/transcribe-websocket")
            .header("Authorization", "Bearer $key")
            .build()
        ws = client.newWebSocket(req, Listener(mySession, gen))
    }

    /** Zapomni si poslan zvok (najvec zadnjo minuto), da ga ob prekinitvi lahko posljemo znova. Klici pod lock. */
    private fun keep(chunk: ByteArray) {
        sent.addLast(chunk)
        sentBytes += chunk.size
        while (sentBytes > 60L * 32000L && sent.size > 1) {
            val f = sent.removeFirst()
            sentBytes -= f.size
            sentBase += f.size
        }
    }

    /**
     * Povezava je padla sredi diktiranja (na primer preklop med Wi-Fi in mobilnimi podatki).
     * Ze prepisano besedilo ostane, mikrofon tece naprej, zvok se hrani in gre na novo povezavo.
     */
    private fun tryReconnect(mySession: Int): Boolean {
        if (!everOpen || reconnects >= 3 || lastKey.isEmpty()) return false
        synchronized(lock) {
            if (endSent) return false
            reconnects++
            wsOpen = false
            if (sawEndMs) {
                // se neprepisan zvok gre na zacetek cakalne vrste
                pending.addAll(0, sent)
            } else if (partial.isNotEmpty()) {
                finalText.append(partial)
            }
            partial = ""
            if (finalText.isNotEmpty() && !finalText.last().isWhitespace()) finalText.append(' ')
            sent.clear()
            sentBase = 0L
            sentBytes = 0L
        }
        // Stara povezava od tu naprej ne steje vec; nova se odpre po kratkem premoru, da se omrezje ujame.
        connGen++
        try { ws?.cancel() } catch (_: Exception) {}
        ws = null
        main.postDelayed({
            if (session == mySession && !delivered) connect(mySession, lastKey, lastHost)
        }, 500L * reconnects)
        return true
    }

    @SuppressLint("MissingPermission")
    private fun recordLoop(mySession: Int) {
        var rec: AudioRecord? = null
        var error: String? = null
        try {
            val min = AudioRecord.getMinBufferSize(
                RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(min, 6400)
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                error = "Mikrofon ni na voljo"
            } else {
                rec.startRecording()
                val buf = ByteArray(3200) // 100 ms
                while (recording && session == mySession) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n > 0) {
                        audioBytes += n
                        Dictation.level = rms(buf, n)
                        if (Dictation.level > 0.08f) lastLoudAt = SystemClock.elapsedRealtime()
                        sendAudio(buf.copyOf(n))
                    } else if (n < 0) {
                        error = "Mikrofon se je prekinil"
                        break
                    }
                }
            }
        } catch (e: Exception) {
            error = "Mikrofon ni na voljo"
        } finally {
            try { rec?.stop() } catch (_: Exception) {}
            try { rec?.release() } catch (_: Exception) {}
        }
        Dictation.level = 0f
        val err = error
        main.post {
            if (session != mySession) return@post
            if (err != null && recording) {
                recording = false
                fail(err)
            } else {
                endStream(mySession)
            }
        }
    }

    private fun rms(buf: ByteArray, n: Int): Float {
        var sum = 0.0
        var count = 0
        var i = 0
        while (i + 1 < n) {
            val s = (buf[i].toInt() and 0xff) or (buf[i + 1].toInt() shl 8)
            sum += (s * s).toDouble()
            count++
            i += 2
        }
        if (count == 0) return 0f
        val r = sqrt(sum / count) / 32768.0
        return (r * 6.0).coerceIn(0.0, 1.0).toFloat()
    }

    private fun sendAudio(chunk: ByteArray) {
        synchronized(lock) {
            if (wsOpen) {
                ws?.send(chunk.toByteString(0, chunk.size))
                keep(chunk)
            } else {
                // Povezava se se vzpostavlja: zvok hranimo, da se prve besede ne izgubijo.
                pending.add(chunk)
            }
        }
    }

    // ---------------------------------------------------------------- konec

    /** Klice se ob drugem pritisku. */
    fun stopDictation() {
        if (!recording) return
        recording = false
        Dictation.set(Dictation.State.FINISHING)
    }

    private fun endStream(mySession: Int) {
        synchronized(lock) {
            endRequested = true
            if (wsOpen && !endSent) {
                endSent = true
                ws?.send("") // prazno besedilno sporocilo zakljuci tok
            }
        }
        main.postDelayed({ if (session == mySession) deliver() }, 6000)
    }

    private inner class Listener(private val mySession: Int, private val gen: Int) : WebSocketListener() {

        override fun onOpen(webSocket: WebSocket, response: Response) {
            val cfg = JSONObject()
                .put("model", MODEL)
                .put("audio_format", "pcm_s16le")
                .put("sample_rate", RATE)
                .put("num_channels", 1)
                .put("language_hints", JSONArray().put("sl").put("en"))
            synchronized(lock) {
                if (gen != connGen || session != mySession) {
                    webSocket.cancel()
                    return
                }
                webSocket.send(cfg.toString())
                for (c in pending) {
                    webSocket.send(c.toByteString(0, c.size))
                    keep(c)
                }
                pending.clear()
                wsOpen = true
                everOpen = true
                if (endRequested && !endSent) {
                    endSent = true
                    webSocket.send("")
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (session != mySession || gen != connGen) return
            val o = try { JSONObject(text) } catch (e: Exception) { return }

            if (o.has("error_code")) {
                val code = o.optInt("error_code")
                val msg = when (code) {
                    401 -> ownerOnly("Napačen Soniox ključ ali regija")
                    402 -> ownerOnly("Na Soniox računu ni kredita")
                    429 -> "Preveč zahtev, poskusi čez minuto"
                    else -> ownerOnly("Soniox napaka $code")
                }
                main.post { if (session == mySession) failOrSalvage(msg) }
                return
            }

            val tokens = o.optJSONArray("tokens")
            if (tokens != null) {
                val np = StringBuilder()
                synchronized(lock) {
                    for (i in 0 until tokens.length()) {
                        val t = tokens.optJSONObject(i) ?: continue
                        val tx = t.optString("text", "")
                        if (tx.isEmpty() || (tx.startsWith("<") && tx.endsWith(">"))) continue
                        if (t.optBoolean("is_final", false)) {
                            finalText.append(tx)
                            val end = t.optLong("end_ms", -1L)
                            if (end >= 0L) {
                                // Zvok do te tocke je dokoncno prepisan, hraniti ga ni vec treba.
                                sawEndMs = true
                                val doneBytes = end * 32L
                                while (sent.isNotEmpty() && sentBase + sent.peekFirst().size <= doneBytes) {
                                    val f = sent.removeFirst()
                                    sentBytes -= f.size
                                    sentBase += f.size
                                }
                            }
                        } else {
                            np.append(tx)
                        }
                    }
                    partial = np.toString()
                    val ft = finalText.toString()
                    Dictation.liveFinal = ft.length
                    val combined = ft + partial
                    if (combined != Dictation.liveText) {
                        lastTextAt = SystemClock.elapsedRealtime()
                        if (combined.isNotBlank()) heardText = true
                    }
                    Dictation.liveText = combined
                    Dictation.preview = (ft + partial).trim().takeLast(110)
                }
                Dictation.notifyUi()
                if (Prefs.live(this@RecordService)) {
                    main.post { if (session == mySession) flushLive() }
                }
            }

            if (o.optBoolean("finished", false)) {
                main.post { if (session == mySession) deliver() }
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            main.post { if (session == mySession && gen == connGen) deliver() }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val msg = when (response?.code) {
                401, 403 -> ownerOnly("Napačen Soniox ključ ali regija")
                402 -> ownerOnly("Na Soniox računu ni kredita")
                else -> "Ni povezave. Poskusi znova."
            }
            val network = response == null
            main.post {
                if (session != mySession || gen != connGen || delivered) return@post
                // Padec omrezja sredi diktiranja: poskusi nadaljevati, namesto da se vse ustavi.
                if (network && tryReconnect(mySession)) return@post
                failOrSalvage(msg)
            }
        }
    }

    /** Nacin "vpisuj sproti": vpise samo ze dokoncne besede. */
    private fun flushLive() {
        if (delivered || liveBroken) return
        // Preizkus sloga: besedilo se ne vpisuje nikamor.
        if (Dictation.capture != null) return
        // S slogom se besedilo vpise sele na koncu, ko je preoblikovano. Sproti bi vpisali surovega.
        if (Prefs.style(this) != "none") return
        if (SystemClock.elapsedRealtime() < liveRetryAt) return
        val svc = DiktatA11yService.instance ?: return
        val full = synchronized(lock) { finalText.toString() }
        if (full.length <= liveInserted) return
        var chunk = full.substring(liveInserted)
        if (liveInserted == 0) chunk = chunk.trimStart()
        if (chunk.isBlank()) return
        if (svc.insert(chunk, liveInserted == 0)) {
            liveInserted = full.length
            liveFails = 0
        } else {
            // En neuspel vpis (polje je za hip izgubilo fokus) ne sme ustaviti sprotnega vpisa do konca.
            liveFails++
            liveRetryAt = SystemClock.elapsedRealtime() + 800L
            if (liveFails >= 6) liveBroken = true
        }
    }

    /** styled: besedilo, ki se je vrnilo iz sloga (ali surovo, ce slog ni uspel). null: prvi klic. */
    private fun deliver(styled: String? = null) {
        if (styled == null) {
            if (delivered) return
            delivered = true
            recording = false
        }

        val all = synchronized(lock) { finalText.toString() + partial }
        val raw = all.trim()
        val rest = if (liveInserted > 0 && liveInserted <= all.length) all.substring(liveInserted) else all

        if (raw.isEmpty()) {
            Dictation.set(Dictation.State.ERROR, "Nič nisem slišal")
            finishService()
            return
        }

        // Preizkus sloga v nastavitvah: surov prepis gre nastavitvam, nikamor se ne vpise in ne kopira.
        val cap = Dictation.capture
        if (cap != null && styled == null) {
            Dictation.capture = null
            Dictation.preview = ""
            Dictation.set(Dictation.State.IDLE)
            Dictation.buzz(this, true)
            try { cap(raw) } catch (_: Exception) {}
            finishService()
            return
        }

        // Slog zapisa (ce ga je uporabnik vklopil): besedilo gre najprej na streznik, vpise se preoblikovano.
        // Ce slog ne uspe ali traja predolgo, se vpise surov prepis. Diktat se nikoli ne izgubi.
        val style = Prefs.style(this)
        if (styled == null && style != "none" && liveInserted == 0) {
            styling = true
            Dictation.set(Dictation.State.FINISHING)
            val mySession = session
            val app = applicationContext
            Thread({
                val out = Account.restyle(app, raw, style)
                main.post {
                    if (session == mySession && styling) {
                        styling = false
                        deliver(out ?: raw)
                    }
                }
            }, "diktat-style").start()
            main.postDelayed({
                if (session == mySession && styling) {
                    styling = false
                    deliver(raw)
                }
            }, 10_000L)
            return
        }
        val full = styled ?: raw

        val svc = DiktatA11yService.instance
        var ok = false
        if (svc != null) {
            if (liveInserted > 0) {
                val r = rest.trimEnd()
                ok = if (r.isBlank()) true else svc.insert(r, false)
            } else {
                ok = svc.insert(full, true)
            }
        }
        if (ok && Prefs.clearClip(this)) {
            // Zasebnost: po uspesnem vpisu tekst ne ostane v odloziscu.
            DiktatA11yService.clearClipSoon(this)
        } else {
            // Celoten tekst gre v odlozisce, da ga lahko prilepis sam ali se kam drugam.
            DiktatA11yService.copy(this, full)
        }
        if (ok) Prefs.setTested(this, true)

        Dictation.preview = full.takeLast(110)
        Dictation.set(if (ok) Dictation.State.DONE else Dictation.State.COPIED)
        Dictation.buzz(this, true)
        finishService()
    }

    private fun failOrSalvage(msg: String) {
        if (delivered) return
        val have = synchronized(lock) { (finalText.toString() + partial).isNotBlank() }
        if (have) {
            deliver()
        } else {
            recording = false
            fail(msg)
        }
    }

    private fun fail(msg: String) {
        delivered = true
        recording = false
        Dictation.set(Dictation.State.ERROR, msg)
        Dictation.buzz(this, true)
        finishService()
    }

    /** 16 kHz, 16 bitov, mono = 32.000 bajtov na sekundo. Steje samo, ce je povezava res stekla. */
    private fun recordUsage() {
        if (everOpen && audioBytes > 0L) {
            val secs = audioBytes / 32000.0
            Usage.add(this, secs)
            if (accountMode) Account.report(this, secs)
        }
        audioBytes = 0L
        everOpen = false
    }

    /**
     * Samodejni konec (stikalo v nastavitvah): ko uporabnik utihne, se diktiranje zakljuci samo.
     * Tisina pomeni: prepis se ze nekaj casa ne spreminja IN mikrofon je tiho. Oboje skupaj zato,
     * da pocasna povezava (besede zamujajo, ti pa se govoris) diktiranja ne prekine sredi stavka.
     */
    private fun startAutoStop(mySession: Int) {
        if (!Prefs.autoStop(this)) return
        // Glavni zaslon (zapiski): vedno tap za zacetek in tap za konec, ne glede na stikalo.
        if (Dictation.capture != null) return
        val pauseMs = (Prefs.autoPause(this) * 1000f).toLong()
        val now = SystemClock.elapsedRealtime()
        lastTextAt = now
        lastLoudAt = now
        heardText = false
        val started = now
        val tick = object : Runnable {
            override fun run() {
                if (session != mySession || !recording) return
                val t = SystemClock.elapsedRealtime()
                val open = synchronized(lock) { wsOpen }
                if (!open) {
                    // med vzpostavljanjem ali ponovno povezavo ne sodimo o tisini
                    lastTextAt = t
                } else if (heardText) {
                    val noText = t - lastTextAt
                    val quiet = t - lastLoudAt
                    if (noText >= pauseMs && (quiet >= pauseMs * 6 / 10 || noText >= pauseMs + 4000L)) {
                        stopDictation()
                        return
                    }
                } else if (t - started >= 12_000L && t - lastLoudAt >= 6_000L) {
                    // 12 sekund brez ene same besede: mikrofon ne ostane odprt v prazno
                    stopDictation()
                    return
                }
                main.postDelayed(this, 200)
            }
        }
        autoTick = tick
        main.postDelayed(tick, 200)
    }

    private fun finishService() {
        styling = false
        // preizkus sloga velja samo za en narek: po koncu (tudi ob napaki) ne sme ostati nastavljen
        Dictation.capture = null
        recordUsage()
        session++
        main.removeCallbacksAndMessages(null)
        try { ws?.close(1000, null) } catch (_: Exception) {}
        ws = null
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
    }
}
