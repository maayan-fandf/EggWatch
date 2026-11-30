package com.eggwatch.app

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Keeps the screen on during a watch-driven ride, using an invisible 1x1
 * accessibility overlay. Accessibility clicks don't reset the screen timeout,
 * so without it the phone could go dark while looking for a station.
 * The overlay can't be touched or focused, and the power button still works.
 */
class ScreenHold(private val service: AccessibilityService) {

    private val windows = service.getSystemService(WindowManager::class.java)
    private var view: View? = null

    // NonCancellable: a cancel mid-way must not lose track of an added view.
    suspend fun acquire() = withContext(NonCancellable + Dispatchers.Main) {
        if (view != null) return@withContext
        val overlay = View(service)
        val params = WindowManager.LayoutParams(
            1, 1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        try {
            windows.addView(overlay, params)
            view = overlay
        } catch (e: Exception) {
            // Best effort: a quick ride still works without it.
            Log.w("ScreenHold", "could not keep the screen on", e)
        }
    }

    suspend fun release() = withContext(NonCancellable + Dispatchers.Main) {
        view?.let { runCatching { windows.removeView(it) } }
        view = null
    }
}
