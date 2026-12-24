package io.github.billblueinnit.boxpilot.design

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import io.github.billblueinnit.boxpilot.ffi.EngineException
import io.github.billblueinnit.boxpilot.ffi.InvalidInput
import io.github.billblueinnit.boxpilot.ffi.LogLevel
import io.github.billblueinnit.boxpilot.ffi.Notice
import io.github.billblueinnit.boxpilot.ffi.Profile
import io.github.billblueinnit.boxpilot.ffi.ProxyMode
import io.github.billblueinnit.boxpilot.ffi.Strategy

/** One place that turns engine values into the words the user reads. */

fun Context.describe(error: Throwable): String = when (error) {
    is EngineException.Invalid -> getString(
        when (error.kind) {
            InvalidInput.CONDITION -> R.string.error_condition
            InvalidInput.DOMAIN -> R.string.error_domain
            InvalidInput.ADDRESS -> R.string.error_address
            InvalidInput.PORT -> R.string.error_port
            InvalidInput.REGEX -> R.string.error_regex
            InvalidInput.NAME -> R.string.error_name
            InvalidInput.URL -> R.string.error_url
            InvalidInput.CONTENT -> R.string.error_content
            InvalidInput.BACKUP -> R.string.error_backup
        },
    )
    is EngineException.NotFound -> getString(R.string.error_not_found)
    is EngineException.MissingNode -> getString(R.string.error_missing_node)
    is EngineException.NoEligibleNode -> getString(R.string.error_no_eligible)
    is EngineException.NodeReserved -> getString(R.string.error_reserved)
    is EngineException.LastCandidate -> getString(R.string.error_last_candidate)
    is EngineException.InUse -> getString(R.string.error_in_use)
    is EngineException.NotConnected -> getString(R.string.nodes_test_needs_connection)
    is EngineException.NoNodes -> getString(R.string.error_no_nodes)
    is EngineException.Storage -> getString(R.string.error_storage)
    is EngineException.Failed -> error.detail
    else -> error.message ?: error.javaClass.simpleName
}

/** `null` for a notice this version has no words for. */
fun Context.describe(notice: Notice): String? {
    val arg = { index: Int -> notice.args.getOrElse(index) { "" } }
    return when (notice.key) {
        "core_exited" -> getString(R.string.notice_core_exited)
        "mode_failed" -> getString(R.string.notice_mode_failed)
        "no_remote_subs" -> getString(R.string.notice_no_remote_subs)
        "rules_batch" -> string(R.string.notice_rules_batch, arg(0), arg(1))
        "rules_failed" -> string(R.string.notice_rules_failed, arg(0))
        "rules_updated" -> string(R.string.notice_rules_updated, arg(0), arg(1))
        "save_failed" -> getString(R.string.notice_save_failed)
        "select_failed" -> string(R.string.notice_select_failed, arg(0))
        "start_core_first" -> getString(R.string.notice_start_core_first)
        "state_recovery" -> getString(R.string.notice_state_recovery)
        "storage_recovery" -> getString(R.string.notice_storage_recovery)
        "sub_failed" -> string(R.string.notice_sub_failed, arg(0))
        "sub_updated" -> string(R.string.notice_sub_updated, arg(0), arg(1))
        else -> null
    }
}

@get:StringRes
val ProxyMode.label: Int
    get() = when (this) {
        ProxyMode.RULE -> R.string.mode_rule
        ProxyMode.GLOBAL -> R.string.mode_global
        ProxyMode.DIRECT -> R.string.mode_direct
    }

@get:StringRes
val Profile.label: Int
    get() = when (this) {
        Profile.DAILY -> R.string.profile_daily
        Profile.MINIMAL_BYPASS_CN -> R.string.profile_minimal
        Profile.STREAMING_GAMING -> R.string.profile_streaming
        Profile.DIRECT_FIRST -> R.string.profile_direct
    }

@get:StringRes
val Profile.description: Int
    get() = when (this) {
        Profile.DAILY -> R.string.profile_daily_desc
        Profile.MINIMAL_BYPASS_CN -> R.string.profile_minimal_desc
        Profile.STREAMING_GAMING -> R.string.profile_streaming_desc
        Profile.DIRECT_FIRST -> R.string.profile_direct_desc
    }

@get:StringRes
val Strategy.label: Int
    get() = when (this) {
        Strategy.QUICKEST -> R.string.strategy_quickest
        Strategy.STEADY -> R.string.strategy_steady
        Strategy.ORDERED -> R.string.strategy_ordered
        Strategy.BANDWIDTH -> R.string.strategy_bandwidth
    }

@get:StringRes
val Strategy.description: Int
    get() = when (this) {
        Strategy.QUICKEST -> R.string.strategy_quickest_desc
        Strategy.STEADY -> R.string.strategy_steady_desc
        Strategy.ORDERED -> R.string.strategy_ordered_desc
        Strategy.BANDWIDTH -> R.string.strategy_bandwidth_desc
    }

@get:StringRes
val LogLevel.label: Int
    get() = when (this) {
        LogLevel.DEBUG -> R.string.level_debug
        LogLevel.INFO -> R.string.level_info
        LogLevel.WARNING -> R.string.level_warning
        LogLevel.ERROR -> R.string.level_error
    }

/** `proxy`, `direct` and `reject` in words; anything else is a name already. */
@Composable
fun targetText(target: String): String = when (target.lowercase()) {
    "proxy" -> text(R.string.exit_proxy)
    "direct" -> text(R.string.exit_direct)
    "reject", "block" -> text(R.string.exit_block)
    "auto" -> text(R.string.exit_auto)
    "group" -> text(R.string.exit_group)
    else -> target
}

/** Protocol names the way their projects write them. */
fun protocolName(protocol: String): String = when (protocol.lowercase()) {
    "vless" -> "VLESS"
    "vmess" -> "VMess"
    "trojan" -> "Trojan"
    "shadowsocks" -> "Shadowsocks"
    "shadowtls" -> "ShadowTLS"
    "hysteria" -> "Hysteria"
    "hysteria2" -> "Hysteria 2"
    "tuic" -> "TUIC"
    "anytls" -> "AnyTLS"
    "wireguard" -> "WireGuard"
    "socks" -> "SOCKS"
    "http" -> "HTTP"
    "ssh" -> "SSH"
    else -> protocol
}
