package com.nechemya.glassagenda.work

import android.content.Context
import android.provider.CalendarContract
import androidx.glance.appwidget.updateAll
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nechemya.glassagenda.data.WeatherRepo
import com.nechemya.glassagenda.widget.AgendaWidget
import java.util.concurrent.TimeUnit

/** Every 15 minutes: refresh weather (if 30+ min old) and redraw the widget so countdowns stay close. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        WeatherRepo.get(applicationContext, maxAgeMs = 30 * 60 * 1000L)
        AgendaWidget().updateAll(applicationContext)
        return Result.success()
    }

    companion object {
        fun scheduleAll(context: Context) {
            val wm = WorkManager.getInstance(context)
            wm.enqueueUniquePeriodicWork(
                "refresh",
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES).build(),
            )
            CalendarWatchWorker.schedule(context)
        }
    }
}

/** Runs whenever the calendar changes, redraws the widget, then waits for the next change. */
class CalendarWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        AgendaWidget().updateAll(applicationContext)
        // Queue the next watch to start once this run finishes.
        schedule(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }

    companion object {
        fun schedule(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
            val constraints = Constraints.Builder()
                .addContentUriTrigger(CalendarContract.CONTENT_URI, true)
                .setTriggerContentUpdateDelay(5, TimeUnit.SECONDS)
                .build()
            val req = OneTimeWorkRequestBuilder<CalendarWatchWorker>().setConstraints(constraints).build()
            WorkManager.getInstance(context).enqueueUniqueWork("calendar-watch", policy, req)
        }
    }
}
