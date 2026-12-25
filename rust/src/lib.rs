//! Typed bindings over `boxpilot-core` for the native apps.
//!
//! The engine owns every network decision. This crate translates its state into
//! records the platforms can render, batches its events, and hosts the few
//! capabilities the core does not offer yet (see `overlay`, `scopes` and
//! `state`). Nothing here duplicates parsing, matching or config generation:
//! those calls go to the core.

uniffi::setup_scaffolding!();

mod activity;
mod app;
mod backup;
mod catalog;
mod diagnose;
mod error;
mod events;
mod host;
mod model;
mod overlay;
mod routing;
mod scopes;
mod settings;
mod state;
mod subscriptions;
mod updates;

pub use app::*;
pub use error::*;
pub use events::*;
pub use host::*;
pub use model::*;

#[cfg(test)]
mod tests;
