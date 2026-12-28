package io.github.ibd_tools.ibdhealth

import java.time.LocalDate

/** The examinations of one kind over time, and what a tap on a suggestion changes. Pure. */
object ExamHistory {
    /** Grades with subgrades, not amounts: the distance between two of them means nothing, so they are listed but not drawn. */
    private val GRADES = setOf(ExamScore.RUTGEERTS, ExamScore.GEBOES)

    /** Newest first. */
    fun of(l: List<DocEntry>, category: DocCategory): List<DocEntry> =
        l.filter { !it.deleted && it.category == category }.sortedWith(compareByDescending<DocEntry> { it.date }.thenByDescending { it.modified })

    /** Values of one score, oldest first. Never mixed with those of another score. */
    fun points(l: List<DocEntry>, score: ExamScore): List<Pair<LocalDate, Double>> =
        if (score in GRADES) emptyList() else l.filter { !it.deleted && it.category == score.category }
            .mapNotNull { e -> e.result.scores[score.token]?.toDoubleOrNull()?.takeIf(Double::isFinite)?.let { e.date to it } }.sortedBy { it.first }

    /** Scores with values on at least two days, the one with the most values first. */
    fun charted(l: List<DocEntry>): List<ExamScore> =
        ExamScore.entries.map { s -> s to points(l, s).distinctBy { it.first }.size }.filter { it.second >= 2 }.sortedByDescending { it.second }.map { it.first }

    /** Suggestions still open: not for a score that already has a value, and none the user has rejected. */
    fun open(found: List<ExamText.Suggestion>, scores: Map<String, String>, rejected: Set<String>): List<ExamText.Suggestion> =
        found.filter { scores[it.score.token].isNullOrBlank() && it.key !in rejected }

    /** Enters the value; one that is already there stays. */
    fun accept(e: DocEntry, s: ExamText.Suggestion): DocEntry =
        if (e.category != s.score.category || !e.result.scores[s.score.token].isNullOrBlank()) e else e.copy(result = e.result.copy(scores = e.result.scores + (s.score.token to s.value)))
    fun undoAccept(e: DocEntry, s: ExamText.Suggestion): DocEntry =
        if (e.result.scores[s.score.token] != s.value) e else e.copy(result = e.result.copy(scores = e.result.scores - s.score.token))
    fun reject(e: DocEntry, s: ExamText.Suggestion): DocEntry = e.copy(rejected = e.rejected + s.key)
    fun undoReject(e: DocEntry, s: ExamText.Suggestion): DocEntry = e.copy(rejected = e.rejected - s.key)
}
