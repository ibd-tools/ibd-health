package io.github.ibd_tools.ibdhealth

import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes
import androidx.compose.material.icons.filled.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Main tabs of the app „IBD Health“ (order = order in the bar). */
enum class MainTab(@StringRes val labelRes: Int) {
    LABOR(R.string.tabs_ui_labor),
    KOERPER(R.string.tabs_ui_body),
    STUHLGANG(R.string.tabs_ui_tracking),   // the name is stored as the start tab
    TRENDS(R.string.tabs_ui_insights),
    BERICHTE(R.string.tabs_ui_reports),
}

/**
 * Root scaffold with a bottom navigation bar. Intended for root screens only;
 * pushed screens (detail, settings, import …) are shown without the bar.
 */
@Composable
fun TabsHost(
    tab: MainTab,
    onTab: (MainTab) -> Unit,
    onSettings: () -> Unit,
    home: MainTab = MainTab.LABOR,
    insights: @Composable () -> Unit = { TrendsTab(onSettings) },
    reports: @Composable () -> Unit = {},
    tracking: @Composable () -> Unit = {},
    labor: @Composable () -> Unit,
) {
    // Back on another tab: first go to Labor, after that the Activity closes the app
    BackHandler(enabled = tab != home) { onTab(home) }
    val appCtx = LocalContext.current.applicationContext
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            runCatching {
                val repo = BodyRepo(appCtx)
                val g = repo.gate()
                if (g is BodyGate.Ok) BodyCache.refresh(appCtx, repo, g.granted) {}
            }.onFailure { if (it is CancellationException) throw it }
        }
    }
    Scaffold(
        bottomBar = {
            // One line on narrow screens and with a large font: all labels shrink alike, as far as the longest one needs
            val style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.sp)
            val names = MainTab.values().map { stringResource(it.labelRes) }
            val measurer = rememberTextMeasurer(); val density = LocalDensity.current
            val width = LocalConfiguration.current.screenWidthDp
            val size = remember(names, style, density, width) {
                val widest = names.maxOf { measurer.measure(it, style.copy(fontWeight = FontWeight.Bold), softWrap = false).size.width }
                val room = with(density) { (width.dp / names.size - 12.dp).toPx() }
                with(density) { maxOf(style.fontSize.toPx() * (room / widest).coerceAtMost(1f), 9.dp.toPx()).toSp() }
            }
            NavigationBar {
                for (t in MainTab.values()) {
                    NavigationBarItem(
                        selected = t == tab,
                        onClick = { onTab(t) },
                        icon = {},
                        label = { Text(stringResource(t.labelRes), maxLines = 1, softWrap = false, letterSpacing = 0.sp, fontSize = size) },
                        alwaysShowLabel = true,
                    )
                }
            }
        },
    ) { pad ->
        // Mark insets as consumed so that the tab's Scaffold does not apply them twice
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad)) {
            // Each tab starts at the top after switching (no state is kept across the switch)
            androidx.compose.runtime.key(tab) {
                when (tab) {
                    MainTab.LABOR -> labor()
                    MainTab.KOERPER -> KoerperTab(onSettings)
                    MainTab.STUHLGANG -> tracking()
                    MainTab.TRENDS -> insights()
                    MainTab.BERICHTE -> reports()
                }
            }
        }
    }
}
