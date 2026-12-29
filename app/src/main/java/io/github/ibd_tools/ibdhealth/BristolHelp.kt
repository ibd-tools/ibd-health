package io.github.ibd_tools.ibdhealth

import androidx.compose.ui.semantics.Role
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Explains the seven types on request. Drawings and wording are the app's own: the original chart is protected by copyright
 * and must not be copied here.
 */
object BristolHelp {
    @StringRes val TYPES = listOf(R.string.bristol_type_1, R.string.bristol_type_2, R.string.bristol_type_3, R.string.bristol_type_4,
        R.string.bristol_type_5, R.string.bristol_type_6, R.string.bristol_type_7)
    internal val FRAY = floatArrayOf(1f, .72f, .92f, .6f, .98f, .8f, .86f, .55f, 1f, .75f, .8f, .62f, 1f, .7f, .93f, .78f, .84f, .58f)
    const val DOI = "10.3109/00365529709011203"
}

/** Opens the explanation above the screen, or in place of the surrounding dialog. */
@Composable
fun BristolHelpLink(modifier: Modifier = Modifier) =
    TextButton(pickerOpener { close -> BristolHelpDialog(close) }, modifier) { Text(stringResource(R.string.bristol_help_link)) }

@Composable
private fun BristolHelpDialog(onClose: () -> Unit) {
    val browser = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.bristol_help_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BristolHelp.TYPES.forEachIndexed { i, text ->
                    Row(Modifier.asOneBlock(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("${i + 1}", style = MaterialTheme.typography.titleLarge)
                        BristolPictogram(i + 1)
                        Text(stringResource(text), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Text(stringResource(R.string.bristol_help_note), style = MaterialTheme.typography.bodySmall)
                Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { runCatching { browser.openUri("https://doi.org/" + BristolHelp.DOI) } }) {
                    Text(stringResource(R.string.sources_ref_lewis), style = MaterialTheme.typography.bodySmall)
                    Text("doi:" + BristolHelp.DOI, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.sources_close)) } },
    )
}

/** Simple drawing of one type on a 64 x 32 grid; the text next to it says the same, so it has no description of its own. */
@Composable
private fun BristolPictogram(type: Int) {
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val gap = AlertDialogDefaults.containerColor
    Canvas(Modifier.size(64.dp, 32.dp)) {
        scale(size.width / 64f, size.height / 32f, Offset.Zero) {
            fun dot(x: Float, y: Float, r: Float, c: Color = ink) = drawCircle(c, r, Offset(x, y))
            fun line(c: Color, w: Float, build: Path.() -> Unit) = drawPath(Path().apply(build), c, style = Stroke(w, cap = StrokeCap.Round))
            when (type) {
                1 -> { dot(9f, 20f, 5f); dot(22f, 11f, 4.5f); dot(33f, 22f, 5.5f); dot(45f, 11f, 5f); dot(56f, 21f, 4.5f) }
                2 -> { dot(12f, 17f, 7f); dot(21f, 13f, 7.5f); dot(29f, 19f, 8f); dot(38f, 13f, 7.5f); dot(46f, 18f, 7.5f); dot(54f, 15f, 6f) }
                3 -> {
                    drawRoundRect(ink, Offset(5f, 9f), Size(54f, 14f), CornerRadius(7f))
                    for (x in listOf(16f, 27f, 38f, 49f)) line(gap, 1.6f) { moveTo(x, 9f); lineTo(x - 2f, 13f); lineTo(x + 1f, 17f) }
                }
                4 -> line(ink, 9f) { moveTo(8f, 20f); cubicTo(22f, 4f, 38f, 30f, 56f, 12f) }
                5 -> for ((x, y) in listOf(4f to 13f, 19f to 5f, 32f to 17f, 47f to 8f)) drawRoundRect(ink, Offset(x, y), Size(13f, 9f), CornerRadius(4f))
                6 -> for ((x, y, r) in listOf(Triple(13f, 18f, 9f), Triple(33f, 14f, 10f), Triple(52f, 19f, 8f))) drawPath(Path().apply {
                    for (k in 0 until 18) {
                        val a = (2 * PI * k / 18).toFloat(); val q = r * BristolHelp.FRAY[k]
                        if (k == 0) moveTo(x + q * cos(a), y + q * sin(a)) else lineTo(x + q * cos(a), y + q * sin(a))
                    }
                    close()
                }, ink)
                else -> for (y in listOf(9f, 17f, 25f)) line(ink, 2.6f) {
                    moveTo(6f, y); for (k in 0 until 4) { val x = 6f + 13f * k; cubicTo(x + 4f, y - 5f, x + 9f, y + 5f, x + 13f, y) }
                }
            }
        }
    }
}
