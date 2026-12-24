//! The seam between the engine and the platform's VPN service.

use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, OnceLock, Weak};

use anyhow::{Result, anyhow};
use boxpilot_core::config::CoreVersion;
use boxpilot_core::engine::{CoreHost, CoreStatus, Engine};
use futures_util::FutureExt;
use futures_util::future::BoxFuture;

use crate::overlay::Overlay;
use crate::state::StateFile;

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Platform {
    Android,
    Ios,
}

/// Why the core stops. A reload stops and starts it back to back, so the
/// platform keeps the tunnel up and waits for the start that follows.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum StopReason {
    Reload,
    Disconnect,
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum HostError {
    #[error("VPN permission is required")]
    PermissionRequired,
    #[error("{detail}")]
    Failed { detail: String },
}

/// Lets a crash inside a foreign callback surface as an error, not a panic.
impl From<uniffi::UnexpectedUniFFICallbackError> for HostError {
    fn from(error: uniffi::UnexpectedUniFFICallbackError) -> Self {
        Self::Failed {
            detail: error.reason,
        }
    }
}

/// Implemented by the Android service host and the iOS tunnel manager.
#[uniffi::export(with_foreign)]
#[async_trait::async_trait]
pub trait PlatformHost: Send + Sync {
    /// Starts the core, or reloads it in place. Never asks for permission.
    /// `revision` grows with every configuration handed over.
    async fn start_core(&self, config: String, revision: u64) -> Result<(), HostError>;
    async fn stop_core(&self, reason: StopReason) -> Result<(), HostError>;
    /// Whether the VPN may start without asking the user.
    fn vpn_permitted(&self) -> bool;
}

pub(crate) struct Host {
    pub platform: Platform,
    pub version: CoreVersion,
    pub foreign: Arc<dyn PlatformHost>,
    pub engine: OnceLock<Weak<Engine>>,
    pub state: Arc<StateFile>,
    pub overlay: Arc<Overlay>,
    /// Set by a user disconnect, so the stop that follows is not a reload.
    pub disconnecting: AtomicBool,
    /// The platform keeps the tunnel up while the core reloads.
    pub held: AtomicBool,
    pub revision: AtomicU64,
}

impl Host {
    pub fn engine(&self) -> Option<Arc<Engine>> {
        self.engine.get().and_then(Weak::upgrade)
    }
}

/// The engine only holds this handle; the state stays with [`Host`].
pub(crate) struct HostHandle(pub Arc<Host>);

impl CoreHost for HostHandle {
    fn version(&self) -> CoreVersion {
        self.0.version
    }

    fn start(&self, config: String) -> BoxFuture<'static, Result<()>> {
        let host = self.0.clone();
        async move {
            if host.disconnecting.load(Ordering::SeqCst) {
                // The user left while the configuration was being prepared.
                return Err(anyhow!("cancelled"));
            }
            let config = match host.engine() {
                Some(engine) => {
                    let settings = engine.settings();
                    let fallbacks = host.state.read(|s| s.fallbacks.clone());
                    host.overlay
                        .apply(&config, host.platform, &settings.routing, &fallbacks)?
                }
                None => config,
            };
            let revision = host.revision.fetch_add(1, Ordering::SeqCst) + 1;
            host.foreign
                .start_core(config, revision)
                .await
                .map_err(|error| anyhow!("{error}"))
        }
        .boxed()
    }

    fn stop(&self) -> BoxFuture<'static, ()> {
        let host = self.0.clone();
        async move {
            // A core that failed to become ready is not coming back by itself.
            let failed_start = host
                .engine()
                .is_some_and(|e| matches!(e.status(), CoreStatus::Starting));
            let reason = if host.disconnecting.swap(false, Ordering::SeqCst) || failed_start {
                StopReason::Disconnect
            } else {
                StopReason::Reload
            };
            host.held
                .store(reason == StopReason::Reload, Ordering::SeqCst);
            if let Err(error) = host.foreign.stop_core(reason).await {
                log::warn!("stopping the core: {error}");
            }
        }
        .boxed()
    }

    /// libbox is built without naive, which links a whole browser network stack.
    fn supports(&self, protocol: &str) -> bool {
        protocol != "naive"
    }

    fn can_autostart(&self) -> bool {
        self.0.foreign.vpn_permitted()
    }
}
