package io.github.ibd_tools.ibdhealth

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** „Körper“ tab: Health Connect values (heart, steps, sleep …) as tiles with day/week/month detail. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KoerperTab(onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val repo = remember { BodyRepo(ctx) }
    var state by remember {
        mutableStateOf<BodyState>(BodyCache.peek()?.let { BodyState.Ready(it.data, emptySet()) } ?: BodyState.Loading)
    }
    var reload by remember { mutableIntStateOf(0) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var hrv by rememberSaveable { mutableStateOf(false) }
    val perm = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { reload++ }

    LaunchedEffect(reload) {
        runCatching {
            when (val g = repo.gate()) {
                is BodyGate.Unavailable -> state = BodyState.Unavailable(g.reason)
                BodyGate.NeedPermission -> state = BodyState.NeedPermission
                is BodyGate.Ok -> BodyCache.refresh(ctx, repo, g.granted) { state = it }
            }
        }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            if (state !is BodyState.Ready) state = BodyState.Unavailable(UiText(R.string.koerper_read_failed, it.message.toString()))
        }
    }
    val ready = state as? BodyState.Ready
    val card = ready?.let { r -> buildCards(r.data).firstOrNull { it.id == open } }
    BackHandler(enabled = card != null) { open = null }

    if (hrv) { HrvMeasureScreen(onBack = { hrv = false }); return }

    if (open == "energy" && ready != null) {
        BackHandler { open = null }
        BodyEnergyDetail(ready.data, BodyRepo.REQUEST - ready.missing, onBack = { open = null })
        return
    }
    if (card != null) {
        BodyDetail(card, onBack = { open = null })
        return
    }
    Scaffold(
        topBar = { RootTopBar(stringResource(R.string.tabs_ui_body), onSettings) },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when (val s = state) {
                BodyState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is BodyState.Unavailable -> Text(s.reason.text(), Modifier.align(Alignment.Center).padding(24.dp))
                BodyState.NeedPermission -> Column(
                    Modifier.align(Alignment.Center).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.koerper_permission_rationale))
                    Button(onClick = { perm.launch(BodyRepo.wanted(ctx)) }) { Text(stringResource(R.string.koerper_grant_access)) }
                    HrvMeasureCard { hrv = true }
                }
                is BodyState.Ready -> BodyCards(ready ?: s, onOpen = { open = it }, onHrv = { hrv = true }, onPermission = { perm.launch(BodyRepo.wanted(ctx)) })
            }
        }
    }
}

@Composable
internal fun MissingPermissionHint(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(R.string.koerper_grant_more_types)) }
}
