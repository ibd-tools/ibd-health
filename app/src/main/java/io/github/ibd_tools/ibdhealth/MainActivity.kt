package io.github.ibd_tools.ibdhealth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import java.time.LocalDate

sealed interface UiState {
    data object Loading : UiState
    data object NeedPermission : UiState
    data class Unavailable(val status: HealthRepo.Status) : UiState
    data class Error(val message: String) : UiState
    data class Ready(val data: LabData, val medsGranted: Boolean, val reloadError: String? = null) : UiState
}

/** A failed reload keeps the values already shown and only reports the error. */
fun mergeReload(previous: UiState, result: UiState): UiState =
    if (previous is UiState.Ready && result is UiState.Error) previous.copy(reloadError = result.message) else result

class LabViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = HealthRepo(app)
    var state by mutableStateOf<UiState>(UiState.Loading)
        private set

    var reloading by mutableStateOf(false)
        private set
    private var job: Job? = null

    init { refresh() }

    /** Never goes back to Loading: that would throw away the open page and its result message. */
    fun refresh() {
        job?.cancel()
        job = viewModelScope.launch {
            reloading = true
            val result = try {
                when (val st = repo.status()) {
                    HealthRepo.Status.OK -> {
                        val g = repo.granted()
                        if (HealthRepo.LAB !in g) UiState.NeedPermission
                        else UiState.Ready(repo.load().also { LabCache.data = it }, HealthRepo.MEDS in g)
                    }
                    else -> UiState.Unavailable(st)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UiState.Error(e.message ?: e.toString())
            }
            state = mergeReload(state, result)
            if (state !is UiState.Ready) LabCache.data = null
            reloading = false
        }
    }
}

class MainActivity : ComponentActivity() {
    private val vm: LabViewModel by viewModels()

    private val requestPermissions =
        registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { vm.refresh() }

    private fun isRationale() = intent?.action in setOf(
        "androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE",
        Intent.ACTION_VIEW_PERMISSION_USAGE,
    )

    private val cover = LockCover(this)

    /** Documents shared by another app: [arrived] waits for the lock, [shared] is on its way to the reports. */
    private var arrived = emptyList<Uri>()
    private var shared by mutableStateOf<List<Uri>>(emptyList())
    /** Day of a check-in opened from its notification; waits for the lock like [arrived]. */
    private var asked: LocalDate? = null

    /** The intent is not kept: one with the action of the privacy text would lift the lock from an open app. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); val day = CheckIn.day(intent)
        if (day != null) asked = day else arrived = DocIntake.shared(intent)
    }

    override fun onStart() {
        super.onStart()
        // The privacy text shows no data and must stay reachable from the system dialog without unlocking
        if (!isRationale() && AppLock.guard(this)) cover.show() else cover.hide()
    }

    override fun onResume() {
        super.onResume()
        // The lock screen may finish before this activity was ever stopped; then onStart is not called again
        if (AppLock.state.unlocked) cover.hide()
        if (AppLock.state.unlocked || !AppLock.enabled(this)) {
            if (arrived.isNotEmpty()) { shared = arrived; arrived = emptyList() }
            asked?.let { CheckInPage.wanted = it; asked = null }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) AppLock.left()   // turning the phone is not leaving
        if (AppLock.enabled(this) && !isRationale() && !isFinishing && !isChangingConfigurations) cover.show()
    }

    /** All launchers for a result end up here; plain startActivity has a negative code (sharing, links) and locks like any other way out. */
    @Deprecated("Deprecated in Java")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        if (requestCode >= 0) AppLock.state.awaitResult()
        @Suppress("DEPRECATION") super.startActivityForResult(intent, requestCode, options)
    }

    /** The theme can change while the app is open (configChanges): the system bars have to follow. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) { super.onConfigurationChanged(newConfig); enableEdgeToEdge() }

    override fun onDestroy() { cover.hide(); super.onDestroy() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Upkeep.createStates()
        CsvMirror.adoptMisplaced(this)
        enableEdgeToEdge()
        // Launched from the Health Connect permission dialog („Datenschutzerklärung“)
        val rationale = isRationale()
        // Not again when the activity is recreated or reopened from the recent apps
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) { arrived = DocIntake.shared(intent); asked = CheckIn.day(intent) }
        setContent {
            AppTheme {
                if (rationale) {
                    RationaleScreen(onClose = { finish() })
                } else {
                    var welcome by remember { mutableStateOf(Welcome.needed(this@MainActivity)) }
                    App(
                        state = vm.state,
                        reloading = vm.reloading,
                        onRequestPermissions = { requestPermissions.launch(HealthRepo.PERMISSIONS) },
                        onOpenSettings = {
                            startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS))
                        },
                        onRefresh = vm::refresh,
                        shared = if (welcome) emptyList() else shared,
                        onSharedTaken = { shared = emptyList() },
                    )
                    if (welcome) WelcomeDialog { Welcome.done(this@MainActivity); welcome = false }
                    else { LanguageNoticeDialog(); AppLockNotice(); CheckInHost() }
                }
            }
        }
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx),
        content = content,
    )
}
