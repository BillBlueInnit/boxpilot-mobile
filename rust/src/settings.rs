//! The settings a phone has. Desktop-only fields stay in the file untouched.

use std::sync::Arc;

use boxpilot_core::engine::Engine;

use crate::error::{EngineError, InvalidInput, Result, ascii_punctuation};
use crate::model::{EngineSettings, LogLevel, SettingsPatch};

fn level(text: &str) -> LogLevel {
    match text {
        "trace" | "debug" => LogLevel::Debug,
        "warn" | "warning" => LogLevel::Warning,
        "error" | "fatal" | "panic" => LogLevel::Error,
        _ => LogLevel::Info,
    }
}

fn level_text(level: LogLevel) -> &'static str {
    match level {
        LogLevel::Debug => "debug",
        LogLevel::Info => "info",
        LogLevel::Warning => "warn",
        LogLevel::Error => "error",
    }
}

pub(crate) fn read(engine: &Engine) -> EngineSettings {
    let s = engine.settings();
    EngineSettings {
        connect_on_launch: s.auto_start_core,
        allow_lan: s.allow_lan,
        mixed_port: s.mixed_port,
        proxy_udp: s.proxy_udp,
        block_quic: s.block_quic,
        dns_remote: s.dns_remote,
        dns_direct: s.dns_direct,
        fake_ip: s.fake_ip,
        ipv6: s.ipv6,
        tun_stack: s.tun_stack.into(),
        tun_mtu: s.tun_mtu,
        test_url: s.urltest_url,
        test_interval_min: s.urltest_interval_min,
        auto_test_nodes: s.auto_test_nodes,
        strategy: s.auto_strategy.into(),
        region: s.auto_region,
        record_logs: s.record_logs,
        log_level: level(&s.log_level),
        github_mirror: s.github_mirror,
        rule_sets_via_proxy: s.ruleset_via_proxy,
        geosite_url: s.geosite_url,
        geoip_url: s.geoip_url,
        subscription_user_agent: s.sub_user_agent,
        subscription_interval_min: s.sub_default_interval_min,
        subscription_timeout_secs: s.sub_timeout_secs as u32,
    }
}

/// A resolver as sing-box takes it: an address, or an address with a scheme.
fn valid_dns(server: &str) -> bool {
    let server = server.trim();
    let (scheme, rest) = server.split_once("://").unwrap_or(("udp", server));
    matches!(scheme, "udp" | "tcp" | "tls" | "https" | "quic" | "h3")
        && !rest.is_empty()
        && !rest.contains(char::is_whitespace)
        && (rest.parse::<std::net::IpAddr>().is_ok()
            || url::Url::parse(&format!("https://{rest}")).is_ok_and(|u| u.host().is_some()))
}

fn web_url(text: &str) -> bool {
    url::Url::parse(text.trim())
        .is_ok_and(|u| matches!(u.scheme(), "http" | "https") && u.host().is_some())
}

fn check(patch: &SettingsPatch) -> Result<()> {
    let ensure = |ok: bool, kind| {
        if ok {
            Ok(())
        } else {
            Err(EngineError::Invalid { kind })
        }
    };
    for server in [&patch.dns_remote, &patch.dns_direct].into_iter().flatten() {
        ensure(valid_dns(server), InvalidInput::Address)?;
    }
    for address in [&patch.test_url, &patch.geosite_url, &patch.geoip_url]
        .into_iter()
        .flatten()
    {
        ensure(web_url(address), InvalidInput::Url)?;
    }
    if let Some(mirror) = &patch.github_mirror {
        ensure(
            mirror.trim().is_empty() || web_url(mirror),
            InvalidInput::Url,
        )?;
    }
    if let Some(port) = patch.mixed_port {
        ensure(port >= 1024, InvalidInput::Port)?;
    }
    Ok(())
}

pub(crate) fn update(engine: &Arc<Engine>, mut patch: SettingsPatch) -> Result<()> {
    for text in [
        &mut patch.dns_remote,
        &mut patch.dns_direct,
        &mut patch.test_url,
        &mut patch.geosite_url,
        &mut patch.geoip_url,
        &mut patch.github_mirror,
    ]
    .into_iter()
    .flatten()
    {
        *text = ascii_punctuation(text);
    }
    check(&patch)?;
    engine.update_settings(|s| {
        macro_rules! set {
            ($($field:ident => $target:ident),+ $(,)?) => {
                $(if let Some(value) = patch.$field { s.$target = value.into(); })+
            };
        }
        macro_rules! set_text {
            ($($field:ident => $target:ident),+ $(,)?) => {
                $(if let Some(value) = patch.$field { s.$target = value.trim().to_owned(); })+
            };
        }
        set!(
            connect_on_launch => auto_start_core,
            allow_lan => allow_lan,
            mixed_port => mixed_port,
            proxy_udp => proxy_udp,
            block_quic => block_quic,
            fake_ip => fake_ip,
            ipv6 => ipv6,
            tun_stack => tun_stack,
            auto_test_nodes => auto_test_nodes,
            strategy => auto_strategy,
            record_logs => record_logs,
            rule_sets_via_proxy => ruleset_via_proxy,
        );
        set_text!(
            dns_remote => dns_remote,
            dns_direct => dns_direct,
            test_url => urltest_url,
            region => auto_region,
            github_mirror => github_mirror,
            geosite_url => geosite_url,
            geoip_url => geoip_url,
            subscription_user_agent => sub_user_agent,
        );
        if let Some(mtu) = patch.tun_mtu {
            s.tun_mtu = mtu.clamp(1280, 65535);
        }
        if let Some(minutes) = patch.test_interval_min {
            s.urltest_interval_min = minutes.clamp(1, 1440);
        }
        if let Some(level) = patch.log_level {
            s.log_level = level_text(level).into();
        }
        if let Some(minutes) = patch.subscription_interval_min {
            s.sub_default_interval_min = minutes;
        }
        if let Some(seconds) = patch.subscription_timeout_secs {
            s.sub_timeout_secs = u64::from(seconds.clamp(5, 300));
        }
    });
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resolvers_take_an_address_or_a_scheme() {
        for good in [
            "1.1.1.1",
            "2606:4700::1111",
            "https://1.1.1.1/dns-query",
            "tls://dns.google",
        ] {
            assert!(valid_dns(good), "{good}");
        }
        for bad in ["", "ftp://1.1.1.1", "https://", "two words"] {
            assert!(!valid_dns(bad), "{bad}");
        }
    }
}
