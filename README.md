# BoxPilot for Android and iOS

**English** · [简体中文](README.zh-CN.md) · [Русский](README.ru.md) · [How to use](docs/usage.md) · [Building](docs/building.md)

The phone version of [BoxPilot](https://github.com/BillBlueInnit/boxpilot), a tidy proxy client
with a built-in subscription converter. It runs a [sing-box](https://sing-box.sagernet.org) core as
the device VPN and shares its engine with the desktop app, so both read subscriptions and match
rules the same way.

- **Android 10 and later**: Kotlin, Jetpack Compose, Material 3.
- **iOS 17 and later**: Swift, SwiftUI.

Phones, foldables and tablets are all supported. On a wide screen a list and its details stand side
by side.

## Getting started

Download BoxPilot from [Releases](https://github.com/BillBlueInnit/boxpilot-mobile/releases):

- **Android**: `BoxPilot-<version>-android-arm64-v8a.apk` fits most phones.
- **iOS**: there is no download yet. [Build it](docs/building.md#ios) with a paid developer account,
  because the VPN needs the *Network Extensions* capability. It has not been tested on a device.

Then tap **Add**, paste the subscription link from your provider, and tap **Connect**.

BoxPilot tells you about new versions. On Android, **Settings → Updates** downloads and installs them.

> **Updating from 1.x on Android:** disconnect first. Android otherwise keeps a network restriction
> from the old version, and BoxPilot stays offline until the phone restarts.

## What it does

- **Subscriptions**: v2ray and Shadowrocket links, Clash YAML and sing-box JSON, by link, clipboard,
  QR code or file. Scheduled updates, filters, quota and expiry.
- **Nodes**: search, filters, favourites, labels, latency and speed tests. Automatic selection by
  latency, stability, order or bandwidth.
- **Rules**: start from a base scheme, then send a service, domain, address, port or app through the
  exit you choose. A rule can own a node, pick from a pool, and say what happens when its exit fails.
- **Groups**: rule sets and services can choose a node apart from the current one.
- **Route test**: shows which rule applies to an address, what it overrides and which nodes qualify.
- **Everything else**: live connections, logs, diagnostics, DNS settings, LAN sharing, backup and
  restore. Android adds per-app routing, app rules, a Quick Settings tile and always-on VPN.
- English, 简体中文, 繁體中文 and Русский. Light and dark.

Supported protocols: VLESS (REALITY, Vision), VMess, Trojan, Shadowsocks, Hysteria 2, Hysteria,
TUIC, AnyTLS, WireGuard, SOCKS, HTTP and SSH.

## Privacy

BoxPilot has no accounts, analytics or servers of its own. It talks to your subscriptions, your
nodes, the rule set addresses in its settings and the test address, and once a day it asks GitHub for
a new version, which you can turn off. Logs leave out subscription links and credentials. Backups and
shared links contain credentials, and the app says so before it creates them.

## How it fits together

```
Compose (Android)      SwiftUI (iOS)
        typed bindings (UniFFI)
   boxpilot-core, the desktop app's engine
VpnService             Packet tunnel extension
              libbox
```

All network decisions are made in Rust. The apps own the interface, permissions and the VPN
lifecycle of their platform.

## Licence

The source code is under the [MIT License](LICENSE). Released apps link libbox and are distributed
as a whole under GPL-3.0-or-later; see [NOTICE](NOTICE). BoxPilot is an independent project and is
not affiliated with sing-box.
