package kr.ai.cw.music

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // AppRoot owns the persisted theme/accent settings and wraps
        // itself in CwMusicTheme so changes apply immediately.
        // Widget cover taps pass EXTRA_OPEN_PLAYER (spec UI-12).
        val openPlayer = intent?.getBooleanExtra(
            EXTRA_OPEN_PLAYER, false,
        ) == true
        setContent {
            AppRoot(openPlayerOnStart = openPlayer)
        }
    }

    companion object {
        const val EXTRA_OPEN_PLAYER = "kr.ai.cw.music.OPEN_PLAYER"
    }
}
