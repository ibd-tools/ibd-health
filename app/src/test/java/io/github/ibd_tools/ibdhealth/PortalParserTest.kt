package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** Screens of patient portals, rebuilt from public guides of the portals. All values are invented. */
class PortalParserTest {
    private val assets = File("src/main/assets")
    private val m = ParamMatcher.load(File(assets, "mapping.csv").readText(), File(assets, "loinc.csv").readText())

    /** “x|text”, several cells per line separated by “||”; a line may start with “h=30;” for its height. */
    private fun page(vararg lines: String): List<OcrWord> {
        val out = ArrayList<OcrWord>(); var y = 100f
        for (l0 in lines) {
            val h = Regex("^h=(\\d+);").find(l0)?.groupValues?.get(1)?.toFloat() ?: 20f
            for (cell in l0.substringAfter(';', l0).takeIf { l0.startsWith("h=") }.let { it ?: l0 }.split("||")) {
                var x = cell.substringBefore('|').toFloat()
                for (w in cell.substringAfter('|').split(' ')) { out += OcrWord(w, x, y, x + 0.55f * h * w.length, y + h); x += 0.55f * h * w.length + 0.4f * h }
            }
            y += h * 1.8f
        }
        return out
    }
    private fun rows(vararg lines: String): List<String> {
        val pages = listOf(page(*lines)); val old = BefundParser.parseDocument(pages); val a = AnchorParser(m)
        val main = PortalParser.apply(ExperimentalRowAssociation.withLinePrimary(old, pages, a), pages); val check = RowRepair.apply(PortalParser.apply(BefundParser.withAnchor(old, pages, a), pages), m)
        return ImportGroups.assignSource(0, BefundOcr.finish(main, check, emptyList(), emptySet(), m), "").map { r ->
            assertEquals("", r.uneinig)
            "${r.name}|${r.wert}|${r.einheit}|${r.referenz}|${r.flag}|${r.abnahme}|${m.match(r.name, r.einheit, r.referenz, r.wert).best?.ziel}"
        }
    }

    @Test fun nhsAppResultPage() = assertEquals(listOf("Serum ferritin level|21|ug/L|30 - 400|-|04.02.2026|Ferritin"), rows(
        "40|Back", "h=36;40|Serum ferritin level", "60|Test date", "60|4 February 2026", "60|Laboratory comment", "60|Low iron stores, please see 2 further tests.", "40|Your result",
        "60|Serum ferritin level:||420|21||470|ug/L", "60|The normal range is between 30 to 400 ug/L", "260|Your result", "260|21 ug/L", "150|28||420|420", "60|View test result history"))

    @Test fun nhsAppResultWithoutNameInTheCard() = assertEquals(listOf("Haemoglobin A1c level|46.0|mmol/mol|20 - 41|+||HbA1c (IFCC)"), rows(
        "h=36;40|Haemoglobin A1c level", "h=24;40|Your result", "h=28;40|46.0 mmol/mol", "40|The reference range is between 20 and 41", "40|mmol/mol", "400|46.0", "150|20||380|41"))

    @Test fun nhsAppHistoryHasOneDatePerValue() = assertEquals(
        listOf("Serum C reactive protein level|12|mg/L|||14.03.2026|CRP", "Serum C reactive protein level|3|mg/L|||22.11.2025|CRP"), rows(
        "h=32;40|Your result history", "40|Your Serum C reactive protein level test results from 22", "40|November 2025 to 14 March 2026.", "60|14 March 2026", "h=24;60|12 mg/L||300|9 increase||500|>", "80|Outside reference range",
        "60|22 November 2025", "h=24;60|3 mg/L||300|11 rease||500|>", "80|Inside reference range"))

    @Test fun nhsAppListWrappedInsideTheBrackets() = assertEquals(
        listOf("Haemoglobin concentration|118|g/L|130 - 180|-|24.05.2025|Hämoglobin", "Platelet count|431|10^9/l|150 - 400|+|24.05.2025|Thrombozyten"), rows(
        "h=32;40|Test results", "40|Test date", "40|24 May 2025", "40|FULL BLOOD COUNT", "60|• Haemoglobin concentration: 118 g/L (normal", "80|range: 130 - 180)", "60|• Platelet count: 431 10*9/L (normal range: 150 -", "80|400)"))

    /** No ranges on the screen: names that also stand for urine are asked about (no silent assignment). */
    @Test fun patientsKnowBest() = assertEquals(
        listOf("Haemoglobin|121|g/L|||07.05.2025|null", "Platelets in Blood|433|10^9/L|||07.05.2025|Thrombozyten", "HIV 1 Ab [Presence] in Serum|Negative|||||null", "Potassium|4.1|mmol/L||||null", "INR (warfarin)|1|(Ratio)||||null", "Red blood cell (RBC) count|4.37|10^12/L||||null"), rows(
        "h=32;40|Test Results", "h=28;40|Latest results from 07 May 2025", "40|Haemoglobin (g/L)||300|i About test||700|07 May 2025||860|121 >", "40|g/L||650|+2 increase||800|in range",
        "40|Platelets in Blood||700|07 May 2025||860|433 >", "40|10^9/L||650|-32 decrease||800|out of range", "40|HIV 1 Ab [Presence] in Serum||700|16 Aug||860|Negative >",
        "40|Potassium||650|16 Aug 10:16||860|4.1 >", "40|mmol/L||800|in range",
        "40|INR (warfarin)||650|16 Aug1||860|>", "800|fin ranae", "40|Red blood cell (RBC) count||650|16 Aug 4.37||860|>", "40|10^12/L||800|in range"))

    @Test fun healtheLifeWithMenuBesideTheCard() = assertEquals(listOf("WBC|6.2|x10(9)/L|4.0 - 10.0||09.10.2025|Leukozyten", "C-Reactive Protein|14|mg/L|<= 5|+|22.07.2025|CRP"), rows(
        "20|Dashboard||600|CBC and Differential", "20|Allergies||300|WBC", "20|Pathology||300|6.2 x10(9)/L||900|>", "300|Date: Oct 09, 2025 12:05 p.m. PDT||700|Reference Range:||1200|Info", "700|4.0 ×10(9)/L - 10.0 x10(9)/L",
        "300|C-Reactive Protein", "300|14 mg/L (High)||900|>", "300|Date: Jul 22, 2025 07:50 p.m. PDT||700|Reference Range: <= 5 mg/L"))

    @Test fun myChartCards() = assertEquals(
        listOf("Leukocytes|13.2|x10 9/L|4.0 - 11.0|+|21.11.2025|Leukozyten", "Hemoglobin|13.1|g/dL|11.6 - 15.0||21.11.2025|Hämoglobin", "Rapid Strep A|Negative||Negative||21.11.2025|null"), rows(
        "h=28;40|CBC W/ AUTO DIFFERENTIAL", "40|Collected on 21 November 2025 10:55 AM", "h=24;40|Results", "60|Leukocytes||600|View trends", "60|Normal range: 4.0 - 11.0 x10 9/L", "500|13.2 High", "100|4||250|11",
        "60|Hemoglobin||600|View trends", "60|Normal range: 11.6 - 15.0 g/dL", "300|13.1", "100|11.6||400|15", "60|Rapid Strep A||600|View trends", "60|Normal value: Negative", "60|Value Negative"))

    @Test fun myChartWithMonthFirst() = assertEquals(listOf("Leukocytes|7.1|x10 9/L|4.0 - 11.0||27.09.2025|Leukozyten"), rows(
        "h=28;40|CBC", "40|Collected on September 27, 2025 11:31 AM", "60|Leukocytes||600|View trends", "60|Normal range: 4.0 - 11.0 x10 9/L", "300|7.1"))

    @Test fun dateOfAPageWithTextResultsOnly() = assertEquals(listOf("Rapid Strep A|Negative||Negative||27.09.2025|null"), rows(
        "40|Collected on September 27, 2025 11:31 AM", "60|Rapid Strep A||600|View trends", "60|Normal value: Negative", "60|Value Negative, Internal QCs acceptable"))

    @Test fun myChartPrintedTrends() = assertEquals(
        listOf("Leukocytes|5.0|x10 9/L|4.0 - 11.0||28.10.2025|Leukozyten", "Leukocytes|12.5|x10 9/L|4.0 - 11.0|+|08.11.2025|Leukozyten", "Platelets|390|x10 9/L|150 - 400||08.11.2025|Thrombozyten"), rows(
        "h=30;40|Result Trends", "40|28 Oct 2025 - 8 Nov 2025", "40|Component||500|28 Oct 2025||800|8 Nov 2025", "500|5.0 x10 9/L||800|12.5 x10 9/L", "40|Leukocytes", "40|Normal Range: 4.0 - 11.0 x10 9/L||800|High",
        "800|390 x10 9/L", "40|Platelets", "40|Normal Range: 150 - 400 x10 9/L"))

    @Test fun myChartTrendTable() = assertEquals(listOf("Leukocytes|12.5|x10 9/L|4 - 11|+|08.11.2025|Leukozyten", "Leukocytes|7|x10 9/L|4 - 11||28.10.2025|Leukozyten"), rows(
        "h=30;40|Leukocytes", "40|Date||300|Value||600|Normal Range", "40|Nov 8, 2025||300|12.5 x10 9/L High||600|4 - 11 x10 9/L", "40|Oct 28, 2025||300|7 x10 9/L||600|4 - 11 x10 9/L"))

    @Test fun olderMyChartTable() = assertEquals(listOf("Potassium|4.8|mmol/L|3.5 - 5.2||21.04.2025|Kalium", "Hematocrit|33|%|36 - 46|-|21.04.2025|Hämatokrit"), rows(
        "h=28;40|BASIC PANEL - Details", "40|Component Results", "40|Component||400|Your Value||700|Standard Range", "40|Potassium||400|4.8 mmol/L||700|3.5 - 5.2 mmol/L", "40|Hematocrit||400|33 %||700|36 - 46 %",
        "40|A result of this test means that||400|nothing was found in it||700|above the limit",
        "40|General Information", "40|Collected on 04/21/2025 8:36 AM from Blood"))

    @Test fun wordReadTwiceIsDroppedAndUnclearRowsAreShown() {
        val p = page("40|Latest results from 07 May 2025", "40|Platelets in Blood||700|07 May 2025||900|433 >", "40|10^9/L", "40|Serum ferritin||700|07 May 2025||890|~ 35 >", "40|ug/L")
        val year = p.last { it.text == "2025" && it.top < 180f }
        val rows = PortalParser.parse(p + year.copy(text = "5", left = year.right - 9f), 1)!!.first
        assertEquals(listOf("433" to true, "35" to false), rows.map { it.wert to it.uneinig.isEmpty() })
    }

    @Test fun dateWithoutYearIsNotFilledFromThePreviousPage() {
        val pages = listOf(page("40|Leukocytes||600|View trends", "40|Normal range: 4.0 - 11.0 x10 9/L", "300|7.1", "40|Collected on 21 November 2025"), page("40|Latest results from 08 Mar", "40|APTT||700|08 Mar||860|28.9 >", "40|secs||800|in range"))
        val read = PortalParser.apply(BefundParser.parseDocument(pages), pages)
        assertEquals(listOf("21.11.2025", ""), ImportGroups.assignSource(0, read, "").map { it.abnahme })
    }

    @Test fun otherPagesAreLeftAlone() {
        assertNull(PortalParser.parse(page("40|Untersuchung||400|Ergebnis||600|Einheit||800|Referenzbereich", "40|Hämoglobin||400|14,2||600|g/dl||800|13,5 - 17,5", "40|CRP||400|2,1||600|mg/l||800|< 5"), 1))
        assertNull(PortalParser.parse(page("40|Test||400|Result||600|Units||800|Reference Range", "40|Haemoglobin||400|142||600|g/L||800|130 - 180", "40|Collected: 14/03/2026"), 1))
        assertNull(PortalParser.parse(emptyList(), 1))
    }
}
