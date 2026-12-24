package io.github.billblueinnit.boxpilot.design

import android.content.Context
import android.content.res.Resources
import android.text.format.DateFormat
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

/** Reads resources and follows a language change made while the app is open. */
@Composable
@ReadOnlyComposable
private fun resources(): Resources {
    LocalConfiguration.current
    return LocalContext.current.resources
}

@Composable
@ReadOnlyComposable
fun text(@StringRes id: Int): String = resources().getString(id)

@Composable
@ReadOnlyComposable
fun text(@StringRes id: Int, vararg args: Any): String = resources().getString(id, *args.asText())

@Composable
@ReadOnlyComposable
fun plural(@PluralsRes id: Int, count: Int): String = resources().getQuantityString(id, count, count)

/** Every placeholder in the table is a string. */
private fun Array<out Any>.asText(): Array<Any> = Array(size) { this[it].toString() }

fun Context.string(@StringRes id: Int, vararg args: Any): String = resources.getString(id, *args.asText())

object Bytes {
    private val units = arrayOf("B", "KB", "MB", "GB", "TB")

    /** Three significant digits at most: 9.8 MB, 98 MB, 982 MB. */
    fun size(bytes: ULong): String {
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 999.5 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        val digits = if (unit == 0 || value >= 99.95) 0 else 1
        val format = NumberFormat.getNumberInstance(Locale.getDefault()).apply {
            minimumFractionDigits = 0
            maximumFractionDigits = digits
        }
        return "${format.format(value)} ${units[unit]}"
    }

    fun speed(bytesPerSecond: ULong): String = "${size(bytesPerSecond)}/s"
}

object Times {
    /** 0:42, 12:05, 1:04:09. */
    fun clock(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        val minutes = s / 60 % 60
        return if (s >= 3600) {
            "%d:%02d:%02d".format(Locale.ROOT, s / 3600, minutes, s % 60)
        } else {
            "%d:%02d".format(Locale.ROOT, minutes, s % 60)
        }
    }

    fun date(context: Context, unixSeconds: Long): String =
        DateFormat.getMediumDateFormat(context).format(Date(unixSeconds * 1000))
}

/** "5 min ago"; days beyond a month read as a date. */
@Composable
fun relativeTime(unixSeconds: Long?): String {
    if (unixSeconds == null || unixSeconds <= 0) return text(R.string.time_never)
    val minutes = ((System.currentTimeMillis() / 1000 - unixSeconds) / 60).coerceAtLeast(0)
    return when {
        minutes < 1 -> text(R.string.time_just_now)
        minutes < 60 -> text(R.string.time_minutes_ago, minutes)
        minutes < 60 * 24 -> text(R.string.time_hours_ago, minutes / 60)
        minutes < 60 * 24 * 30 -> text(R.string.time_days_ago, minutes / (60 * 24))
        else -> Times.date(LocalContext.current, unixSeconds)
    }
}

/** 90 -> "90 min", 720 -> "12 h", 2880 -> "2 d". */
@Composable
@ReadOnlyComposable
fun intervalText(minutes: Int): String = when {
    minutes >= 1440 && minutes % 1440 == 0 -> text(R.string.unit_days, minutes / 1440)
    minutes >= 60 && minutes % 60 == 0 -> text(R.string.unit_hours, minutes / 60)
    else -> text(R.string.unit_minutes, minutes)
}

/** The region's name in the user's language, or the code when there is none. */
fun regionName(code: String): String =
    Locale.Builder().runCatching { setRegion(code).build().displayCountry }.getOrNull()
        ?.takeIf { it.isNotBlank() } ?: code
