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

## Status — FUNCTIONAL (1.0.9)

Mystify 1.0.9 is the first stable release: user-confirmed functional on a
physical device (Redmi Note 9 Pro Max), debug-signed until a real release
keystore is supplied. From here: improve, refine, add features one by one.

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
no local Android SDK or JDK is required. Pushing to `mystify` or running the
workflow manually produces the `mystify-debug` artifact.
