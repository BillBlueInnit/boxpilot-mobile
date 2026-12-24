# How to use BoxPilot

**English** · [简体中文](usage.zh-CN.md) · [Русский](usage.ru.md)

## Connect

1. Tap **Add** on Home or Nodes. Paste a subscription link, scan its QR code or choose a file.
   Links on a provider's website that start with `clash://` or `sing-box://` open BoxPilot directly.
2. Tap **Connect**. The system asks once whether BoxPilot may set up a VPN.

The card below the button shows the current node. Tap it to choose another one or **Automatic**.

**Rule**, **Global** and **Direct** set the mode. Rules apply in Rule mode only.

## Nodes

- Tap a node to use it. Press and hold for its details, tests and sharing (on iOS, swipe).
- **Automatic** picks a node for you. Its settings hold the strategy, a preferred region and the
  nodes it may use.
- **Usage scope** decides which groups may pick a node by themselves. A node set to *Manual only*
  is never picked automatically, not even by groups you add later.
- **Groups** lists rule sets and services that choose a node apart from the current one.

## Rules

A connection is matched in this order, and the first match wins:

1. Custom rules, from top to bottom
2. Text rules
3. Rule sets, in their order
4. The default exit

**Base scheme** sets up rule sets for a common situation. Changing it keeps your own rules, node
bindings and the rule sets you added.

To send a service through a certain node: **Add rule**, choose the service, then **Specific node**.

- **Dedicated node** takes the node away from every other rule, group and automatic selection.
- **Automatic selection** picks among candidate nodes, by condition or by hand. Candidates by
  condition follow the subscription.
- **Failure policy** decides what happens when the exit does not work: block (the default), use the
  default exit, or go direct.

**Route test** shows which rule applies to an address, and why.

## Android

- **Per-app routing** chooses which apps use the VPN. Changes apply when you leave the page.
- **Always-on VPN** is in the system's VPN settings. With it, BoxPilot connects after a restart.
- Add the BoxPilot tile to Quick Settings to connect without opening the app.

## iOS

The VPN stays on in the background. Automatic selection, failure policies and updates continue when
BoxPilot is open.

## Backup

**Settings → Data → Back up** writes settings, subscriptions, nodes and rules to one file. It
contains credentials and is not encrypted, so keep it safe. Per-app routing is not part of it.

## When something does not work

| What you see | What to do |
| --- | --- |
| Waiting for a network | The phone is offline. BoxPilot continues by itself once a network is back. |
| A node shows *Timeout* | Test again. If every node does, update the subscription. |
| Connected, but nothing loads | Run **Diagnostics** on Home. It names the first step that fails. |
| One site takes the wrong route | Use **Route test**, or tap the connection in **Connections** and add a rule. |
| A rule says its exit is unavailable | Its node does not respond, and the failure policy is in effect. |
