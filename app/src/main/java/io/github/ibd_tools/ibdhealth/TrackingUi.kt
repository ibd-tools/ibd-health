@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.ibd_tools.ibdhealth

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Pages of the tab “Tracking”; change by swiping or tapping. */
enum class TrackPage(@StringRes val label: Int) { STOOL(R.string.stool_ui_bm), SYMPTOMS(R.string.stool_ui_symptoms), MEDICATIONS(R.string.therapy_title), FLARES(R.string.flare_title) }

/** Everything the user records: bowel movements, symptoms, medications and flares. [page] is kept by the caller. */
@Composable
fun TrackingTab(page: Int, onPage: (Int) -> Unit, therapies: List<Therapy>, onDoses: (DoseTarget) -> Unit, onSettings: () -> Unit) {
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(page.coerceIn(TrackPage.entries.indices)) { TrackPage.entries.size }
    LaunchedEffect(pager.currentPage) { onPage(pager.currentPage) }
    Scaffold(topBar = { RootTopBar(stringResource(R.string.tabs_ui_tracking), onSettings) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad)) {
            SecondaryScrollableTabRow(pager.currentPage, edgePadding = 0.dp) {
                for (p in TrackPage.entries) Tab(pager.currentPage == p.ordinal, { scope.launch { pager.animateScrollToPage(p.ordinal) } }, text = { Text(stringResource(p.label), maxLines = 1) })
            }
            HorizontalPager(pager, Modifier.weight(1f)) { i ->
                when (TrackPage.entries[i]) {
                    TrackPage.STOOL -> StoolPage(symptomPage = false)
                    TrackPage.SYMPTOMS -> StoolPage(symptomPage = true)
                    TrackPage.MEDICATIONS -> TherapyScreen(therapies, onBack = null, onDoses = onDoses)
                    TrackPage.FLARES -> FlareScreen()
                }
            }
        }
    }
}
