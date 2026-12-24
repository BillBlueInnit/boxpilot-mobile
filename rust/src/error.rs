//! Errors the apps can translate. Anything they cannot act on carries the
//! engine's own text in `detail`, with addresses removed.

/// Why an edit was refused.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum InvalidInput {
    Condition,
    Domain,
    Address,
    Port,
    Regex,
    Name,
    Url,
    Content,
    Backup,
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum EngineError {
    #[error("invalid input: {kind:?}")]
    Invalid { kind: InvalidInput },
    #[error("the item no longer exists")]
    NotFound,
    #[error("the node no longer exists")]
    MissingNode,
    #[error("no eligible node")]
    NoEligibleNode,
    #[error("the node is reserved by another rule")]
    NodeReserved,
    #[error("the last automatic candidate cannot be excluded")]
    LastCandidate,
    #[error("still used by a rule")]
    InUse,
    #[error("not connected")]
    NotConnected,
    #[error("no supported nodes: {detail}")]
    NoNodes { detail: String },
    #[error("{detail}")]
    Storage { detail: String },
    #[error("{detail}")]
    Failed { detail: String },
}

pub type Result<T> = std::result::Result<T, EngineError>;

impl EngineError {
    pub(crate) fn failed(error: impl std::fmt::Display) -> Self {
        Self::Failed {
            detail: redact(&format!("{error:#}")),
        }
    }

    pub(crate) fn storage(error: impl std::fmt::Display) -> Self {
        Self::Storage {
            detail: redact(&format!("{error:#}")),
        }
    }
}

/// Subscription addresses carry tokens, so no URL leaves the engine in a message.
pub(crate) fn redact(message: &str) -> String {
    boxpilot_core::model::redact_urls(message).into_owned()
}

/// Chinese keyboards type `。` and `：` where an address needs `.` and `:`. No
/// domain, address, port or link contains the wide forms.
pub(crate) fn ascii_punctuation(text: &str) -> String {
    text.trim()
        .chars()
        .map(|c| match c {
            '。' | '．' | '｡' => '.',
            '：' => ':',
            '，' | '、' => ',',
            '／' => '/',
            '　' => ' ',
            // Full-width letters and digits sit at a fixed distance from ASCII.
            '０'..='９' | 'Ａ'..='Ｚ' | 'ａ'..='ｚ' => {
                char::from_u32(c as u32 - 0xFEE0).unwrap_or(c)
            }
            _ => c,
        })
        .collect()
}

impl From<anyhow::Error> for EngineError {
    fn from(error: anyhow::Error) -> Self {
        // The core reports routing refusals as text; the apps need the reason.
        let text = format!("{error:#}");
        match text.as_str() {
            "no eligible node" => return Self::NoEligibleNode,
            "missing node" => return Self::MissingNode,
            "missing group" | "missing node pool" => return Self::NotFound,
            "pool in use" => return Self::InUse,
            "invalid pool name" | "duplicate pool name" => {
                return Self::Invalid {
                    kind: InvalidInput::Name,
                };
            }
            "node is reserved by another rule" => return Self::NodeReserved,
            "missing condition" | "empty condition" | "no conditions" | "unknown service" => {
                return Self::Invalid {
                    kind: InvalidInput::Condition,
                };
            }
            "expected domain" => {
                return Self::Invalid {
                    kind: InvalidInput::Domain,
                };
            }
            "invalid prefix" => {
                return Self::Invalid {
                    kind: InvalidInput::Address,
                };
            }
            "invalid port" => {
                return Self::Invalid {
                    kind: InvalidInput::Port,
                };
            }
            _ => {}
        }
        if error.downcast_ref::<std::net::AddrParseError>().is_some() {
            return Self::Invalid {
                kind: InvalidInput::Address,
            };
        }
        if error.downcast_ref::<std::num::ParseIntError>().is_some() {
            return Self::Invalid {
                kind: InvalidInput::Port,
            };
        }
        if text.contains("no supported nodes") || text.contains("were removed by the filters") {
            return Self::NoNodes {
                detail: redact(&text),
            };
        }
        if error.downcast_ref::<std::io::Error>().is_some() {
            return Self::storage(text);
        }
        Self::failed(text)
    }
}
