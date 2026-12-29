package io.github.ibd_tools.ibdhealth

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

enum class LockGate { OPEN, LOCKED, /** Switched on, but the device has no screen lock to check against. */ UNPROTECTED }

/**
 * When the app has to be unlocked: on every return. Pure. Only while the app itself waits for the answer of a system screen
 * (file picker, permissions) there is a longer grace period; the short one covers the change between two screens.
 */
class LockState(private val graceMs: Long = 1_000L, private val awaitedMs: Long = 60_000L) {
    var unlocked = false; private set
    private var leftAt: Long? = null
    private var awaited = false
    fun unlock() { unlocked = true; leftAt = null; awaited = false }
    fun left(now: Long) { if (unlocked && leftAt == null) leftAt = now }
    /** The app opens a system screen whose result it waits for. */
    fun awaitResult() { awaited = true }
    /** To be asked when the app comes to the front. */
    fun mustUnlock(now: Long): Boolean {
        leftAt?.let { if (now - it > (if (awaited) awaitedMs else graceMs)) unlocked = false }
        leftAt = null; awaited = false
        return !unlocked
    }
    /** To be asked when the app comes to the front. Without a device lock the app opens: refusing would lock the user out of their data. */
    fun gate(enabled: Boolean, possible: Boolean, now: Long): LockGate = when {
        !enabled || !mustUnlock(now) -> LockGate.OPEN
        possible -> LockGate.LOCKED
        else -> { unlock(); LockGate.UNPROTECTED }
    }
}

/** Optional app lock with fingerprint/face or the device PIN; the check is done by the system. */
object AppLock {
    const val ALLOWED = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    val state = LockState()
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("app_lock", Context.MODE_PRIVATE)
    fun enabled(ctx: Context) = prefs(ctx).getBoolean("on", false)
    fun setEnabled(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("on", on).apply(); if (on) state.unlock() }
    /** false if the device has no screen lock: then there is nothing to check against. */
    fun possible(ctx: Context) = ctx.getSystemService(BiometricManager::class.java)?.canAuthenticate(ALLOWED) == BiometricManager.BIOMETRIC_SUCCESS

    /** The app was opened although the switch is on, because the device has no screen lock any more; said once per app start. */
    var unprotected by mutableStateOf(false)
    private var told = false
    private fun tellUnprotected() { if (!told) { told = true; unprotected = true } }

    /** Call from Activity.onStart. True if the lock screen was opened; the content must then stay hidden. */
    fun guard(a: Activity): Boolean {
        val on = enabled(a)
        a.setRecentsScreenshotEnabled(!on)
        when (state.gate(on, !on || possible(a), SystemClock.elapsedRealtime())) {
            LockGate.OPEN -> return false
            LockGate.UNPROTECTED -> { tellUnprotected(); return false }
            LockGate.LOCKED -> { a.startActivity(Intent(a, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)); return true }
        }
    }

    /** For the lock screen: true if it has nothing left to ask, e.g. because the device lock was removed meanwhile. */
    fun passable(ctx: Context): Boolean {
        if (state.unlocked) return true
        if (possible(ctx)) return false
        state.unlock(); tellUnprotected(); return true
    }

    /** Lets the system check the user. [onError] gets a reason to show, or null if the user or the system just closed the prompt. */
    fun ask(ctx: Context, title: String, onError: (CharSequence?) -> Unit, onOk: () -> Unit): CancellationSignal {
        val c = CancellationSignal()
        BiometricPrompt.Builder(ctx).setTitle(title).setAllowedAuthenticators(ALLOWED).build()
            .authenticate(c, ctx.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = onOk()
                override fun onAuthenticationError(code: Int, text: CharSequence?) {
                    // A cancelled prompt was replaced or its screen is gone: its answer no longer matters
                    if (!c.isCanceled) onError(text.takeIf { code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED && code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED })
                }
            })
        return c
    }
    fun left() = state.left(SystemClock.elapsedRealtime())
}

/**
 * Opaque window above the activity and all its dialogs. Shown when leaving, so that nothing is visible on return before the lock
 * screen is drawn; hiding the content view does not work, Android makes it visible again after onStart and onResume.
 */
class LockCover(private val a: Activity) {
    private var dialog: Dialog? = null
    fun show() {
        if (dialog != null) return
        val d = Dialog(a, R.style.Theme_Laborwerte)
        d.setCancelable(false); d.setContentView(View(a))
        d.window?.apply {
            setWindowAnimations(0); setDecorFitsSystemWindows(false)
            attributes = attributes.apply { fitInsetsTypes = 0; layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        }
        // The activity may be going away at this moment
        if (runCatching { d.show() }.isSuccess) dialog = d
    }
    fun hide() { dialog?.let { runCatching { it.dismiss() } }; dialog = null }
}

/** Lies above the whole app including its dialogs until the system confirms the user; the state below is kept. */
class LockActivity : ComponentActivity() {
    private var cancel: CancellationSignal? = null
    /** Ask without a tap when the screen appears, but not again right after the user closed the prompt. */
    private var askNow = true
    private var error by mutableStateOf<String?>(null)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setRecentsScreenshotEnabled(false)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) { override fun handleOnBackPressed() { moveTaskToBack(true) } })
        setContent {
            AppTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.lock_title), Modifier.asHeading().padding(bottom = 16.dp), style = MaterialTheme.typography.headlineSmall)
                        error?.let { Text(it, Modifier.announced().padding(bottom = 16.dp), color = MaterialTheme.colorScheme.error) }
                        Button(::ask) { Text(stringResource(R.string.lock_unlock)) }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (AppLock.passable(this)) finish() else if (askNow) ask()
    }
    /** The theme can change while the app is open (configChanges): the system bars have to follow. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) { super.onConfigurationChanged(newConfig); enableEdgeToEdge() }
    override fun onStop() { super.onStop(); askNow = true }
    override fun onDestroy() { cancel?.cancel(); super.onDestroy() }

    private fun ask() {
        cancel?.cancel(); askNow = false; error = null
        if (AppLock.passable(this)) { finish(); return }
        cancel = AppLock.ask(this, getString(R.string.lock_title), onError = { error = it?.toString() }) { AppLock.state.unlock(); finish() }
    }
}

@Composable
fun AppLockSetting() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(AppLock.enabled(ctx)) }
    var impossible by remember { mutableStateOf(false) }
    fun set(v: Boolean) { AppLock.setEnabled(ctx, v); on = v; (ctx as? Activity)?.setRecentsScreenshotEnabled(!v) }
    SwitchRow(on, stringResource(R.string.lock_setting), Modifier.padding(16.dp), stringResource(R.string.lock_hint), MaterialTheme.typography.titleMedium,
        below = {
            if (on && !AppLock.possible(ctx)) Text(stringResource(R.string.lock_missing), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (impossible) Text(stringResource(R.string.lock_impossible), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }) { v ->
        val possible = AppLock.possible(ctx)
        impossible = v && !possible
        // Whoever holds the unlocked phone for a moment must not be able to switch the lock off for good
        if (!v && possible) AppLock.ask(ctx, ctx.getString(R.string.lock_turn_off), onError = {}) { set(false) } else if (!impossible) set(v)
    }
    HorizontalDivider()
}

/** The lock must not fall away unnoticed. */
@Composable
fun AppLockNotice() {
    if (!AppLock.unprotected) return
    AlertDialog(onDismissRequest = { AppLock.unprotected = false }, title = { Text(stringResource(R.string.lock_setting)) },
        text = { Text(stringResource(R.string.lock_missing)) },
        confirmButton = { TextButton({ AppLock.unprotected = false }) { Text(stringResource(R.string.flare_ok)) } })
}
