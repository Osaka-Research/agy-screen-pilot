package com.agy.screenpilot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log

/**
 * Allows Termux / ADB / local scripts to trigger or stop Agy Screen Pilot tasks directly:
 *
 *   am broadcast -n com.agy.screenpilot/.RemoteControlReceiver \
 *     -a com.agy.screenpilot.RUN_TASK \
 *     --es task "Open Chrome and beat Level 1"
 *
 *   am broadcast -n com.agy.screenpilot/.RemoteControlReceiver \
 *     -a com.agy.screenpilot.STOP_TASK
 */
class RemoteControlReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "AgyRemoteControl"
        const val ACTION_RUN_TASK = "com.agy.screenpilot.RUN_TASK"
        const val ACTION_STOP_TASK = "com.agy.screenpilot.STOP_TASK"
        const val ACTION_SHOW_OVERLAY = "com.agy.screenpilot.SHOW_OVERLAY"
        const val ACTION_HIDE_OVERLAY = "com.agy.screenpilot.HIDE_OVERLAY"

        const val EXTRA_TASK = "task"
        const val EXTRA_MODEL = "model"
        const val EXTRA_BRIDGE_URL = "bridge_url"
        const val EXTRA_SHOW_OVERLAY = "show_overlay"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val svc = ScreenPilotAccessibilityService.instance
        if (svc == null) {
            Log.w(TAG, "Ignoring $action: ScreenPilotAccessibilityService is not active.")
            return
        }

        when (action) {
            ACTION_RUN_TASK -> {
                intent.getStringExtra(EXTRA_BRIDGE_URL)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    Prefs.setBridgeUrl(context, it)
                }
                intent.getStringExtra(EXTRA_MODEL)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    Prefs.setModel(context, it)
                }
                val task = intent.getStringExtra(EXTRA_TASK)?.trim().orEmpty()
                if (task.isEmpty()) {
                    Log.w(TAG, "RUN_TASK missing non-empty 'task' extra.")
                    return
                }
                val showOverlay = intent.getBooleanExtra(EXTRA_SHOW_OVERLAY, true)
                if (showOverlay && Settings.canDrawOverlays(context) && !svc.isOverlayShowing()) {
                    svc.showOverlay()
                }
                Log.i(TAG, "Starting remote task: $task")
                svc.startTask(task)
            }

            ACTION_STOP_TASK -> {
                Log.i(TAG, "Stopping task via remote broadcast.")
                svc.stopTask("Stopped via Termux remote control.")
            }

            ACTION_SHOW_OVERLAY -> {
                if (Settings.canDrawOverlays(context)) {
                    svc.showOverlay()
                }
            }

            ACTION_HIDE_OVERLAY -> {
                svc.hideOverlay()
            }
        }
    }
}
