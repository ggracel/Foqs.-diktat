package si.foqs.diktat

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper

/**
 * Glasovni odgovor pomocnika. Besedilo gre na nas streznik, ta ga s Soniox glasom pretvarja v govor
 * in zvok posilja sproti. Predvajanje se zacne takoj, nicesar ne shranjujemo.
 */
object Voice {

    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    @Volatile private var seq = 0

    /** Prebere besedilo, ce je glas vklopljen (ali ce je force = true, npr. pri preizkusu). */
    fun say(c: Context, text: String, force: Boolean = false, done: ((String) -> Unit)? = null) {
        if (text.isBlank()) return
        if (!force && !Prefs.voiceOn(c)) return
        val app = c.applicationContext
        val my = ++seq
        Thread({
            // prijavni zeton po potrebi osvezimo, zato izven glavne niti
            val src = try { Account.speechSource(app, text, Prefs.voiceId(app)) } catch (_: Exception) { null }
            main.post {
                if (my != seq) return@post
                if (src == null) {
                    done?.invoke("Najprej se prijavi")
                    return@post
                }
                stop()
                try {
                    val p = MediaPlayer()
                    p.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    p.setDataSource(app, src.first, src.second)
                    p.setOnPreparedListener {
                        if (my == seq && player === it) {
                            it.start()
                            done?.invoke("")
                        } else {
                            it.release()
                        }
                    }
                    p.setOnCompletionListener {
                        if (player === it) player = null
                        it.release()
                    }
                    p.setOnErrorListener { mp, _, _ ->
                        if (player === mp) player = null
                        mp.release()
                        if (my == seq) done?.invoke("Glas trenutno ni na voljo")
                        true
                    }
                    player = p
                    p.prepareAsync()
                } catch (_: Exception) {
                    done?.invoke("Glasu ni bilo mogoče predvajati")
                }
            }
        }, "diktat-glas").start()
    }

    fun stop() {
        val p = player ?: return
        player = null
        try {
            p.stop()
        } catch (_: Exception) {
        }
        try {
            p.release()
        } catch (_: Exception) {
        }
    }

    /** Prekine tudi odgovor, ki se se nalaga. */
    fun cancel() {
        seq++
        stop()
    }
}
