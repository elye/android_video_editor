package dev.pocketcut

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import dev.pocketcut.ui.EditorScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFFA4F4CE), onPrimary = Color(0xFF073827),
                secondary = Color(0xFFBDD0FF), background = Color(0xFF10141C),
                surface = Color(0xFF181E29), surfaceVariant = Color(0xFF252D3B),
            )) { EditorScreen() }
        }
    }
}
