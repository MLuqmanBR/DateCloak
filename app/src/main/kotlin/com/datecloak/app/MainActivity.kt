package com.datecloak.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.datecloak.app.ui.AppViewModel
import com.datecloak.app.ui.DateCloakApp
import com.datecloak.app.ui.theme.DateCloakTheme

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val state by vm.state.collectAsStateWithLifecycle()
            val settings = state.settings
            DateCloakTheme(
                themeMode = settings.themeMode,
                dynamicColor = settings.dynamicColor,
                accentPreset = settings.accentPreset,
                customSeed = settings.customSeed,
            ) {
                DateCloakApp(vm)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.refreshShizuku()
    }
}
