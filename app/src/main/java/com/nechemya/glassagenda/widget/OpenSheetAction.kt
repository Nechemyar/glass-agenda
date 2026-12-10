package com.nechemya.glassagenda.widget

import android.content.Context
import android.content.Intent
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import com.nechemya.glassagenda.ui.AgendaActivity
import com.nechemya.glassagenda.ui.OverlaySheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Widget tap: open the sheet over the home screen if allowed, otherwise fall back to the app. */
class OpenSheetAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        withContext(Dispatchers.Main) {
            if (com.nechemya.glassagenda.data.Prefs.overlayOn(context)) {
                OverlaySheet.show(context)
            } else {
                // Started from here (not straight from the widget) so the launcher doesn't play its app-launch
                // animation and push the home screen back. Allowed because the app may draw over other apps.
                context.startActivity(
                    Intent(context, AgendaActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                )
            }
        }
    }
}
