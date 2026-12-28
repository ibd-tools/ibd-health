package io.github.ibd_tools.ibdhealth

import android.Manifest
import android.app.NotificationChannel
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlin.concurrent.thread

internal object StoolWidgetIds {
    const val ACTION_ADD = "io.github.ibd_tools.ibdhealth.STOOL_ADD"
    const val ACTION_BLOOD = "io.github.ibd_tools.ibdhealth.STOOL_BLOOD"
    const val ACTION_MUCUS = "io.github.ibd_tools.ibdhealth.STOOL_MUCUS"
    const val ACTION_UNDO = "io.github.ibd_tools.ibdhealth.STOOL_UNDO"
    const val EXTRA_BRISTOL = "bristol"
    const val EXTRA_ID = "entryId"
    const val ACTION_RESET = "io.github.ibd_tools.ibdhealth.STOOL_RESET"
    const val CHANNEL = "stool_quick_v2"
    const val OLD_CHANNEL = "stool_quick"
    const val HIGHLIGHT_MS = 1500L
    const val NOTIFICATION_ID = 7101
    const val COOLDOWN_MS = 3000L
    const val TIMEOUT_MS = 6000L
    const val TIMEOUT_BLOOD_MS = 3000L
}

class StoolWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        renderStoolWidgets(context, 0)
    }
}

class StoolColumnWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        renderStoolWidgets(context, 0)
    }
}

private val BTN_IDS = intArrayOf(R.id.btn1, R.id.btn2, R.id.btn3, R.id.btn4, R.id.btn5, R.id.btn6, R.id.btn7)

/** Draws all widgets; [active] 1..7 briefly highlights the tapped button (check mark). */
internal fun renderStoolWidgets(context: Context, active: Int) {
    val manager = AppWidgetManager.getInstance(context)
    render(context, manager, StoolWidgetProvider::class.java, R.layout.widget_stool, active)
    render(context, manager, StoolColumnWidgetProvider::class.java, R.layout.widget_stool_col, active)
}

private fun render(context: Context, manager: AppWidgetManager, provider: Class<*>, layout: Int, active: Int) {
    val ids = manager.getAppWidgetIds(ComponentName(context, provider))
    for (widgetId in ids) {
        val views = RemoteViews(context.packageName, layout)
        for (b in 1..7) {
            val intent = Intent(context, StoolWidgetReceiver::class.java)
                .setAction(StoolWidgetIds.ACTION_ADD)
                .putExtra(StoolWidgetIds.EXTRA_BRISTOL, b)
            val pi = PendingIntent.getBroadcast(
                context, b, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            views.setOnClickPendingIntent(BTN_IDS[b - 1], pi)
            views.setContentDescription(BTN_IDS[b - 1], StoolNotificationText.buttonDescription(b).resolve(context))
            // Always set all properties: the launcher applies identical layouts only as a change
            val on = b == active
            views.setTextViewText(BTN_IDS[b - 1], if (on) "\u2713" else b.toString())
            views.setInt(BTN_IDS[b - 1], "setBackgroundResource",
                if (on) R.drawable.widget_btn_bg_active else R.drawable.widget_btn_bg)
            views.setTextColor(BTN_IDS[b - 1],
                context.getColor(if (on) R.color.widget_btn_active_text else R.color.widget_btn_text))
        }
        manager.updateAppWidget(widgetId, views)
    }
}

class StoolWidgetReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val app = context.applicationContext
        if (action == StoolWidgetIds.ACTION_RESET) {
            renderStoolWidgets(app, 0)
            return
        }
        val bristol = intent.getIntExtra(StoolWidgetIds.EXTRA_BRISTOL, 0)
        val id = intent.getStringExtra(StoolWidgetIds.EXTRA_ID)
        val pending = goAsync()
        thread(name = "stool-widget") {
            try {
                val store = StoolStore(app)
                when (action) {
                    StoolWidgetIds.ACTION_ADD -> if (bristol in 1..7) {
                        val prefs = app.getSharedPreferences("stool_widget", Context.MODE_PRIVATE)
                        val now = System.currentTimeMillis()
                        if (!StoolTapGate.tryAcquire(now, prefs.getLong("lastTap", 0L), StoolWidgetIds.COOLDOWN_MS)) {
                            Handler(Looper.getMainLooper()).post {
                                Toast.makeText(app, app.getString(StoolNotificationText.COOLDOWN_TOAST), Toast.LENGTH_SHORT).show()
                            }
                            return@thread
                        }
                        prefs.edit().putLong("lastTap", now).commit()
                        val e = store.addNow(bristol)
                        if (!failed(app, store)) {
                            renderStoolWidgets(app, bristol)
                            scheduleHighlightReset(app)
                            notifySaved(app, e)
                        }
                    }
                    StoolWidgetIds.ACTION_BLOOD -> if (id != null && store.setBlood(id, true) && !failed(app, store)) {
                        val e = store.stools.firstOrNull { it.id == id }
                        if (e != null) notifySaved(app, e)
                    }
                    StoolWidgetIds.ACTION_MUCUS -> if (id != null && store.setMucus(id, true) && !failed(app, store)) {
                        val e = store.stools.firstOrNull { it.id == id }
                        if (e != null) notifySaved(app, e)
                    }
                    StoolWidgetIds.ACTION_UNDO -> if (id != null) {
                        store.undo(id)
                        if (!failed(app, store)) NotificationManagerCompat.from(app).cancel(StoolWidgetIds.NOTIFICATION_ID)
                    }
                }
            } catch (e: Exception) { toast(app, app.getString(R.string.stool_widget_not_saved, e.message ?: e.javaClass.simpleName))
            } finally {
                pending.finish()
            }
        }
    }

    private fun toast(app: Context, text: String) = Handler(Looper.getMainLooper()).post { Toast.makeText(app, text, Toast.LENGTH_LONG).show() }

    /** Says so if the entry could not be written; it must not look saved. */
    private fun failed(app: Context, store: StoolStore): Boolean {
        val e = store.writeError ?: return false
        toast(app, app.getString(R.string.stool_widget_not_saved, e.resolveNested(app)))
        return true
    }

    /** Reset the check mark independently of the receiver thread: Handler (process alive) plus a one-off inexact alarm (process dead). */
    private fun scheduleHighlightReset(ctx: Context) {
        Handler(Looper.getMainLooper()).postDelayed({ renderStoolWidgets(ctx, 0) }, StoolWidgetIds.HIGHLIGHT_MS)
        try {
            val pi = PendingIntent.getBroadcast(
                ctx, 200, Intent(ctx, StoolWidgetReceiver::class.java).setAction(StoolWidgetIds.ACTION_RESET),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            ctx.getSystemService(AlarmManager::class.java)
                ?.set(AlarmManager.RTC, System.currentTimeMillis() + StoolWidgetIds.HIGHLIGHT_MS + 500, pi)
        } catch (_: Exception) {
        }
    }

    private fun canNotify(ctx: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 ||
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    private fun action(ctx: Context, act: String, entryId: String, code: Int): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, code,
            Intent(ctx, StoolWidgetReceiver::class.java).setAction(act).putExtra(StoolWidgetIds.EXTRA_ID, entryId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** On a locked device the system asks for unlocking first. */
    private fun button(ctx: Context, label: Int, pi: PendingIntent) =
        NotificationCompat.Action.Builder(0, ctx.getString(label), pi).setAuthenticationRequired(true).build()

    /** Shows the confirmation; texts and actions follow the entry's flags (blood/mucus). */
    private fun notifySaved(ctx: Context, e: StoolEntry) {
        val blood = e.blood; val mucus = e.mucus
        val locked = AppLock.enabled(ctx)
        if (!canNotify(ctx)) {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(ctx, StoolNotificationText.title(e.bristol, blood, mucus, locked).resolve(ctx), Toast.LENGTH_SHORT).show()
            }
            return
        }
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            if (nm.getNotificationChannel(StoolWidgetIds.OLD_CHANNEL) != null) nm.deleteNotificationChannel(StoolWidgetIds.OLD_CHANNEL)
        }
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(StoolWidgetIds.CHANNEL) == null) {
            val ch = NotificationChannel(StoolWidgetIds.CHANNEL, ctx.getString(R.string.stool_widget_channel), NotificationManager.IMPORTANCE_HIGH)
            ch.setSound(null, null)
            ch.enableVibration(false)
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
        val b = NotificationCompat.Builder(ctx, StoolWidgetIds.CHANNEL)
            .setSmallIcon(R.drawable.ic_stool_notify)
            .setContentTitle(StoolNotificationText.title(e.bristol, blood, mucus, locked).resolve(ctx))
            .setContentText(if (locked) null else StoolNotificationText.detail(e.time, e.zoneId).resolve(ctx))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(NotificationCompat.Builder(ctx, StoolWidgetIds.CHANNEL).setSmallIcon(R.drawable.ic_stool_notify)
                .setContentTitle(StoolNotificationText.PUBLIC.resolve(ctx)).build())
            .setTimeoutAfter(if (blood || mucus) StoolWidgetIds.TIMEOUT_BLOOD_MS else StoolWidgetIds.TIMEOUT_MS)
        if (!blood || !mucus) {
            if (!blood) b.addAction(button(ctx, R.string.stool_widget_add_blood, action(ctx, StoolWidgetIds.ACTION_BLOOD, e.id, 101)))
            if (!mucus) b.addAction(button(ctx, R.string.stool_widget_add_mucus, action(ctx, StoolWidgetIds.ACTION_MUCUS, e.id, 103)))
            b.addAction(button(ctx, R.string.stool_widget_undo, action(ctx, StoolWidgetIds.ACTION_UNDO, e.id, 102)))
        }
        nm.notify(StoolWidgetIds.NOTIFICATION_ID, b.build())
    }
}

/** Requests pinning the widget (Android 8+, launcher-dependent). false if not supported. */
internal fun requestPinStoolWidget(ctx: Context): Boolean {
    val m = ctx.getSystemService(AppWidgetManager::class.java) ?: return false
    if (!m.isRequestPinAppWidgetSupported) return false
    return m.requestPinAppWidget(ComponentName(ctx, StoolWidgetProvider::class.java), null, null)
}
