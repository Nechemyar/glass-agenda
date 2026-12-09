package com.nechemya.glassagenda.data

import android.content.Context
import android.provider.Settings

/** The overlay host is opt-in: the activity host is the default because system gestures only work for apps. */
object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun overlayWanted(c: Context) = sp(c).getBoolean("overlay", false)
    fun setOverlayWanted(c: Context, on: Boolean) = sp(c).edit().putBoolean("overlay", on).apply()
    fun overlayOn(c: Context) = overlayWanted(c) && Settings.canDrawOverlays(c)
}
