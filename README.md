# Mystify Core

**A Mystic Revelation** — a tiny neon Karui app killer for Android.

Plain Java and framework views only. No AndroidX, no Material, no Kotlin.
The release APK is about **160 KB**, uses negligible battery, and is
engineered to stay out of the way until you ask it to act.

## What it does

- **App list** — launchable apps with icons, sorted: running first
  (most recently opened), then protected, then recently force-stopped
- **Per-app RAM** — accurate PSS values in neon green, refreshed only
  while Mystify is in the foreground
- **Force-stop** — double-tap a row. Backends, in order: **Shizuku**,
  **root**, or an **Accessibility** helper that opens App Info and taps
  Force stop for you (no root, no Shizuku required)
- **Auto** — per-app timer (MIN/SEC inputs): the app is force-closed
  that long after it runs
- **Swipe left** — pauses a running app's background activity
  (notifications keep working); swipe again to resume
- **Protected apps** — never stopped, paused or auto-closed
- **Floating lotus** — single tap opens Settings; double tap
  force-closes every running app (protected excluded)

## Backends

| Capability | Shizuku | Root | Accessibility |
| --- | --- | --- | --- |
| Force-stop | ✓ | ✓ | ✓ (App Info tap) |
| Pause/resume background | ✓ | ✓ | — |
| Running detection + RAM | ✓ | ✓ | — |

No accessibility? Mystify still lists every app and its menus work;
protected/Auto settings persist either way.

Battery by construction: the manifest declares no wakelock, alarm or
job permissions, nothing polls in the background, and every animation
is a one-shot fade that stops when the app leaves the foreground.

## Install

Grab the stable-signed APK from
[Releases](https://github.com/mad1mystic/Mystify/releases) — updates
install in place and keep your protected/Auto settings.

Android 8 (API 26) or newer.

## Building

All compilation happens on GitHub Actions
(`.github/workflows/mystify-build.yml`, branch `core`); there is no
local toolchain requirement. Release signing comes from repository
secrets; without them the release build falls back to the debug key.

## Credits

Based on the **K-Task** architecture by CJVFX
([github.com/ceejvfx/ktask](https://github.com/ceejvfx/ktask)) —
heartfelt thanks for the excellent app that inspired this tiny, fast
core rebuild. Interface design language: **Karui** by ronynn
([github.com/ronynn/karui](https://github.com/ronynn/karui)).

Fonts: Rajdhani, Orbitron and Share Tech Mono (OFL), subset to Latin.
Licensed under the **GNU General Public License v3.0** — see `LICENSE`.
