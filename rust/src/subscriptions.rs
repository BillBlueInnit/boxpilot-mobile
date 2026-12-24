//! Subscriptions, single nodes, import detection and sharing.

use std::sync::Arc;

use boxpilot_core::convert;
use boxpilot_core::engine::Engine;
use boxpilot_core::model::{LOCAL_NODES_ID, Subscription};

use crate::catalog::Catalog;
use crate::error::{EngineError, InvalidInput, Result, ascii_punctuation, redact};
use crate::model::*;

pub(crate) fn list(engine: &Engine) -> Vec<SubscriptionInfo> {
    engine
        .subscriptions()
        .into_iter()
        .chain(engine.local_group())
        .map(|s| SubscriptionInfo {
            name: s.display_name(),
            host: if s.is_remote() {
                s.source_host()
            } else {
                String::new()
            },
            remote: s.is_remote(),
            local_nodes: s.is_local_nodes(),
            updating: engine.is_updating(&s.id),
            read_only: engine.subscription_read_only(&s),
            quota: s
                .info
                .as_ref()
                .filter(|i| i.total > 0 || i.expire > 0)
                .map(|i| Quota {
                    used: i.used(),
                    total: i.total,
                    expires: (i.expire > 0).then_some(i.expire),
                }),
            last_error: s.last_error.as_deref().map(redact),
            node_count: s.node_count as u32,
            id: s.id,
            enabled: s.enabled,
            auto_update: s.auto_update,
            last_update: s.last_update,
            web_page: s.web_page,
        })
        .collect()
}

pub(crate) fn draft(engine: &Engine, id: &str) -> Result<SubscriptionDraft> {
    let s = engine.subscription(id).ok_or(EngineError::NotFound)?;
    Ok(SubscriptionDraft {
        id: s.id,
        name: s.name,
        url: s.url,
        auto_update: s.auto_update,
        interval_min: s.interval_min,
        update_on_start: s.update_on_start,
        route: s.update_via.into(),
        user_agent: s.user_agent,
        include: s.include,
        exclude: s.exclude,
    })
}

/// Adds or saves. `content` makes it a local one, read from pasted text or a file.
pub(crate) fn save(
    engine: &Arc<Engine>,
    draft: SubscriptionDraft,
    content: Option<String>,
) -> Result<String> {
    let url = ascii_punctuation(&draft.url);
    let url = url.as_str();
    if url.is_empty() && content.is_none() && draft.id.is_empty() {
        return Err(EngineError::Invalid {
            kind: InvalidInput::Url,
        });
    }
    if !url.is_empty() && !is_web(url) {
        return Err(EngineError::Invalid {
            kind: InvalidInput::Url,
        });
    }
    // The core reports a bad filter only when it next runs.
    if convert::filter_nodes(Vec::new(), &draft.include, &draft.exclude).is_err() {
        return Err(EngineError::Invalid {
            kind: InvalidInput::Regex,
        });
    }
    let existing = engine.subscription(&draft.id);
    let sub = Subscription {
        name: draft.name.trim().to_owned(),
        url: url.to_owned(),
        auto_update: draft.auto_update,
        interval_min: draft.interval_min,
        update_on_start: draft.update_on_start,
        update_via: draft.route.into(),
        user_agent: draft.user_agent.trim().to_owned(),
        include: draft.include.trim().to_owned(),
        exclude: draft.exclude.trim().to_owned(),
        ..existing.clone().unwrap_or_default()
    };
    if existing.is_some() {
        engine.save_subscription(sub, content)?;
        Ok(draft.id)
    } else {
        Ok(engine.add_subscription(sub, content)?)
    }
}

fn is_web(text: &str) -> bool {
    url::Url::parse(text)
        .is_ok_and(|u| matches!(u.scheme(), "http" | "https") && u.host().is_some())
}

/// `http://user:pass@host:port#name` is a node; an address with a path is a provider.
fn is_provider(url: &url::Url) -> bool {
    matches!(url.scheme(), "http" | "https")
        && url.host().is_some()
        && !(matches!(url.path(), "" | "/")
            && url.query().is_none()
            && url.port().is_some()
            && (url.fragment().is_some() || !url.username().is_empty()))
}

pub(crate) fn inspect(text: &str) -> ImportPreview {
    let text = text.trim().trim_start_matches('\u{feff}').trim();
    if !text.contains(char::is_whitespace)
        && let Ok(url) = url::Url::parse(text)
    {
        if matches!(
            url.scheme(),
            "boxpilot" | "clash" | "clashmeta" | "sing-box" | "sub"
        ) {
            let param = |name: &str| {
                url.query_pairs()
                    .find(|(key, _)| key == name)
                    .map(|(_, value)| value.into_owned())
            };
            if let Some(address) = param("url").filter(|a| is_web(a)) {
                let fragment = url
                    .fragment()
                    .map(|f| {
                        url::form_urlencoded::parse(
                            format!("n={}", f.replace('+', "%2B")).as_bytes(),
                        )
                        .next()
                        .map(|(_, v)| v.into_owned())
                        .unwrap_or_default()
                    })
                    .unwrap_or_default();
                return ImportPreview::Subscription {
                    url: address,
                    name: param("name").unwrap_or(fragment),
                };
            }
        }
        if is_provider(&url) {
            return ImportPreview::Subscription {
                url: text.to_owned(),
                name: String::new(),
            };
        }
    }
    match convert::parse_subscription(text) {
        Ok(parsed) if !parsed.nodes.is_empty() => ImportPreview::Nodes {
            count: parsed.nodes.len() as u32,
            skipped: parsed.skipped.len() as u32,
            names: parsed.nodes.into_iter().take(50).map(|n| n.name).collect(),
        },
        _ => ImportPreview::Unrecognized,
    }
}

pub(crate) fn add_nodes(engine: &Arc<Engine>, text: &str) -> Result<ImportResult> {
    let (added, skipped) = engine.add_local_nodes(text)?;
    Ok(ImportResult {
        added: added as u32,
        skipped: skipped.iter().map(|s| redact(s)).collect(),
    })
}

/// Removes nodes the user added one by one. Subscription nodes come back with
/// the next update, so those are filtered on the subscription instead.
pub(crate) fn remove_nodes(engine: &Arc<Engine>, catalog: &Catalog, keys: &[String]) -> Result<()> {
    let mut indexes: Vec<usize> = catalog
        .entries(engine)
        .iter()
        .filter(|e| e.source_id == LOCAL_NODES_ID && keys.contains(&e.key))
        .map(|e| e.index)
        .collect();
    if indexes.is_empty() {
        return Err(EngineError::NotFound);
    }
    indexes.sort_unstable();
    for index in indexes.into_iter().rev() {
        engine.remove_local_node(index)?;
    }
    Ok(())
}

pub(crate) fn share_nodes(
    engine: &Engine,
    catalog: &Catalog,
    keys: &[String],
) -> Result<ShareText> {
    let nodes: Vec<_> = catalog
        .entries(engine)
        .iter()
        .filter(|e| keys.contains(&e.key))
        .filter_map(|e| engine.nodes(&e.source_id).into_iter().nth(e.index))
        .collect();
    if nodes.is_empty() {
        return Err(EngineError::MissingNode);
    }
    let (text, skipped) = convert::share_links(&nodes);
    if text.is_empty() {
        return Err(EngineError::failed(
            skipped
                .first()
                .map(String::as_str)
                .unwrap_or("no share link"),
        ));
    }
    Ok(ShareText {
        text,
        skipped: skipped.len() as u32,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pasted_text_is_recognised() {
        let sub = |text: &str| match inspect(text) {
            ImportPreview::Subscription { url, name } => (url, name),
            other => panic!("{text}: {other:?}"),
        };
        assert_eq!(
            sub("https://example.com/sub?token=1").0,
            "https://example.com/sub?token=1"
        );
        assert_eq!(
            sub("clash://install-config?url=https%3A%2F%2Fexample.com%2Fa&name=My%20Net"),
            ("https://example.com/a".into(), "My Net".into())
        );
        assert_eq!(
            sub("sing-box://import-remote-profile?url=https%3A%2F%2Fexample.com%2Fa#Home%20net"),
            ("https://example.com/a".into(), "Home net".into())
        );
        assert!(matches!(
            inspect("http://user:pass@10.0.0.1:8080#Office"),
            ImportPreview::Nodes { count: 1, .. }
        ));
        assert!(matches!(
            inspect(
                "ss://YWVzLTEyOC1nY206cGFzcw@1.2.3.4:8388#A\nss://YWVzLTEyOC1nY206cGFzcw@1.2.3.5:8388#B"
            ),
            ImportPreview::Nodes { count: 2, .. }
        ));
        assert_eq!(inspect("hello"), ImportPreview::Unrecognized);
    }
}
