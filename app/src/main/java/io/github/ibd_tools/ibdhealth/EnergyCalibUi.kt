package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import io.github.ibd_tools.ibdhealth.R

/** Settings of the Body Energy calibration (SharedPreferences “energy_calib”, 0/empty = automatic). */
@Composable
fun EnergyCalibSettings() {
    val ctx = LocalContext.current
    val p = remember { ctx.getSharedPreferences("energy_calib", Context.MODE_PRIVATE) }
    fun intText(k: String) = p.getInt(k, 0).takeIf { it > 0 }?.toString() ?: ""
    var birth by remember { mutableStateOf(intText("birth_year")) }
    var hrMax by remember { mutableStateOf(intText("hr_max")) }
    var rest by remember { mutableStateOf(intText("rest_hr")) }
    var weight by remember { mutableStateOf(p.getFloat("weight_kg", 0f).takeIf { it > 0f }?.toString()?.replace('.', ',') ?: "") }
    var sex by remember { mutableStateOf(p.getString("sex", "") ?: "") }
    val year = java.time.LocalDate.now().year
    // Numbers are saved on Done/focus loss; weight additionally right after every valid input.
    fun errInt(v: String, lo: Int, hi: Int): Boolean = v.isNotEmpty() && (v.toIntOrNull()?.let { it !in lo..hi } ?: true)
    val weightV = EnergyCalibWeight.parse(weight)
    val eBirth = errInt(birth, 1900, year); val eMax = errInt(hrMax, 120, 230); val eRest = errInt(rest, 30, 120)
    val eWeight = weight.isNotEmpty() && (weightV == null || weightV !in 20f..400f)
    fun saveAll() {
        val ed = p.edit()
        if (!eBirth) ed.putInt("birth_year", birth.toIntOrNull() ?: 0)
        if (!eMax) ed.putInt("hr_max", hrMax.toIntOrNull() ?: 0)
        if (!eRest) ed.putInt("rest_hr", rest.toIntOrNull() ?: 0)
        if (!eWeight) {
            if (weight.isBlank()) ed.remove("weight_kg")
            else weightV?.let { ed.putFloat("weight_kg", it) }
        }
        ed.apply()
    }

    fun onWeightChanged(value: String) {
        weight = value.filter { c -> c.isDigit() || c == ',' || c == '.' }.take(6)
        when {
            weight.isBlank() -> p.edit().remove("weight_kg").apply()
            else -> EnergyCalibWeight.parse(weight)?.let { p.edit().putFloat("weight_kg", it).apply() }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { saveAll() } }
    val fm = androidx.compose.ui.platform.LocalFocusManager.current
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.energy_calib_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.energy_calib_intro),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val num = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = androidx.compose.ui.text.input.ImeAction.Done)
        val done = androidx.compose.foundation.text.KeyboardActions(onDone = { saveAll(); fm.clearFocus() })
        val onFocus = Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused) saveAll() }
        OutlinedTextField(birth, { birth = it.filter { c -> c.isDigit() }.take(4) }, onFocus,
            label = { Text(stringResource(R.string.energy_calib_birth_year)) }, singleLine = true, keyboardOptions = num, keyboardActions = done, isError = eBirth,
            supportingText = { if (eBirth) Text(stringResource(R.string.energy_calib_birth_year_range, year.toString())) })
        OutlinedTextField(hrMax, { hrMax = it.filter { c -> c.isDigit() }.take(3) }, onFocus,
            label = { Text(stringResource(R.string.energy_calib_hr_max)) }, singleLine = true, keyboardOptions = num, keyboardActions = done, isError = eMax,
            supportingText = { if (eMax) Text(stringResource(R.string.energy_calib_hr_max_range)) })
        OutlinedTextField(rest, { rest = it.filter { c -> c.isDigit() }.take(3) }, onFocus,
            label = { Text(stringResource(R.string.energy_calib_rest_hr)) }, singleLine = true, keyboardOptions = num, keyboardActions = done, isError = eRest,
            supportingText = { if (eRest) Text(stringResource(R.string.energy_calib_rest_hr_range)) })
        OutlinedTextField(weight, ::onWeightChanged, onFocus,
            label = { Text(stringResource(R.string.energy_calib_weight)) }, singleLine = true, isError = eWeight,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
            keyboardActions = done, supportingText = { if (eWeight) Text(stringResource(R.string.energy_calib_weight_range)) })
        androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((code, label) in listOf("" to stringResource(R.string.energy_calib_sex_unspecified), "M" to stringResource(R.string.energy_calib_sex_male), "F" to stringResource(R.string.energy_calib_sex_female))) {
                androidx.compose.material3.FilterChip(sex == code, { sex = code; p.edit().putString("sex", code).apply() },
                    label = { Text(label) })
            }
        }
    }
}
