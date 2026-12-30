@file:OptIn(ExperimentalLayoutApi::class)

package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.time.LocalDate

/** What the report says about the inflammation. [token] is stored and must never change. */
enum class Assessment(val token: String, @StringRes val label: Int) {
    REMISSION("remission", R.string.exam_remission), RESPONSE("ansprechen", R.string.exam_response),
    NO_RESPONSE("kein_ansprechen", R.string.exam_no_response), ACTIVE("aktiv", R.string.exam_active);
    companion object { fun of(token: String?) = entries.firstOrNull { it.token == token } }
}

/**
 * Scores a report can name. [token] is stored and must never change; [kind] null: used in both diseases. [target]: endoscopic healing
 * according to STRIDE-II (doi:10.1053/j.gastro.2020.12.031, statement 9); there is none for the others, and for ultrasound and MRI
 * no universally accepted definition of response or remission (ECCO, doi:10.1093/ecco-jcc/jjaf107).
 */
enum class ExamScore(val token: String, private val shown: String?, val category: DocCategory, val kind: IbdKind?, val target: String? = null, val max: Double? = null) {
    SES_CD("ses_cd", "SES-CD", DocCategory.ENDOSCOPY, IbdKind.CROHN, "< 3"),
    CDEIS("cdeis", "CDEIS", DocCategory.ENDOSCOPY, IbdKind.CROHN),
    RUTGEERTS("rutgeerts", "Rutgeerts", DocCategory.ENDOSCOPY, IbdKind.CROHN),
    MAYO("mayo_endo", null, DocCategory.ENDOSCOPY, IbdKind.UC, "0"),
    UCEIS("uceis", "UCEIS", DocCategory.ENDOSCOPY, IbdKind.UC, "≤ 1"),
    PDAI("pdai", "PDAI (Pouch)", DocCategory.ENDOSCOPY, IbdKind.UC),
    WALL("wanddicke", null, DocCategory.ULTRASOUND, null),
    IBUS_SAS("ibus_sas", "IBUS-SAS", DocCategory.ULTRASOUND, null, max = 100.0),
    BUSS("buss", "BUSS", DocCategory.ULTRASOUND, IbdKind.CROHN),
    SUS_CD("sus_cd", "SUS-CD", DocCategory.ULTRASOUND, IbdKind.CROHN, max = 5.0),
    MUC("muc", "Milan (MUC)", DocCategory.ULTRASOUND, IbdKind.UC),
    MARIA("maria", "MaRIA", DocCategory.MRI, IbdKind.CROHN),
    SMARIA("smaria", "sMaRIA", DocCategory.MRI, IbdKind.CROHN),
    NANCY("nancy", "Nancy", DocCategory.HISTOLOGY, IbdKind.UC),
    GEBOES("geboes", "Geboes", DocCategory.HISTOLOGY, IbdKind.UC),
    ROBARTS("robarts", "Robarts (RHI)", DocCategory.HISTOLOGY, IbdKind.UC);

    fun label(ctx: Context) = shown ?: ctx.getString(if (this == WALL) R.string.exam_wall else R.string.exam_mayo)

    /** The value as it is stored (decimal point; Rutgeerts "i2a"), or null if this score cannot have it. */
    fun clean(input: String): String? {
        val t = input.trim().lowercase()
        if (this == RUTGEERTS) return RUTGEERTS_GRADE.matchEntire(t)?.let { "i" + it.groupValues[1] }
        val n = t.replace(',', '.').takeIf { NUMBER.matches(it) } ?: return null
        return n.takeIf { max == null || it.toDouble() <= max }
    }

    companion object {
        private val NUMBER = Regex("""\d{1,3}(\.\d{1,2})?""")
        private val RUTGEERTS_GRADE = Regex("i?([0134]|2[ab]?)")
        fun of(token: String) = entries.firstOrNull { it.token == token }
        /** Scores to offer: those of the known disease, and any that already has a value. */
        fun offered(category: DocCategory?, kind: IbdKind?, filled: Set<String> = emptySet()) =
            entries.filter { it.category == category && (it.kind == null || kind == null || kind == IbdKind.UNCLEAR || it.kind == kind || it.token in filled) }
    }
}

/** Result of an examination as stated in its report; never derived by the app. Unknown tokens of a newer version are kept. */
data class ExamResult(val assessment: String? = null, val scores: Map<String, String> = emptyMap()) {
    val blank get() = assessment == null && scores.isEmpty()

    /** „Remission · SES-CD 2“; [target] adds the STRIDE-II target where there is one. */
    fun line(ctx: Context, target: (ExamScore) -> Boolean = { false }): String = (listOfNotNull(Assessment.of(assessment)?.let { ctx.getString(it.label) }) +
        ExamScore.entries.mapNotNull { s -> scores[s.token]?.let { v ->
            s.label(ctx) + " " + shownNumber(v) + (if (s == ExamScore.WALL) " mm" else "") + (if (s.target != null && target(s)) " " + ctx.getString(R.string.exam_target, s.target) else "")
        } }).joinToString(" · ")

    companion object {
        val NONE = ExamResult()
        val CATEGORIES = listOf(DocCategory.ENDOSCOPY, DocCategory.ULTRASOUND, DocCategory.MRI, DocCategory.HISTOLOGY)

        fun toJson(r: ExamResult): JSONObject = JSONObject().also { o -> r.assessment?.let { o.put("a", it) }; if (r.scores.isNotEmpty()) o.put("s", JSONObject(r.scores)) }
        fun fromJson(o: JSONObject?): ExamResult {
            val s = o?.optJSONObject("s")
            return ExamResult(o?.optString("a")?.ifEmpty { null }, s?.keys()?.asSequence()?.associateWith { s.optString(it) }?.filterValues { it.isNotEmpty() }.orEmpty())
        }

        /** What is saved: only what fits the category; null while a value is not valid. */
        fun of(category: DocCategory, assessment: String?, input: Map<String, String>): ExamResult? {
            if (category !in CATEGORIES) return NONE
            val scores = LinkedHashMap<String, String>()
            for ((token, v) in input) {
                val s = ExamScore.of(token)
                if (v.isBlank() || s != null && s.category != category) continue
                scores[token] = if (s == null) v else s.clean(v) ?: return null
            }
            return ExamResult(assessment, scores)
        }

        /** The newest report with a result for each kind of examination. */
        fun latest(l: List<DocEntry>, to: LocalDate): List<DocEntry> = CATEGORIES.mapNotNull { c ->
            l.filter { !it.deleted && it.category == c && !it.result.blank && !it.date.isAfter(to) }.maxWithOrNull(compareBy({ it.date }, { it.modified }))
        }

        /** The newest report for each kind of examination, with or without a result. */
        fun lastDone(l: List<DocEntry>, to: LocalDate): List<DocEntry> = CATEGORIES.mapNotNull { c ->
            l.filter { !it.deleted && it.category == c && !it.date.isAfter(to) }.maxWithOrNull(compareBy({ it.date }, { it.modified }))
        }

        /** Reports with a result in the period, newest first; for a kind without any, the last one before. */
        fun inPeriod(l: List<DocEntry>, from: LocalDate, to: LocalDate): List<DocEntry> =
            (l.filter { !it.deleted && it.category in CATEGORIES && !it.result.blank && !it.date.isBefore(from) && !it.date.isAfter(to) } + latest(l, to))
                .distinctBy { it.id }.sortedByDescending { it.date }
    }
}

/** One line in the form of a report until it is opened; nothing in it is required. */
@Composable
internal fun ExamFields(category: DocCategory, assessment: String?, scores: Map<String, String>, onAssessment: (String?) -> Unit, onScores: (Map<String, String>) -> Unit) {
    val ctx = LocalContext.current
    var open by rememberSaveable { mutableStateOf(assessment != null || scores.isNotEmpty()) }
    // An accepted suggestion must be seen where it can be corrected
    if (!open && scores.values.any { it.isNotBlank() }) LaunchedEffect(Unit) { open = true }
    if (!open) { TextButton({ open = true }) { Text(stringResource(R.string.exam_add)) }; return }
    val kind = remember { IbdKind.saved(ctx) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.exam_title), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (a in Assessment.entries) FilterChip(assessment == a.token, { onAssessment(a.token.takeIf { it != assessment }) }, label = { Text(stringResource(a.label)) })
        }
        val offered = ExamScore.offered(category, kind, scores.keys)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (s in offered) FilterChip(s.token in scores, { onScores(if (s.token in scores) scores - s.token else scores + (s.token to "")) }, label = { Text(s.label(ctx)) })
        }
        for (s in offered) scores[s.token]?.let { v ->
            val bad = v.isNotBlank() && s.clean(v) == null
            OutlinedTextField(v, { onScores(scores + (s.token to it)) }, Modifier.fillMaxWidth(), singleLine = true, isError = bad,
                label = { Text(s.label(ctx) + if (s == ExamScore.WALL) " (mm)" else "") },
                supportingText = if (bad) ({ Text(stringResource(if (s == ExamScore.RUTGEERTS) R.string.exam_bad_rutgeerts else R.string.exam_bad)) }) else null,
                keyboardOptions = KeyboardOptions(keyboardType = if (s == ExamScore.RUTGEERTS) KeyboardType.Text else KeyboardType.Decimal))
        }
    }
}
