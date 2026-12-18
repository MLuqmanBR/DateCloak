package com.datecloak.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.datecloak.app.ui.components.DateTimeSheetController
import com.datecloak.app.ui.components.DateTimeSheetHost
import com.datecloak.app.ui.components.LocalDateTimeSheet
import com.datecloak.app.ui.screens.ActivityScreen
import com.datecloak.app.ui.screens.ApplyScreen
import com.datecloak.app.ui.screens.BrowserScreen
import com.datecloak.app.ui.screens.DatesScreen
import com.datecloak.app.ui.screens.GateScreen
import com.datecloak.app.ui.screens.HomeScreen
import com.datecloak.app.ui.screens.LibraryScreen
import com.datecloak.app.ui.screens.PreviewScreen
import com.datecloak.app.ui.screens.ResultScreen
import com.datecloak.app.ui.screens.SettingsScreen

private data class MainTab(val route: String, val label: String, val icon: ImageVector)

private val mainTabs = listOf(
    MainTab("home", "Home", Icons.Default.Home),
    MainTab("activity", "Activity", Icons.Default.History),
    MainTab("settings", "Settings", Icons.Default.Settings),
)

@Composable
fun DateCloakApp(vm: AppViewModel) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route ?: "home"
    val isMain = mainTabs.any { it.route == route }
    val dateTimeSheet = remember { DateTimeSheetController() }

    CompositionLocalProvider(LocalDateTimeSheet provides dateTimeSheet) {
        Box(Modifier.fillMaxSize()) {
            Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (isMain) {
                NavigationBar {
                    mainTabs.forEach { tab ->
                        NavigationBarItem(
                            selected = route == tab.route,
                            onClick = {
                                if (route != tab.route) {
                                    vm.resetFlow()
                                    nav.navigate(tab.route) {
                                        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { inner ->
        NavHost(navController = nav, startDestination = "home", modifier = Modifier.padding(inner)) {
            composable("home") {
                HomeScreen(
                    vm = vm,
                    onChooseMedia = { nav.navigate("library") },
                    onChooseFolder = { nav.navigate("browser?from=home") },
                    onOpenGate = { nav.navigate("gate") },
                    onOpenJob = { id ->
                        vm.setCurrentJob(id)
                        nav.navigate("result/$id")
                    },
                )
            }
            composable("activity") { ActivityScreen(vm) }
            composable("settings") { SettingsScreen(vm, onOpenGate = { nav.navigate("gate") }) }
            composable("gate") { GateScreen(vm, onBack = { nav.popBackStack() }) }
            composable("library") {
                LibraryScreen(
                    vm = vm,
                    onBack = {
                        vm.resetFlow()
                        nav.popBackStack()
                    },
                    onContinue = { nav.navigate("dates") },
                    onBrowseFolders = { nav.navigate("browser?from=library") },
                    onOpenGate = { nav.navigate("gate") },
                )
            }
            composable(
                route = "browser?from={from}",
                arguments = listOf(navArgument("from") { type = NavType.StringType; defaultValue = "" }),
            ) { entry ->
                val from = entry.arguments?.getString("from").orEmpty()
                BrowserScreen(
                    vm = vm,
                    onBack = {
                        if (from != "library") vm.resetFlow()
                        nav.popBackStack()
                    },
                    onContinue = { nav.navigate("dates") },
                    onOpenGate = { nav.navigate("gate") },
                )
            }
            composable("dates") {
                DatesScreen(
                    vm = vm,
                    onBack = { nav.popBackStack() },
                    onReview = { nav.navigate("preview") },
                )
            }
            composable("preview") {
                PreviewScreen(
                    vm = vm,
                    onBack = { nav.popBackStack() },
                    onStarted = { jobId ->
                        nav.navigate("apply/$jobId") {
                            popUpTo("preview") { inclusive = true }
                        }
                    },
                )
            }
            composable("apply/{jobId}") { entry ->
                val jobId = entry.arguments?.getString("jobId") ?: return@composable
                ApplyScreen(
                    vm = vm,
                    jobId = jobId,
                    onFinished = { id ->
                        nav.navigate("result/$id") {
                            popUpTo("apply/$id") { inclusive = true }
                        }
                    },
                    onLeave = {
                        if (!nav.popBackStack("home", inclusive = false)) {
                            nav.navigate("home") { popUpTo("home") { inclusive = true } }
                        }
                    },
                )
            }
            composable("result/{jobId}") { entry ->
                val jobId = entry.arguments?.getString("jobId") ?: return@composable
                ResultScreen(
                    vm = vm,
                    jobId = jobId,
                    onDone = {
                        if (!nav.popBackStack("home", inclusive = false)) {
                            nav.navigate("home") { popUpTo("home") { inclusive = true } }
                        }
                    },
                )
            }
        }
            }
            DateTimeSheetHost(dateTimeSheet)
        }
    }
}
