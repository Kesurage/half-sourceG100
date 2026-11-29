# Field diagnosis v0.7.7 — the letterbox and the rotation, closed by manifest parity

## What finally arrived

The Nov 29 log bundle (`srceng.zip`) was the first fully readable capture
(earlier bundles were truncated in transit every time). It contains the
v0.7.6 field session of 17:28:22 (`metastasis` launch) plus the 12:56
session, and it settles the mechanism.

## What the 17:28 session proves

Timeline (logcat-1795951702282 + engine.log + watchdog.txt):

| Time | Event |
|---|---|
| 17:28:17.5 | process up; watchdog/crash-guard armed |
| 17:28:20.2 | launcher UI laid out **portrait** (winConfig 680x1549, `fromMultiWindow: true`) |
| 17:28:22.0 | autoexec safe-mode cfg written; fonts extracted |
| 17:28:22.26 | `engine launch: game=metastasis argv=-console -condebug -novid` |
| 17:28:23.0 | engine thread up; **GLES 3.2 context created on the Mali-G57 MC2** (`GL_RENDERER` queried OK, full extension list) |
| 17:28:23.5–32 | all 17 engine modules + client/server/GameUI/ServerBrowser load; VGUI fonts load; audio stream opens OK |
| T+15s (watchdog dump #1) | **696 `BLASTBufferQueue NO_BUFFER_AVAILABLE`** — zero buffers ever queued to the visible surface; `SDLThread` RUNNABLE, alive |
| T+45s (watchdog dump #2) | **794 vsyncs, still zero buffers**; engine meanwhile processed menu input (buttonrollover/buttonclickrelease sound attempts at 60–73s), fonts painted, `Host_WriteConfiguration` wrote cfg |
| (console.log tail) | a previous session even loaded a map fully — `SV_ActivateServer: setting tickrate to 66.7`, `Redownloading all lightmaps` — with the surface starving the whole time |

Two facts, together, are the diagnosis:

1. **Zero EGL errors.** Not one `EGL_BAD_SURFACE`, not one failed swap.
   The engine's `eglSwapBuffers` calls SUCCEED — into an EGL surface
   that is not the visible window's surface.
2. **The engine never stalled.** Menu logic, input handling, config
   writes, map loads — all fine for 70+ seconds.

So this was never a loading failure, never a GL/driver failure, never a
mod-DLL problem: **a live engine painting into a detached surface.**
Everything the user reported — "can't load or render anything, not even
the VGUI main menu" — is exactly what a detached surface looks like from
the outside: the menu IS running (it even plays hover sounds), it just
never reaches the screen.

## Why every previous fix failed

| Version | Approach | Why it could not work |
|---|---|---|
| v0.6.4–v0.6.6 | launcher-side surface gates, retries, watchdog restarts | the engine rebinds fine; the surface it binds is simply not the visible one — restarting reproduces the same binding sequence |
| v0.7.0–v0.7.3 | self-built engine + present-path self-heal | swaps never FAIL — there is nothing to heal; the heal targets the wrong branch (rolled back for build nondeterminism anyway) |
| v0.7.2 | targetSdk 34→24 (BLAST avoidance) | necessary but not sufficient — the legacy path still re-parents the window for aspect-ratio compat |
| v0.7.3 | pre-rotation sleep + deferred init | changed WHEN the engine binds, not WHICH surface survives; the letterbox relayout still replaces the surface after binding |
| v0.7.4–v0.7.6 | pinned binaries + stock shell + witness | proved the shell and binaries are not the variable — the manifest is |

## The two deltas against the working original, closed in v0.7.7

The original srceng-android app (nillerusr `android-fixes`), which runs
the same engine binaries fine on this exact phone, declares in its
manifest:

```xml
<meta-data android:name="android.max_aspect" android:value="9999.0" />
<meta-data android:name="android.allow_multiple_resumed_activities" android:value="true" />
```

We declared neither.

1. **`max_aspect` (the letterbox).** Our engine activity is
   `sensorLandscape`, targetSdk 24, on a 680x1549 (≈2.28:1) panel. A
   fixed-orientation activity with no `max_aspect` and a legacy
   targetSdk gets **aspect-ratio compatibility treatment** on Android
   14: the system letterboxes the activity's window (≈1.86:1 cap for
   this targetSdk) — a window re-parent/relayout that replaces the
   SurfaceView surface under SDL 2.0.17 while the engine is binding EGL
   to it. The pre-letterbox surface stays a valid swap target (zero EGL
   errors!) and receives nothing ever again (NO_BUFFER flood on the
   visible surface). The original app's `max_aspect 9999.0` disables
   the letterbox — that is precisely why that line exists upstream.
2. **`allow_multiple_resumed_activities`.** Transsion's framework logs
   our windows as `fromMultiWindow: true`; multi-resume parity keeps the
   focus/surface handoff to the engine activity on the OEM path the
   original exercises.

And one structural change of ours:

3. **Launcher home is now `sensorLandscape`.** The portrait launcher
   forced a portrait→landscape task rotation at every engine start
   (~100ms after the engine activity's creation — the v0.7.3 "rotation
   race"). v0.7.3 tried to win that race (pre-rotation +
   `Thread.sleep(350)` on the UI thread — removed); v0.7.7 removes the
   race: the task is landscape from app-open, so the engine activity is
   created directly in its final orientation and no rotation relayout
   ever occurs. This is stronger than the original, which merely
   survives the rotation.

Kept as belt-and-braces: the v0.7.3 deferred-init gate (no-op now —
configuration is already landscape at `onCreate`), observer-only
watchdog, witness post-mortems, low-memory safe mode.

## Acknowledgment of the process failure

v0.7.5 and v0.7.6 were committed to `main` but never tagged, so the
release workflow never ran and the user was left installing an APK that
never shipped through the pipeline. v0.7.7 carries their content and
this document records that the release step is part of the definition
of done from here on.

## What to test (in order)

1. Launcher opens **landscape** (if it opens portrait, the new manifest
   did not install — reinstall).
2. Half-Life 2: the VGUI main menu must appear. This is the exact
   moment every previous release failed.
3. Lost Coast, then Minerva (`metastasis`) from the TC tab.
4. Still black? Diagnostics → share logs. The watchdog dump will again
   carry the vsync-starve count; the new decisive lines will be the
   launcher orientation and the presence (or absence) of the letterbox
   in `config_debug` / window bounds.
