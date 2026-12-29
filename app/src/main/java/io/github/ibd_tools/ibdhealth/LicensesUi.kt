@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.ibd_tools.ibdhealth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Files in assets/licenses/ (copied there by the build) with their titles; the first one is the overview. */
internal val LICENSE_FILES = listOf(
    "THIRD_PARTY_NOTICES.md" to "Third-party notices",
    "AGPL-3.0.txt" to "GNU AGPL-3.0 (IBD Health, health-calculations)",
    "Apache-2.0.txt" to "Apache License 2.0",
    "LOINC-License-5.8.txt" to "LOINC License",
    "UCUM-License.txt" to "UCUM License",
    "MIT-ONNXRuntime.txt" to "MIT (ONNX Runtime)",
    "ONNXRuntime-ThirdPartyNotices.txt" to "ONNX Runtime: third-party notices",
    "PdfBox-Android.txt" to "PDFBox-Android",
    "OFL-LiberationFonts.txt" to "SIL Open Font License 1.1 (Liberation)",
    "BouncyCastle.txt" to "Bouncy Castle Licence",
    "BSD-libyuv.txt" to "BSD (libyuv)",
    "BSD-protobuf.txt" to "BSD-3-Clause (Protocol Buffers)",
    "MIT-checker-qual.txt" to "MIT (Checker Framework)",
    "Kotlin-NOTICE.txt" to "Kotlin NOTICE",
)

@Composable
fun LicensesScreen(onBack: () -> Unit) {
    var open by remember { mutableStateOf<Pair<String, String>?>(null) }
    BackHandler(enabled = open != null) { open = null }
    val file = open
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(file?.second ?: stringResource(R.string.licenses_title), modifier = Modifier.asHeading()) },
            navigationIcon = {
                IconButton({ if (file != null) open = null else onBack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.settings_back))
                }
            },
        )
    }) { pad ->
        if (file != null) LicenseText(file.first, Modifier.padding(pad))
        else LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            items(listOf(R.string.licenses_app, R.string.licenses_source, R.string.licenses_warranty)) {
                Text(stringResource(it), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium)
            }
            items(LICENSE_FILES) { f ->
                HorizontalDivider()
                ListItem(headlineContent = { Text(f.second) }, modifier = Modifier.clickable { open = f })
            }
        }
    }
}

/** Line by line: some texts have thousands of lines. */
@Composable
private fun LicenseText(name: String, modifier: Modifier) {
    val ctx = LocalContext.current
    val lines by produceState(emptyList<String>(), name) {
        value = withContext(Dispatchers.IO) {
            runCatching { ctx.assets.open("licenses/$name").bufferedReader().use { it.readLines() } }
                .getOrElse { listOf(it.message.orEmpty()) }
        }
    }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        items(lines) { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
