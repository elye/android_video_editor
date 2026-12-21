package dev.pocketcut

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import dev.pocketcut.ui.EditorScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFFB6A0FF), onPrimary = Color(0xFF24134D),
                primaryContainer = Color(0xFF38255E), onPrimaryContainer = Color(0xFFEBDDFF),
                secondary = Color(0xFF82DEC8), onSecondary = Color(0xFF00382E),
                secondaryContainer = Color(0xFF164B41), onSecondaryContainer = Color(0xFFA0F2DF),
                background = Color(0xFF0D0F16), onBackground = Color(0xFFE8E5F0),
                surface = Color(0xFF171923), onSurface = Color(0xFFE8E5F0),
                surfaceVariant = Color(0xFF292B3B), onSurfaceVariant = Color(0xFFC5C1D3),
                surfaceContainer = Color(0xFF20222E), outline = Color(0xFF918B9F),
            )) { EditorScreen() }
        }
    }
}
