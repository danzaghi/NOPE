package com.zarul.nope.ui.player

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.zarul.nope.MainActivity

/**
 * Direct [AppWidgetProvider] for the NOPE Music widget.
 * Handles Play/Pause, Prev, Next, Shuffle, and Heart broadcasts synchronously.
 */
class MusicWidgetReceiver : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { id ->
            MusicRemoteViewsUpdater.updateWidget(context, id)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        MusicRemoteViewsUpdater.updateWidget(context, appWidgetId)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            MusicRemoteViewsUpdater.ACTION_PLAY_PAUSE -> {
                if (!NopeNotificationListenerService.togglePlayPause(context)) {
                    openApp(context)
                    return
                }
                MusicRemoteViewsUpdater.updateProgressAndIconsOnly(context)
            }

            MusicRemoteViewsUpdater.ACTION_PREV -> {
                if (!NopeNotificationListenerService.skipPrevious(context)) {
                    openApp(context)
                    return
                }
                MusicRemoteViewsUpdater.updateAll(context)
            }

            MusicRemoteViewsUpdater.ACTION_NEXT -> {
                if (!NopeNotificationListenerService.skipNext(context)) {
                    openApp(context)
                    return
                }
                MusicRemoteViewsUpdater.updateAll(context)
            }

            MusicRemoteViewsUpdater.ACTION_LIKE -> {
                if (NopeNotificationListenerService.toggleLike(context)) {
                    MusicRemoteViewsUpdater.updateProgressAndIconsOnly(context)
                }
            }

            MusicRemoteViewsUpdater.ACTION_SEEK_TO -> {
                val fraction = intent.getFloatExtra(MusicRemoteViewsUpdater.EXTRA_SEEK_FRACTION, -1f)
                if (fraction in 0f..1f && NopeNotificationListenerService.seekToFraction(context, fraction)) {
                    MusicRemoteViewsUpdater.updateProgressAndIconsOnly(context)
                }
            }

            MusicRemoteViewsUpdater.ACTION_OPEN_APP -> {
                val hasPermission = MusicPlaybackStore.hasNotificationListenerPermission(context)
                if (!hasPermission || !NopeNotificationListenerService.launchSourceApp(context)) {
                    openApp(context)
                }
            }
        }
    }

    private fun openApp(context: Context) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        context.startActivity(intent)
    }
}
