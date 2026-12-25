package io.github.ibd_tools.ibdhealth

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Milliseconds until the next midnight (at least 1 s), pure and testable. */
internal fun millisUntilMidnight(now: ZonedDateTime): Long {
    val next = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
    return maxOf(1000L, Duration.between(now, next).toMillis())
}

/** Today's date; updates on ON_RESUME and at the next midnight. */
@Composable
fun rememberToday(): State<LocalDate> {
    val owner = LocalLifecycleOwner.current
    val resumes = remember { mutableStateOf(0) }
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes.value++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return produceState(LocalDate.now(), resumes.value) {
        while (true) {
            value = LocalDate.now()
            delay(millisUntilMidnight(ZonedDateTime.now(ZoneId.systemDefault())))
        }
    }
}
