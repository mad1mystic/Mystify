# Mystify theme engine (Karui)

Mystify is the Karui-themed product branch of ReAppzuku. The design language is
taken from [Karui](https://github.com/ronynn/karui): a retro terminal / Windows
Mobile interface with flat squared surfaces, hard 2px accent borders, no blur
and no elevation.

## Tokens

Karui defines four colours per theme (`--bg`, `--surface`, `--border`, `--text`,
`--accent`, `--accent-txt`). Android receives them as Material 3 theme
attributes so every stock widget inherits the look:

| Karui token | Android attribute |
| --- | --- |
| `--bg` | `android:colorBackground`, `colorSurfaceContainerLowest` |
| `--surface` | `colorSurface` |
| `--border` | `colorOutline` |
| `--text` | `colorOnBackground`, `colorOnSurface` |
| `--accent` | `colorPrimary`, `colorSecondary`, `colorAccent` |
| `--accent-txt` | `colorOnPrimary`, `colorOnSecondary` |

Nord is the default palette (`ACCENT_KARUI`), matching Karui's `nord` theme
exactly. The picker exposes `ACCENT_KARUI_*` presets defined in
`AppConstants`; labels and ordering live in `AccentCatalog`, the single source of
truth for the accent dialog.

## Component rules

- `ShapeAppearance.Mystify.Zero` sets every corner to `0dp`; it is wired to the
  Material shape slots (`shapeAppearanceCorner*`, `*Component`) so cards,
  buttons, chips, text fields, dialogs and sheets are square.
- `Widget.Mystify.Card` adds a `2dp` `colorOutline` stroke and no elevation.
- Buttons are uppercase with `letter-spacing`; outlined buttons use a 2dp accent
  stroke. FABs are square.
- `bg_karui_header` draws a flat surface with a 2dp bottom rule under every
  toolbar.
- Layouts and drawables reference theme attributes (`?attr/colorSurface`,
  `?attr/colorOnBackground`, `?attr/colorOutline`) instead of fixed colours, so
  switching presets recolours the whole UI without an activity restart loop.
- Karui accents always use night mode; the status/nav bar icons are forced light
  in `BaseActivity.applyStatusBarAppearance`.

## Predefined palettes

Nord (default), Gruvbox, Catppuccin, Tokyo Night, Monokai, CRT Amber, Rosé Pine,
Everforest, Solarized, Monokai Pro, Zenburn, Gruvbox Material.

Each preset also has an `.Amoled` variant selected by the existing AMOLED switch.

## Adding a palette

1. Copy a palette block in `app/src/main/res/values/themes.xml`
   (`AppTheme.AccentKarui<Name>` and `.Amoled`).
2. Add `ACCENT_KARUI_<NAME>` to `AppConstants`.
3. Wire the two `setTheme` cases in `BaseActivity` and append the value plus a
   label in `AccentCatalog`.

## Identity

- Installed package id: **`com.mystify.super`** (`applicationId` in
  `app/build.gradle`). The Gradle `namespace` and Java source package remain
  `com.gree1d.reappzuku` to avoid moving every source file; Android, Shizuku
  (provider authority `${applicationId}.shizuku`) and launcher shortcuts use
  the application id.
- Because the id changed, Mystify installs **side-by-side** with the old
  ReAppzuku package as a fresh app: Karui Nord defaults apply on first run,
  and old-install data is not carried over automatically (use the in-app
  backup/restore export if wanted, then remove the old app).
- `ProtectedApps` protects both `BuildConfig.APPLICATION_ID` and the legacy
  id while both installs coexist.

## Mystify Core (2.0.4) — separate module

The `core` branch also builds a framework-only replacement app in `:core`
(no AndroidX/Material/Kotlin/Room; five Java classes). It uses the same
installed id `com.mystify.super`, version 2.0.4 / code 235, minSdk 26, so
installing it replaces Mystify 1.0.9 when signed with the same key (otherwise
Android rejects the update). It contains no Room code or migration, so the full
app's schema-14 database is not carried over; core keeps its own preferences.
Debug builds use `com.mystify.super.debug`, matching `app`; release builds use
the unsuffixed id.

Release status: `mystify-build.yml` builds and uploads `:core` debug/release
artifacts. `signed-release.yml` builds and publishes signed Mystify Core from
`core` (package `com.mystify.super`, asset `Mystify-<tag>.apk`, verified
against the previous release certificate). Mystify Core 2.0.2 is the latest
stable release. The full app 1.8.7 on `main` is legacy and no longer the
release target.

## Status — FUNCTIONAL (1.0.9 full app / 2.0.4 core)

Mystify 1.0.9 is the first stable full-app release: user-confirmed functional on a
physical device (Redmi Note 9 Pro Max), debug-signed until a real release
keystore is supplied. Mystify Core 2.0.2 is the current stable release and is
stable-signed. From here: improve, refine, add features one by one.

### 2.0.4 — force-stopped placement, fast RAM for new apps, changelog

- Force-stopped apps are detected from fresh `ApplicationInfo.FLAG_STOPPED` on
  every refresh (not the cached `info`), never count as running without ps,
  and sort below Protected by `sleptAtMs` then last-used, newest first.
- New running apps with no RAM (at most 3 rows) get a per-PID `dumpsys meminfo
  -s` fast path on a separate executor before/independent of usagestats; the
  10 s bulk poll remains, with generation checks so older results do not
  overwrite newer ones.
- About changelog updated to 2.0.4/2.0.3 and the version placeholder to 2.0.4;
  added a JVM changelog test.

### 2.0.3 — list refresh, last-used order and RAM aggregation

- Package changes via a runtime receiver and PackageManager.getChangedPackages,
  with coalesced reloads and no count-based reload.
- Reloads carry RAM/force-stop/auto-deadline state; refreshes coalesce with a
  pending follow-up instead of dropping a forced refresh after 3 s.
- Last-used order uses the newest of UsageStats, accessibility sightings and
  dumpsys usagestats, is persisted per package, and sorts used-unprotected
  newest, protected A-Z, force-stopped newest stop, then running-first/alpha.
- RAM uses one dumpsys meminfo, UID-aware ps mapping with shared-UID name
  matching, and a per-PID TOTAL:/TOTAL PSS: fallback on a dedicated
  single-thread executor with an in-flight guard.
- Root is probed at startup only after a prior successful grant.

### 2.0.2 — icon loading and release-contract hotfix

- Icon loading no longer rasterises adaptive/vector icons and has a
  guaranteed fallback; a missing cached APK now allows the PackageManager
  re-query before falling back.
- Streaming per-app RAM, resume rebuild for new installs, accessibility
  auto-confirm/return, status dots and the icon-recycle crash fix from the
  232 hotfix line.
- Updater asset contract expects `Mystify-<tag>.apk`, matching the published
  release asset naming.
- Debug builds use `com.mystify.super.debug`.
- Version code 233.

### 2.0.1 — framework-only core

- New `:core` module replaces the full app on install (same id, higher
  versionCode); it has no Room/migration, so the full app's database is not
  carried over.
- Icons are not rasterised when adaptive/vector, and fall back to the system
  icon when the APK is missing or unreadable; a missing cached APK now allows
  the PackageManager re-query before falling back.
- Debug builds use `com.mystify.super.debug` so they install beside release.
- `:core` still has no unit/instrumentation tests; `mystify-build.yml`
  currently only compiles and packages it.

### 1.0.9 — release-build fixes

The minified 1.0.8 release build had two release-only regressions that the
debug build did not show:

- **Empty app list / Shizuku never ready.** R8 renamed the Shizuku UserService
  class (`InstantiationException: Class<sl0> cannot be instantiated` in the
  separate `:shell_service` process), so no shell backend ever became ready
  and the list stayed empty even with Shizuku permission granted. Fixed with
  explicit keep rules for `ShizukuUserServiceImpl`, `IShellService` and
  `ShellExecResult` in `app/proguard-rules.pro`.
- **Title colour mismatch.** `MainActivity.applyToolbarIconTint` re-set the
  Main toolbar title to white after `BaseActivity.onPostCreate` applied the
  neon yellow, so Main looked white while Settings/Statistics were neon.
  Menu icons keep their contrast colour; the title now stays `#FFEA00` under
  Karui accents.

The lotus launcher icon was also re-rendered with a brighter, layered neon
halo and petals that stay inside the adaptive-icon safe circle.

- **Main / Settings / Statistics blocks: UI fixed** (user-confirmed on device,
  2026-12-12): middle-ground app rows (72dp), smaller text-only Karui bottom
  tabs (42dp), square RAM bar, bordered square cards.
- Settings dialogs (Theme / Accent color / Notifications) crashed under Karui
  presets: `ThemeOverlay.Mystify.Dialog` set `colorSurface` to
  `?attr/colorSurface` (self-reference), which `MaterialAlertDialogBuilder`
  cannot resolve. Fixed by removing that item (`d327cbfa`); the base Karui
  theme already provides `colorSurface`.
- Package id `com.mystify.super`; glowing neon-yellow lotus icon; toolbar
  titles neon yellow, uppercase Orbitron bold (Sprawlrun chrome style);
  interface font Rajdhani, telemetry numbers Share Tech Mono.
- Builds: `mystify-debug` (testing, ~20 MB) and `mystify-release`
  (minified + shrinkResources) artifacts from the workflow below. Release
  signing uses `app/release.keystore` + env vars when present, otherwise
  the debug key (installable test builds only).

## Build

All compilation runs on GitHub Actions (`.github/workflows/mystify-build.yml`);
no local Android SDK or JDK is required. Pushing to `mystify` or `core`, or
running the workflow manually, builds `:core` and uploads `mystify-debug` and
`mystify-release` artifacts (the full `app` is built by the other workflows).
