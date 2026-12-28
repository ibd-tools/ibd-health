package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

object Welcome {
    const val K_SEEN = "welcome_seen"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)
    fun needed(ctx: Context) = !prefs(ctx).getBoolean(K_SEEN, false)
    fun done(ctx: Context) = prefs(ctx).edit().putBoolean(K_SEEN, true).apply()
}

/** Shown once, before anything is entered: what the app is not, where the data stays, and the way to the privacy text. */
@Composable
fun WelcomeDialog(onDone: () -> Unit) = PickerSwap {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.welcome_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for ((head, body) in listOf(R.string.welcome_medical_title to R.string.welcome_medical_text, R.string.warning_title to R.string.warning_text, R.string.welcome_data_title to R.string.welcome_data_text)) Column {
                    Text(stringResource(head), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(body), style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(pickerOpener { close ->
                    Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) { NoDim(); RationaleScreen(close) }
                }) { Text(stringResource(R.string.welcome_privacy)) }
            }
        },
        confirmButton = { TextButton(onDone) { Text(stringResource(R.string.welcome_ok)) } },
    )
}

/** When not to wait for the next appointment. General information, never triggered by values. */
@Composable
fun WarningSigns() = Column {
    Text(stringResource(R.string.warning_title), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.warning_text), style = MaterialTheme.typography.bodySmall)
}
