package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

/** A user-visible text from code without a Context: resolved to the current app language at the UI. Args may be UiText themselves. */
data class UiText(@StringRes val res: Int, val args: List<Any>) {
    constructor(@StringRes res: Int, vararg args: Any) : this(res, args.toList())

    // without args no String.format runs, so a literal % needs no escaping
    fun resolve(ctx: Context): String =
        if (args.isEmpty()) ctx.getString(res)
        else ctx.getString(res, *args.map { if (it is UiText) it.resolve(ctx) else it }.toTypedArray())

    @Composable
    fun text(): String {
        LocalConfiguration.current // recompose on locale change
        return resolve(LocalContext.current)
    }
}
