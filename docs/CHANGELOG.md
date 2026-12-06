# Changelog

## 1.1.0

- Added new app themes.
- Added an animation to the router management screen.
- Added Quick Settings tiles for VPN, Tor, VPN + Tor and I2P modes, plus Firewall and DNS. Updated notification and action icons.
- You can now switch between console-style and standard controls.
- Updated the Home network and VPN clients sections.
- You can now interact with a 3D model of your router to see active ports and Wi-Fi radios, VPN mode, bypass rules, latency, speed and load. Requires FoxHole OpenWrt API 1.1.0 or later.

## 1.0.8

- Performance improvements
- Updated the app’s home screen
- Widgets follow the Night theme
- You can hide hints in Help
- Updated router management
- Manage your paired router on your home Wi-Fi with any active VPN scenario
- Updated and improved the app interface
- Updated the appearance of home screen widgets
- Added a compact button widget

## 1.0.7 - 2026-11-14

- Fixed initial router installation and setup through the app
- Updated Tor transports Lyrebird and conjure-client
- Updated help sections
- Improved Sentinel reports and scan history
- Updated the router management interface
- General interface improvements
- Improved Sentinel app selection and data downloads
- Tor, I2P, firewall and Sentinel settings are available in user mode

## 1.0.7 - Unreleased

- Fixed initial router installation and setup through the app.
- Updated Tor transports Lyrebird and conjure-client (Go 1.26.11; cgo retained).

## 1.0.6 - 2026-11-10

- Added Android 7 support.
- Improved web-address routing filters.
- Improved the visual style of notifications.

## 1.0.5

- Added Arabic language and RTL support, adapted the widget, and fixed translations and router settings.

## 1.0.4 Stable

- Updated FoxHole Core to 1.0.3 with DNS caching fixes.
- Fixed atomic application of routing rules and scenarios.
- Improved documentation and the help section; updated router management tips.
- Added system notifications for new app versions (GitHub version only).

## 1.0.3 Stable

- Fixed the OpenWrt version check when pairing with a router.
- Added automatic FoxHole DB updates.

## 1.0.2 Stable

- Fixed router discovery, pairing and OpenWrt checks over SSH; added SSH key support.
- Fixed application updates from GitHub.
- Added a notification dismissal timer and swipe-up dismissal.
- Updated the help section and tips.
- Simplified OpenWrt setup and management of home devices and VPN clients.
- Added a six-digit PIN with setup confirmation and support for up to 10 routers.

## 1.0.1 - 2026-10-30

- Restore left-aligned in-app notification text within the space before the close button.

## 1.0.0 - 2026-10-30

- Use Core 1.0.1 DNS/policy fixes and publish ARM64, ARMv7, x86, x86_64 and universal APKs.

- Keep router-origin `appMetadata` in the app layer, separate from the connection URI and Core JSON. Only an authenticated export over the pinned paired-router channel can enroll the matching saved pairing, local profile ID and normalized configuration digest; imported/provider hints never enroll trust. JNI, Rust/native inputs and connection formats remain unchanged.
- Add a separate default-OFF per-pair Home VPN management opt-in with the existing public-IP confirmation and pinned TLS/paired authentication. Automatic recognition requires the selected trusted profile actually connected on its app-owned VPN Network: one bounded read-only state check per matching connection generation, without physical/default-network fallback, timers, automatic retry or provider polling. Manual foreground control remains explicit; retry preserves existing trust and automatic phone home switching/handoff remains disabled.

- Add public-beta OpenWrt management in Settings and a visible Beta badge in router sheets; keep the setup and management flow aligned with FoxHole VPN.
- Require explicit first-setup license consent. Fresh phone setup offers daily automatic router updates enabled with an opt-out; pairing preserves the existing router policy.
- Refresh What's New for supported import formats and the router public beta; keep the current public release's in-app notification presentation.

- Add User/Expert presentation with a compact dashboard while keeping routing and security consent separate.
- Support profile links, v2rayTun subscriptions, SIP008 JSON, compatible Clash/mihomo YAML and dynamic Outline sources, with visible unsupported-entry results.
- Add XHTTP stream-one over HTTP/2 and checked AmneziaWG header ranges, padding and header protection; retain experimental AmneziaWG status.
- Add local Sentinel application scanning in an isolated process, cancellation and explicit background-work controls.
- Deliver signed categorized DNS and existing GeoIP, bridge, TLS-table and threat-indicator feeds with verified cache publication.
- Require the android4 native/license profile for ARM64, ARMv7, x86 and x86_64; retain separate per-artifact packaging and device review.

- Keep complete native commands and source/tool/output evidence reproducible in APK notices; retain build timings and log identities in separate producer records.
- Make Graphics Path source downloads reproducible while preserving all twelve upstream content and Git blob pins.
- Keep GitHub and F-Droid update policies separate, with per-APK update metadata and notices.
