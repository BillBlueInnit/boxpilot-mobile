package io.github.billblueinnit.boxpilot.rules

import android.content.Context
import android.graphics.drawable.Drawable
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.label
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.ExitPolicy
import io.github.billblueinnit.boxpilot.ffi.FailurePolicy
import io.github.billblueinnit.boxpilot.ffi.MatchCondition
import io.github.billblueinnit.boxpilot.ffi.MatchKind
import io.github.billblueinnit.boxpilot.ffi.RuleInfo
import io.github.billblueinnit.boxpilot.ffi.TextRuleKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@get:StringRes
internal val MatchKind.label: Int
    get() = when (this) {
        MatchKind.SERVICE -> R.string.match_service
        MatchKind.DOMAIN_SUFFIX -> R.string.match_domain_suffix
        MatchKind.DOMAIN -> R.string.match_domain
        MatchKind.DOMAIN_KEYWORD -> R.string.match_domain_keyword
        MatchKind.ADDRESS -> R.string.match_address
        MatchKind.PORT -> R.string.match_port
        MatchKind.APP -> R.string.match_app
        MatchKind.DOMAIN_REGEX -> R.string.match_domain_regex
        MatchKind.GEO_SITE -> R.string.match_geosite
        MatchKind.GEO_IP -> R.string.match_geoip
        MatchKind.SOURCE_ADDRESS -> R.string.match_source
        MatchKind.NETWORK -> R.string.match_network
    }

@get:DrawableRes
internal val MatchKind.icon: Int
    get() = when (this) {
        MatchKind.SERVICE -> R.drawable.ic_category
        MatchKind.DOMAIN_SUFFIX, MatchKind.DOMAIN -> R.drawable.ic_language
        MatchKind.DOMAIN_KEYWORD -> R.drawable.ic_text_fields
        MatchKind.ADDRESS -> R.drawable.ic_lan
        MatchKind.PORT -> R.drawable.ic_numbers
        MatchKind.APP -> R.drawable.ic_apps
        MatchKind.DOMAIN_REGEX -> R.drawable.ic_regular_expression
        MatchKind.GEO_SITE, MatchKind.GEO_IP -> R.drawable.ic_earth
        MatchKind.SOURCE_ADDRESS -> R.drawable.ic_devices
        MatchKind.NETWORK -> R.drawable.ic_cable
    }

/** A sample of the format, shown while the field is empty. */
internal val MatchKind.example: String
    get() = when (this) {
        MatchKind.DOMAIN_SUFFIX -> "example.com"
        MatchKind.DOMAIN -> "www.example.com"
        MatchKind.DOMAIN_KEYWORD -> "example"
        MatchKind.ADDRESS -> "203.0.113.0/24, 2001:db8::/32"
        MatchKind.PORT -> "80, 443"
        MatchKind.DOMAIN_REGEX -> "^ads\\d+\\."
        MatchKind.GEO_SITE -> "netflix"
        MatchKind.GEO_IP -> "jp"
        MatchKind.SOURCE_ADDRESS -> "192.168.1.0/24"
        MatchKind.NETWORK -> "udp"
        MatchKind.SERVICE, MatchKind.APP -> ""
    }

/** Kinds the core only knows in text rules. */
internal val MatchKind.textOnly: Boolean
    get() = this in setOf(
        MatchKind.DOMAIN_REGEX,
        MatchKind.GEO_SITE,
        MatchKind.GEO_IP,
        MatchKind.SOURCE_ADDRESS,
        MatchKind.NETWORK,
    )

@get:StringRes
internal val TextRuleKind.label: Int
    get() = when (this) {
        TextRuleKind.DOMAIN_SUFFIX -> R.string.match_domain_suffix
        TextRuleKind.DOMAIN -> R.string.match_domain
        TextRuleKind.DOMAIN_KEYWORD -> R.string.match_domain_keyword
        TextRuleKind.PROCESS_NAME -> R.string.match_process
        TextRuleKind.IP_CIDR -> R.string.match_address
        TextRuleKind.DST_PORT -> R.string.match_port
        TextRuleKind.GEO_SITE -> R.string.match_geosite
        TextRuleKind.GEO_IP -> R.string.match_geoip
        TextRuleKind.RULE_SET -> R.string.match_rule_set
        TextRuleKind.DOMAIN_REGEX -> R.string.match_domain_regex
        TextRuleKind.PROCESS_PATH -> R.string.match_process_path
        TextRuleKind.SRC_IP_CIDR -> R.string.match_source
        TextRuleKind.NETWORK -> R.string.match_network
    }

@get:StringRes
internal val FailurePolicy.label: Int
    get() = when (this) {
        FailurePolicy.BLOCK -> R.string.failure_block
        FailurePolicy.DEFAULT_EXIT -> R.string.failure_default
        FailurePolicy.DIRECT -> R.string.failure_direct
    }

@get:StringRes
internal val FailurePolicy.description: Int
    get() = when (this) {
        FailurePolicy.BLOCK -> R.string.failure_block_desc
        FailurePolicy.DEFAULT_EXIT -> R.string.failure_default_desc
        FailurePolicy.DIRECT -> R.string.failure_direct_desc
    }

/** The rule in one line: "Gemini", or "YouTube + 443". */
@Composable
internal fun conditionsText(conditions: List<MatchCondition>, all: Boolean): String {
    val parts = conditions.map { condition ->
        if (condition.kind == MatchKind.APP) appLabels(condition.value) else condition.value
    }
    return parts.joinToString(if (all) " + " else " / ")
}

/** The exit in one line: "US West · Dedicated node". */
@Composable
internal fun exitText(rule: RuleInfo): String = when (val exit = rule.draft.exit) {
    ExitPolicy.Proxy -> text(R.string.exit_proxy)
    ExitPolicy.Direct -> text(R.string.exit_direct)
    ExitPolicy.Block -> text(R.string.exit_block)
    is ExitPolicy.Node -> listOfNotNull(
        rule.node,
        if (exit.dedicated) text(R.string.rule_dedicated) else null,
    ).joinToString(" · ")
    is ExitPolicy.Automatic -> automatic(exit.strategy, rule.node)
    is ExitPolicy.SharedPool -> automatic(exit.strategy, rule.node)
    is ExitPolicy.Group -> listOfNotNull(text(R.string.exit_group), rule.node).joinToString(" · ")
}

@Composable
private fun automatic(strategy: io.github.billblueinnit.boxpilot.ffi.Strategy, node: String?) =
    listOfNotNull(text(R.string.exit_auto), text(strategy.label), node).joinToString(" · ")

/** Names of the apps behind a list of packages; a package that is gone stays as it is. */
@Composable
internal fun appLabels(packages: String): String {
    val context = LocalContext.current
    val label by produceState(packages, packages) {
        value = withContext(Dispatchers.IO) {
            packages.split(',').map(String::trim).filter(String::isNotEmpty).joinToString(", ") {
                context.appLabel(it) ?: it
            }
        }
    }
    return label
}

internal fun Context.appLabel(packageName: String): String? = runCatching {
    packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
}.getOrNull()

internal fun Context.appIcon(packageName: String): Drawable? =
    runCatching { packageManager.getApplicationIcon(packageName) }.getOrNull()
