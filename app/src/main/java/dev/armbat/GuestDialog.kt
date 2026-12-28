@file:Suppress("DEPRECATION")

package dev.armbat

import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.view.LayoutInflater

internal interface GuestDialogResources {
    fun dialogResources(): Resources?
}

internal fun needsDialogScaling(guestDpi: Int, hostDpi: Int): Boolean =
    guestDpi > 0 && hostDpi > guestDpi

// Dialog windows are drawn directly on the host, outside the scaled game
// surface. Keep the activity's theme, window token and class loader.
private fun dialogContext(context: Context): Context {
    var current = context
    var depth = 0
    while (current is ContextWrapper && current !is GuestDialogResources) {
        if (++depth > 32) return context
        val next = current.baseContext ?: return context
        if (next === current) return context
        current = next
    }
    val display = (current as? GuestDialogResources)?.dialogResources() ?: return context
    return object : ContextWrapper(context) {
        override fun getResources() = display
        override fun getAssets() = display.assets
        private val inflater by lazy { LayoutInflater.from(context).cloneInContext(this) }
        override fun getSystemService(name: String): Any? =
            if (name == Context.LAYOUT_INFLATER_SERVICE) inflater else super.getSystemService(name)
    }
}

class GuestAlertBuilder : AlertDialog.Builder {
    constructor(context: Context) : super(dialogContext(context))
    constructor(context: Context, theme: Int) : super(dialogContext(context), theme)
}

class GuestProgressDialog : ProgressDialog {
    constructor(context: Context) : super(dialogContext(context))
    constructor(context: Context, theme: Int) : super(dialogContext(context), theme)
}
