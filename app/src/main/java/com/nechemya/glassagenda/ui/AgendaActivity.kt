package com.nechemya.glassagenda.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.nechemya.glassagenda.data.CalendarRepo
import kotlinx.coroutines.launch
import com.nechemya.glassagenda.widget.AgendaWidget

/**
 * Fallback host for the sheet (and where permissions are asked). Once "Show over home screen"
 * is on, the widget opens [OverlaySheet] instead, which draws straight over the home screen.
 */
class AgendaActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        }
        enableEdgeToEdge()
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        // Turn blur-behind on once, at radius 0, before the first frame. Adding the flag mid-animation
        // made the blur pop; from here on only the radius changes.
        window.attributes = window.attributes.apply {
            flags = flags or android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            blurBehindRadius = 0
        }
        setContent {
            val context = LocalContext.current
            var reload by remember { mutableIntStateOf(0) }
            var closeSignal by remember { mutableIntStateOf(0) }
            var overlayGranted by remember { mutableStateOf(com.nechemya.glassagenda.data.Prefs.overlayOn(context)) }

            val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                reload++
            }
            LaunchedEffect(Unit) {
                if (!CalendarRepo.hasPermission(context)) {
                    permissions.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.ACCESS_COARSE_LOCATION))
                }
            }
            // Re-check the overlay permission whenever we come back from Settings.
            val lifecycleOwner = LocalLifecycleOwner.current
            LaunchedEffect(lifecycleOwner) {
                lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    val now = com.nechemya.glassagenda.data.Prefs.overlayOn(context)
                    if (now != overlayGranted) {
                        overlayGranted = now
                        AgendaWidget().updateAll(context)
                    }
                }
            }
            BackHandler { closeSignal++ }

            // Blur fades in on its own short curve (it doesn't ride the bouncy spring, which made it
            // overshoot and flicker), and drops with the sheet when it's dragged or closed.
            var sheetProgress by remember { mutableFloatStateOf(0f) }
            val fade = remember { androidx.compose.animation.core.Animatable(0f) }
            LaunchedEffect(Unit) {
                fade.animateTo(1f, androidx.compose.animation.core.tween(360, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            }
            LaunchedEffect(Unit) {
                androidx.compose.runtime.snapshotFlow { minOf(fade.value, sheetProgress) }.collect { setBlur(it) }
            }

            GlassSheet(
                closeSignal = closeSignal,
                onClosed = { finish() },
                onProgress = { sheetProgress = it },
            ) { p ->
                AgendaContent(
                    p = p,
                    reloadKey = reload,
                    onAllowCalendar = {
                        permissions.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.ACCESS_COARSE_LOCATION))
                    },
                    overlayGranted = overlayGranted,
                    onRequestOverlay = {
                        val P = com.nechemya.glassagenda.data.Prefs
                        if (P.overlayOn(context)) {
                            P.setOverlayWanted(context, false)
                        } else {
                            P.setOverlayWanted(context, true)
                            if (!Settings.canDrawOverlays(context)) startActivity(
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                            )
                        }
                        overlayGranted = P.overlayOn(context)
                        kotlinx.coroutines.MainScope().launch { AgendaWidget().updateAll(context) }
                    },
                )
            }
        }
    }

    private var lastBlur = -1

    /** Same progressive blur as the overlay, for the in-app fallback. */
    private fun setBlur(progress: Float) {
        if (!windowManager.isCrossWindowBlurEnabled) return
        // Ease the radius so the first, most visible steps are gentle.
        val t = progress.coerceIn(0f, 1f)
        val px = (28 * resources.displayMetrics.density * t * t).toInt()
        if (px == lastBlur) return
        lastBlur = px
        window.attributes = window.attributes.apply { blurBehindRadius = px }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
