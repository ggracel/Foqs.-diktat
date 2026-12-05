package si.foqs.diktat

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.text.InputType
import android.view.inputmethod.EditorInfo

/**
 * Android 13 in novejsi: sistem storitvi sam pove, kdaj se zacne in kdaj konca vnos v polje za tekst.
 * To je isti signal, kot ga dobi tipkovnica, zato ne more "uiti" tako kot dogodki o oknih.
 * Besedila polja tu ne beremo. Zanima nas samo: ali je kurzor zdaj v polju za tekst ali ne.
 */
class DiktatInput(
    svc: AccessibilityService,
    private val onChange: (Boolean, String) -> Unit
) : InputMethod(svc) {

    override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        // TYPE_NULL: fokus je na necem, kar ni polje za tekst (gumb, seznam).
        val info = (attribute.packageName ?: "?") + " vrsta=0x" + Integer.toHexString(attribute.inputType) +
            (if (restarting) " ponovno" else "")
        onChange(attribute.inputType != InputType.TYPE_NULL, info)
    }

    override fun onFinishInput() {
        super.onFinishInput()
        onChange(false, "")
    }
}
