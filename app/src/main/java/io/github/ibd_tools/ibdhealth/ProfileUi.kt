@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.ibd_tools.ibdhealth

import androidx.compose.runtime.saveable.rememberSaveable
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.time.LocalDate

/** The profile: one page of voluntary free-text fields. */
@Composable
fun ProfileScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope(); val snack = remember { SnackbarHostState() }
    val saved = Profile.current(ctx)
    var input by rememberSaveable { mutableStateOf(saved?.values.orEmpty()) }
    var birth by rememberSaveable { mutableStateOf(saved?.birth?.let(Profile::birthText).orEmpty()) }
    val birthDate = Profile.birthOf(birth, LocalDate.now()); val badBirth = birth.isNotBlank() && birthDate == null
    var kind by rememberSaveable { mutableStateOf(IbdKind.saved(ctx)) }
    var discard by remember { mutableStateOf(false) }
    val changed = Profile.of(input, LocalDate.EPOCH).values != saved?.values.orEmpty() || birth != saved?.birth?.let(Profile::birthText).orEmpty()
    fun leave() { if (changed) discard = true else onBack() }
    BackHandler { leave() }
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.profile_title), modifier = Modifier.asHeading()) },
            navigationIcon = { IconButton({ leave() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.flare_back)) } }) },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.profile_hint), style = MaterialTheme.typography.bodyMedium)
            Text(if (saved == null) stringResource(R.string.profile_never) else stringResource(R.string.profile_as_of, DATE_LONG.format(saved.asOf)))
            Profile.list.core(ctx).loadError?.let { Text(it.text(), color = MaterialTheme.colorScheme.error) }
            OutlinedTextField(birth, { birth = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.profile_birth)) }, singleLine = true, isError = badBirth,
                supportingText = { Text(birthDate?.let { DATE_LONG.format(it) } ?: stringResource(R.string.profile_birth_hint)) })
            // The same choice as next to the treatment target
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (k in IbdKind.entries) FilterChip(kind == k, { kind = k.takeIf { it != kind }; IbdKind.save(ctx, kind) }, label = { Text(stringResource(k.label)) })
            }
            PastEventsCard(snack, scope)
            for (f in ProfileField.entries) if (f != ProfileField.SURGERIES || !saved?.values?.get(f).isNullOrEmpty()) OutlinedTextField(input[f].orEmpty(), { input = input + (f to it) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(f.label)) })
            Button({
                val new = Profile.of(input, LocalDate.now(), birthDate)
                // Emptying every field is a deletion: the old content can be brought back like any other entry
                val failed = if (new.isBlank) Profile.list.delete(ctx, Profile.ID) else Profile.list.put(ctx, new)
                if (failed == null) onBack() else scope.launch { snack.showSnackbar(failed.resolveNested(ctx)) }
            }, enabled = changed && !badBirth) { Text(stringResource(R.string.flare_save)) }
        }
    }
    if (discard) AlertDialog({ discard = false }, title = { Text(stringResource(R.string.profile_discard_title)) },
        confirmButton = { TextButton(onBack) { Text(stringResource(R.string.doc_discard)) } },
        dismissButton = { TextButton({ discard = false }) { Text(stringResource(R.string.flare_back)) } })
}

/** Which of the own notes go into the PDF summary. The profile is especially sensitive and therefore off at first. */
class NotesChoice {
    var questions by mutableStateOf(true)
    var profile by mutableStateOf(false)
}

/** The lines as they will be printed; empty = nothing recorded. */
fun questionLines(ctx: Context): List<String> = Question.open(Question.list.entries(ctx)).map { "• " + it.text }

fun profileLines(ctx: Context): List<String> {
    val p = Profile.current(ctx)?.takeIf { !it.isBlank }; val past = PastEvent.sorted(PastEvent.LIST.entries(ctx))
    if (p == null && past.isEmpty()) return emptyList()
    val none = ctx.getString(R.string.profile_not_recorded)
    return listOfNotNull(p?.let { ctx.getString(R.string.profile_as_of, DATE_LONG.format(it.asOf)) },
        p?.birth?.let { ctx.getString(R.string.profile_birth_line, DATE_LONG.format(it)) }, IbdKind.saved(ctx)?.let { ctx.getString(it.label) },
        ctx.getString(R.string.past_title) + ":" + if (past.isEmpty()) " $none" else "") + past.map { "• " + it.line(ctx) } +
        p?.lines(none, if (p.values[ProfileField.SURGERIES] == null) setOf(ProfileField.SURGERIES) else emptySet()) { ctx.getString(it.label) }.orEmpty()
}

/** Choice in the summary dialog, showing exactly what would be printed. */
@Composable
fun NotesOptions(choice: NotesChoice) {
    val ctx = LocalContext.current
    @Composable fun option(label: String, lines: List<String>, on: Boolean, set: (Boolean) -> Unit) {
        if (lines.isEmpty()) return
        Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox, onValueChange = set), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(on, null, Modifier.padding(12.dp)); Text(label)
        }
        if (on) Column(Modifier.padding(start = 16.dp, bottom = 8.dp)) { for (l in lines) Text(l, style = MaterialTheme.typography.bodySmall) }
    }
    val questions = questionLines(ctx)
    option(stringResource(R.string.questions_pdf_option, questions.size), questions, choice.questions) { choice.questions = it }
    option(stringResource(R.string.profile_pdf_option), profileLines(ctx), choice.profile) { choice.profile = it }
}
