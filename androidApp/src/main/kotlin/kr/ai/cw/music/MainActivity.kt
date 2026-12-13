package kr.ai.cw.music

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import kr.ai.cw.music.ui.CwMusicTheme
import kr.ai.cw.music.ui.LoginScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CwMusicTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    // Phase 1: server selection + login only.
                    // TODO(phase 2): restore last account/screen and go
                    // straight to the library when an account exists
                    // (spec sections 2, UI-18).
                    LoginScreen()
                }
            }
        }
    }
}
