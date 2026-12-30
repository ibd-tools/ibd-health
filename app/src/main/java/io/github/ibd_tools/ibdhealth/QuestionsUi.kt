package io.github.ibd_tools.ibdhealth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID

fun newQuestion() = Question(UUID.randomUUID().toString(), "", System.currentTimeMillis(), false, 0)

/** The list of questions in the tab “Reports”; [onEdit] opens [QuestionDialog]. */
@Composable
fun QuestionsCard(snack: SnackbarHostState, scope: CoroutineScope, onEdit: (Question) -> Unit) {
    val ctx = LocalContext.current
    val all = Question.list.entries(ctx)
    val open = Question.open(all); val done = Question.done(all)
    var showDone by rememberSaveable { mutableStateOf(false) }
    @Composable fun line(q: Question) {
        val check = stringResource(R.string.questions_done_label, q.text)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(q.done, { on -> Question.list.put(ctx, q.copy(done = on))?.let { e -> scope.launch { snack.showSnackbar(e.resolveNested(ctx)) } } },
                Modifier.semantics { contentDescription = check })
            EntryItem({ onEdit(q) }, { deleteQuestion(ctx, q, snack, scope) }, Modifier.weight(1f), stringResource(R.string.questions_edit)) { Text(q.text, Modifier.padding(vertical = 12.dp)) }
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(stringResource(R.string.questions_title), Modifier.asHeading(), style = MaterialTheme.typography.titleMedium)
            Question.list.core(ctx).loadError?.let { Text(it.text(), color = MaterialTheme.colorScheme.error) }
            if (open.isEmpty()) Text(stringResource(R.string.questions_empty), style = MaterialTheme.typography.bodyMedium)
            for (q in open) key(q.id) { line(q) }
            TextButton({ onEdit(newQuestion()) }) { Text(stringResource(R.string.questions_add)) }
            if (done.isNotEmpty()) {
                TextButton({ showDone = !showDone }) { Text(stringResource(if (showDone) R.string.questions_hide_done else R.string.questions_show_done, done.size)) }
                if (showDone) for (q in done) key(q.id) { line(q) }
            }
        }
    }
}

private fun deleteQuestion(ctx: android.content.Context, q: Question, snack: SnackbarHostState, scope: CoroutineScope) {
    val failed = Question.list.delete(ctx, q.id)
    scope.launch {
        val e = failed ?: if (snack.showSnackbar(ctx.getString(R.string.questions_deleted, Trash.DAYS), ctx.getString(R.string.flare_undo), duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed)
            Question.list.undoDelete(ctx, q.id) else null
        if (e != null) snack.showSnackbar(e.resolveNested(ctx))
    }
}

/** Add, change or delete one question. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuestionDialog(q: Question, snack: SnackbarHostState, scope: CoroutineScope, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val new = q.text.isEmpty()
    var text by rememberSaveable(q.id) { mutableStateOf(q.text) }
    fun say(e: UiText?) { if (e != null) scope.launch { snack.showSnackbar(e.resolveNested(ctx)) } }
    val leave = rememberLeave(text != q.text, onClose)
    AlertDialog(onDismissRequest = leave,
        title = { Text(stringResource(if (new) R.string.questions_add else R.string.questions_edit)) },
        text = {
            LeaveColumn(leave) {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.questions_field)) })
                if (new) {
                    Text(stringResource(R.string.questions_topics), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Taken over into the field, so that it can be put in one's own words; anything already typed stays
                        for (t in stringArrayResource(R.array.questions_topics)) SuggestionChip({ text = if (text.isBlank()) t else text.trim() + ", " + t }, { Text(t) })
                    }
                }
                if (!new) TextButton({
                    deleteQuestion(ctx, q, snack, scope); onClose()
                }) { Text(stringResource(R.string.flare_delete), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton({
            val failed = Question.list.put(ctx, q.copy(text = text.trim()))
            if (failed == null) onClose() else say(failed)
        }, enabled = text.isNotBlank()) { Text(stringResource(R.string.flare_save)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.flare_cancel)) } })
}
