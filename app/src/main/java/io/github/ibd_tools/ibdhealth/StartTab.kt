package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** Tab selected on app start (SharedPreferences "ui", key start_tab); default LABOR. */
object StartTab {
    fun load(ctx: Context): MainTab {
        val n = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE).getString("start_tab", null)
        return MainTab.values().firstOrNull { it.name == n } ?: MainTab.LABOR
    }

    fun save(ctx: Context, t: MainTab) {
        ctx.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putString("start_tab", t.name).apply()
    }
}

@Composable
fun StartTabSetting() {
    val ctx = LocalContext.current
    var cur by remember { mutableStateOf(StartTab.load(ctx)) }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.start_tab_title), Modifier.asHeading(), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.start_tab_description),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (t in MainTab.values()) FilterChip(cur == t, { cur = t; StartTab.save(ctx, t) }, label = { Text(stringResource(t.labelRes)) })
        }
    }
    HorizontalDivider()
}
