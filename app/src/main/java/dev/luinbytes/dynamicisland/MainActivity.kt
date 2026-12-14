package dev.luinbytes.dynamicisland

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text

/** Placeholder: replaced by the app UI work package. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Text("Island") }
    }

    override fun onResume() {
        super.onResume()
        IslandRuntime.onForeground()
    }
}
