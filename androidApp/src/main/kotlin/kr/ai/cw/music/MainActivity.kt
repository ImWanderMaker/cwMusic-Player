package kr.ai.cw.music

import android.content.Context
import android.content.res.Configuration
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import java.util.Locale
import kr.ai.cw.music.data.AppLanguage
import kr.ai.cw.music.data.SettingsStore
import kr.ai.cw.music.ui.AppRoot

class MainActivity : ComponentActivity() {

    /**
     * In-app language (spec 9.1 category 13): Korean / English /
     * system, applied by wrapping the base context before any
     * resource is read. Changing it recreates the activity.
     */
    override fun attachBaseContext(newBase: Context) {
        val language = try {
            SettingsStore(newBase).appLanguage
        } catch (e: Exception) {
            AppLanguage.SYSTEM
        }
        val locale = when (language) {
            AppLanguage.KOREAN -> Locale.KOREAN
            AppLanguage.ENGLISH -> Locale.ENGLISH
            AppLanguage.SYSTEM -> null
        }
        if (locale == null) {
            super.attachBaseContext(newBase)
            return
        }
        Locale.setDefault(locale)
        val config = Configuration(newBase.resources.configuration)
        config.setLocale(locale)
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    // Incremented on every "open player" request (widget,
    // media notification / lock-screen tap) so AppRoot reacts
    // even when this activity was already running and the
    // intent arrives through onNewIntent (singleTop).
    private var openPlayerRequests by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.getBooleanExtra(EXTRA_OPEN_PLAYER, false) == true) {
            openPlayerRequests++
        }
        // AppRoot owns the persisted theme/accent settings and wraps
        // itself in CwMusicTheme so changes apply immediately.
        // Widget cover taps pass EXTRA_OPEN_PLAYER (spec UI-12).
        setContent {
            AppRoot(openPlayerRequests = openPlayerRequests)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_PLAYER, false)) {
            openPlayerRequests++
        }
    }

    companion object {
        const val EXTRA_OPEN_PLAYER = "kr.ai.cw.music.OPEN_PLAYER"
    }
}
