package org.signalmap.collect

import android.app.Activity
import android.view.WindowManager

/**
 * FLAG_KEEP_SCREEN_ON while a survey runs (doc 07 §2: screen on keeps the 2 s cell refresh and RSSI polling).
 * A window flag can only be set by an Activity, so A's survey screen calls KeepScreenOn.bind(this) in onResume and
 * KeepScreenOn.unbind(this) in onPause.
 */
object KeepScreenOn {
    fun bind(activity: Activity) {
        apply(activity, SurveyRuntime.running)
        SurveyRuntime.listener = { running -> activity.runOnUiThread { apply(activity, running) } }
    }

    fun unbind(activity: Activity) {
        SurveyRuntime.listener = null
        apply(activity, false)
    }

    private fun apply(activity: Activity, on: Boolean) {
        if (on) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
