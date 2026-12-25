package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MainTabTest {
    @Test fun orderAndLabels() {
        assertEquals(listOf(R.string.tabs_ui_labor, R.string.tabs_ui_body, R.string.tabs_ui_tracking, R.string.tabs_ui_insights, R.string.tabs_ui_reports),
            MainTab.values().map { it.labelRes })
        assertEquals(MainTab.LABOR, MainTab.values().first())
    }

    @Test fun trackingHasAPageForMedications() {
        assertEquals(listOf(R.string.stool_ui_bm, R.string.stool_ui_symptoms, R.string.therapy_title, R.string.flare_title), TrackPage.entries.map { it.label })
    }

    @Test fun insightPagesDefineExpectedSixSubTabsAndSwipePolicy() {
        assertEquals(
            listOf(
                R.string.trends_page_overview, R.string.trends_page_timeline, R.string.trends_page_weeks,
                R.string.trends_page_lab_matrix, R.string.trends_page_correlations, R.string.trends_page_longterm_iron,
            ),
            InsightPage.entries.map { it.label },
        )
        assertTrue(InsightPage.entries.all { it.swipeEnabled })
    }
}
