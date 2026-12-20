package page.farba.smalllight.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import page.farba.smalllight.ui.about.AboutScreen
import page.farba.smalllight.ui.advanced.AdvancedScreen
import page.farba.smalllight.ui.components.CompressionMode
import page.farba.smalllight.ui.home.HomeScreen
import page.farba.smalllight.ui.how.HowItWorksScreen

enum class Screen {
    Home,
    Advanced,
    HowItWorks,
    About,
}

@Composable
fun SmallLightApp() {
    var screen by rememberSaveable { mutableStateOf(Screen.Home) }
    var mode by rememberSaveable { mutableStateOf(CompressionMode.SpaceSaver) }

    BackHandler(enabled = screen != Screen.Home) {
        screen = Screen.Home
    }

    when (screen) {
        Screen.Home -> HomeScreen(
            mode = mode,
            onModeChange = { mode = it },
            onOpen = { screen = it },
        )

        Screen.Advanced -> AdvancedScreen(onBack = { screen = Screen.Home })
        Screen.HowItWorks -> HowItWorksScreen(onBack = { screen = Screen.Home })
        Screen.About -> AboutScreen(onBack = { screen = Screen.Home })
    }
}
