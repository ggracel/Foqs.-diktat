package si.foqs.diktat

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle

/**
 * Nevidni sprozilec. Odpre ga dvojni pritisk stranskega gumba ali plavajoc mikrofon.
 * Prvi klic zacne snemanje, drugi ga ustavi in vpise tekst. Takoj se zapre,
 * da kurzor ostane v aplikaciji, kjer si bil.
 */
class TriggerActivity : Activity() {

    companion object {
        const val EXTRA_FORCE = "force"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val svc = DiktatA11yService.instance
        val ready = Prefs.hasKeySource(this) &&
            svc != null &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        val busy = Dictation.state == Dictation.State.LISTENING ||
            Dictation.state == Dictation.State.FINISHING
        val force = intent?.getBooleanExtra(EXTRA_FORCE, false) == true

        if (!Prefs.hasKeySource(this)) {
            // Ni prijave: najprej prijavno okno.
            startActivity(
                Intent(this, LoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } else if (!ready) {
            // Nekaj se manjka: vodic pokaze tocno kateri korak.
            startActivity(
                Intent(this, GuideActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } else if (!busy && !force && svc != null && svc.onHomeScreen() && !svc.hasInput()) {
            // Tap na ikono z domacega zaslona: tam ni kam pisati, zato odpremo glavni zaslon z zapiski.
            openHome()
        } else {
            Dictation.toggle(this)
        }

        finish()
        overridePendingTransition(0, 0)
    }

    private fun openHome() {
        startActivity(
            Intent(this, HomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
    }
}
