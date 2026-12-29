package io.github.ibd_tools.ibdhealth

import androidx.compose.ui.semantics.Role
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Publications behind the limits, texts and calculations; every entry was looked up, not cited from memory. */
object Sources {
    class Ref(@StringRes val citation: Int, val doi: String)
    /** [text] says what the publications support and what is the app's own choice. */
    class Group(@StringRes val title: Int, @StringRes val text: Int, val refs: List<Ref>)

    val GROUPS = listOf(
        Group(R.string.sources_iron_title, R.string.sources_iron_text, listOf(
            Ref(R.string.sources_ref_dignass, "10.1093/ecco-jcc/jju009"),
            Ref(R.string.sources_ref_gordon, "10.1093/ecco-jcc/jjad108"),
            Ref(R.string.sources_ref_dgvs_uc, "10.1055/a-2769-2192"),
        )),
        Group(R.string.sources_inflammation_title, R.string.sources_inflammation_text, listOf(
            Ref(R.string.sources_ref_aga_uc, "10.1053/j.gastro.2022.12.007"),
            Ref(R.string.sources_ref_aga_cd, "10.1053/j.gastro.2023.09.029"),
            Ref(R.string.sources_ref_padoan, "10.1515/cclm-2018-0134"),
            Ref(R.string.sources_ref_labaere, "10.1177/2050640613518201"),
            Ref(R.string.sources_ref_whitehead, "10.1258/acb.2012.011272"),
        )),
        Group(R.string.sources_body_title, R.string.sources_body_text, listOf(
            Ref(R.string.sources_ref_hirten, "10.1053/j.gastro.2024.12.024"),
        )),
        Group(R.string.sources_weight_title, R.string.sources_weight_text, listOf(
            Ref(R.string.sources_ref_glim, "10.1002/jcsm.12383"),
        )),
        Group(R.string.sources_stool_title, R.string.sources_stool_text, listOf(
            Ref(R.string.sources_ref_lewis, "10.3109/00365529709011203"),
        )),
        Group(R.string.sources_goal_title, R.string.sources_goal_text, listOf(
            Ref(R.string.sources_ref_stride, "10.1053/j.gastro.2020.12.031"),
            Ref(R.string.sources_ref_khanna, "10.1111/apt.13001"),
            Ref(R.string.sources_ref_ecco_scores, "10.1093/ecco-jcc/jjaf107"),
        )),
        Group(R.string.sources_warning_title, R.string.sources_warning_text, listOf(
            Ref(R.string.sources_ref_bsg, "10.1136/gutjnl-2024-334395"),
        )),
        Group(R.string.sources_statistics_title, R.string.sources_statistics_text, listOf(
            Ref(R.string.sources_ref_mann, "10.2307/1907187"),
            Ref(R.string.sources_ref_kendall, "10.1093/biomet/30.1-2.81"),
            Ref(R.string.sources_ref_sen, "10.1080/01621459.1968.10480934"),
            Ref(R.string.sources_ref_olshen, "10.1093/biostatistics/kxh008"),
            Ref(R.string.sources_ref_lucas, "10.1080/00401706.1990.10484583"),
            Ref(R.string.sources_ref_besag, "10.1093/biomet/78.2.301"),
            Ref(R.string.sources_ref_benjamini, "10.1111/j.2517-6161.1995.tb02031.x"),
            Ref(R.string.sources_ref_klersy, "10.1016/j.cca.2011.11.012"),
        )),
        Group(R.string.sources_hrv_title, R.string.sources_hrv_text, listOf(
            Ref(R.string.sources_ref_taskforce, "10.1161/01.CIR.93.5.1043"),
            Ref(R.string.sources_ref_munoz, "10.1371/journal.pone.0138921"),
        )),
        Group(R.string.sources_energy_title, R.string.sources_energy_text, listOf(
            Ref(R.string.sources_ref_tanaka, "10.1016/S0735-1097(00)01054-8"),
            Ref(R.string.sources_ref_gulati, "10.1161/CIRCULATIONAHA.110.939249"),
            Ref(R.string.sources_ref_kiviniemi, "10.1007/s00421-007-0552-2"),
            Ref(R.string.sources_ref_nuuttila, "10.1123/ijspp.2022-0145"),
        )),
    )
}

/** Opens the list of sources above the current screen (no navigation needed) or in place of the surrounding dialog. */
@Composable
fun SourcesLink(modifier: Modifier = Modifier) =
    TextButton(pickerOpener { close -> SourcesDialog(close) }, modifier) { Text(stringResource(R.string.sources_link)) }

@Composable
private fun SourcesDialog(onClose: () -> Unit) {
    val browser = LocalUriHandler.current
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        NoDim()
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.sources_title), Modifier.weight(1f).asHeading(), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClose) { Text(stringResource(R.string.sources_close)) }
                }
                LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    item { Text(stringResource(R.string.sources_intro), style = MaterialTheme.typography.bodyMedium) }
                    items(Sources.GROUPS) { g ->
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(g.title), Modifier.asHeading(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            Text(stringResource(g.text), style = MaterialTheme.typography.bodyMedium)
                            for (r in g.refs) {
                                // The app itself has no internet access; a tap hands the link to the browser, if there is one
                                Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { runCatching { browser.openUri("https://doi.org/" + r.doi) } }) {
                                    Text(stringResource(r.citation), style = MaterialTheme.typography.bodySmall)
                                    Text("doi:" + r.doi, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
