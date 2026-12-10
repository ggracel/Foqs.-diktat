package si.foqs.diktat

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build

/** Opomniki: ob uri, ki jo je uporabnik povedal, telefon pokaze obvestilo. Vse tece na telefonu. */
object Reminders {
    const val ACT_FIRE = "si.foqs.diktat.OPOMNIK"
    const val ACT_DONE = "si.foqs.diktat.OPOMNIK_OPRAVLJENO"
    const val ACT_LATER = "si.foqs.diktat.OPOMNIK_KASNEJE"
    private const val CHANNEL = "opomniki"

    private fun uri(id: Long): Uri = Uri.parse("foqs-zapisek://$id")
    private fun noteId(i: Intent?): Long = i?.data?.host?.toLongOrNull() ?: 0L
    private fun notifId(id: Long): Int = 1000 + (id % 1000000L).toInt()

    private fun alarmIntent(c: Context, id: Long): PendingIntent = PendingIntent.getBroadcast(
        c, 0, Intent(c, ReminderReceiver::class.java).setAction(ACT_FIRE).setData(uri(id)),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    fun cancel(c: Context, id: Long) {
        try {
            c.getSystemService(AlarmManager::class.java)?.cancel(alarmIntent(c, id))
            c.getSystemService(NotificationManager::class.java)?.cancel(notifId(id))
        } catch (_: Exception) {
        }
    }

    /** Nastavi ali odstrani opomnik glede na trenutno stanje zapisa. */
    fun schedule(c: Context, n: Note) {
        val app = c.applicationContext
        val due = n.type == Notes.REM && n.hasTime && !n.done && n.at > System.currentTimeMillis()
        if (!due || !Prefs.reminders(app)) {
            try { app.getSystemService(AlarmManager::class.java)?.cancel(alarmIntent(app, n.id)) } catch (_: Exception) {}
            return
        }
        try {
            val am = app.getSystemService(AlarmManager::class.java) ?: return
            val pi = alarmIntent(app, n.id)
            val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, n.at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, n.at, pi)
        } catch (_: Exception) {
            // brez dovoljenja za tocne alarme: poskusimo vsaj priblizno
            try {
                app.getSystemService(AlarmManager::class.java)
                    ?.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, n.at, alarmIntent(app, n.id))
            } catch (_: Exception) {
            }
        }
    }

    /** Po ponovnem zagonu telefona ali posodobitvi aplikacije sistem alarme pozabi: nastavimo jih znova. */
    fun rescheduleAll(c: Context) {
        try {
            for (n in Notes.all(c)) schedule(c, n)
        } catch (_: Exception) {
        }
    }

    fun handle(c: Context, intent: Intent?) {
        val app = c.applicationContext
        when (intent?.action) {
            ACT_FIRE -> fire(app, noteId(intent))
            ACT_DONE -> {
                val n = Notes.find(app, noteId(intent))
                if (n != null) {
                    Notes.setDone(n, true)
                    Notes.save(app)
                }
                cancel(app, noteId(intent))
            }
            ACT_LATER -> {
                val id = noteId(intent)
                cancel(app, id)
                val n = Notes.find(app, id)
                if (n != null) {
                    n.at = System.currentTimeMillis() + 3600000L
                    n.hasTime = true
                    Notes.setDone(n, false)
                    Notes.save(app)
                    schedule(app, n)
                }
            }
            else -> rescheduleAll(app)
        }
    }

    private fun fire(c: Context, id: Long) {
        val n = Notes.find(c, id) ?: return
        if (n.done || !Prefs.reminders(c)) return
        try {
            val nm = c.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Opomniki", NotificationManager.IMPORTANCE_HIGH)
            )
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val open = PendingIntent.getActivity(
                c, 0,
                Intent(c, HomeActivity::class.java).setData(uri(id)).putExtra(HomeActivity.EXTRA_NOTE, id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                flags
            )
            val done = PendingIntent.getBroadcast(
                c, 0, Intent(c, ReminderReceiver::class.java).setAction(ACT_DONE).setData(uri(id)), flags
            )
            val later = PendingIntent.getBroadcast(
                c, 0, Intent(c, ReminderReceiver::class.java).setAction(ACT_LATER).setData(uri(id)), flags
            )
            val icon = Icon.createWithResource(c, R.drawable.ic_mic)
            val text = if (n.k.isNotEmpty()) n.k else "Opomnik, ki si si ga nastavil."
            val b = Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_mic)
                .setColor(0xFF46BEC5.toInt())
                .setContentTitle(n.title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .addAction(Notification.Action.Builder(icon, "Čez 1 uro", later).build())
                .addAction(Notification.Action.Builder(icon, "Opravljeno", done).build())
            nm.notify(notifId(id), b.build())
        } catch (_: Exception) {
            // brez dovoljenja za obvestila opomnik ostane viden v aplikaciji
        }
    }
}

/** Sprejme alarm opomnika, gumba na obvestilu ter ponovni zagon telefona in posodobitev aplikacije. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        Reminders.handle(context, intent)
    }
}
