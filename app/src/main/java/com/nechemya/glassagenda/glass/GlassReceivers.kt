package com.nechemya.glassagenda.glass

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.glance.appwidget.updateAll
import com.nechemya.glassagenda.data.Prefs
import com.nechemya.glassagenda.ui.AgendaActivity
import com.nechemya.glassagenda.ui.OverlaySheet
import com.nechemya.glassagenda.widget.AgendaWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/**
 * Tap on the glass widget. The launcher reports where the widget sits on screen with the tap
 * (source bounds); that lines the glass up with the wallpaper. Then the sheet opens.
 */
class OpenReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(EXTRA_ID, -1)
        val r = intent.sourceBounds
        if (id != -1 && r != null && GlassStore.setBounds(context, id, r)) {
            val pending = goAsync()
            scope.launch { runCatching { AgendaWidget().updateAll(context) }; pending.finish() }
        }
        if (Prefs.overlayOn(context)) {
            OverlaySheet.show(context)
        } else {
            context.startActivity(
                Intent(context, AgendaActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            )
        }
    }

    companion object {
        const val EXTRA_ID = "appWidgetId"

        /** Mutable so the launcher can add the widget's on-screen bounds when it's tapped. */
        fun pendingIntent(c: Context, id: Int): PendingIntent = PendingIntent.getBroadcast(
            c, id,
            Intent(c, OpenReceiver::class.java).putExtra(EXTRA_ID, id).setData(Uri.parse("glassagenda://open/$id")),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
    }
}

/** Redraws the long widget every minute so the number and bar stay current. */
class TickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        scope.launch {
            runCatching { AgendaWidget().updateAll(context) }
            schedule(context)
            pending.finish()
        }
    }

    companion object {
        fun schedule(c: Context) {
            val am = c.getSystemService(AlarmManager::class.java) ?: return
            val pi = PendingIntent.getBroadcast(c, 7, Intent(c, TickReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val next = (System.currentTimeMillis() / 60000 + 1) * 60000
            // Inexact on purpose: no special alarm permission, and it waits while the screen is off.
            am.setWindow(AlarmManager.RTC, next, 15_000, pi)
        }
    }
}
