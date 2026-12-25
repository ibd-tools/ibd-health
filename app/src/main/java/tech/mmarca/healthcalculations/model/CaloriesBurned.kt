// SPDX-License-Identifier: AGPL-3.0-only
// Taken unmodified from Hale-MTU/health-calculations (AGPL-3.0), commit eeba438. See third_party/health-calculations/NOTICE.md
package tech.mmarca.healthcalculations.model

/** Where a day's calories-burned figure came from; an activity write carries one per record. */
enum class CaloriesBurnedSource {
    NO_DATA,
    RECORDED_TOTAL,
    ESTIMATED_ACTIVE_AND_BMR,
}

data class CaloriesBurnedValue(
    val kcal: Double,
    val source: CaloriesBurnedSource,
)
