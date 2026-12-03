package si.foqs.diktat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/** Obvestilo lastniku, da nekdo caka na odobritev dostopa. Ostali uporabniki ga nikoli ne dobijo. */
object Notify {

    private const val CHANNEL = "prosnje"
    private const val ID = 41
    const val EXTRA_TAB = "tab"

    fun pending(c: Context, count: Int, latest: String) {
        try {
            val nm = c.getSystemService(NotificationManager::class.java) ?: return
            val sp = c.getSharedPreferences("notify", Context.MODE_PRIVATE)
            if (count <= 0) {
                nm.cancel(ID)
                sp.edit().remove("sig").apply()
                return
            }
            // Isto stanje javi samo enkrat, da obvestilo ne skace ob vsakem preverjanju.
            val sig = "$count|$latest"
            if (sp.getString("sig", "") == sig) return
            sp.edit().putString("sig", sig).apply()

            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Prošnje za dostop", NotificationManager.IMPORTANCE_DEFAULT)
            )
            val open = Intent(c, SettingsActivity::class.java)
                .putExtra(EXTRA_TAB, 1)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pi = PendingIntent.getActivity(
                c, 2, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val title = if (count == 1) "Nova prošnja za dostop" else "$count ljudi čaka na odobritev"
            val text = if (count == 1 && latest.isNotEmpty()) "$latest čaka na tvojo odobritev."
            else "Tapni in odobri v zavihku Poraba."
            val n: Notification = Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(ID, n)
        } catch (_: Exception) {
            // brez dovoljenja za obvestila se prosnja se vedno vidi v zavihku Poraba
        }
    }
}
