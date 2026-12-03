package si.foqs.diktat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon

/** Obvestilo lastniku, da nekdo caka na odobritev dostopa. Ostali uporabniki ga nikoli ne dobijo. */
object Notify {

    private const val CHANNEL = "prosnje"
    private const val ID = 41
    const val EXTRA_TAB = "tab"
    const val EXTRA_UPDATE = "update"
    private const val CHANNEL_UPDATE = "posodobitve"
    const val ID_UPDATE = 42

    /** Obvestilo, da je na voljo nova verzija. Tap ali Posodobi odpre okno z novostmi v aplikaciji. */
    fun update(c: Context, n: Updater.News) {
        try {
            val nm = c.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_UPDATE, "Posodobitve", NotificationManager.IMPORTANCE_DEFAULT)
            )
            val open = Intent(c, SettingsActivity::class.java)
                .putExtra(EXTRA_UPDATE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val openPi = PendingIntent.getActivity(
                c, 3, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val laterPi = PendingIntent.getBroadcast(
                c, 4, Intent(c, UpdateLaterReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val icon = Icon.createWithResource(c, R.drawable.ic_mic)
            val first = if (n.notes.isNotEmpty()) n.notes[0] else "Tapni za posodobitev."
            val big = if (n.notes.isNotEmpty()) n.notes.joinToString("\n") { "\u2022 $it" } else first
            val b = Notification.Builder(c, CHANNEL_UPDATE)
                .setSmallIcon(R.drawable.ic_mic)
                .setColor(0xFF46BEC5.toInt())
                .setContentTitle("Na voljo je verzija " + n.label())
                .setContentText(first)
                .setStyle(Notification.BigTextStyle().bigText(big))
                .setContentIntent(openPi)
                .setAutoCancel(true)
                .addAction(Notification.Action.Builder(icon, "Kasneje", laterPi).build())
                .addAction(Notification.Action.Builder(icon, "Posodobi", openPi).build())
            nm.notify(ID_UPDATE, b.build())
        } catch (_: Exception) {
            // brez dovoljenja za obvestila novost se vedno pokaze okno v aplikaciji
        }
    }

    fun cancelUpdate(c: Context) {
        try { c.getSystemService(NotificationManager::class.java)?.cancel(ID_UPDATE) } catch (_: Exception) {}
    }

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

/** Gumb Kasneje na obvestilu o novi verziji: obvestilo se samo umakne. */
class UpdateLaterReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        Notify.cancelUpdate(context)
    }
}
