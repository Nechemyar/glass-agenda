package com.nechemya.glassagenda

import android.app.Application
import com.nechemya.glassagenda.update.UpdateWorker
import com.nechemya.glassagenda.work.RefreshWorker

class GlassAgendaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        RefreshWorker.scheduleAll(this)
        UpdateWorker.schedule(this)
    }
}
