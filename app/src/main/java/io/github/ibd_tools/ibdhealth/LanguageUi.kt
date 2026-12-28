package io.github.ibd_tools.ibdhealth

import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

private const val K_NOTICE_DISMISSED = "language_notice_dismissed"

private fun localeManager(ctx: Context) = ctx.getSystemService(LocaleManager::class.java)

private fun currentChoice(ctx: Context) = AppLanguage.fromTags(localeManager(ctx).applicationLocales.toLanguageTags())

/**
 * Android keeps the language chosen for the app, so a backup would not know it: a copy travels with the settings.
 * Empty = system language. It is applied right before the restart that ends an import.
 */
object AppLanguagePref {
    const val K = "app_language"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)
    fun remember(ctx: Context) = prefs(ctx).edit().putString(K, currentChoice(ctx).tag.orEmpty()).apply()
    fun apply(ctx: Context, tag: String) {
        val l = AppLanguage.entries.firstOrNull { it.tag.orEmpty() == tag } ?: return
        if (l != currentChoice(ctx)) set(ctx, l)
    }
    fun set(ctx: Context, l: AppLanguage) {
        prefs(ctx).edit().putString(K, l.tag.orEmpty()).commit()
        localeManager(ctx).applicationLocales = l.tag?.let { LocaleList.forLanguageTags(it) } ?: LocaleList.getEmptyLocaleList()
    }
}

/** Own name of the unsupported system language, or null if there is nothing to point out. */
private fun unsupportedSystemLanguage(ctx: Context): String? {
    val system = localeManager(ctx).systemLocales
    val tags = List(system.size()) { system[it].toLanguageTag() }
    return AppLanguage.unsupportedSystemTag(currentChoice(ctx), tags)?.let(AppLanguage::ownName)
}

/** Language section of the settings; Android recreates the activity after a change, so open forms keep their input with rememberSaveable. */
@Composable
fun LanguageSetting() {
    val ctx = LocalContext.current
    // Own state: between „System“ and the same language Android reports no change
    var cur by remember { mutableStateOf(currentChoice(ctx)) }
    val unsupported = unsupportedSystemLanguage(ctx)
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.language_title), Modifier.asHeading(), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (l in AppLanguage.entries) FilterChip(cur == l, { AppLanguagePref.set(ctx, l); cur = l }, label = { Text(l.tag?.let(AppLanguage::ownName) ?: stringResource(R.string.language_system)) })
        }
        if (unsupported != null) Text(stringResource(R.string.language_unsupported, unsupported),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider()
}

/** Shown once if the system language is not supported (SharedPreferences "ui"). */
@Composable
fun LanguageNoticeDialog() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    var dismissed by remember { mutableStateOf(prefs.getBoolean(K_NOTICE_DISMISSED, false)) }
    if (dismissed) return
    val unsupported = unsupportedSystemLanguage(ctx) ?: return
    fun dismiss() {
        prefs.edit().putBoolean(K_NOTICE_DISMISSED, true).apply()
        dismissed = true
    }
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text(stringResource(R.string.language_title)) },
        text = { Text(stringResource(R.string.language_unsupported, unsupported)) },
        confirmButton = { TextButton(::dismiss) { Text(stringResource(R.string.language_notice_ok)) } },
    )
}
