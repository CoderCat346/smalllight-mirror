package page.farba.smalllight

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import page.farba.smalllight.ui.SmallLightApp
import page.farba.smalllight.ui.theme.SmallLightTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SmallLightTheme {
                SmallLightApp()
            }
        }
    }
}
