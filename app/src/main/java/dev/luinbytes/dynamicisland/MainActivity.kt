package dev.luinbytes.dynamicisland

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.luinbytes.dynamicisland.ui.app.AppAccess
import dev.luinbytes.dynamicisland.ui.app.IslandApp

/** The app's only screen host: onboarding, then Home, Activities, Look and Setup. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // The manifest theme only covers the starting window; this one keeps the window black after it.
        setTheme(R.style.Theme_Island)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent { IslandApp() }
    }

    override fun onResume() {
        super.onResume()
        IslandRuntime.onForeground()
        AppAccess.refresh(this)
    }
}
