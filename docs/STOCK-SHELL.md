# v0.7.8 — the stock shell (parity by construction)

## What this release is

v0.7.8 removes every non-stock line from the engine path. The engine
activity (`SDLActivity`), its auxiliary classes, the launch flow, and the
window geometry are now the **stock nillerusr srceng-android shell**,
compiled from the upstream `android-fixes` branch source, with exactly two
deviations (both off the render path, both required to run at all):

1. `R` import renamed to our package (resources must resolve against our
   own `R` — this is a compile-time identity, not behavior).
2. An API-30 permission branch in `onCreate`/`onRequestPermissionsResult`:
   on Android 11+ storage is `MANAGE_EXTERNAL_STORAGE` (granted by the
   launcher preflight, not requestable from the engine activity), and a
   denied optional mic must never block the game. The stock dual-runtime-
   permission flow is kept for API 23–29.

Everything else — the v0.6.4 surface-stability gate, the v0.6.6
`resumeRetry`/`requestRendererRecovery` machinery, the v0.7.3 deferred
init / orientation poll, the watchdog re-arm inside `init()`, the
surface-lifecycle log lines — is gone.

## Why: the evidence that forced this

Three facts, all verified this round:

**1. The engine binaries are provably not the problem.** Every `.so` in
our v0.7.7 APK is byte-identical (`cmp`, all 27 libraries) to the pinned
`srceng-engine-v1.17.0025.apk` — the exact artifact generation the
original working app on the field device runs. Same SDL 2.0.17
(`e426bb80`), same engine commit string, same assets.

**2. The rotation-race theory is dead.** v0.7.7 landscape-locked the
launcher so the engine activity is created with **zero rotation**: the
field log shows exactly one `surfaceCreated` → `surfaceChanged 1549x680`
→ `surface READY`, no churn, no re-layout storm — and the engine still
never presented a frame (569 `NO_BUFFER_AVAILABLE` at T+15s, 1008 total
by the time the user killed it, zero EGL errors). A theory that predicts
"no rotation → no death" is disproven by that session.

**3. The working APK's dex contains none of our custom code.** Decompiled
the pinned working APK's `classes.dex`: its `SDLActivity` has the stock
method set only — no deferral, no retry loops, no watchdog hooks; its
`onCreate` is the stock `applyPermissions` → `checkSelfPermission` →
`init()` sequence. Meanwhile our v0.7.5 "stockshell" commit message
claimed verbatim stock shipping, but the tree we actually released
through v0.7.7 still carried ~500 lines of custom `SDLActivity` code. A
genuinely stock shell has never shipped until now.

The 2026-11-29 12:56 session — the only one that ever reached a healthy
map load — ran the **stock-like** flow (portrait launcher → rotation at
engine start → engine binds the post-rotation surface). Every session
since v0.7.3 ran one of my modified flows. The remaining variable is the
shell itself; this release eliminates it.

## What changed

| Area | v0.7.7 | v0.7.8 |
|---|---|---|
| `SDLActivity` | ~500 lines of custom gates/retries/hooks | stock verbatim (+2 deviations) |
| `SDL.java`, `SDLAudioManager`, `SDLControllerManager`, `DirchActivity`, `LauncherActivity` | custom | stock verbatim (R-rename only) |
| `ValveActivity2` | custom | stock + null-guards in `findGameinfo` (NPE fix, off render path) |
| `ExtractAssets` | custom | stock + `extractFonts()` (the v0.5.1 invisible-menu fix) |
| Launcher orientation | landscape-locked | unspecified (portrait, like stock) |
| Engine launch | v0.7.3 pre-rotation hack removed in v0.7.7 | plain `startActivity` (stock) |
| `autoexec.cfg` | auto-written low-memory profile | never written (stock behavior; `cl_forcepreload` doesn't exist in this engine anyway) |
| Watchdog | armed from `SDLActivity.init()` too | armed from `EngineHost` only, pure observer |
| `stubs/SDLActivity` | mirrors hsg100 API | empty (launcher never touches engine internals) |
| Manifest | v0.7.7 landscape locks | stock geometry; kept `max_aspect`/`allow_multiple_resumed_activities` parity entries |

Kept from earlier releases (verified stock-parity or additive-only):
`targetSdk 24` (matches the working APK), the manifest parity meta-data,
font extraction, null-safe `gameinfo` scanning, the diagnostics pipeline
(watchdog observer, exit witness, post-mortem logcat) — none of it
touches the render path.

## If the screen is still black after this

Then the shell was never the variable, and the remaining deltas versus
the working app are enumerable: our launcher activity preceding the
engine activity in the same task (stock's launcher is also an activity in
the same task — not it), `Hsg100App` application class, our theme, and
the signature/`debuggable` difference. The next diagnostic step is on
the device, not in this repo: install the pinned working APK
(`engine-pack` release) alongside, run the same game content, and
capture one session from each. The exit-witness + watchdog bundle will
show the divergence point within the first 15 seconds.

## Reproducing the verification

```sh
# byte-compare engine libs ours vs pinned
unzip -q HalfSourceG100-Engine-0.7.7.apk 'lib/arm64-v8a/*' -d ours
unzip -q srceng-engine-v1.17.0025.apk  'lib/arm64-v8a/*' -d pinned
for f in pinned/lib/arm64-v8a/*.so; do cmp "$f" "ours/lib/arm64-v8a/$(basename $f)"; done

# stock-method check on the shipped dex
$BT/dexdump -d classes.dex | grep -E "maybeInit|resumeRetry|requestRendererRecovery|isEngineRunning"
# (must print nothing)
```
