package com.watchage

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.watchage.ui.components.GlassBar
import com.watchage.ui.components.NavIcons
import com.watchage.ui.components.LocalBottomBarPadding
import com.watchage.ui.components.glassBarPadding
import com.watchage.ui.components.rememberGlassBlurEnabled
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeDefaults
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.watchage.ui.AppControls
import com.watchage.ui.about.AboutScreen
import com.watchage.ui.breakdown.BreakdownScreen
import com.watchage.ui.breakdown.BreakdownViewModel
import com.watchage.ui.portrait.PortraitScreen
import com.watchage.ui.portrait.PortraitSetupScreen
import androidx.compose.runtime.collectAsState
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import com.watchage.ui.breakdown.MetricDetailScreen
import com.watchage.ui.chat.GhostChatScreen
import com.watchage.ui.house.HouseScreen
import com.watchage.ui.probe.ProbeScreen
import com.watchage.ui.theme.Premium
import com.watchage.ui.trends.TrendsScreen

sealed class Screen(val route: String, val label: String, val icon: (Boolean) -> ImageVector) {
    object House : Screen("house", "Home", NavIcons::home)
    object Breakdown : Screen("breakdown", "Breakdown", NavIcons::breakdown)
    object Trends : Screen("trends", "Trends", NavIcons::trends)
    object About : Screen("about", "About", NavIcons::about)
}

private val bottomNavItems = listOf(Screen.House, Screen.Breakdown, Screen.Trends, Screen.About)

private const val METRIC_ROUTE = "metric"
private const val METRIC_KEY = "key"
private const val PORTRAIT_ROUTE = "portrait"
private const val PORTRAIT_SETUP_ROUTE = "portrait_setup"

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun WatchAgeNavGraph(controls: AppControls) {
    val navController = rememberNavController()
    val hazeState = remember { HazeState() }
    // A notification tap or the ready capsule opens Future Self (spec future-self-background-preparation).
    LaunchedEffect(Unit) {
        com.watchage.futureself.lab.prepare.PendingRoute.route.collect { r ->
            if (r != null) { navController.navigate(r) { launchSingleTop = true }; com.watchage.futureself.lab.prepare.PendingRoute.route.value = null }
        }
    }

    val blur = rememberGlassBlurEnabled()
    val bottomPadding = glassBarPadding()

    // The pages fill the whole screen; the bar floats on top of them (no Scaffold bottom slot).
    Box(Modifier.fillMaxSize().background(Premium.Void).semantics { testTagsAsResourceId = true }) {
        CompositionLocalProvider(LocalBottomBarPadding provides bottomPadding) {
            NavHost(
                navController,
                startDestination = Screen.House.route,
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .then(
                        if (blur) {
                            Modifier.haze(
                                state = hazeState,
                                style = HazeDefaults.style(backgroundColor = Premium.Void, blurRadius = GlassBar.Blur)
                            )
                        } else Modifier
                    )
            ) {
                composable(Screen.House.route) {
                    HouseScreen(
                        controls = controls,
                        onNavigateToGhostChat = { navController.navigate("ghost_chat") },
                        onOpenMetric = { navController.navigate("$METRIC_ROUTE/$it") },
                        onOpenHeartJar = { navController.navigate("heart_jar") },
                        onCallFuture = { navController.navigate("future_self") }
                    )
                }
                composable(Screen.Breakdown.route) {
                    BreakdownScreen(
                        onOpenMetric = { navController.navigate("$METRIC_ROUTE/$it") },
                        onOpenPortrait = { navController.navigate(PORTRAIT_ROUTE) },
                        onSetupPortrait = { navController.navigate(PORTRAIT_SETUP_ROUTE) }
                    )
                }
                // The Portrait (spec portrait PR-7.4), opened from its card on Breakdown.
                composable(PORTRAIT_ROUTE) {
                    val vm: BreakdownViewModel = hiltViewModel()
                    val ui by vm.ui.collectAsState()
                    PortraitScreen(
                        targetStage = ui.portraitStage,
                        isDemoMode = controls.isDemoMode,
                        onBack = { navController.popBackStack() },
                        onSetup = { navController.navigate(PORTRAIT_SETUP_ROUTE) },
                        ageText = ui.nameplateAge,
                        badSleep = ui.badSleep,
                        realAge = ui.age
                    )
                }
                composable(PORTRAIT_SETUP_ROUTE) {
                    PortraitSetupScreen(
                        onDone = { navController.popBackStack() },
                        onBack = { navController.popBackStack() }
                    )
                }
                composable(
                    "$METRIC_ROUTE/{$METRIC_KEY}",
                    arguments = listOf(navArgument(METRIC_KEY) { type = NavType.StringType })
                ) { entry ->
                    MetricDetailScreen(
                        metricKey = entry.arguments?.getString(METRIC_KEY).orEmpty(),
                        onBack = { navController.popBackStack() }
                    )
                }
                composable(Screen.Trends.route) {
                    // The monster's "Open in Breakdown" goes to that habit's detail page.
                    TrendsScreen(
                        onOpenMetric = { navController.navigate("$METRIC_ROUTE/$it") },
                        onHaunt = { navController.navigate("haunt") },
                        onOpenRequiem = { navController.navigate("requiem") }
                    )
                }
                composable(Screen.About.route) {
                    AboutScreen(controls = controls, onOpenProbe = { navController.navigate("probe") })
                }
                // Sensor probe: reached from About.
                composable("probe") { ProbeScreen() }
                // Ghost Doctor Q&A chat, opened from Home (not in the bottom bar).
                composable("ghost_chat") { GhostChatScreen(onBack = { navController.popBackStack() }, onCallFuture = { navController.navigate("future_self") }) }
                composable("future_self") { com.watchage.ui.futureself.FutureSelfScreen(onBack = { navController.popBackStack() }) }
                // Heart in a Jar (spec heart-in-a-jar), opened from the jar button on Home.
                composable("haunt") { com.watchage.ui.trends.ghosts.GhostsScreen(onBack = { navController.popBackStack() }) }
                composable("heart_jar") { com.watchage.ui.pulse.HeartJarScreen(onBack = { navController.popBackStack() }) }
                // Heartbeat Requiem on its own screen (spec requiem-screen-cls RQ-1), from the Trends doorway.
                composable("requiem") { com.watchage.ui.trends.requiem.RequiemScreen(onBack = { navController.popBackStack() }) }
            }
        }

        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentDest = navBackStackEntry?.destination
        // While the keyboard is up the bar is hidden (it would float above the keyboard). It is
        // rebuilt per page and after the keyboard closes, so its blur area is measured afresh: a
        // stale blur area showed as a dark band across Home after coming back from the chat.
        val keyboardUp = WindowInsets.isImeVisible
        // No bar during the future-self call or the Ghost Doctor chat (user requests): they own the whole screen.
        if (!keyboardUp && currentDest?.route != "future_self" && currentDest?.route != "ghost_chat") key(currentDest?.route) {
        GlassNavBar(
            hazeState = hazeState,
            blur = blur,
            items = bottomNavItems,
            isSelected = { screen ->
                currentDest?.hierarchy?.any { it.route == screen.route } == true ||
                    (screen == Screen.Breakdown && (currentDest?.route?.startsWith(METRIC_ROUTE) == true ||
                        currentDest?.route?.startsWith(PORTRAIT_ROUTE) == true))
            },
            onSelect = { screen ->
                navController.navigate(screen.route) {
                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            },
            modifier = Modifier.align(Alignment.BottomCenter)
        )
        }
    }
}

// -- Glass bottom bar (look in ui/components/GlassBar.kt) --
private val ICON_BOX = 24.dp
private val ICON_VERTICAL_OFFSET = 2.dp

/**
 * Frosted glass bottom bar. With blur: the pages behind are blurred (Haze backdrop blur) under a
 * near-black tint. Without blur (Android 10-11, animations removed, battery saver): a solid dark scrim.
 * A 1 dp hairline on top. The glass runs under the system navigation area; the buttons sit above it.
 */
@Composable
private fun GlassNavBar(
    hazeState: HazeState,
    blur: Boolean,
    items: List<Screen>,
    isSelected: (Screen) -> Boolean,
    onSelect: (Screen) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier
            .fillMaxWidth()
            .then(
                if (blur) {
                    Modifier.hazeChild(
                        state = hazeState,
                        style = HazeStyle(tint = GlassBar.Tint, blurRadius = GlassBar.Blur, noiseFactor = 0f)
                    )
                } else {
                    Modifier.background(GlassBar.Scrim)
                }
            )
            .drawBehind {
                drawLine(GlassBar.Hairline, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1.dp.toPx())
            }
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(GlassBar.Height)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { screen ->
                GlassNavItem(screen, isSelected(screen), Modifier.weight(1f)) { onSelect(screen) }
            }
        }
    }
}

@Composable
private fun GlassNavItem(screen: Screen, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, tween(NAV_PRESS_MS), label = "navScale")
    val alpha by animateFloatAsState(if (pressed) 0.7f else 1f, tween(NAV_PRESS_MS), label = "navAlpha")
    Box(
        modifier
            .fillMaxHeight()
            .heightIn(min = 44.dp)
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = onClick
            )
            .semantics { contentDescription = screen.label },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            screen.icon(selected),
            contentDescription = null,
            tint = Color.Unspecified,
            modifier = Modifier
                .offset(y = ICON_VERTICAL_OFFSET)
                .size(ICON_BOX)
                .graphicsLayer { scaleX = scale; scaleY = scale; this.alpha = alpha }
        )
    }
}

private const val NAV_COLOR_MS = 150
private const val NAV_PRESS_MS = 120