# BoxPilot Android 与 iOS 版

[English](README.md) · **简体中文** · [Русский](README.ru.md) · [使用说明](docs/usage.zh-CN.md) · [构建](docs/building.md)

[BoxPilot](https://github.com/BillBlueInnit/boxpilot) 的手机版，一款简洁的代理客户端，内置订阅转换器。它以
[sing-box](https://sing-box.sagernet.org) 内核作为系统 VPN，与桌面版共用同一套引擎，订阅解析和规则匹配的结果一致。

- **Android 10 及以上**：Kotlin、Jetpack Compose、Material 3。
- **iOS 17 及以上**：Swift、SwiftUI。

支持手机、折叠屏和平板。屏幕足够宽时，列表与详情并排显示。

## 快速开始

从 [Releases](https://github.com/BillBlueInnit/boxpilot-mobile/releases) 下载：

- **Android**：大多数手机选择 `BoxPilot-<版本>-android-arm64-v8a.apk`。
- **iOS**：暂不提供下载，可[自行构建](docs/building.md#ios)。VPN 要求 *Network Extensions* 权限，需要付费开发者账号。
  尚未在真机上测试。

打开后点**添加**，粘贴服务商提供的订阅链接，再点**连接**。

有新版本时应用会提示。Android 可在**设置 → 软件更新**中直接下载并安装。

> **Android 从 1.x 升级：** 请先断开连接再安装。否则系统会保留旧版本的网络限制，BoxPilot
> 在重启手机前无法联网。

## 功能

- **订阅**：支持 v2ray / Shadowrocket 链接、Clash YAML 和 sing-box JSON，可通过链接、剪贴板、二维码或文件添加；
  支持定时更新、节点过滤，显示流量与到期时间。
- **节点**：搜索、筛选、收藏、标签、延迟测试和下载测速；可按延迟、稳定性、顺序或带宽自动选择。
- **规则**：先选基础方案，再为服务、域名、地址、端口或应用指定出口。规则可以独占节点、从候选节点中选择，
  并设置出口失效时的处理方式。
- **独立分组**：规则集和服务可以单独选择节点。
- **路由测试**：说明某个地址匹配哪条规则、覆盖了哪些规则、有哪些可用节点。
- **其他**：实时连接、日志、网络诊断、DNS 设置、局域网共享、备份与恢复。Android 另有分应用代理、按应用匹配、
  快捷设置开关和始终开启的 VPN。
- English、简体中文、繁體中文和 Русский，浅色与深色外观。

支持的协议：VLESS（REALITY、Vision）、VMess、Trojan、Shadowsocks、Hysteria 2、Hysteria、TUIC、AnyTLS、
WireGuard、SOCKS、HTTP 和 SSH。

## 隐私

BoxPilot 没有账号、统计和自己的服务器，只访问你的订阅、节点、设置中的规则集地址和测试地址，
并每天向 GitHub 查询一次新版本（可关闭）。日志不记录订阅链接和凭据。备份文件和分享链接包含凭据，应用会在生成前提示。

## 结构

```
Compose（Android）      SwiftUI（iOS）
          类型化接口（UniFFI）
     boxpilot-core，与桌面版相同的引擎
VpnService              Packet Tunnel 扩展
               libbox
```

网络决策全部在 Rust 中完成，应用负责界面、权限和各自平台的 VPN 生命周期。

## 许可证

源代码采用 [MIT 许可证](LICENSE)。发布的应用链接了 libbox，整体按 GPL-3.0-or-later 分发，详见
[NOTICE](NOTICE)。BoxPilot 是独立项目，与 sing-box 没有隶属关系。
