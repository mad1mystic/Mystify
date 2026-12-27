# ReAppzuku Architecture & Control Check Matrix

> Adapted from the Voice-platform Architecture Control Matrix.
>
> Historical audit baseline: `main` as of 2026-09-21. Current evidence refresh: 2026-10-08; dated findings below remain audit history.

## Phase 10 main-list visible-only bulk selection — 2026-10-09

- PR #107 corrects `MainActivity.selectAll()`: bulk selection now applies only to the currently filtered `appsDataList`, not the full inventory hidden behind search or Policy Status filters. It still excludes protected/whitelisted apps. Explicit prior selections persist until Deselect all. Toolbar Select/Deselect label remains derived from actual selection and is not forced to Deselect all when no visible row is selectable.
- Four JVM tests + source-authoritative MainActivity delegation test passed; standard/release-Java `37966939829`, CodeQL `37966924070`, full API24 `37966948354`, targeted API37 with installed manifest/security probe and launcher `37967280592`: SUCCESS on source head `be9b94da`.
- Boundary: JVM/source and general emulator regression evidence, **not** actual filtered-screen bulk taps, screen-reader/touch-target acceptance, OEM/physical or root/production signing. Empty/error-state UX remains open.

## Phase 10 Android-17 notification-denial fallback evidence — 2026-10-09

- PR #106 uses a disposable Android 17/API37 emulator with a **real revoked `POST_NOTIFICATIONS` runtime grant** and an EXIT-trap restoration of its prior state. The test confirms that the notifier does not post, the installed test package remains queued, Settings shows the pending count, and Review next routes to Policy Editor without changing its policy. The original fixture queue/mode/policy are restored; no production Java/manifest changes.
- The first diagnostic `37961686159` failed because an unrelated legitimate asynchronous startup replay created an explicit safe `UNMANAGED` placeholder. Repaired test waits for startup executor, compares the complete policy immediately around review navigation, and passed targeted API37 `37962375502` (including separate-UID abuse probe and launcher); standard `37962369169` and CodeQL `37962353988` also passed.
- Still unverified: actual user grant dialog or later permission transitions, delayed installer/worker dispatch under OEM/Doze/LMK, physical devices, root/Shizuku or signed release rollback.

## Phase 10 post-Phase9 Room-commit rollback evidence — 2026-10-09

- PR #105 extends non-destructive v7 restoration fault coverage beyond `AFTER_MAIN_COMMIT`: a valid incoming backup adds one synthetic explicit unmanaged policy and flips a portable preference, a real `AFTER_PHASE9_DB_COMMIT` callback observes the newly committed policy, then throws; the rollback must remove it and precisely restore all original policy/preset Room columns, portable main preferences and both Automation Schedule stores.
- Full API24 `37959472090`, targeted API37 `37959480269`, standard including release Java `37959461441`, and functional-head CodeQL `37959441221` were SUCCESS on `ee00f2ea`. No productive Java, manifest, schema, dependency or signing change.
- Scope remains injected software failure after Room commit, **not** real flash/power-loss atomicity, physical/OEM variants or signed-release recovery. DocumentsUI user-grant/revocation remains untested in `docs/SAF_DOCUMENTSUI_ACCEPTANCE.md`.

## Phase 10 software-only SAF boundary evidence — 2026-10-09

- PR #104 explicitly rejects `file://`, HTTP and malformed backup URIs before ContentResolver I/O and verifies that ordinary user-picker-style one-shot `content://` backup reads never silently acquire persisted URI grants. Negative tests deny private foreign-provider read/write and reject persistable grant take/release **without a prior user grant**, while preserving all portable preferences and existing policy/preset counts.
- API24 full workflow `37941174674`, API37 targeted workflow `37941182174`, standard source and release-Java `37941165730`, CodeQL `37941149917`: SUCCESS on functional source head `7cf96156`.
- **Not validated:** real DocumentsUI selection, granted persistable access surviving restart, revocation/expiry by provider or user, storage/OEM diversity. External manual acceptance remains open in `docs/SAF_DOCUMENTSUI_ACCEPTANCE.md`.

## Current evidence update — 2026-10-08

- PR #89 / merge `8a839fc0be991fb141b3ea6c7e9360b81a160696` adds offline hostile/stale release-metadata fixtures and corrects the updater's first-match bug to select the numerically highest stable release. API metadata reads and iteration are bounded, cross-origin metadata redirects refused, and executable direct APK links remain exactly fork/tag/name constrained. Standard `37827922518` and CodeQL `37827914054` passed. Stable-key custody, physical-device upgrade, runtime TLS testing and rollback remain open.

- PR #87 / merge `845838d7530bc61603710f51be278770588de0d9` expanded the real API-24 emulator update gate. Run `37818081642` passed deliberate wrong-signer `INSTALL_FAILED_UPDATE_INCOMPATIBLE` and downgrade `INSTALL_FAILED_VERSION_DOWNGRADE` denials; after **both** refusals, v29 remained installed and the explicit Room policy plus SharedPreferences marker remained intact. Standard `37818073462` and CodeQL passed. Production-key ownership, physical/OEM upgrades and actual rollback remain unproven.

- PR #85 / merge `f72032e613436697e567bb8dd6a3658f38b20164` passed API-24 emulator same-signer higher-versionCode in-place update (28→29) in `37804848630`, including installed APK signature equality and preserved SharedPreferences + explicit Room policy across upgrade. Final-head CodeQL and standard `37803048460` passed. This is a **debug-key emulator positive-update gate**, not release signing, OEM/root or true rollback.

- Phase 9 canonical ownership and backup v7 were merged in PR #73. Android 17 / API 37 completed-model run `37149945404` passed legacy-conflict resolution, new-app notification/editor routing, WorkManager reconciliation and restore.
- WorkManager 2.12.0 was merged in PR #76 (`2982d13a7814f93492660976241207e777aae015`) with regenerated lock/SHA-256 metadata. Branch-exact standard `37553836083`, API 37 `37553682771` and CodeQL passed.
- Android 7/API 24 minSdk smoke PR #78/#79 passed install and foreground launch in `37786168734`. Follow-up PR #80 added branch-exact AndroidTest coverage: `37788629739` passed `OK (10 tests)` for backup codec, Room v2/v12→v13 migration and Phase 9 backup/restore/rollback; standard `37788815971` and CodeQL passed. **Only** API-24 startup/local-persistence scope is proven; physical/OEM, actual root backend, background lifecycle and stable release signing/installed rollback remain unproven.
- App Behavior three-switch bug fixed in PR #81 / merge `c33cfede8344953f73444002e5b0331fe25216bc`: automation blockers now suppress the effective state without overwriting desired preferences; On-demand master and fine controls refresh together without reentrant writes, and an app-lifetime preference observer keeps Shizuku wake receiver state safe during background schedule changes. Standard `37792179324`, CodeQL and API 37 targeted UI/receiver runtime `37792190348` passed (`OK (1 test)` plus external abuse and launcher smoke). Already-lost older-build switch preferences cannot be inferred.
- Physical/OEM diversity, real Magisk/KernelSU root-backend execution and stable signing plus installed rollback remain **open**. See [PHYSICAL_DEVICE_VALIDATION.md](PHYSICAL_DEVICE_VALIDATION.md).
- The GitHub Advanced Security agent failed because of Copilot monthly quota exhaustion (HTTP 402), **not** a reported code finding. Pinned CodeQL passed independently.
- Older rows below retain historical provenance; superseded 2026-09-21 toolchain, backup, schema and Android preview details are not current release evidence.

## Purpose

This matrix is not a feature checklist. A feature is not considered complete because it worked once.
A cell closes only when the intended invariant is explicit, important failure modes are covered,
recovery behavior is defined, and repeatable evidence exists.

### Status vocabulary

- **OPEN** — not yet reviewed or not specified.
- **RISK** — a concrete weakness, unresolved failure mode, or missing evidence exists.
- **DECIDED** — architecture/behavior is explicit, but repeatable evidence is still incomplete.
- **PROVEN** — invariant is implemented and backed by repeatable evidence.
- **N/A** — lens does not apply.

Only **PROVEN** is fully closed.

## Axis A — ReAppzuku system surfaces

| ID | Surface | Current status | Main reason |
|---|---|---|---|
| A01 | Privilege bootstrap: Root / Shizuku / permission | DECIDED | Deterministic API-36 bridge tests cover state permutations, while run `34000092714` proves a fresh ungranted app against the official Shizuku server/manager waits for the real dialog and reaches READY only after grant; physical/OEM and root remain separate diversity paths. |
| A02 | Main-process / `:shizuku` process topology | DECIDED | On-demand topology is explicit and guarded; run `34057708486` proves provider-only operation keeps the main process/`ShappkyService` absent, while opt-in auto-wake starts the main process after a real Shizuku restart. OEM/process-management diversity remains open. |
| A03 | Privileged shell / Shizuku UserService | DECIDED | Readiness/death/rebind state is instrumented, queued service actions wait for a ready backend (`69750c7`, gate `34065892554`), and run `33997372602` proves real official-Shizuku UserService execution plus daemon-death/rebind recovery. Android 17/API 37 run `34316502181` additionally proves the real manager grant flow reaches `SHIZUKU_READY` and executes representative typed mutations through the real UserService; root-specific execution remains open. |
| A04 | Running-app discovery / app-state collection | DECIDED | ActivityManager process/service parsing is isolated and JVM fixture-tested across AOSP/OEM-style forms; real official-Shizuku API-36 `ProcessRecord` parsing is proven (`API36_PROCESS_RECORD_PARSED` in `34153570390`). Android 17/API 37 run `35646519446` now additionally proves the production parser against a real system-generated `ServiceRecord` carrying the current AOSP `c:<recentCallingPackage>` suffix; OEM/physical runtime-format diversity remains open. |
| A05 | Manual restrictions / freeze / force-stop / app ops | DECIDED | High-impact mutating operations use typed/validated `PrivilegedShell`; API-36 run `34005682619` and Android 17/API 37 run `34316502181` prove representative real-Shizuku command families and rollback behavior on disposable targets. The API-37 run covers AppOps, standby bucket, DeviceIdle whitelist, suspend/unsuspend, disable-user/enable, force-stop and explicit component broadcast with post-test rollback checks. Root-specific execution and deliberately destructive families remain separate evidence. |
| A06 | AutoKill / `ShappkyService` / periodic worker | DECIDED | Desired-state recovery has API-36 evidence; Phase 9 changes execution to mutually exclusive canonical per-app ownership. Completed-model API-37 gate `37149945404` passed. Physical/OEM process-management diversity remains open. |
| A07 | Smart Lifecycle | DECIDED | Canonical SMART ownership, WorkManager scheduling reconciliation and legacy conflict handling passed API-37 `37149945404`; the WorkManager 2.12.0 regression passed API-37 `37553682771`. Physical/OEM diversity remains open. |
| A08 | Sleep / freeze lifecycle | DECIDED | Source/state coverage is backed by API-36 run `34075290320`, which proves real owned freeze, durable ownership across external app process death, and owned thaw/cleanup after wake/restart. Physical/OEM/Doze diversity remains open. |
| A09 | Automation Schedules / Restrictions Scheduler / exact alarms | DECIDED | Exact-alarm fallback, boot reconstruction, deterministic DST/local-time computations (PR #112), bounded clock-drift repair (PR #113), real API37 `TIMEZONE_CHANGED` observer delivery with restored emulator settings (PR #114 / `38011948878`) and fail-safe *normal* tick marker completion (PR #115 / standard `38012065196`, API37 `38012202143`) have independent evidence. PR #116 / API37 `38013815180` additionally proves the **installed clock receiver** creates a previously absent `SCHEDULER_TICK` pending RTC alarm after real `TIMEZONE_CHANGED` delivery. **Still open:** exact alarm trigger-time/future firing, system `TIME_SET`, transient live privilege failure/retry, removed-schedule rollback, physical/OEM/root diversity. |
| A10 | Accessibility / app-launch tracking | DECIDED | Service configuration and unnecessary view-tree scope were corrected; `AppLaunchTriggerPolicy` JVM-tests exact target eligibility/5-second duplicate suppression (`34153818522`), and `AccessibilityServicePolicyTest` locks the minimal `TYPE_WINDOW_STATE_CHANGED`-only service contract (`34156391150`). External API-37 run `34302578767` additionally proves Android 17 ECM-approved service enable/binding, a live ReAppzuku process and a real Settings window-state event reaching production code via `smart_last_foreground_com.android.settings`, while AutoKill and the app-launch mutation trigger remain disabled. Physical/OEM Accessibility diversity remains release evidence. |
| A11 | Boot / process death / restart / recovery | DECIDED | Real API-36 OS reboot recovery, Shizuku daemon death/rebind, AutoKill desired-state recovery and Sleep owned-freeze recovery across external process death all pass; physical/OEM diversity remains release evidence rather than an implementation P0. |
| A12 | Settings / App Behavior / compatibility interlocks | DECIDED | Central `BackgroundWorkPolicy` retains exhaustive 32-mask blocker coverage (`34057507889`). PR #81 preserved requested switch state under blockers; PR #82 / `47e2254316bb78f8c5c4931b5b1d8dd07ced1aa3` simplifies the UI to primary On-demand and collapsible fine controls with a visible Custom status. Targeted API-37 UI/runtime `37795436115` passed (`OK (1 test)`, blocker restoration, external security and launcher smoke). Physical/OEM UI diversity remains open. |
| A13 | Backup / restore | DECIDED | Backup v7 transactionally round-trips explicit per-app policies, user policy presets, new-app defaults and setup queue with rollback; completed-model API-37 `37149945404` passed. Earlier v6 manual-detail and MediaStore URI evidence remains valid (`34259632923`, `34000092714`). Physical/OEM document-provider UI remains open. |
| A14 | Room DB / statistics / logs | DECIDED | Current Room schema 14 adds the daily usage history tables (`daily_app_usage`, `daily_device_usage`); its migration is checked against the exported schema on the JVM (`DailyUsageMathTest`) and has not run on a device or emulator yet. Schema 13 added explicit-versus-migrated policy provenance; Phase 9 migration/reconciliation passed API-37 `37149945404`. Earlier supported v2-to-v11 migration preserved statistics, while unavailable upstream historical schemas are not fabricated. Production SQL query debug logging was removed in `e51873e`. |
| A15 | Update channel / release / rollback | DECIDED | Project-owned update resolution enumerates stable numeric releases, direct APK/release links are derived only from validated project metadata, and the release workflow binds stable tag ↔ source `versionName` ↔ built APK `versionName`. Run `34037508198` proves installed-byte identity and project-only endpoints. Non-publishing signing preflight `35642800123` additionally proves the workflow fails closed before key decode/build when the stable signing identity secrets are absent; production signing identity and installed rollback evidence therefore remain explicit release blockers rather than an untested workflow assumption. Read-only offline/ADB upgrade-signature preflight added in PR #83 with 12 mocked cases (standard `37797686424`); physical-device execution, stable-key upgrade/data retention and rollback remain unproven. |
| A16 | Exported surfaces: shortcuts / tiles / receivers / widget | DECIDED | Shortcut confused-deputy routing has an explicit principal policy (`f3145bb0`, `34154664082`) and manifest/documentation parity plus platform permissions are regression-tested (`34138775145`). The former one-shot external attacker check is now a permanent API-37 regression: `securityProbe` is a no-permission APK under a UID distinct from ReAppzuku; branch run `34668594681`, final branch run `34670073539`, merged-main run `34670295954`, and post-HiddenApi main run `34670916924` proved no Binder exposure from Accessibility/Quick Tiles and denial of explicit foreign `BOOT_COMPLETED`. OEM/launcher/widget-host diversity remains release evidence. |
| A17 | UI / error recovery / accessibility / i18n | DECIDED | Fork translations/accessibility fixes are covered, `NavigationManifestPolicyTest` prevents recursive activity-parent routing, machine token normalization is locale-independent (`34259194668`), and app-label search/sorting vs package matching now uses explicit user-locale/`Locale.ROOT` semantics (`34259963846`). The manifest-parent regression remains locked by `f426b55c`/`34163189731`; broader runtime/UX evidence remains pending. |
| A18 | Build / CI / dependencies / supply chain | DECIDED | Gradle 9.8.2 / AGP 9.5.0 / Kotlin 2.4.21 line (#196), strict locks and SHA-256 dependency verification; WorkManager 2.12.0 assurance passed standard `37553836083`, API 37 `37553682771` and pinned Java/Kotlin CodeQL. Immutable Action SHA pins and read-only validation remain. Core KTX 1.19.1 was deferred (PR #72). GHAS agentic check was quota-blocked (HTTP 402). Stable release signing/rollback evidence remains open. |

## Axis B — independent lenses

The following lenses are applied to every relevant surface:

- **L01** functional correctness
- **L02** state / lifecycle
- **L03** concurrency / races
- **L04** ordering / idempotency
- **L05** performance / latency
- **L06** memory / resource pressure
- **L07** power / thermal
- **L08** availability / recovery
- **L09** security / STRIDE
- **L10** privacy / data minimization
- **L11** supply chain / untrusted input
- **L12** storage semantics
- **L13** Android / platform policy
- **L14** compatibility / interoperability
- **L15** evolution / modifiability
- **L16** backward compatibility / migration
- **L17** observability / truthfulness
- **L18** testability / determinism
- **L19** usability / error recovery
- **L20** accessibility / input diversity
- **L21** internationalization / language
- **L22** ML / model behavior — N/A
- **L23** safety / control interaction (STPA)
- **L24** licensing / compliance
- **L25** release / rollback
- **L26** abuse / misconfiguration

## Coverage summary by surface

`P` = PROVEN, `D` = DECIDED, `R` = RISK, `-` = N/A/not material.
The table intentionally stays conservative: a successful APK build alone is not runtime proof.

| Surface | L01 | L02 | L03 | L04 | L08 | L09 | L11 | L12 | L13 | L15 | L16 | L17 | L18 | L19 | L21 | L23 | L25 | L26 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| A01 Privilege bootstrap | D | R | R | R | R | D | - | - | R | D | R | D | **R** | R | - | R | - | R |
| A02 Process topology | D | D | R | R | R | D | - | - | R | D | R | D | **P** | D | - | R | - | R |
| A03 Shell/UserService | D | R | R | R | R | **R** | - | - | R | **R** | R | D | **P** | R | - | R | - | **R** |
| A04 App discovery | D | R | R | R | R | D | - | - | R | R | R | R | **D** | R | - | R | - | R |
| A05 Privileged actions | D | R | R | R | R | **R** | - | - | R | R | R | D | **P** | R | - | **R** | - | **R** |
| A06 AutoKill/service | **R** | **R** | R | **P** | **R** | D | - | - | R | R | R | D | **P** | R | - | **R** | R | **R** |
| A07 Smart Lifecycle | D | D | R | R | D | D | - | - | R | D | R | D | **P** | D | - | R | R | R |
| A08 Sleep/freeze | D | **P** | R | **P** | R | D | - | - | R | R | R | D | **P** | R | - | **R** | R | R |
| A09 Presets/scheduler | **R** | **R** | R | **P** | **R** | D | - | D | **P** | R | R | D | **P** | R | - | **R** | R | R |
| A10 Accessibility | D | R | R | D | D | **R** | - | - | **P** | D | R | D | **P** | **R** | R | R | - | **R** |
| A11 Boot/recovery | **R** | **R** | R | **P** | **R** | D | - | D | R | R | R | D | **P** | R | - | **R** | R | R |
| A12 App Behavior policy | D | D | R | D | D | D | - | D | D | D | R | D | **P** | D | R | **R** | R | R |
| A13 Backup/restore | **R** | R | R | **P** | R | D | **P** | **P** | D | R | **P** | R | **P** | R | R | **R** | **R** | **D** |
| A14 Room DB | D | R | R | D | R | D | - | **P** | D | D | **P** | R | **P** | R | - | R | **R** | R |
| A15 Update/release | D | R | R | R | R | D | **P** | D | D | D | D | R | **P** | R | R | R | **R** | D |
| A16 Exported entrypoints | D | R | R | R | R | D | D | - | D | D | R | R | **P** | R | - | D | R | **P** |
| A17 UI/i18n | D | R | R | D | D | D | - | D | D | D | R | R | **P** | D | **R** | R | R | R |
| A18 Build/supply chain | D | - | R | R | R | D | D | - | D | D | D | R | **P** | R | R | R | **R** | D |

No runtime surface is currently marked fully PROVEN. That is intentional until repeatable evidence exists.

---


## Evidence/status refresh — 2026-09-08

The finding narratives below are retained as audit provenance. This refresh supersedes their
historical “current” wording where implementation has moved on.

- **CM-P0-01:** implementation fixed at source/instrumentation level. API-36 instrumentation proves a newly constructed
  restart receiver re-reads persisted desired state and cannot undo an intentional Auto-Kill disable;
  real reboot recovery passes, and focused run `34004843634` closes the external OS force-stop/process-restart desired-state gap with a verified PID change.
- **CM-P0-02:** implementation fixed and installed-binary provenance proven. Update resolution points to `mad1mystic/Mystify`, enumerates releases instead of trusting `/releases/latest`, skips draft/prerelease/non-numeric rolling tags, and treats “no stable release” as no update. Run `34037508198` installed the current test APK on API 36, pulled it back with exact SHA-256 identity (`b57c694dc75705f23f5de0b7ef7988811fb350276aa11063b4077af224089dd8`) and verified the expected project endpoints across all DEX files with no upstream or obsolete `/releases/latest` endpoint.
- **CM-P0-03:** state model/readiness gating is API-36 instrumented for binder-late, deny→grant,
  listener removal followed by grant, and binder-death→return/rebind. Run `34000092714` proves the real
  official-Shizuku first-run permission flow, `33997372602` proves daemon death/restart and same-process rebind, and `34036827312` proves Activity recreation behind the still-open real permission dialog followed by grant/READY/scan recovery. Root remains a separate diversity path.
- **CM-P1-01 / CM-P1-02:** boot preset recovery and one central exact-alarm capability are
  implemented. API-36 runtime proves denied-exact-alarm best-effort fallback plus repeated
  BootReceiver WorkManager idempotency, and run `33985971887` proves real OS reboot recovery with scheduler/preset alarm reconstruction; physical/OEM variation remains release-diversity evidence.
- **CM-P1-03:** restore is validate-first, bounded, future-version aware and transactional with rollback. Backup v6 adds exact per-package manual AppOps/bucket/whitelist detail snapshots, rejects mismatched/invalid detail maps before durable commit, replaces stale prefix state, and keeps v5 compatibility by defaulting fields that were not portable yet. Focused API-36 run `34259632923` installed both APKs and passed all 12 `BackupManagerRestoreTest` cases; run `34000092714` separately passes a real Android MediaStore `content://` export/import/restore round-trip. Physical/OEM document-provider UI remains release-diversity evidence.
- **CM-P1-04:** destructive Room fallback is removed. v2→v11 `MigrationTestHelper` now executes
  successfully on API 36, preserving existing `app_stats` rows and validating the final schema.
  Historical schemas 1 and 3–10 were never preserved upstream and are intentionally not fabricated.
- **CM-P1-05 / 06 / 07:** normal CI is source-authoritative, immutable-SHA pinned and split into
  read-only validation and writable publishing. Lint must show zero errors before its reviewed
  warning baseline is accepted.
- **CM-P1-08:** the original “no automated test tree” finding is closed. The branch now has broad JVM policy/parser/security coverage plus Android instrumentation for restore, migration, boot, permission, process topology, Shizuku death/rebind, process death, shortcut abuse and real privileged commands. Individual runtime-diversity gaps remain tracked by their matrix surfaces rather than by a blanket lack-of-tests finding.
- **CM-P1-08 production Worker retry follow-up (2026-10-09):** PR #100 executes the actual `NewAppInstallReconcileWorker` on API24/API37 via test-only named one-time WorkManager input. A debug-only post-reconciliation RuntimeException causes an observed retry; a verified same-app-UID SIGKILL and relaunch precedes eventual `SUCCEEDED` with durable UUID and worker output. API24 `37875292241` and API37 `37875296175` passed; standard `37875726931` compiles debug and nonpublishing release Java variants, and CodeQL `37875724510` passed. **This is not per-package handler fault injection or evidence of real 15-minute dispatch / OEM-LMK behavior.**
- **CM-P1-08 per-package Worker retry follow-up (2026-10-09):** PR #101 stops `NewAppInstallMonitor` from suppressing failed package-handler exceptions at the Worker boundary. Completed packages are persisted before a bounded aggregate exception yields WorkManager retry; JVM mixed-batch/all-failure tests and opt-in real Worker injection at the package dispatch passed on API37 `37877791766` and the full API24 lane `37877787174`. Standard `37877781681` and CodeQL `37877776604` passed. Further fault-injection is required for partially committed coordinator Room/queue/notification state; physical/OEM and production signing remain unproven.
- **CM-P1-08 partial new-app queue commit follow-up (2026-10-09):** PR #102 now persists the Ask/preset-missing pending marker **before** writing an explicit unmanaged policy; `NewAppSetupStore` fails closed on a false SharedPreferences commit and reattempts disk writes even if failed commits already changed its in-memory map. Pure step-fault JVM and synthetic SharedPreferences instrumentation passed on API24 `37880367869` and API37 `37880371770`. Standard/release Java `37880363864`, CodeQL `37880360306` passed. The API24 backup-v7 fixture now awaits completion of asynchronous startup pending replay before its strict preference snapshot. This is not an atomic multi-store transaction, real physical-disk fault, OEM/root or production-signature acceptance.
- **CM-P1-09:** accessibility service settings path/scope are corrected; `AccessibilityServicePolicyTest` locks the minimal window-state-only contract and normal run `34156391150` passed. External Android 17/API 37 run `34302578767` then modeled explicit ECM approval, observed the production service enabled/binding with a live app process, launched real System Settings and proved the production foreground event by `smart_last_foreground_com.android.settings`; both AutoKill and the app-launch mutation trigger remained disabled. Physical/OEM diversity remains separate release evidence.
- **CM-P1-10:** exported shortcut privilege routing is now an explicit `ShortcutEntryPolicy`; authenticated secure actions, rejected unauthenticated secure actions and confirmation-only legacy/unknown routes are JVM-tested. Run `34154664082` passed, `33986395874` retains explicit-intent abuse evidence, and `34138775145` enforces production-manifest/documentation parity.
- **CM-P1-10 installed-manifest follow-up (2026-10-09):** PR #99 adds an actual installed/merged `PackageManager` boundary test (including dynamically disabled receivers and Shizuku provider permissions). Android 7/API24 `37873206394`, Android 17/API37 `37873211270` (including separate-UID security probe), standard `37873215584` and CodeQL `37873200529` all passed on functional head `e37788a`. This supplements, but does not replace, external-principal probing or physical/OEM acceptance.
- **CM-P1-11:** Android cloud/device-transfer backup is explicitly excluded and locked by `PlatformBackupPolicyTest`; run `34155781163` passed. The versioned ReAppzuku backup remains the configuration contract.
- **CM-P1-12:** Android 16/API 36 remains the broad repeatable runtime baseline, and Android 17/API 37 is now independently proven for the committed target-37 candidate. Run `34276106536` passed build, first-attempt app/test install, installed `targetSdk=37`, all 41 instrumentation tests and launcher crash smoke; the old preview PackageManager transport blocker is historical only.
- **CM-P2-01:** `PackageStateSource` is now an integrated read-only facade for BackgroundAppManager's running-process queries; commit `685d333f89692d13b7c0d8dd8514c3674eea6be1` replaces four duplicated `ps` parsing paths and passed normal run `34138482661`.
- **CM-P2-02:** mutating package/component/PID operations route through `PrivilegedShell` with
  typed enums/validated identifiers. Strict run `33946348081` required the repository-wide raw
  mutating-shell audit to return `NONE`; run `34005682619` additionally proves representative real Shizuku AppOps/standby/DeviceIdle/suspend/enable/force-stop/broadcast families with rollback checks. Root-specific and deliberately destructive families remain open.
- **CM-P2-03:** ActivityManager `ProcessRecord`/`ServiceRecord` parsing is isolated in pure Java; Smart Lifecycle package/dump/foreground/process text handling is further bounded by `PackageTextMatcher`, `SmartLifecycleProtectionPolicy` and `SmartLifecycleTextParser` with JVM tests. Machine-readable system/dumpsys token normalization across the audited analyzers uses `Locale.ROOT` (PR #5, run `34259194668`). Run `34153570390` proves real API-36 `ProcessRecord` parsing through official Shizuku; Android 17/API-37 full run `35646519446` proves a real ActivityManager `ServiceRecord` generated by a bound debug-only target service is consumed by the production parser, including the observed AOSP `c:<recentCallingPackage>` suffix. OEM/physical parser diversity remains open.
- **CM-P1-06 / A18:** Gradle dependency locking and SHA-256 verification are now enforced; run `33900939628` re-proved verification from an empty dependency cache and normal run `33901414025` passed afterward.
- **CM-P2-04:** fork-specific Smart Lifecycle, App Behavior, shortcut-security and accessibility strings are propagated to the current localized set (ES/RU/UK/ZH). Disabled App Behavior controls list the exact active continuity blockers from `BackgroundWorkPolicy`. PR #6 additionally makes app-label matching/sorting explicitly user-locale aware while package identifiers use `Locale.ROOT`; normal validation `34259963846` passed.
- **CM-P2-05:** the original SQL bind-value exposure was first bounded by redaction (`34065691224`) and is now structurally eliminated from production: SQL query debug logging, `SqlQueryLogFormatter` and its formatter-only test were removed with the obsolete debug subsystem in `e51873e38944e21726b96009ea23f2678fda6dfd`; final standard `34907347300`, CodeQL `34907355609` and API-37 `34907362534` passed.

Latest assurance evidence:
- commit `ad672fc661f27345e075f325d180ddcc1fca1306`: real Android 17/API-37 ActivityManager `ServiceRecord` parsing is proven with a debug-only non-exported bound target service and `UiAutomation` system dump; diagnostic run `35645713842` captured the current AOSP `c:<recentCallingPackage>` format, final standard `35645966192`, CodeQL `35645972117`, targeted API-37 `35646059393` and full API-37 `35646519446` passed, with the full lane reporting `OK (42 tests)`, separate-UID abuse-probe PASS and launcher smoke;
- commit `fd1f533b8c5a8ea51a3ecbc413b2fe17bf1f0910`: the audited absolute root-shell fallback contract is a permanent JVM regression guard covering all eight supported `su` candidates in order and rejecting bare PATH-based `exec("su")`; standard `35643580520` and PR CodeQL `35643571945` passed. Real KernelSU/Magisk execution remains device evidence;
- signed-release preflight `35642800123`: current `main` passed authorization/source selection and then failed closed at the stable-signing-secret requirement before any key decode, release build or publish step. The production signing identity secrets are not configured, so final signature/rollback evidence remains explicitly open;
- commit `e51873e38944e21726b96009ea23f2678fda6dfd`: obsolete `AppDebugManager`, production Room SQL query debug logging, formatter/test support and residual debug-only scaffolding were removed; final product-head standard `34907347300` and CodeQL `34907355609` passed, while API-37 `34907362534` passed `OK (41 tests)`, separate-UID abuse probing (`binderExposed=false`, `bootBroadcastDenied=true`) and launcher smoke;
- commit `522d175ad86c09d9971ce68e61cae0171af8c1d7`: obsolete production Debug settings UI, category dialog/resources and stale Debug/logcat help were removed; final standard `34785500319`, CodeQL `34785475308` and API-37 `34785505288` passed;
- commit `0724d4ff6d22dd28d6338c7b895b3079b8cba492`: Kotlin Gradle/Compose toolchain moved atomically to CodeQL-compatible 2.4.10 with regenerated strict locks/verification metadata; final standard `34784329095`, CodeQL `34784307666` and API-37 `34784334462` passed. Kotlin 2.4.20 remains intentionally deferred while CodeQL 2.27.0 cannot analyze it;
- commit `8875aa7144ad5984430800a340637631b41c899a`: Core KTX 1.19.0 on AppCompat 1.8.0 retained strict dependency locks/verification; final normal `34783656118`, CodeQL `34783651217` and API-37 `34783663008` passed;
- commit `67ed945e38287eea295d1a84de46235e103c7835`: root shell resolution moved from PATH discovery to explicit absolute candidates and production debug logging was disabled; standard `34738300120`, CodeQL `34738294468` and API-37 `34783416166` passed;
- workflow run `34671036949`: final `main` normal validation after permanent API-37 security-probe integration and HiddenApiBypass removal passed unit tests, lint, AndroidTest compilation, Room schema verification and debug APK build/upload;
- workflow run `34670916924`: final `main` Android 17/API 37 gate after HiddenApiBypass removal built and installed app + androidTest + separate no-permission `securityProbe`, passed instrumentation, external foreign-UID abuse probe and launcher crash smoke;
- workflow run `34670295954`: first merged-main API-37 validation of the permanent external `securityProbe` passed build/install, instrumentation, foreign Binder/broadcast abuse checks and launcher smoke;
- workflow run `34670291980`: first merged-main normal validation of the permanent external security-probe product line passed all normal source/build gates;
- workflow run `34668611855`: `main` normal validation passed after the Gradle wrapper moved to 9.7.1 with distribution checksum pinning;
- workflow runs `34672629853` / `34672626846`: pinned Java/Kotlin CodeQL entered the permanent assurance line with normal + CodeQL validation passing; repaired-head validation after the actionable findings passed normal `34673771828`, CodeQL `34673776649` / PR `34673964881`, and API-37 `34673781807`;
- repository security state checked 2026-09-21: zero open Dependabot alerts and zero open secret-scanning alerts. CodeQL has one intentionally accepted medium warning (#9, `java/android/missing-certificate-pinning`) on the credential-free public `api.github.com` release-metadata request; standard platform TLS validation is retained because fixed pins against GitHub's externally managed/rotating certificates would create update-availability fragility;
- workflow run `34276106536`: branch-exact Android 17/API 37 target-37 gate built the committed APKs, installed app + androidTest on first attempt, verified installed `targetSdk=37`, passed `OK (41 tests)` and launcher crash smoke;
- workflow run `34274940182`: normal source-authoritative validation passed unit, lint, AndroidTest compile, Room schema and APK build for target-37 commit `5cb32994`;
- workflow run `34259963846`: full normal validation passed for explicit user-locale app-label search/sorting and locale-independent package-name matching (PR #6);
- workflow run `34259632923`: real API-36 installed-app instrumentation passed `BackupManagerRestoreTest` 12/12 with `BACKUP_V6_RUNTIME_OK`, covering backup-v6 manual-detail round-trip/stale replacement, invalid bucket rejection, v5 compatibility and prior rollback/error paths;
- workflow run `34259194668`: full normal validation passed after 20 machine/system parser casing paths moved to `Locale.ROOT` and the corresponding lint exceptions were retired (PR #5);
- workflow run `34168563677`: repaired-head full normal validation passed after the API-34-only `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` boundary was corrected and obsolete pre-minSdk branches/baseline findings were removed (PR #4);
- workflow run `34163432363`: full normal validation passed with `ManifestCapabilityPolicyTest`, moving critical package-visibility/usage-stats/Leanback manifest drift detection into the unit-test stage as well as lint;
- workflow run `34163189731`: after restoring the last-green manifest capability set while preserving the corrected `LogDetailActivity` parent, unit tests, zero-error lint, AndroidTest compilation, Room schema verification and APK build/upload all passed;
- workflow run `34156391150`: full normal validation passed with the minimal accessibility-service scope contract;
- workflow run `34155781163`: full normal validation passed with platform cloud/device-transfer backup exclusion locked by tests;
- workflow run `34154664082`: full normal validation passed with explicit exported-shortcut principal routing;
- commits `4156ed6b`/`4be29c0f` bind update assets and links to the validated fork/tag contract; `1aca3af6` mirrors the hardened stable-release workflow onto the product branch, including stable tag ↔ source/APK version checks;
- commits `2b8ad243`/`5f8e470c` validate imported preset clock/package structure and bound standalone preset reads; `893b9454` retains the already-proven transactional restore while adding collection-count bounds;
- commit `f426b55c` repaired an unintended older-manifest overwrite detected by lint, preserving only the intended `LogDetailActivity` parent fix and restoring the reviewed permission/Leanback capability set;
- workflow run `34154071232`: final cleaned product head passed unit, lint, AndroidTest compilation, Room-schema verification and debug APK build after removing the blocked synthetic A04 service harness;
- workflow run `34153818522`: full normal validation passed after extracting `AppLaunchTriggerPolicy` with exact-target, feature-gate and duplicate-suppression JVM coverage;
- workflow run `34308440409`: external API-37 foreign-principal abuse probe installed a separate unprivileged attacker APK (`uid=10232`, ReAppzuku `uid=10231`), verified Accessibility/Quick Tile/Shizuku-provider/BOOT_COMPLETED entrypoints were denied, and proved no rejected probe bootstrapped `ShappkyService`;
- workflow run `34316502181`: Android 17/API 37 started official Shizuku, granted ReAppzuku through the real manager dialog, reached `SHIZUKU_READY`, executed representative typed `PrivilegedShell` mutation families through the real UserService and verified disposable-target rollback;
- workflow run `34138775145`: full normal validation passed after adding exported-component documentation parity and platform-permission regression coverage;
- workflow run `34138482661`: full normal validation passed with `PackageStateSource` integrated into `BackgroundAppManager`;
- workflow run `34075290320`: API-36 Sleep Mode owned-freeze recovery passed real freeze, durable ownership across external process death, and owned thaw/cleanup after wake/restart;
- workflow run `34065892554`: shell-backend readiness gating for queued `ShappkyService` actions passed unit/lint/AndroidTest/APK validation before commit `69750c7`;
- workflow run `34065691224`: SQL bind-value redaction passed full normal validation;
- workflow run `34057708486`: API-36 on-demand process topology passed provider-only and opt-in main-process wake cases across a real Shizuku restart;
- workflow run `34057507889`: exhaustive 32-mask App Behavior compatibility truth table passed;
- workflow run `34005682619`: representative real Shizuku privileged command families and reversible rollback checks passed against a disposable target;
- workflow run `34153570390`: real API-36 official-Shizuku readiness and `ProcessRecord` parsing passed; its rejected synthetic background-service experiment is retained as historical evidence and is superseded for `ServiceRecord` runtime coverage by API-37 `35646519446`;
- workflow run `33974963048`: full Android 16/API-36 instrumentation passed with repeated BootReceiver execution proving no duplicate active AutoKill, Smart Lifecycle or boot-cleanup Unique Work;
- workflow run `33974637281`: full API-36 instrumentation passed transactional restore/fault injection, active-preset reconciliation, ShellManager binder/permission/death-rebind sequences, exact-alarm denial fallback and Room v2→v11 migration;
- workflow run `33974626448`: normal validation passed after packaging Room historical schemas into `androidTest` assets;
- workflow run `33974877204`: normal validation passed for repeated boot WorkManager-idempotency coverage;
- workflow run `34000313640`: strict monotone lint cleanup removed exactly one stale baseline issue, kept the four current warnings visible, and passed unit/lint/AndroidTest/APK validation before commit `9fc85bd`;
- workflow run `34000092714`: fresh official-Shizuku ungranted→dialog→grant→READY→scan ordering and real MediaStore `content://` backup round-trip passed on API 36;
- workflow run `34036827312`: exact real permission-dialog Activity recreation passed, preserving the dialog across Activity destruction/recreation and recovering grant→READY→scan ordering;
- workflow run `34037508198`: current test APK install/pull SHA-256 identity and multidex embedded fork-update provenance passed on API 36;
- commit `ba73b39e4e47e75a19ac2a01a120a69854e19f30`: event-driven late-Binder recovery, source-gated by run `33999924081`;
- workflow run `33997372602`: official Shizuku UserService shell execution, daemon death detection, restart, same-process rebind and post-recovery command passed;
- workflow run `33986395874`: explicit-intent exported-shortcut abuse step passed before a later unrelated Shizuku-recovery failure;
- workflow run `33985971887`: real API-36 OS reboot/unlock/post-boot recovery and alarm reconstruction passed; its bundled force-stop tail was later superseded by the focused passing force-stop gate;
- workflow run `34004843634`: persisted disabled desired state survived a real external `am force-stop`, with the production process changing PID from `2963` to `3250`;
- workflow run `34036827312`: real Shizuku permission dialog remained active across Activity recreation, then grant restored `SHIZUKU_READY` and only afterward allowed app scanning;
- workflow run `33974469090`: normal validation passed for stale service-restart desired-state dominance;
- workflow run `33946729221`: `Clock`/`ScheduleTime` + `AlarmScheduler` integration passed unit, lint, AndroidTest compile and APK build;
- workflow run `33946888672`: `BackupCodec` envelope extraction passed unit, lint, AndroidTest compile and APK build before integration;
- workflow run `33940964413`: typed `PrivilegedShell` integration for AutoKill/BackgroundAppManager passed unit, lint, AndroidTest compile and APK build;
- workflow run `33941247796`: lifecycle/scheduler `PrivilegedShell` integration passed the same gates;
- workflow run `33946348081`: App Behavior blocker policy/UI plus final strict raw mutating-shell audit (`NONE`) passed unit, lint, AndroidTest compile and APK build;
- workflow run `33946501074`: normal read-only validation passed on the cleaned permanent source state;
- workflow run `33940487030`: parser/protection JVM fixtures, lint, AndroidTest compilation and debug APK build passed before production integration commit `57d8897c70a5b4c9565379cd72317f1abb7c9e59`;
- workflow run `33900939628`: dependency verification re-generated from fresh resolution and re-proved after dependency-cache deletion;
- workflow run `33901414025`: normal permanent locked/verified validation passed;
- earlier release target: `e202e38c049a0d4a7cfc561f7a9c8348c9abd8ae`;
- earlier APK SHA-256: `d841e34685d790197266c1e9c90a11619a33a219377892f2c429c00930dbf5d4`.

**Maintainability status:** the named high-risk seams now have explicit `PrivilegedShell`, `PackageStateSource`, `AppLaunchTriggerPolicy`, parser/protection/background policy, `Clock`/`ScheduleTime`, `AlarmScheduler`, `BackupCodec` and manual-restriction backup policies; the former SQL-debug redaction boundary has been removed entirely from production together with the obsolete debug subsystem. Machine parser casing is deterministic with `Locale.ROOT`. API-36 runtime covers the broad Shizuku/reboot/recovery baseline. Android 17/API 37 additionally proves real Shizuku privileged execution and now the production parser against a real system-generated `ServiceRecord` in `35646519446`. Root execution, physical/OEM parser/provider diversity and final stable-release signing/rollback evidence remain open.

# High-priority findings

## Closure status — 2026-09-21

All original P0 and P1 **source/CI findings** below are resolved on the current product line and are
kept here as historical audit records. They no longer represent open defects in `main`.

This does **not** make every release surface `PROVEN`: root-backend execution, physical/OEM/launcher/
document-provider and parser-format diversity, plus final stable release signing identity + rollback,
remain external release-evidence gaps and are tracked separately.

### P0 — resolved correctness / user-intent findings

| ID | Status | Closure evidence |
|---|---|---|
| CM-P0-01 | **RESOLVED** | Desired AutoKill service state is persisted separately from observed process state. Stale restart logic is guarded by desired state; normal validation `33974469090` passed, and API-36 run `34004843634` proved disabled state survives a real external `am force-stop` / process restart with PID change. |
| CM-P0-02 | **RESOLVED** | Update provenance is project-owned and bounded by release/tag/asset policy. API-36 run `34037508198` proved the installed test APK contains project endpoints and not the upstream/obsolete endpoints; release policy also binds stable tag ↔ source version ↔ APK version. Final stable signing/rollback identity remains release evidence, not an updater-source P0. |
| CM-P0-03 | **RESOLVED for Shizuku; root diversity remains external** | Permission, Binder, UserService-ready and recovery states are distinct and regression-tested. Real official-Shizuku evidence covers first grant (`34000092714`), daemon death/rebind (`33997372602`), permission-dialog Activity recreation (`34036827312`) and Android 17/API-37 authorization plus privileged execution (`34316502181`). Privileged work is gated on `ROOT_READY`/`SHIZUKU_READY` (`69750c7`, `34065892554`). |

### P1 — resolved source / CI findings

| ID | Status | Closure evidence |
|---|---|---|
| CM-P1-01 Preset alarms after reboot | **RESOLVED** | Boot recovery reconstructs scheduler/preset alarms; real OS reboot run `33985971887` passed. |
| CM-P1-02 Exact-alarm permission/capability | **RESOLVED** | Manifest keeps only `SCHEDULE_EXACT_ALARM`; central `ExactAlarmCapability` selects exact vs best-effort scheduling and API-36 instrumentation covers exact-alarm denial fallback (`33974637281`). |
| CM-P1-03 Transactional/versioned backup restore | **RESOLVED** | Restore validates before commit, supports rollback fault injection, rejects future/oversized payloads, reconciles presets, and backup v6 round-trips manual restriction detail. API-36 restore coverage passed in `33974637281` and focused 12-case run `34259632923`. |
| CM-P1-04 Room destructive migration | **RESOLVED** | `fallbackToDestructiveMigration()` is absent; schema export is enabled, v1→v11 migrations are registered, and supported v2→v11 migration with data preservation passed API-36 instrumentation (`33974637281`). |
| CM-P1-05 CI lint-baseline mutation | **RESOLVED** | Validation runs `lintDebug` without `updateLintBaseline`; baseline changes are source-reviewed. Strict lint cleanup/validation passed `34000313640`. |
| CM-P1-06 Validation workflow mutates source | **RESOLVED** | `ondemand-test-build.yml` is read-only validation: no patch/generator, `git add`, `git commit` or `git push` step remains. Publishing is separated from validation. |
| CM-P1-07 Mutable GitHub Action tags | **RESOLVED** | Permanent workflows use immutable full Action commit SHAs (human-readable version tags remain comments only). |
| CM-P1-08 Automated test tree | **RESOLVED** | Broad JVM policy/parser/security coverage plus Android instrumentation now covers restore/migration, boot/restart, Shizuku state/recovery, process topology/death, exported-surface abuse and representative privileged commands. |
| CM-P1-09 Accessibility settings/scope | **RESOLVED** | Metadata points to `com.gree1d.reappzuku.ui.SettingsActivity`, service scope is locked to `TYPE_WINDOW_STATE_CHANGED`, and unnecessary view-tree reporting is absent. Policy run `34156391150` and external API-37 runtime run `34302578767` passed. |
| CM-P1-10 Exported privileged shortcut principal | **RESOLVED at source/test level** | `ShortcutEntryPolicy` and `ShortcutAuth` make authenticated vs confirmation-bound routes explicit; exported-principal drift is regression-tested. Permanent external API-37 attacker coverage is now integrated for protected service/broadcast boundaries. |
| CM-P1-11 Platform Auto Backup contract | **RESOLVED** | `allowBackup=false` plus legacy/cloud/device-transfer exclusions are locked by `PlatformBackupPolicyTest`; run `34155781163` passed. |
| CM-P1-12 Android 17 / API 37 compatibility | **RESOLVED for emulator target-37 evidence** | Target-37 source/runtime compatibility passed `34274940182` / `34276106536`; official-Shizuku API-37 mutation/rollback evidence passed `34316502181`. The permanent external attacker lane passed `34668594681` and final branch `34670073539`. Current Gradle 9.7.1 branch validation passed normal/API-37 runs `34668406587` / `34667821759`. Physical/OEM diversity remains external release evidence. |

## Remaining release-evidence gaps — not open P0/P1 source defects

- **Root backend:** repeat representative privileged command/recovery coverage through the root backend.
- **Physical/OEM diversity:** reboot/process-management, Accessibility, launcher/widget host, alarms/Doze and document-provider UI on representative real devices.
- **Stable release identity:** record final production signing identity, installed-release byte/signature verification and a tested rollback path.
- **Release UX:** continue broader runtime accessibility/i18n/error-recovery checks beyond deterministic source/policy gates.

---

# P2 / maintainability findings

### CM-P2-01 — High-complexity classes need stable seams

**Status: partially resolved / ongoing.** The strategy is extraction rather than rewrite. Stable seams now include:
- `PrivilegedShell`
- integrated `PackageStateSource` for BackgroundAppManager read-only process state
- `AutomationDesiredState`
- `AlarmScheduler`
- `Clock` / `ScheduleTime`
- central protection/background/parser policies
- `AppLaunchTriggerPolicy`
- `BackupCodec`

`PackageStateSource` integration commit `685d333f89692d13b7c0d8dd8514c3674eea6be1` replaced four duplicated `ps` parsing paths and passed full normal validation in run `34138482661`. `AppLaunchTriggerPolicy` commit `fed74f01a57cd8379f773293b695f7ecbef63fbe` similarly extracts app-launch eligibility/dedupe from the AccessibilityService and passed normal run `34153818522`. Remaining large UI/orchestration classes are maintainability work, not an unresolved privilege invariant.

### CM-P2-02 — Shell command construction should be typed

**Status: resolved for audited mutating product paths.** `PrivilegedShell` owns typed/validated package,
component and PID mutations and the strict repository audit returns no raw mutating-shell construction
outside that boundary. Run `34005682619` additionally executes representative real Shizuku command
families with rollback verification. Root-specific execution and intentionally destructive operations
remain release-diversity/security evidence, not a reason to reintroduce raw shell construction.

### CM-P2-03 — Smart Lifecycle / process protection parsing needs bounded contracts

**Status: substantially resolved at source/test level.** `ProcessDumpParser` isolates ActivityManager
`ProcessRecord`/`ServiceRecord`; `PackageTextMatcher` enforces token/package boundaries;
`SmartLifecycleProtectionPolicy` owns dump-derived protection decisions; and
`SmartLifecycleTextParser` isolates foreground/process text extraction. JVM fixtures cover AOSP/OEM-style
records, remote processes, CRLF, exact package boundaries and false-positive neighbors.

Real API-36 evidence covers the `ProcessRecord` path through official Shizuku (`34153570390`). The earlier Android-16 synthetic background-service harness was correctly removed after platform rejection; it is now superseded by the platform-allowed debug-target bound-service probe. Diagnostic API-37 run `35645713842` captured the real `ServiceRecord{… <component> c:<recentCallingPackage>}` output, and final run `35646519446` proves the production parser consumes that real system-generated record. Physical/OEM output diversity remains separate release evidence.
OEM/physical-device process-output diversity remains an external compatibility lane rather than a reason
to broaden parsers heuristically.

### CM-P2-04 — Fork-specific UI strings need locale parity

**Status: resolved for the current localized set.** Smart Lifecycle, App Behavior, shortcut-security and
accessibility strings are present in ES/RU/UK/ZH, while the UI gets blocker names from the central
`BackgroundWorkPolicy` instead of duplicating translation/state logic. Future locale expansion remains
ordinary i18n work.

### CM-P2-05 — Debug SQL bind args can expose app-state metadata to logcat

**Status: resolved and superseded by removal.** The original leak was first closed by redacting bind
contents (`0d55aab8` / `711f8195`, normal validation `34065691224`). Production SQL query debug
logging, `SqlQueryLogFormatter`, its formatter-only test and the obsolete `AppDebugManager` path were
then removed entirely in `e51873e38944e21726b96009ea23f2678fda6dfd`. Final product-head validation
passed standard `34907347300`, CodeQL `34907355609` and Android 17/API-37 `34907362534`.

---

# Lifecycle phase matrix

Every high-impact feature must be tested in all applicable phases:

| Phase | Mandatory scenarios |
|---|---|
| Install / upgrade | fresh install; update from upstream; update from previous project build; signature/channel mismatch |
| First run / permission | root absent; Shizuku absent; permission deny/grant; delayed binder/service |
| Steady operation | manual actions; Smart Lifecycle; AutoKill; presets; scheduler; UI refresh |
| Background maintenance | screen off/on; Doze; FGS; WorkManager retry; exact alarm denied |
| Process death | UI killed; service killed; Shizuku service dies; Android reclaims app |
| Reboot | boot locked/unlocked; alarms rebuilt; desired service state respected |
| Restore / migration | old backup; current backup; future backup; malformed backup; DB upgrade |
| Uninstall / reinstall | platform backup present/absent; stale Shizuku authorization; shortcut/widget cleanup |

# Fault / stimulus matrix

At minimum, each subsystem must consider:

1. **User/caller:** rapid toggles, repeated Back, conflicting features, malformed imported backup.
2. **Android/environment:** process death, Doze, reboot, permission revocation, exact-alarm denial.
3. **Privilege runtime:** Shizuku binder lost, service bind delayed, root command timeout.
4. **Storage:** corrupt SharedPreferences/JSON, DB migration gap, low storage.
5. **Automation/control:** preset + scheduler + Smart Lifecycle + AutoKill overlap.
6. **Adversarial:** explicit intents to exported entrypoints, tampered update metadata, untrusted backup.

# Evidence plan

## Unit / state-machine tests

1. `BackgroundWorkPolicyTest`
   - exhaustive truth table of AutoKill / Smart Lifecycle / Sleep / Preset / Scheduler
   - verify App Behavior toggles are forced off exactly when continuity is required.

2. `ShizukuReadinessStateMachineTest`
   - binder/permission/UserService permutations and service death/rebind.

3. `SmartLifecyclePolicyTest`
   - unmanaged/managed/protected/foreground/media/FGS/widget/VPN/device-policy decisions.

4. `BackupManagerTest`
   - round-trip; old/current/future version; malformed JSON; atomic failure; durable fork settings.

5. `RoomMigrationTest`
   - every supported historical schema to current.

6. `ServiceDesiredStateTest`
   - intentional disable never restarts service; unexpected death can recover when enabled.

7. `PresetBootRecoveryTest`
   - alarms and active-window state restored after reboot.

## Android / instrumentation probes

- first install + Shizuku permission
- permission denied then later granted
- Shizuku restarted while ReAppzuku is open
- process killed with automation enabled/disabled
- reboot with presets/scheduler/Smart Lifecycle
- exact-alarm permission revoked
- API 24, 31, 33, 35, 36 and Android 17/API 37 compatibility lane where practical
- at least one non-Pixel/OEM regression device for dumpsys/parser behavior

## Security / abuse probes

- explicit intent into exported shortcut activity
- backup with unexpected package identifiers / oversized arrays
- update metadata with wrong asset/package/signing provenance

## Release gate

A release candidate is only **PROVEN** when:
- no P0 surface remains RISK;
- all P1 findings have explicit owner/acceptance criteria;
- destructive DB fallback is absent;
- required migrations are non-destructive and tested;
- permission/process/reboot state machines have repeatable evidence;
- shell commands are bounded and validated;
- exported privileged boundaries are abuse-tested;
- backup format is round-trip/fault-injection tested;
- update provenance matches the installed fork identity;
- lint has zero errors and no CI step rewrites lint acceptance;
- immutable external Action pins and least-privilege job permissions are in place;
- release APK/AAB identity, signing provenance and rollback procedure are recorded.

### Phase 11 scheduler recovery evidence — 2026-10-10

- **Recovery model: partial.** PR #117 (`e08a8386`) adds an immutable, bounded pure transaction model and 19 JVM fault tests; standard `38018609834` and CodeQL `38018587965` passed. No durable Android store, live scheduler integration or privilege/device acceptance is claimed.
- **Failure result reporting: fixed at source + emulator regression scope.** PR #118 (`b7929498`) preserves the whitelist restoration marker when a privileged ADD fails and reports bucket/whitelist failures as unsuccessful scheduler outcomes. Six pure JVM and three source guards, standard `38019141214`, CodeQL `38019122766` and targeted API37 `38019144059` passed. The emulator fixture itself was non-privileged; **real Root/Shizuku failure injection and power-loss marker persistence remain open**.
- Existing scheduler/delayed retry, device/OEM diversity and real `TIME_SET` acceptance retain their prior risk status; neither PR is evidence of automatic deleted-schedule rollback.
### Phase 11 recovery journal verification — 2026-10-10

- PR #120 (`2ea5fd37`) adds a private synchronous SharedPreferences snapshot journal with a deterministic strict size/version/phase/owner/sequence codec and SHA-256 corruption detection. Unit + standard `38068216883` and CodeQL `38068207851` passed. Android 17/API37 `38068222437` proved data survived a **real same-app-UID SIGKILL, changed PID and fresh instrumentation process**, and passed external separate-UID abuse and launcher checks. API24 full `38068321207` passed pre-existing minSdk runtime/upgrade/backup/Worker checks (not a journal-specific process-death probe).
- This closes **journal read/write and process-reopen evidence**, **not** the full restrictions recovery surface. There are no live scheduler call sites, capture/restoration of platform state, Root/Shizuku command failures, worker retries or flash/power-loss proof. Cross-instance poison after a false SharedPreferences commit must be hardened before binding the adapter to privileged operations. Keep scheduler/recovery at RISK/PARTIAL rather than PROVEN.

