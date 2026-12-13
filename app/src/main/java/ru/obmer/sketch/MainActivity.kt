package ru.obmer.sketch

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.obmer.sketch.ui.AppNavHost
import ru.obmer.sketch.ui.theme.ObmerTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val c = container
        setContent {
            val settings by c.settings.state.collectAsStateWithLifecycle()
            ObmerTheme(settings.theme) {
                AppNavHost(c)
            }
        }
    }
}
