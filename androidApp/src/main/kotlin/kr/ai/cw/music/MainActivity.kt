package kr.ai.cw.music

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import kr.ai.cw.music.ui.AppRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // AppRoot owns the persisted theme/accent settings and wraps
        // itself in CwMusicTheme so changes apply immediately.
        setContent {
            AppRoot()
        }
    }
}
