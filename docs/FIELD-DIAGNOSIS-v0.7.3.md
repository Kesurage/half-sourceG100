# Field diagnosis v0.7.3 — the launch rotation race (and two disproven theories on the record)

## Straight talk first

v0.7.2 did not fix your black screen, and the reason is that my v0.7.2
diagnosis was wrong. I owe you the honest chain:

- **v0.7.1 theory** (engine-side present-path recovery needed): disproven by
  your 20:24 log — swaps were *succeeding* with zero EGL errors; nothing to
  recover.
- **v0.7.2 theory** (targetSdk 34 forces the BLAST surface replacement;
  targetSdk 24 avoids it): disproven by your 22:17 log — identical failure
  at targetSdk 24.

What I did between your two reports is a full teardown comparison against
the **original srceng-android app that works on your exact phone**: Java
glue decompiled from its APK and diffed method-by-method, every engine
`.so` checksum-compared, manifest compared attribute-by-attribute, and all
six of your log bundles re-read line by line.

## What the evidence actually shows

Every dead session since v0.5.0 shares one timeline (your Nov 28 19:04 log
is the clearest):

| Time | Event |
|---|---|
| 19:04:21.496 | app starts, task in **portrait** (launcher UI) |
| 19:04:26.467 | you tap Play — engine launch begins |
| 19:04:26.526 | SDLActivity `onCreate` (task **still portrait**) |
| 19:04:26.545 | engine env setup (`initNatives`) |
| **19:04:26.560** | **ROTATION_90 config lands** — the task rotates to landscape *after* the engine activity exists |
| 19:04:26.613 | engine main starts (`GetTotalMemory`) |
| 19:04:26.623 | last successful buffer for the window |
| 19:04:36 → | engine fully loads… into a surface Android replaced at 26.560 |
| T+15s / T+45s | 443–505 `NO_BUFFER_AVAILABLE` on SurfaceView queue **#2**; recovery restarts burn out; permanent black screen |

The launcher UI is portrait; the engine activity is `sensorLandscape`.
Every single launch therefore forces a **portrait→landscape rotation of the
task ~100 ms after the engine activity was created** — precisely while the
engine is initializing. On Android 12+ a rotation relayout *replaces* the
SurfaceView's surface (that's your queue `#1` → `#2`), and a Source engine
only rebinds EGL inside its event pump, which does not run during mod/map
init. The engine keeps "successfully" presenting into the detached window.

Byte-level proof that this is our app's timing, not its components:

- v0.6.0–v0.6.6 shipped **byte-identical engine `.so`s** to the working
  original app and still black-screened.
- Our Java glue is functionally identical to the working app's (the diff is
  only our watchdog/recovery additions).
- The working original app goes through the *same* rotation — it just wins
  the timing lottery on this device (its init lands differently relative to
  the rotation). That is why "the same engine works in the other app".

## The v0.7.3 fix — never let the race start

Two gates, belt and braces:

1. **`EngineHost.launch()`** now pre-rotates the task to landscape
   (`setRequestedOrientation(sensorLandscape)` + one frame of settle)
   *before* `startActivity(SDLActivity)` — so the engine activity is
   created directly in its final orientation and the mid-init rotation
   simply never happens.
2. **`SDLActivity.onCreate()`** defers `init()` (and thus `setContentView`
   + the entire engine path) until the activity's configuration actually
   reports landscape — un-deferred by `onConfigurationChanged` (the
   manifest already handles rotation in-place via `configChanges`), with a
   200 ms poll fallback, 10 s cap (then it starts anyway; the
   watchdog/recovery layers stay armed as the last resort).

Plus field observability, because your logs could never show which surface
the engine bound to (logcatd drops VERBOSE lines under the engine's load —
`surfaceCreated`/`surfaceChanged` never appeared in *any* capture, while
the engine provably started):

- `surfaceCreated` / `surfaceDestroyed` / `surfaceChanged` now log at
  **`Log.i` with pixel sizes**, and the skip/ready decisions log too. The
  next log bundle will literally show
  `hsg100 surface READY 1549x680 - engine may start` *after*
  `hsg100: rotation settled to landscape - un-deferring init`.
- `resumeRetry()` is now **observer-only**. The v0.6.6 version forced
  `RESUMED` re-runs every second — during the settle window that could
  race the state machine against the dying pre-rotation surface. With the
  race gone, the stock SDL state machine is sufficient.

Everything else stays: v0.7.0/v0.7.1 engine hardening (load-path SDL pump,
present self-heal, SP cheat-cvar silence — confirmed working in your own
logs), watchdog, recovery budget.

## What to test

1. Install `HalfSourceG100-Engine-0.7.3.apk` (installs over 0.7.x).
2. Launch Lost Coast. Expected: launcher rotates, then the menu renders.
3. If it still fails, grab the diagnostics — this time the log will show
   the exact surface-generation sequence (the `hsg100 surface…` lines), so
   the next diagnosis will not need to guess. That was the missing
   evidence in all six bundles so far.

## Why the earlier fixes didn't work (for the record)

| Version | Theory | Field result |
|---|---|---|
| v0.6.4–0.6.6 | launcher-side gates/retries/restarts | engine alive, still zero frames |
| v0.7.0 | self-built engine + swap self-heal | swaps succeed into a detached window — nothing to heal |
| v0.7.1 | deterministic present recovery + console fixes | engine fixes verified working; renderer unchanged |
| v0.7.2 | targetSdk 24 (BLAST avoidance) | identical failure — theory disproven |
| **v0.7.3** | **remove the rotation race itself** | **this is the first fix that changes the causal event** |
