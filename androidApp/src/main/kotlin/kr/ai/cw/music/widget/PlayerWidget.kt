package kr.ai.cw.music.widget

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.SeekBar
import android.widget.TextView
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import java.io.File
import java.util.concurrent.Executor
import kr.ai.cw.music.MainActivity
import kr.ai.cw.music.R
import kr.ai.cw.music.playback.PlaybackService

/**
 * Home-screen widgets (spec UI-12): 2x2, 4x1, 4x2 and 4x4 forms.
 * RemoteViews + AppWidgetProvider on purpose: no Glance
 * dependency. Each widget instance keeps its own background
 * choice (black / white / album image) and transparency in
 * per-id prefs, set from [WidgetConfigActivity]; changing one
 * widget never touches another.
 *
 * State flow: PlaybackService publishes title/artist/album/
 * playing/starred/position/duration/quality into private prefs
 * on every transition (and every 15s while playing for the
 * progress bars) and caches the cover bitmap to a private file;
 * providers render from that. Control taps go to
 * [WidgetControlReceiver], which connects a MediaController to
 * the playback session. The 4x4 LP image is static (spec UI-12:
 * widget LP does not rotate). Remote-device (Connect) display
 * and control are out of scope for this phase; the 4x2 device
 * label therefore shows this device.
 */
object PlayerWidgetState {
    private const val PREFS = "cw_music_widget"
    private const val KEY_TITLE = "title"
    private const val KEY_ARTIST = "artist"
    private const val KEY_ALBUM = "album"
    private const val KEY_PLAYING = "playing"
    private const val KEY_STARRED = "starred"
    private const val KEY_POSITION = "position_ms"
    private const val KEY_DURATION = "duration_ms"
    private const val KEY_QUALITY = "quality"
    private const val KEY_LOCAL = "local"

    data class State(
        val title: String?,
        val artist: String?,
        val album: String?,
        val isPlaying: Boolean,
        val starred: Boolean,
        val positionMs: Long,
        val durationMs: Long,
        val qualityLabel: String?,
        val isLocal: Boolean,
    )

    fun coverFile(context: Context): File =
        File(context.applicationContext.cacheDir, "widget-cover.png")

    /** Called by PlaybackService on track/state changes. */
    fun publish(
        context: Context,
        title: String?,
        artist: String?,
        isPlaying: Boolean,
        album: String? = null,
        starred: Boolean = false,
        positionMs: Long = 0L,
        durationMs: Long = 0L,
        qualityLabel: String? = null,
        isLocal: Boolean = false,
    ) {
        val appContext = context.applicationContext
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TITLE, title)
            .putString(KEY_ARTIST, artist)
            .putString(KEY_ALBUM, album)
            .putBoolean(KEY_PLAYING, isPlaying)
            .putBoolean(KEY_STARRED, starred)
            .putLong(KEY_POSITION, positionMs)
            .putLong(KEY_DURATION, durationMs)
            .putString(KEY_QUALITY, qualityLabel)
            .putBoolean(KEY_LOCAL, isLocal)
            .apply()
        if (title == null) {
            try {
                coverFile(appContext).delete()
            } catch (e: Exception) {
                // Placeholder shows instead.
            }
        }
        refresh(appContext)
    }

    /** Asks every widget instance of every size to re-render. */
    fun refresh(context: Context) {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext)
        val providers = listOf(
            PlayerWidgetProvider::class.java,
            PlayerWidget2x2Provider::class.java,
            PlayerWidget4x2Provider::class.java,
            PlayerWidget4x4Provider::class.java,
        )
        providers.forEach { provider ->
            val ids = manager.getAppWidgetIds(
                ComponentName(appContext, provider),
            )
            if (ids.isNotEmpty()) {
                val intent = Intent(appContext, provider)
                    .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                appContext.sendBroadcast(intent)
            }
        }
    }

    fun read(context: Context): State {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return State(
            title = prefs.getString(KEY_TITLE, null),
            artist = prefs.getString(KEY_ARTIST, null),
            album = prefs.getString(KEY_ALBUM, null),
            isPlaying = prefs.getBoolean(KEY_PLAYING, false),
            starred = prefs.getBoolean(KEY_STARRED, false),
            positionMs = prefs.getLong(KEY_POSITION, 0L),
            durationMs = prefs.getLong(KEY_DURATION, 0L),
            qualityLabel = prefs.getString(KEY_QUALITY, null),
            isLocal = prefs.getBoolean(KEY_LOCAL, false),
        )
    }

    // Per-widget design (spec UI-12): background + transparency.
    enum class Background { BLACK, WHITE, ALBUM }

    fun background(context: Context, widgetId: Int): Background {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return try {
            Background.valueOf(
                prefs.getString(
                    "bg_$widgetId", Background.BLACK.name,
                ) ?: Background.BLACK.name,
            )
        } catch (e: IllegalArgumentException) {
            Background.BLACK
        }
    }

    /** 0 = opaque, 100 = fully transparent background. */
    fun transparency(context: Context, widgetId: Int): Int {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getInt("alpha_$widgetId", 10).coerceIn(0, 90)
    }

    fun saveDesign(
        context: Context,
        widgetId: Int,
        background: Background,
        transparency: Int,
    ) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString("bg_$widgetId", background.name)
            .putInt("alpha_$widgetId", transparency.coerceIn(0, 90))
            .apply()
    }

    fun clearDesign(context: Context, widgetId: Int) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove("bg_$widgetId")
            .remove("alpha_$widgetId")
            .apply()
    }
}

enum class WidgetSize { SMALL_2X2, BASIC_4X1, MEDIUM_4X2, LARGE_4X4 }

abstract class BasePlayerWidgetProvider(
    private val size: WidgetSize,
) : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(
                id, buildViews(context, id),
            )
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            PlayerWidgetState.clearDesign(context, id)
        }
    }

    private fun layoutRes(): Int = when (size) {
        WidgetSize.SMALL_2X2 -> R.layout.widget_2x2
        WidgetSize.BASIC_4X1 -> R.layout.widget_player
        WidgetSize.MEDIUM_4X2 -> R.layout.widget_4x2
        WidgetSize.LARGE_4X4 -> R.layout.widget_4x4
    }

    private fun buildViews(context: Context, widgetId: Int): RemoteViews {
        val state = PlayerWidgetState.read(context)
        val views = RemoteViews(context.packageName, layoutRes())
        val background = PlayerWidgetState.background(context, widgetId)
        val transparency =
            PlayerWidgetState.transparency(context, widgetId)
        val alpha = ((100 - transparency) * 255 / 100)
            .coerceIn(25, 255)
        val darkText = background == PlayerWidgetState.Background.WHITE
        val primaryText = if (darkText) Color.BLACK else Color.WHITE
        val secondaryText = if (darkText) {
            Color.DKGRAY
        } else {
            Color.LTGRAY
        }

        val cover = loadCover(context)
        // Background layer: solid color, or the album image.
        if (background == PlayerWidgetState.Background.ALBUM &&
            cover != null
        ) {
            views.setViewVisibility(R.id.widget_bg_image, View.VISIBLE)
            views.setImageViewBitmap(R.id.widget_bg_image, cover)
            views.setInt(R.id.widget_bg_image, "setImageAlpha", alpha)
            views.setInt(
                R.id.widget_root, "setBackgroundColor",
                Color.argb(alpha, 0, 0, 0),
            )
        } else {
            views.setViewVisibility(R.id.widget_bg_image, View.GONE)
            val base = if (darkText) Color.WHITE else Color.rgb(26, 26, 26)
            views.setInt(
                R.id.widget_root, "setBackgroundColor",
                Color.argb(
                    alpha, Color.red(base), Color.green(base),
                    Color.blue(base),
                ),
            )
        }

        // Cover (4x4 shows it as a static LP circle).
        if (cover != null) {
            val shown = if (size == WidgetSize.LARGE_4X4) {
                circleCrop(cover)
            } else {
                cover
            }
            views.setImageViewBitmap(R.id.widget_cover, shown)
            views.setViewVisibility(R.id.widget_cover, View.VISIBLE)
            views.setViewVisibility(
                R.id.widget_cover_placeholder, View.GONE,
            )
        } else {
            views.setViewVisibility(R.id.widget_cover, View.GONE)
            views.setViewVisibility(
                R.id.widget_cover_placeholder, View.VISIBLE,
            )
        }

        views.setTextViewText(
            R.id.widget_title,
            state.title?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.app_name),
        )
        views.setTextColor(R.id.widget_title, primaryText)
        views.setTextViewText(
            R.id.widget_artist,
            state.artist?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.widget_no_track),
        )
        views.setTextColor(R.id.widget_artist, secondaryText)
        views.setTextViewText(
            R.id.widget_play_pause,
            if (state.isPlaying) "⏸" else "▶",
        )
        views.setContentDescription(
            R.id.widget_play_pause,
            context.getString(
                if (state.isPlaying) {
                    R.string.a11y_pause
                } else {
                    R.string.a11y_play
                },
            ),
        )
        views.setOnClickPendingIntent(
            R.id.widget_play_pause,
            controlIntent(
                context, WidgetControlReceiver.ACTION_TOGGLE, 2,
            ),
        )

        if (size != WidgetSize.SMALL_2X2) {
            views.setContentDescription(
                R.id.widget_previous,
                context.getString(R.string.a11y_previous),
            )
            views.setContentDescription(
                R.id.widget_next,
                context.getString(R.string.a11y_next),
            )
            views.setTextColor(R.id.widget_previous, primaryText)
            views.setTextColor(R.id.widget_next, primaryText)
            views.setOnClickPendingIntent(
                R.id.widget_previous,
                controlIntent(
                    context, WidgetControlReceiver.ACTION_PREVIOUS, 1,
                ),
            )
            views.setOnClickPendingIntent(
                R.id.widget_next,
                controlIntent(
                    context, WidgetControlReceiver.ACTION_NEXT, 3,
                ),
            )
        }

        if (size == WidgetSize.MEDIUM_4X2 ||
            size == WidgetSize.LARGE_4X4
        ) {
            val fraction = if (state.durationMs > 0L) {
                (state.positionMs.toFloat() /
                    state.durationMs.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            views.setProgressBar(
                R.id.widget_progress, 1000,
                (fraction * 1000).toInt(), false,
            )
            views.setTextViewText(
                R.id.widget_favorite,
                if (state.starred) "♥" else "♡",
            )
            views.setTextColor(
                R.id.widget_favorite,
                if (state.starred) {
                    Color.rgb(255, 122, 0)
                } else {
                    secondaryText
                },
            )
            views.setContentDescription(
                R.id.widget_favorite,
                context.getString(R.string.player_favorite),
            )
            views.setOnClickPendingIntent(
                R.id.widget_favorite,
                controlIntent(
                    context, WidgetControlReceiver.ACTION_FAVORITE, 5,
                ),
            )
        }
        if (size == WidgetSize.MEDIUM_4X2) {
            views.setTextViewText(
                R.id.widget_device,
                context.getString(R.string.widget_this_device),
            )
            views.setTextColor(R.id.widget_device, secondaryText)
        }
        if (size == WidgetSize.LARGE_4X4) {
            val detail = listOfNotNull(
                state.album?.takeIf { it.isNotBlank() },
                state.qualityLabel,
                if (state.isLocal) {
                    context.getString(R.string.widget_local_file)
                } else {
                    null
                },
            ).joinToString(" · ")
            views.setTextViewText(R.id.widget_detail, detail)
            views.setTextColor(R.id.widget_detail, secondaryText)
        }

        // Tapping the cover (or the body) opens the full player.
        val openPlayer = PendingIntent.getActivity(
            context,
            4,
            Intent(context, MainActivity::class.java)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP,
                )
                .putExtra(MainActivity.EXTRA_OPEN_PLAYER, true),
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.widget_cover, openPlayer)
        views.setOnClickPendingIntent(
            R.id.widget_cover_placeholder, openPlayer,
        )
        views.setOnClickPendingIntent(R.id.widget_root, openPlayer)
        return views
    }

    private fun loadCover(context: Context): Bitmap? {
        val file = PlayerWidgetState.coverFile(context)
        if (!file.isFile || file.length() == 0L) return null
        return try {
            BitmapFactory.decodeFile(file.absolutePath)
        } catch (e: Exception) {
            null
        }
    }

    /** Static LP circle for the 4x4 widget (never rotates). */
    private fun circleCrop(source: Bitmap): Bitmap {
        val sizePx = minOf(source.width, source.height)
            .coerceAtLeast(1)
        val output = Bitmap.createBitmap(
            sizePx, sizePx, Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = Rect(0, 0, sizePx, sizePx)
        canvas.drawOval(RectF(rect), paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        val srcRect = Rect(
            (source.width - sizePx) / 2,
            (source.height - sizePx) / 2,
            (source.width + sizePx) / 2,
            (source.height + sizePx) / 2,
        )
        canvas.drawBitmap(source, srcRect, rect, paint)
        return output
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
        PendingIntent.FLAG_UPDATE_CURRENT or
            PendingIntent.FLAG_IMMUTABLE,
    )
}

/** 4x1 basic form (spec UI-12). */
class PlayerWidgetProvider :
    BasePlayerWidgetProvider(WidgetSize.BASIC_4X1)

/** 2x2 small form: cover + play/pause (spec UI-12). */
class PlayerWidget2x2Provider :
    BasePlayerWidgetProvider(WidgetSize.SMALL_2X2)

/** 4x2 medium form: + progress, favorite, device (spec UI-12). */
class PlayerWidget4x2Provider :
    BasePlayerWidgetProvider(WidgetSize.MEDIUM_4X2)

/** 4x4 large form: static LP, info, quality, favorite (UI-12). */
class PlayerWidget4x4Provider :
    BasePlayerWidgetProvider(WidgetSize.LARGE_4X4)

/**
 * Widget control taps. Exported=false in the manifest; the
 * PendingIntents above carry this app's identity, so they still
 * deliver. Connects a MediaController, runs one command, releases.
 */
class WidgetControlReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        // 리모컨 모드에서는 위젯 명령을 출력 기기로 보낸다.
        if (kr.ai.cw.music.connect.ConnectManager.state.value.status ==
            kr.ai.cw.music.connect.ConnectStatus.REMOTE
        ) {
            val remote = kr.ai.cw.music.connect.ConnectManager
                .state.value.playback
            when (action) {
                ACTION_TOGGLE -> kr.ai.cw.music.connect.ConnectManager
                    .sendCommand(
                        if (remote?.status == "playing") {
                            "pause"
                        } else {
                            "play"
                        },
                        org.json.JSONObject(),
                    )
                ACTION_NEXT -> kr.ai.cw.music.connect.ConnectManager
                    .sendCommand("next", org.json.JSONObject())
                ACTION_PREVIOUS -> kr.ai.cw.music.connect.ConnectManager
                    .sendCommand("previous", org.json.JSONObject())
            }
            return
        }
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
                            // Spec section 6: 3s rule, unless
                            // "always previous" is set.
                            if (!kr.ai.cw.music.data.SettingsStore(
                                    appContext,
                                ).previousAlways &&
                                (controller.currentPosition >= 3_000L ||
                                    !controller.hasPreviousMediaItem())
                            ) {
                                controller.seekTo(0L)
                            } else {
                                controller.seekToPreviousMediaItem()
                            }
                        ACTION_FAVORITE -> controller.sendCustomCommand(
                            SessionCommand(
                                PlaybackService.CMD_FAVORITE,
                                Bundle.EMPTY,
                            ),
                            Bundle.EMPTY,
                        )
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
        const val ACTION_FAVORITE = "kr.ai.cw.music.widget.FAVORITE"
    }
}

/**
 * Per-widget design picker (spec UI-12): background black /
 * white / album image plus transparency, stored per widget id.
 * Plain views on purpose; no Compose theme needed here.
 */
class WidgetConfigActivity : Activity() {

    private var widgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
    private var background: PlayerWidgetState.Background =
        PlayerWidgetState.Background.BLACK
    private var transparency: Int = 10

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        widgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        background = PlayerWidgetState.background(this, widgetId)
        transparency = PlayerWidgetState.transparency(this, widgetId)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
            // Edge-to-edge: keep content clear of the status
            // and navigation bars (same fix as the main UI).
            setOnApplyWindowInsetsListener { view, insets ->
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars(),
                    )
                    view.setPadding(
                        48 + bars.left, 48 + bars.top,
                        48 + bars.right, 48 + bars.bottom,
                    )
                } else {
                    @Suppress("DEPRECATION")
                    view.setPadding(
                        48 + insets.systemWindowInsetLeft,
                        48 + insets.systemWindowInsetTop,
                        48 + insets.systemWindowInsetRight,
                        48 + insets.systemWindowInsetBottom,
                    )
                }
                insets
            }
        }
        root.addView(TextView(this).apply {
            text = getString(R.string.widget_config_title)
            textSize = 20f
        })
        val options = listOf(
            PlayerWidgetState.Background.BLACK to
                R.string.widget_bg_black,
            PlayerWidgetState.Background.WHITE to
                R.string.widget_bg_white,
            PlayerWidgetState.Background.ALBUM to
                R.string.widget_bg_album,
        )
        val optionButtons = mutableListOf<Button>()
        options.forEach { (value, labelRes) ->
            val button = Button(this).apply {
                text = getString(labelRes)
                setOnClickListener {
                    this@WidgetConfigActivity.background = value
                    optionButtons.forEach { other ->
                        other.isSelected = other === this
                    }
                }
            }
            if (value == background) button.isSelected = true
            optionButtons += button
            root.addView(button)
        }
        root.addView(TextView(this).apply {
            text = getString(R.string.widget_config_transparency)
            gravity = Gravity.START
            setPadding(0, 32, 0, 0)
        })
        val seek = SeekBar(this).apply {
            max = 90
            progress = transparency
            setOnSeekBarChangeListener(
                object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(
                        seekBar: SeekBar?,
                        progress: Int,
                        fromUser: Boolean,
                    ) {
                        transparency = progress
                    }

                    override fun onStartTrackingTouch(
                        seekBar: SeekBar?,
                    ) = Unit

                    override fun onStopTrackingTouch(
                        seekBar: SeekBar?,
                    ) = Unit
                },
            )
        }
        root.addView(seek)
        root.addView(Button(this).apply {
            text = getString(R.string.common_save)
            setOnClickListener {
                PlayerWidgetState.saveDesign(
                    this@WidgetConfigActivity,
                    widgetId, this@WidgetConfigActivity.background, transparency,
                )
                PlayerWidgetState.refresh(this@WidgetConfigActivity)
                val result = Intent().putExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId,
                )
                setResult(RESULT_OK, result)
                finish()
            }
        })
        setContentView(root)
    }
}
