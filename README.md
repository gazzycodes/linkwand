# Sidekick (working name)

Your phone and your Windows PC working as one: a shared clipboard, files and photos both ways, and the phone as mouse, keyboard and remote.

**Being built.** Nothing to install yet.

## How the two find and trust each other

- **Pairing:** the PC shows a code, the phone scans it. The code holds the PC's fingerprint and a secret that works once and for three minutes.
- **The link:** TLS 1.3, where both sides prove a key that never leaves the device. A phone that isn't paired is turned away before a single message.
- **No open door on the PC:** the PC always calls the phone, so it listens on no port and needs no firewall rule.
- **No account, no server:** everything stays on your own network.

## Folders

| Folder | What it holds |
|---|---|
| `pc/core` | The link, pairing, file moving and rules, without anything from Windows. Tested on any system. |
| `pc/app` | The Windows app. |
