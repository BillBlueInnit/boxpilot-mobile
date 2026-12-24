//! A short check of each hop between the phone and the exit.

use std::sync::Arc;
use std::time::{Duration, Instant};

use boxpilot_core::engine::Engine;
use boxpilot_core::fetch::{self, Route};
use boxpilot_core::geo;

use crate::error::redact;
use crate::model::{DiagnosticOutcome, DiagnosticResult, DiagnosticStep};

const LIMIT: Duration = Duration::from_secs(8);

async fn timed<T: std::fmt::Display>(
    task: impl Future<Output = anyhow::Result<T>>,
) -> DiagnosticOutcome {
    let start = Instant::now();
    match tokio::time::timeout(LIMIT, task).await {
        Ok(Ok(detail)) => DiagnosticOutcome::Passed {
            detail: redact(&detail.to_string()),
            ms: start.elapsed().as_millis() as u32,
        },
        Ok(Err(error)) => DiagnosticOutcome::Failed {
            detail: redact(&format!("{error:#}")),
        },
        Err(_) => DiagnosticOutcome::Failed {
            detail: "timeout".into(),
        },
    }
}

pub(crate) async fn run(engine: Arc<Engine>) -> Vec<DiagnosticResult> {
    let settings = engine.settings();
    let running = engine.status().is_running();
    let proxy = format!("http://127.0.0.1:{}", settings.mixed_port);
    let direct_dns = settings.dns_direct.clone();
    let test_url = settings.urltest_url.clone();

    let network = timed(async {
        // The direct resolver is reached without the proxy in every mode but Global.
        let text = if direct_dns.contains("://") {
            direct_dns.clone()
        } else {
            format!("udp://{direct_dns}")
        };
        let url = url::Url::parse(&text)?;
        let host = url
            .host_str()
            .unwrap_or_default()
            .trim_matches(['[', ']'])
            .to_owned();
        let port = url.port().unwrap_or(match url.scheme() {
            "https" | "h3" => 443,
            "tls" | "quic" => 853,
            _ => 53,
        });
        tokio::net::TcpStream::connect((host.as_str(), port)).await?;
        Ok(host)
    });
    let dns = timed(async {
        let host = url::Url::parse(&test_url)?
            .host_str()
            .unwrap_or("www.gstatic.com")
            .to_owned();
        let address = tokio::net::lookup_host((host.as_str(), 443))
            .await?
            .next()
            .ok_or_else(|| anyhow::anyhow!("no address"))?;
        Ok(format!("{host} → {}", address.ip()))
    });
    let core = async {
        if !running {
            return DiagnosticOutcome::Skipped;
        }
        let api = engine.api();
        timed(async move { api.version().await }).await
    };
    let through = async {
        if !running {
            return DiagnosticOutcome::Skipped;
        }
        timed(async {
            let client = fetch::client(&Route::Proxy(proxy.clone()), LIMIT, "BoxPilot")?;
            let status = client
                .get(&test_url)
                .send()
                .await
                .map_err(|e| e.without_url())?
                .status();
            anyhow::ensure!(status.is_success(), "HTTP {}", status.as_u16());
            Ok(format!("HTTP {}", status.as_u16()))
        })
        .await
    };
    let exit = async {
        if !running {
            return DiagnosticOutcome::Skipped;
        }
        timed(async {
            geo::exit_country(&proxy)
                .await
                .map(|(ip, code)| format!("{ip} · {code}"))
                .ok_or_else(|| anyhow::anyhow!("no answer"))
        })
        .await
    };
    let (network, dns, core, through, exit) = tokio::join!(network, dns, core, through, exit);
    [
        (DiagnosticStep::Network, network),
        (DiagnosticStep::Dns, dns),
        (DiagnosticStep::Core, core),
        (DiagnosticStep::Proxy, through),
        (DiagnosticStep::Exit, exit),
    ]
    .into_iter()
    .map(|(step, outcome)| DiagnosticResult { step, outcome })
    .collect()
}
