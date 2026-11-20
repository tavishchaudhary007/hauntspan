package com.watchage

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.watchage.ui.about.AboutScreen
import com.watchage.ui.breakdown.BreakdownScreen
import com.watchage.ui.house.HouseScreen
import com.watchage.ui.probe.ProbeScreen
import com.watchage.ui.theme.AmberAccent
import com.watchage.ui.theme.HauntedBlack
import com.watchage.ui.theme.HauntedDarkGray
import com.watchage.ui.theme.MutedWhite
import com.watchage.ui.trends.TrendsScreen

sealed class Screen(val route: String, val label: String, val icon: ImageVector) {
    object House : Screen("house", "House", Icons.Default.Home)
    object Breakdown : Screen("breakdown", "Breakdown", Icons.Default.BarChart)
    object Trends : Screen("trends", "Trends", Icons.AutoMirrored.Filled.TrendingUp)
    object About : Screen("about", "About", Icons.Default.Info)
}

private val bottomNavItems = listOf(
    Screen.House,
    Screen.Breakdown,
    Screen.Trends,
    Screen.About
)

@Composable
fun WatchAgeNavGraph(
    isDemoMode: Boolean,
    topBar: @Composable () -> Unit = {}
) {
    val navController = rememberNavController()

    Scaffold(
        containerColor = HauntedBlack,
        topBar = topBar,
        bottomBar = {
            NavigationBar(containerColor = HauntedDarkGray) {
                val navBackStackEntry by navController.currentBackStackEntryAsState()
                val currentDest = navBackStackEntry?.destination
                bottomNavItems.forEach { screen ->
                    val selected = currentDest?.hierarchy?.any { it.route == screen.route } == true
                    NavigationBarItem(
                        icon = { Icon(screen.icon, contentDescription = screen.label) },
                        label = { Text(screen.label) },
                        selected = selected,
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AmberAccent,
                            selectedTextColor = AmberAccent,
                            unselectedIconColor = MutedWhite,
                            unselectedTextColor = MutedWhite
                        ),
                        onClick = {
                            navController.navigate(screen.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController,
            startDestination = Screen.House.route,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(Screen.House.route) {
                HouseScreen(onNavigateToProbe = { navController.navigate("probe") })
            }
            composable(Screen.Breakdown.route) { BreakdownScreen() }
            composable(Screen.Trends.route) { TrendsScreen() }
            composable(Screen.About.route) { AboutScreen() }
            // Probe screen accessible from House overflow menu (debug)
            composable("probe") { ProbeScreen() }
        }
    }
}
