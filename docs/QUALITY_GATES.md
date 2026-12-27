# ReAppzuku quality gates

This document turns `CHECK_MATRIX.md` into executable engineering gates. A status is `PROVEN` only with repeatable evidence. Compilation alone is never sufficient proof for lifecycle, privilege, migration or reboot behavior.

## Gate 1 — Privileged backend readiness

The app must distinguish:
- backend unavailable;
- Shizuku permission required;
- permission request pending;
- permission granted but service not yet ready;
- UserService binding;
- backend ready;
- backend lost after previously being available;
- root ready.

Required evidence:
- JVM state-transition tests;
- delayed Shizuku binder probe;
- deny -> grant probe;
- Activity recreation while permission is pending;
- service death / Shizuku restart recovery;
- no privileged command before READY.

A waiting/binding state must never be surfaced as a generic shell-command failure.

## Gate 2 — Desired state / recovery

Every long-lived automation needs an explicit desired-state predicate independent of observed process state.

Required probes:
- enable -> process death -> desired service recovers;
- disable -> restart receiver -> service remains disabled;
- duplicate boot/schedule callbacks are idempotent;
- stale callbacks after disable are harmless.

## Gate 3 — Alarm / reboot behavior

Exact-alarm use must be capability-driven.

Required:
- only the permission model actually needed by the app is declared;
- `canScheduleExactAlarms()` gates exact scheduling where Android requires it;
- a documented inexact fallback exists;
- preset/restriction alarms are rebuilt after boot;
- no credential-encrypted preference read during locked boot unless direct-boot storage is explicitly introduced.

## Gate 4 — Backup / restore transaction

Restore must be all-or-nothing from the user's perspective.

Required:
- size cap before parsing;
- reject unsupported future versions;
- parse/validate entire payload before first durable mutation;
- snapshot all touched preference stores;
- durable main/preset writes before runtime side effects;
- rollback all stores if a later durable write fails;
- best-effort runtime reconciliation after rollback;
- active-preset base state cannot overwrite newly imported settings later;
- corrupt, legacy, future and oversized fixtures.

Android platform backup/device-transfer restore is explicitly disabled; ReAppzuku's versioned backup format is the configuration migration contract.

## Gate 5 — Room migration

No destructive fallback in production.

Required:
- continuous explicit migrations in source;
- exported schema for every version from the point this project begins preserving them;
- historical schemas are sourced from genuine artifacts/history, never fabricated;
- `MigrationTestHelper` executes every supported historical path;
- representative rows survive migration;
- final schema validation passes.

Current constraint: upstream preserved schema 2 but not authentic schemas 1 and 3–10. Supported helper evidence therefore begins at v2 unless genuine older schemas are recovered.

## Gate 6 — Exported / privileged entry points

For every `android:exported="true"` component document:
- intended caller principal;
- input validation;
- privilege gained by reaching the component;
- replay/forgery risk;
- denial/degraded behavior when Shizuku/root is absent.

No untrusted external intent may become a generic privileged shell executor.

Required:
- dynamic privileged shortcut has an unguessable install-local authenticator;
- authenticator comparison is constant-time;
- static/legacy shortcut requires explicit user confirmation before privilege;
- explicit external Activity launches can only route through user confirmation;
- authenticated foreground action waits for shell READY;
- explicit-intent abuse is tested;
- untrusted extras never become raw privileged shell commands.

## Gate 7 — Accessibility / privacy minimization

Accessibility service:
- subscribes only to required event types;
- does not request view-tree scope unless a feature needs it;
- settings activity resolves correctly;
- disabling the service degrades gracefully;
- foreground tracking stores the minimum durable data required.

Debug logs:
- are opt-in;
- avoid secrets and unnecessarily detailed bind args;
- clearly distinguish observed state from inferred state.

## Gate 8 — Android compatibility

Validation lanes:
- minimum supported API;
- representative modern API;
- current target API;
- newest Android/API compatibility lane.

Android 17/API 37 must be tested before target migration.
Compile/target 37 requires a compatible AGP upgrade; treat build-tool migration as an explicit change.

Hidden APIs / dumpsys parsers require:
- failure fallback;
- fixture/device probes;
- truthful “unknown” rather than fabricated state.

## Gate 9 — CI / supply chain

Validation CI is read-only.

Required:
- no source commits from validation jobs;
- no `updateLintBaseline` in validation/release jobs;
- lint baseline changes are reviewed source changes;
- unit tests run on every relevant PR/push;
- external GitHub Actions are pinned to immutable full SHAs;
- token permissions are least-privilege;
- stale runs use concurrency cancellation;
- Gradle dependency verification/locking is enforced with reviewed, committed lock state and SHA-256 metadata.

Publishing is a separate job/workflow with `contents: write`.

## Gate 10 — Update / release / rollback

The app must never recommend an artifact from a different distribution provenance by accident.

Required:
- update owner/repository/channel belongs to this project;
- version comparison is deterministic;
- release signing identity is stable;
- artifact SHA-256 is published;
- install/update path is tested from previous project build;
- rollback procedure is documented;
- upstream releases cannot silently overwrite project behavior.

## Gate 11 — i18n / UX truthfulness

New user-visible features must:
- have base strings;
- be propagated to supported locales or explicitly tracked;
- explain disabled controls and the blocking feature;
- never show “failed” when the real state is “waiting for permission/service”;
- never show “success” before privileged side effects are complete.

## Gate 12 — Definition of Done

A change is not DONE merely because the APK builds.

For high-impact changes, DONE requires:
- architecture invariant documented;
- relevant CHECK_MATRIX cells updated;
- failure/recovery path implemented;
- automated test or repeatable Android probe added;
- lint/tests pass without baseline mutation;
- no unresolved P0;
- P1 risks have explicit owner/issue;
- release provenance is preserved.

## Current gate evidence — 2026-10-08

The 2026-09-04 evidence kept below is **historical**, not the latest Android compatibility assessment.

- Mystify Core 2.0.2 (`:core`) is built by `mystify-build.yml` but has no unit/instrumentation tests and no lint step; its changes are compile/package-verified only until those are added. The full app's runtime lanes build `:app`, not `:core`.

- Android 17/API 37 target-37 install/runtime compatibility is proven in the deterministic emulator lane. Completed Phase 9 model coverage passed `37149945404`, including new-app setup routing and backup-v7 reconciliation.
- Android 7/API 24 minimum-SDK install/launch smoke passed on the corrected, branch-exact workflow in `37786168734`: pinned-tool download digest, API-24 emulator boot, `targetSdk=37` APK install, live process, resumed/focused `MainActivity` and no immediate app `AndroidRuntime` crash. PR #78 introduced the manual lane; PR #79 fixed an initial CDN HTTP/2 download interruption (`37785733842`) without relaxing SHA-256 verification. **This does not establish Shizuku/root, deeper API-24 feature parity, physical/OEM behavior, signing or rollback.**
- Android 7/API 24 **local persistence instrumentation** passed on PR #80 / merge `9972a9b9c2e450b4a06d2d966a3ec6ba9599816c`: runtime `37788629739` installed app and AndroidTest APKs and passed `OK (10 tests)` / `API24_LOCAL_PERSISTENCE_PASS` for backup codec, Room v2/v12→v13 migration, backup-v7 roundtrip, backward compatibility and injected post-DB-commit rollback. Standard `37788815971` and pinned CodeQL passed. This upgrades the minimum-SDK data/persistence evidence **only**; root/Shizuku, lifecycle timing, physical/OEM and signing/rollback remain open.
- WorkManager 2.12.0 was merged through PR #76. Standard `37553836083`, Android 17/API 37 `37553682771`, and pinned Java/Kotlin CodeQL passed branch-exactly with reviewed Gradle locks and artifact SHA-256 metadata.
- The earlier preview-emulator PackageManager `Broken pipe (32)` failure was superseded and is **not** a current blocker.
- The earlier P0/P1 source/CI findings have been resolved at their audited scope, but device/OEM variation, real root execution, production signing identity, installed update and rollback remain **not proven**.
- GitHub Advanced Security agent scanning failed due to exhausted Copilot monthly quota (HTTP 402). CodeQL passed separately; do not claim successful agentic security scanning.
- For actual release-diversity acceptance and signature/rollback evidence see [PHYSICAL_DEVICE_VALIDATION.md](PHYSICAL_DEVICE_VALIDATION.md) and [RELEASE_SIGNING.md](RELEASE_SIGNING.md).

- App Behavior three-switch recovery: PR #81 / merge `c33cfede8344953f73444002e5b0331fe25216bc` stopped overwriting requested On-demand/Exit-on-Back/Prevent-Shizuku-autostart prefs on background-continuity blockers. The effective runtime gates remain fail-safe and app-process preference observation keeps the Shizuku wake receiver coherent. Standard `37792179324`, pinned CodeQL and Android 17/API 37 `37792190348` passed; targeted UI instrumentation reported `OK (1 test)`, and external security/launcher probes passed. Older persisted choices already overwritten require manual re-selection.
  
- App Behavior UX simplification: PR #82 / `47e2254316bb78f8c5c4931b5b1d8dd07ced1aa3` replaced three equally prominent controls with a primary On-demand switch plus collapsed advanced Shizuku/Back options. Mixed choices visibly display Custom; the effective state remains fail-safe when background automation blocks on-demand. Saved preferences, restore format and canonical ownership are unchanged. Branch-exact standard `37795423767`, pinned CodeQL and API-37 `37795436115` passed, including the focused instrumentation `OK (1 test)`, external security probe and launcher smoke. UX diversity on physical/OEM devices is still unproven.

- Same-key installed-upgrade **preflight only**: PR #83 / `b5578b25a05a78de2a831c24f06d655623c5088e` introduced a read-only host script that rejects foreign/mismatched installed and candidate APK signing certificates, wrong package, equal/downgraded versionCode and unreadable installed APK before an attempted installation. Twelve mocked tests pass on standard `37797686424`; CodeQL `37797684433` passed. No actual physical-device check, configured production signing identity, installed update or rollback has run. See `PHYSICAL_DEVICE_VALIDATION.md` and `RELEASE_SIGNING.md`.

- API-24 **emulator same-key in-place update**: PR #85 merge `f72032e613436697e567bb8dd6a3658f38b20164`, branch-exact run `37804848630` passed positive versionCode 28→29 `adb install -r` under an identical runner-local debug signer certificate, then verified real SharedPreferences and explicit Room policy survived (`OK (1 test)`, `API24_SAME_KEY_UPDATE_DATA_PASS`). Standard `37803048460`, final-head CodeQL and original API24 persistence suite passed. This is **not** production key custody, physical-device upgrade or rollback acceptance.

- API-24 **emulator refusal/data-retention evidence**: PR #87 / merge `845838d7530bc61603710f51be278770588de0d9`, run `37818081642` passed wrong-key signature refusal `INSTALL_FAILED_UPDATE_INCOMPATIBLE` and ordinary lower-version refusal `INSTALL_FAILED_VERSION_DOWNGRADE`, each followed by `OK (1 test)` proving v29 and its explicit Room + SharedPreferences markers survived. The original positive update test also passed. Standard `37818073462` and CodeQL passed. This establishes neither physical OEM compatibility, true production signing/rotation, nor release rollback.

- Phase-10 **offline release-metadata hardening**: PR #89 / merge `8a839fc0be991fb141b3ea6c7e9360b81a160696` fixed first-entry selection to choose the highest valid numeric stable release even for shuffled API results; caps parser input and release/asset/changelog work, rejects metadata redirects and enforces exact project-owned APK asset links. JVM hostile/stale/malformed fixture tests, standard `37827922518` and CodeQL `37827914054` passed. This does not establish runtime TLS compromise protection, release signing, physical/OEM upgrades or rollback.

## Historical gate evidence — 2026-09-04 (superseded by current evidence)

- Assurance run `33577363239` completed with zero lint errors before baseline acceptance.
- The committed lint baseline contains reviewed historical warnings only; security, compatibility,
  accessibility and correctness categories explicitly listed by the migration gate were not accepted
  into the baseline.
- JVM tests, `assembleDebugAndroidTest`, Room schema-11 presence and `assembleDebug` all passed.
- Release `ondemand-test` targets `e202e38c049a0d4a7cfc561f7a9c8348c9abd8ae`; APK SHA-256 is
  `d841e34685d790197266c1e9c90a11619a33a219377892f2c429c00930dbf5d4`.
- The normal workflow is source-authoritative again: validation has `contents: read`; only the
  downstream publish job receives `contents: write`.
- The Android 17/API 37 lane was exercised before any `compileSdk`/`targetSdk` migration. Build, API-37 boot, user unlock and PackageManager readiness are repeatable; one run installed both APKs and enabled `USE_NEW_MESSAGEQUEUE`, but current repeated runs are blocked at the preview PackageManager transaction by `Broken pipe (32)`. This is tracked as `RISK/BLOCKED`, not compatibility failure and not `PROVEN`.
- Run `33812905493` retried only that known transport failure three times with non-streaming installation; all three pushes succeeded and all three PackageManager calls failed identically. No application-signature, parse, permission or `INSTALL_FAILED_*` error appeared, so further retries on the same preview image are prohibited by the quota/quality policy.
- The temporary API-37 dispatch path was removed after evidence collection. Commit `031a8634db725bb93185d3e55819dc8b5165e96d` restores the exact least-privilege Validate -> Publish workflow.
- Run `33814172310` proved AGP 9.4.0 / Gradle 9.6.0 / built-in Kotlin 2.3.21 at SDK 36 across unit, lint, AndroidTest compile, Room schema and APK gates; publish was skipped.
- Run `33815939003` proved the same gate chain after raising only `compileSdk` to 37 while `targetSdk` remained 36. Validation APK SHA-256: `50f07dc229729b0df68c14d6550cf0f52c286297c8ae541fc62f57c18a5c9912`.
- `--warning-mode all` isolated the only ReAppzuku-owned Gradle-10 build-script deprecation to `settings.gradle:17`; it was corrected to assignment syntax and subsequent forced compiler runs no longer emit the deprecation.
- Runs `33816595259` and `33816830268` generated Room schema 11 from source with cache disabled and rerun tasks forced. Run `33816989187` staged exactly one allowed path and committed compiler-generated `11.json` as `8707be6`, removing the prior cache-dependence of the schema existence gate.
- Toolchain/API-37 compilation are therefore `PROVEN`; target-37 behavior remains gated by the separately blocked runtime lane.
- Dependency-assurance run `33832156664` generated the committed `app/gradle.lockfile` and `gradle/verification-metadata.xml`, then repeated unit, lint, AndroidTest compile and APK gates without write flags. Artifact `9922094160` has SHA-256 `43c53cc13431cd2b2513fb0d9108836d548dd4b33b5673e9ddd49e4b1954918c`.
- Dependency refreshes must be explicit reviewed changes: update lock state with `./gradlew :app:dependencies --write-locks`, refresh verification metadata while running the validation task set with `--write-verification-metadata sha256`, then rerun the same validation tasks with no write flags.

## Historical implementation plan (completed; current work is in ROADMAP.md)

### Phase 1 — P0 containment
- guard `ShappkyService` restart against intentional disable;
- move update checker to project-owned channel;
- lock down Shizuku readiness with state-machine tests.

### Phase 2 — persistence/reboot correctness
- restore preset alarms after boot;
- repair exact-alarm permission architecture;
- make backup restore transactional/versioned/complete;
- remove destructive Room fallback and add migration schemas/tests.

### Phase 3 — evidence infrastructure
- introduce JVM unit tests and Android instrumentation;
- extract testable facades (`PrivilegedShell`, `Clock`, `AlarmScheduler`, desired-state policy);
- add PR/push validation CI.

### Phase 4 — hardening
- exported-entrypoint review;
- accessibility minimization;
- API 37 compatibility lane;
- dependency/action pinning;
- localization completion;
- release/rollback provenance.