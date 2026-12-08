package app.sniff

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.sniff.ui.SniffRoot
import app.sniff.ui.theme.SniffTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = appContainer
        setContent {
            SniffTheme {
                SniffRoot(container = container, host = this)
            }
        }
    }
}
