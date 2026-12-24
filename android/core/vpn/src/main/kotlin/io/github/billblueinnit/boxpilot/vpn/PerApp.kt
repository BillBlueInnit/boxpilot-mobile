package io.github.billblueinnit.boxpilot.vpn

import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import io.nekohasekai.libbox.OverrideOptions

/** An installed app with a launcher entry. */
data class InstalledApp(val packageName: String, val label: String)

/**
 * Which apps the VPN carries. This is a property of the VPN interface, not of
 * routing, so it lives with the service and reaches the core as an override.
 */
object PerApp {
    enum class Mode(val id: String) { ALL("all"), INCLUDE("include"), EXCLUDE("exclude") }

    data class Selection(val mode: Mode, val packages: Set<String>)

    private fun prefs(context: Context) = context.getSharedPreferences("per_app", Context.MODE_PRIVATE)

    fun read(context: Context): Selection {
        val prefs = prefs(context)
        val id = prefs.getString("mode", null)
        return Selection(
            Mode.entries.firstOrNull { it.id == id } ?: Mode.ALL,
            prefs.getStringSet("packages", null).orEmpty(),
        )
    }

    fun save(context: Context, selection: Selection) = prefs(context).edit {
        putString("mode", selection.mode.id)
        putStringSet("packages", selection.packages)
    }

    /**
     * BoxPilot itself always stays out of the VPN. Android filters what apps
     * inside a VPN may receive, and when a VPN app is updated while connected it
     * wrongly applies that filter to the app itself, for an interface that no
     * longer exists. Nothing the core receives gets through again until the
     * phone restarts. An app outside its own VPN is never filtered.
     *
     * What the engine sends through the proxy goes to the core's local port and
     * does not need the tunnel; what it sends directly really is direct. The
     * price is that the kernel cannot help with TCP, so the engine selects the
     * core's own network stack on Android.
     */
    internal fun overrideOptions(context: Context): OverrideOptions {
        val (excluding, packages) = tunnelPackages(read(context), context.packageName)
        return OverrideOptions().apply {
            if (excluding) {
                excludePackage = packages.toStringIterator()
            } else {
                includePackage = packages.toStringIterator()
            }
        }
    }

    /** Whether the list names the apps left out, and the list. */
    internal fun tunnelPackages(selection: Selection, own: String): Pair<Boolean, List<String>> {
        val chosen = selection.packages - own
        return when (selection.mode) {
            // An empty list would carry no app at all, which nobody means.
            Mode.INCLUDE if chosen.isNotEmpty() -> false to chosen.toList()
            Mode.EXCLUDE -> true to (chosen + own).toList()
            else -> true to listOf(own)
        }
    }

    /** Apps with a launcher entry, by name. Reads every label: call off the main thread. */
    fun installed(context: Context): List<InstalledApp> {
        val packages = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packages.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName }
            .map { InstalledApp(it.packageName, packages.getApplicationLabel(it).toString()) }
            .sortedBy { it.label.lowercase() }
    }
}
