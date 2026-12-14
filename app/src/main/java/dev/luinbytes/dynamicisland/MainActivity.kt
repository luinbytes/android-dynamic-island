package dev.luinbytes.dynamicisland

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.luinbytes.dynamicisland.ui.app.AppAccess
import dev.luinbytes.dynamicisland.ui.app.IslandApp

/** The app's only screen host: onboarding, then Home, Activities, Look and Setup. */
class MainActivity : ComponentActivity() {
    /** The timer a "timer-details" link asked for, until Home has shown it. */
    private var timerLink by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // The manifest theme only covers the starting window; this one keeps the window black after it.
        setTheme(R.style.Theme_Island)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // A restored activity already handled its launch link once.
        if (savedInstanceState == null) timerLink = timerIdFrom(intent)
        setContent {
            IslandApp(timerLink = timerLink, onTimerLinkShown = { timerLink = null })
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        timerIdFrom(intent)?.let { timerLink = it }
    }

    override fun onResume() {
        super.onResume()
        IslandRuntime.onForeground()
        AppAccess.refresh(this)
    }

    private fun timerIdFrom(intent: Intent?): String? {
        val data = intent?.data ?: return null
        if (data.scheme != "dynamicisland" || data.host != "timer-details") return null
        return data.lastPathSegment?.takeIf { it.isNotBlank() }
    }
}
