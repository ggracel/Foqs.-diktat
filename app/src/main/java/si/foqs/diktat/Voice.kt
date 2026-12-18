package si.foqs.diktat

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import java.io.File

/**
 * Glasovni odgovor pomocnika. Besedilo gre na nas streznik, ta ga s Soniox glasom pretvori v govor.
 * Posnetek se predvaja in takoj izbrise, nicesar ne hranimo.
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
            val (audio, err) = try { Account.speech(app, text, Prefs.voiceId(app)) } catch (_: Exception) { Pair(null, "Glas ni na voljo") }
            if (my != seq) return@Thread
            if (audio == null) {
                main.post { done?.invoke(err) }
                return@Thread
            }
            val f = File(app.cacheDir, "glas-$my.mp3")
            try {
                f.writeBytes(audio)
            } catch (_: Exception) {
                main.post { done?.invoke("Glasu ni bilo mogoče shraniti") }
                return@Thread
            }
            main.post {
                if (my != seq) {
                    f.delete()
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
                    p.setDataSource(f.absolutePath)
                    p.setOnCompletionListener {
                        it.release()
                        if (player === it) player = null
                        f.delete()
                    }
                    p.setOnErrorListener { mp, _, _ ->
                        mp.release()
                        if (player === mp) player = null
                        f.delete()
                        true
                    }
                    p.prepare()
                    p.start()
                    player = p
                    done?.invoke("")
                } catch (_: Exception) {
                    f.delete()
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
