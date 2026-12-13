package kr.ai.cw.music.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import java.util.concurrent.Executor
import kr.ai.cw.music.MainActivity
import kr.ai.cw.music.R
import kr.ai.cw.music.playback.PlaybackService

/**
 * Home-screen widget, 4x1 basic form (spec UI-12, phase 6):
 * title, artist, previous / play-pause / next. Built with
 * RemoteViews + AppWidgetProvider on purpose: no Glance dependency,
 * and the surface is small enough not to need one.
 *
 * State flow: PlaybackService writes the current title/artist/
 * playing flag into private prefs on every transition and asks for
 * a widget refresh; the provider renders from those prefs. Control
 * taps go to [WidgetControlReceiver], which connects a
 * MediaController to the playback session and issues the command,
 * so the widget works while the app UI is closed. Album art,
 * other sizes (2x2/4x2/4x4), per-widget themes and remote-device
 * control are later phases (spec UI-12).
 */
object PlayerWidgetState {
    private const val PREFS = "cw_music_widget"
    private const val KEY_TITLE = "title"
    private const val KEY_ARTIST = "artist"
    private const val KEY_PLAYING = "playing"

    /** Called by PlaybackService on track/state changes. */
    fun publish(
        context: Context,
        title: String?,
        artist: String?,
        isPlaying: Boolean,
    ) {
        val appContext = context.applicationContext
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TITLE, title)
            .putString(KEY_ARTIST, artist)
            .putBoolean(KEY_PLAYING, isPlaying)
            .apply()
        val manager = AppWidgetManager.getInstance(appContext)
        val ids = manager.getAppWidgetIds(
            ComponentName(appContext, PlayerWidgetProvider::class.java),
        )
        if (ids.isNotEmpty()) {
            val intent = Intent(
                appContext,
                PlayerWidgetProvider::class.java,
            ).setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            appContext.sendBroadcast(intent)
        }
    }

    fun read(context: Context): Triple<String?, String?, Boolean> {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Triple(
            prefs.getString(KEY_TITLE, null),
            prefs.getString(KEY_ARTIST, null),
            prefs.getBoolean(KEY_PLAYING, false),
        )
    }
}

class PlayerWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildViews(context))
        }
    }

    private fun buildViews(context: Context): RemoteViews {
        val (title, artist, isPlaying) = PlayerWidgetState.read(context)
        val views = RemoteViews(context.packageName, R.layout.widget_player)
        views.setTextViewText(
            R.id.widget_title,
            title?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.app_name),
        )
        views.setTextViewText(
            R.id.widget_artist,
            artist?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.widget_no_track),
        )
        views.setTextViewText(
            R.id.widget_play_pause,
            if (isPlaying) "⏸" else "▶",
        )
        views.setContentDescription(
            R.id.widget_previous,
            context.getString(R.string.a11y_previous),
        )
        views.setContentDescription(
            R.id.widget_play_pause,
            context.getString(
                if (isPlaying) R.string.a11y_pause else R.string.a11y_play,
            ),
        )
        views.setContentDescription(
            R.id.widget_next,
            context.getString(R.string.a11y_next),
        )
        views.setOnClickPendingIntent(
            R.id.widget_previous,
            controlIntent(context, WidgetControlReceiver.ACTION_PREVIOUS, 1),
        )
        views.setOnClickPendingIntent(
            R.id.widget_play_pause,
            controlIntent(context, WidgetControlReceiver.ACTION_TOGGLE, 2),
        )
        views.setOnClickPendingIntent(
            R.id.widget_next,
            controlIntent(context, WidgetControlReceiver.ACTION_NEXT, 3),
        )
        val openApp = PendingIntent.getActivity(
            context,
            4,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.widget_root, openApp)
        return views
    }

    private fun controlIntent(
        context: Context,
        action: String,
        requestCode: Int,
    ): PendingIntent = PendingIntent.getBroadcast(
        context,
        requestCode,
        Intent(context, WidgetControlReceiver::class.java)
            .setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/**
 * Widget control taps. Exported=false in the manifest; the
 * PendingIntents above carry this app's identity, so they still
 * deliver. Connects a MediaController, runs one command, releases.
 */
class WidgetControlReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val token = SessionToken(
            appContext,
            ComponentName(appContext, PlaybackService::class.java),
        )
        val future = MediaController.Builder(appContext, token).buildAsync()
        val mainExecutor = Executor { command ->
            Handler(Looper.getMainLooper()).post(command)
        }
        future.addListener(
            {
                try {
                    val controller = future.get()
                    when (action) {
                        ACTION_TOGGLE ->
                            if (controller.isPlaying) {
                                controller.pause()
                            } else {
                                controller.play()
                            }
                        ACTION_NEXT ->
                            if (controller.hasNextMediaItem()) {
                                controller.seekToNextMediaItem()
                            }
                        ACTION_PREVIOUS ->
                            // Spec section 6: 3s rule.
                            if (controller.currentPosition >= 3_000L ||
                                !controller.hasPreviousMediaItem()
                            ) {
                                controller.seekTo(0L)
                            } else {
                                controller.seekToPreviousMediaItem()
                            }
                    }
                } catch (e: Exception) {
                    // Session not reachable (nothing playing yet):
                    // the tap is simply dropped.
                } finally {
                    MediaController.releaseFuture(future)
                    pendingResult.finish()
                }
            },
            mainExecutor,
        )
    }

    companion object {
        const val ACTION_TOGGLE = "kr.ai.cw.music.widget.TOGGLE"
        const val ACTION_NEXT = "kr.ai.cw.music.widget.NEXT"
        const val ACTION_PREVIOUS = "kr.ai.cw.music.widget.PREVIOUS"
    }
}
