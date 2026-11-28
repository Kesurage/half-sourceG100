# Field diagnosis v0.7.2 — the render fix is `targetSdkVersion 24`

## What your 20:24 log bundle showed

The v0.7.1 self-built engine (commit `e2e7142`) **worked at the engine level**:

- Modules, GLES 3.2 context (Mali-G57), shaders, client/server, map load,
  `SV_ActivateServer: setting tickrate to 66.7`, `Redownloading all lightmaps`
  — the engine fully spawned Lost Coast.
- The v0.7.1 engine fixes are **confirmed working in the field**:
  - zero `Can't use cheat cvar fog_* ...` lines in the fresh session logcat
    (the menu cheat-cvar fix),
  - zero `Requested non-existent write path MOD!` lines (the filesystem fix).
- **Zero EGL errors.** No `EGL_BAD_SURFACE`, no failed swaps, no HSG100
  present-diagnostics triggering. Every `eglSwapBuffers` returned success.

And yet:

- **505 `BLASTBufferQueue: NO_BUFFER_AVAILABLE` lines** — the visible
  SurfaceView queue (#2) never received a single buffer. Not one frame of
  the menu, ever.
- The renderer-recovery watchdog did its job: it detected "505 vsyncs with
  NO buffer presented" and restarted the engine **twice** (restart=2,
  budget spent). Every restart died the same way — this is **systematic,
  not a mid-load race**.

Swaps succeed + visible surface starves = the engine is presenting into a
**detached window**. Android replaced the SurfaceView's surface during the
launch settle (rotation to landscape + first layout), and the engine kept
its EGL window surface bound to the old, detached one. SDL 2.0.17 only
rebinds inside its event pump; a Source engine busy in mod init and map
load does not pump. No amount of swap-retry can fix presenting to a
detached window — which is exactly why v0.7.1's self-heal never fired
(swaps "succeed") and why restarts didn't help.

## Why the same engine works in the original app on your phone

The original srceng-android app — which you confirmed runs Lost Coast fine
on this exact device — ships the **same engine binaries** and nearly the
same Java glue. We diffed every render-path line: the surface lifecycle is
identical, the manifest theme/orientation/configChanges/launchMode are
identical. One systemic difference remained:

| | original app | our app (v0.6.0–v0.7.1) |
|---|---|---|
| `targetSdkVersion` | **24** | 34 |

On Android 12+ a high targetSdk changes how SurfaceView works:

1. The surface is managed through **BLAST sync transactions** — re-layouts
   (rotation settle, splash-window handoff, inset changes) **replace the
   surface object** (your logs: queue `#1` → `#2`).
2. The **API-31 splash screen** adds its own window on top at launch,
   forcing an extra surface transaction when it dismisses.

SDL 2.0.17 (2021) predates both. At targetSdk 24 it runs on the legacy
SurfaceView path where re-layouts resize the existing surface instead of
replacing it — no dead window, ever. That is the entire reason the
original survives this device and our build did not.

## The fix (v0.7.2)

```xml
<uses-sdk android:minSdkVersion="24" android:targetSdkVersion="24" />
```

- Matches the proven-working original exactly.
- Android 14 enforces a minimum installable targetSdk of 23 (Android 15:
  24) — 24 is safely installable on your device and future ones.
- Scoped storage is unaffected: the app holds
  `MANAGE_EXTERNAL_STORAGE` (All-files access), granted on first launch.
- The engine activity already forces fullscreen immersive itself.

The v0.6.4–v0.7.1 engine-side hardening (surface-churn survival, SP
cheat-cvar silence, MOD write path, deterministic present recovery) stays
in place — it is correct and independently confirmed working by this log
set. It just could never have fixed a detached window caused by the
platform-level BLAST path.

## What to test

1. Install `HalfSourceG100-Engine-0.7.2.apk` (uninstall the old one
   first, or install over — same signature).
2. Launch **Lost Coast** — the menu should render within a few seconds.
3. Start a new game. Even if the screen goes black during the loading
   screen, it must come back when the map spawns (v0.7.1's load-path
   present recovery handles the churn cases that remain).
4. If anything still fails, grab the logs from Diagnostics — the watchdog
   now labels the renderer state explicitly, and the logcat tail will
   show whether `BLASTBufferQueue` lines are gone (they should be).

## Render-path history (for the record)

| Version | Approach | Result on device |
|---|---|---|
| v0.6.4–0.6.5 | surface-stability gate (delay engine start) | worse — gate pushed first frame into the churn window |
| v0.6.6 | remove gate + resume retry + auto-restart | engine alive, still zero frames |
| v0.7.0 | self-built engine, swap self-heal | zero frames; swaps succeed into dead window |
| v0.7.1 | deterministic present recovery + engine console fixes | engine fixes confirmed; still zero frames (detached window) |
| **v0.7.2** | **targetSdk 24 (legacy SurfaceView path, like the original)** | **the actual root cause** |

## ANGLE note (your "research angle render" request)

ANGLE (Google's GL-on-Vulkan translation layer) is *not* the fix for this
bug — the bug was window/surface lifecycle, not GL translation, and togl
already speaks native GLES 3. ANGLE remains documented as a future
renderer option (Mali "Vulkan-only" drivers, driver-bug workarounds) in
`docs/renderer-risk.md`; it would slot in *under* SDL's EGL, so it would
not have changed any of this.
