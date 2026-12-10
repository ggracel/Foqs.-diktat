package si.foqs.diktat

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.View
import android.widget.RemoteViews

/**
 * Widget na domacem zaslonu: gumb za govor in naslednji trije odprti zapisi.
 * Tap na gumb odpre aplikacijo in takoj zacne narek. Tap na krogec zapis odkljuka.
 * Podatke bere s telefona, enako kot aplikacija. Na streznik ne gre nic.
 */
class NotesWidget : AppWidgetProvider() {

    companion object {
        const val ACT_TOGGLE = "si.foqs.diktat.WIDGET_OPRAVLJENO"
        private val ROWS = intArrayOf(R.id.w_row1, R.id.w_row2, R.id.w_row3)
        private val CHECKS = intArrayOf(R.id.w_ck1, R.id.w_ck2, R.id.w_ck3)
        private val TITLES = intArrayOf(R.id.w_t1, R.id.w_t2, R.id.w_t3)
        private val WHENS = intArrayOf(R.id.w_w1, R.id.w_w2, R.id.w_w3)
        private var orbBitmap: Bitmap? = null

        /** Osvezi vse postavljene widgete. Klice se ob vsaki spremembi zapiskov. */
        fun refresh(c: Context) {
            try {
                val app = c.applicationContext
                val mgr = AppWidgetManager.getInstance(app) ?: return
                val ids = mgr.getAppWidgetIds(ComponentName(app, NotesWidget::class.java))
                if (ids == null || ids.isEmpty()) return
                val views = build(app)
                for (id in ids) mgr.updateAppWidget(id, views)
            } catch (_: Exception) {
            }
        }

        /** Gumb v widgetu je slika prave steklene krogle iz aplikacije (v widgetu se ne more vrteti). */
        private fun orb(c: Context): Bitmap? {
            val have = orbBitmap
            if (have != null) return have
            return try {
                val d = c.resources.displayMetrics.density
                val size = (110f * d).toInt()
                val v = OrbView(c)
                v.plain = true // v widgetu brez sija, sicer bi bil odrezan v kvadrat
                val spec = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
                v.measure(spec, spec)
                v.layout(0, 0, size, size)
                val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                v.draw(Canvas(bmp))
                orbBitmap = bmp
                bmp
            } catch (_: Exception) {
                null
            }
        }

        private fun build(c: Context): RemoteViews {
            val rv = RemoteViews(c.packageName, R.layout.widget_notes)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val top = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP

            val bmp = orb(c)
            if (bmp != null) rv.setImageViewBitmap(R.id.w_orb, bmp)
            else rv.setImageViewResource(R.id.w_orb, R.drawable.ic_mic)

            // gumb: odpre aplikacijo in takoj zacne narek
            rv.setOnClickPendingIntent(
                R.id.w_orb,
                PendingIntent.getActivity(
                    c, 0,
                    Intent(c, HomeActivity::class.java).setData(Uri.parse("foqs-widget://govor"))
                        .putExtra(HomeActivity.EXTRA_RECORD, true).addFlags(top),
                    flags
                )
            )
            // tap drugje: odpre zapiske
            rv.setOnClickPendingIntent(
                android.R.id.background,
                PendingIntent.getActivity(
                    c, 0, Intent(c, HomeActivity::class.java).setData(Uri.parse("foqs-widget://odpri")).addFlags(top), flags
                )
            )

            var loggedIn = false
            var open: List<Note> = emptyList()
            try {
                loggedIn = Account.loggedIn(c)
                if (loggedIn) {
                    // odprta opravila in opomniki: najprej tisti z datumom (najblizji prvi), nato ostali
                    open = Notes.all(c).filter { !it.done && it.type != Notes.NOTE }
                        .sortedWith(compareBy<Note> { if (it.at > 0L) 0 else 1 }.thenBy { if (it.at > 0L) it.at else -it.created })
                }
            } catch (_: Exception) {
            }

            val n = open.size
            rv.setTextViewText(
                R.id.w_count,
                if (!loggedIn) "Tapni za prijavo"
                else n.toString() + " odprt" + when (n) {
                    1 -> "o"
                    2 -> "i"
                    3, 4 -> "a"
                    else -> "ih"
                }
            )
            for (i in 0 until 3) {
                if (i < n) {
                    val note = open[i]
                    val uri = Uri.parse("foqs-zapisek://" + note.id)
                    rv.setViewVisibility(ROWS[i], View.VISIBLE)
                    rv.setTextViewText(TITLES[i], note.title)
                    val w = Notes.whenText(note)
                    rv.setViewVisibility(WHENS[i], if (w.isEmpty()) View.GONE else View.VISIBLE)
                    rv.setTextViewText(WHENS[i], w)
                    rv.setOnClickPendingIntent(
                        CHECKS[i],
                        PendingIntent.getBroadcast(
                            c, 0, Intent(c, NotesWidget::class.java).setAction(ACT_TOGGLE).setData(uri), flags
                        )
                    )
                    rv.setOnClickPendingIntent(
                        TITLES[i],
                        PendingIntent.getActivity(
                            c, 0,
                            Intent(c, HomeActivity::class.java).setData(uri)
                                .putExtra(HomeActivity.EXTRA_NOTE, note.id).addFlags(top),
                            flags
                        )
                    )
                } else {
                    rv.setViewVisibility(ROWS[i], View.GONE)
                }
            }
            rv.setViewVisibility(R.id.w_empty, if (n == 0 && loggedIn) View.VISIBLE else View.GONE)
            return rv
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        refresh(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACT_TOGGLE) {
            val id = intent.data?.host?.toLongOrNull() ?: 0L
            val n = Notes.find(context, id)
            if (n != null) {
                Notes.setDone(n, true)
                Notes.save(context) // shranjevanje samo osvezi widget
                Reminders.cancel(context, id)
            }
            return
        }
        super.onReceive(context, intent)
    }
}
