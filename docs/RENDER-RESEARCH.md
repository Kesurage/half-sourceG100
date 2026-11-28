# Renderer research: ToGL vs ANGLE on Android (v0.7.1)

This note answers the standing question *"should we switch the renderer / use
ANGLE?"* with what the Nov 28 2026 field logs actually showed, plus a grounded
look at the options. Short version first.

## TL;DR

1. **The black screen / "no renders" was never a GL or driver problem.**
   The Nov 28 logs prove the GL stack worked end-to-end: a GLES 3.2 context
   was created on the Mali-G57 MC2, all 17 engine modules loaded, the HL2 map
   loaded, the server activated (tickrate 66.7), lightmaps were being
   uploaded. What never happened was **presenting**: 443 vsyncs with zero
   buffers queued to the visible surface. The EGL *window surface* was
   replaced under the engine (Android activity relayout) while the engine was
   not pumping SDL events; SDL 2.0.17 only re-binds the GL context to the new
   surface inside its event pump, so every `eglSwapBuffers` after the churn
   failed silently — a live engine painting into a dead surface.
   **v0.7.1 fixes this in the present path itself** (see below), independent
   of which GLES driver is underneath.
2. **ANGLE would not have fixed it.** ANGLE replaces the *driver under EGL*
   (GLES calls translated to Vulkan); it does not change the EGL surface
   lifecycle that actually broke. Same churn, same black screen.
3. ANGLE is still worth keeping in the toolbox — for *driver* bugs. When and
   how is below.

## What the engine actually renders through today

```
HL2 game code (DX9-era shaders, client.dll/server.dll compiled natively
    as libclient.so / libserver.so - already a full native translation,
    no Windows DLL emulation anywhere)
        │
        ▼
materialsystem / shaderapidx9  (DX9-style interface, stdshader_dx9.so)
        │
        ▼
ToGL  (Valve's D3D9→GL translation layer, built here in its GLES mode
    "togles": github.com/valvesoftware/togl — the layer Valve shipped for
    Dota 2 / SteamOS, emitting OpenGL ES 3 instead of desktop GL)
        │
        ▼
EGL + GLES 3.2 native driver (ARM Mali r32p1 on the Hot 50's Helio G100)
```

So the "translation code base" already exists twice over: the game code is
natively recompiled, and the DX9-level material system is translated to GLES
by ToGL. The renderer is NOT "copied" — it is the same open-source pipeline
Valve used for the Linux ports, adapted to Android (SDL2 backend).

## What ANGLE is and when it would help

ANGLE (google/angle, mirrored from chromium.googlesource.com) is a conformant
OpenGL ES implementation that **translates GLES calls to Vulkan** (also to
desktop GL / D3D11 on other platforms).

It would help us if — and only if — the *device driver* were the problem:

- a Mali GLES driver bug (shader miscompile, wrong output, driver crash)
  that does not reproduce under ANGLE's Vulkan backend;
- a future device/Android release where the vendor GLES driver regresses
  (Google's own roadmap moves the platform toward Vulkan-first, with GLES
  increasingly served by ANGLE — see "The Android ANGLE on Vulkan roadmap",
  Android 15 features page).

It does **not** help with:

- EGL surface lifecycle (our actual bug — window/surface/context binding);
- presentation timing, vsync, or the SurfaceView buffer flow;
- performance on low-end Mali (GLES→Vulkan translation adds overhead; the
  Mali-G57 MC2 has a native GLES 3.2 driver that ToGL already targets
  directly).

## How ANGLE could be integrated on Android (if ever needed)

- **User opt-in (zero code):** Android 14+ ships ANGLE as a system component;
  the user enables it per-app in Developer Options ("Experimental: Enable
  ANGLE" / "ANGLE driver selection"). This is the supported path and the one
  Google documents for testing. Our APK needs nothing for this.
- **Bundled ANGLE (heavy):** build ANGLE's `libEGL`/`libGLESv2` for arm64 and
  load them ahead of the system ones. Problems: SDL 2.0.17's Android video
  backend hardcodes the system EGL (no `SDL_HINT_OPENGL_ES_DRIVER` support on
  Android the way desktop has it), APK size grows by several MB, and we own
  every driver quirk ourselves. Only worth it for a proven Mali bug.

Recommendation for now: **stay on native GLES via ToGL (togles)**, and treat
per-app ANGLE in developer options as the built-in escape hatch. Revisit only
if a field log shows a genuine driver-level GL failure (not an EGL lifecycle
one — v0.7.1's `HSG100 present:` diagnostics line will tell the difference
explicitly).

## The actual v0.7.1 renderer fix (for the record)

In `CSDLMgr::ShowPixels` (engine patch 0003), every present on Android now:

1. asks SDL for the window's current EGL surface
   (`SDL_GetWindowWMInfo`) — if it is `EGL_NO_SURFACE` (recreation still in
   flight after churn), it skips the swap and pumps SDL so the surface
   machinery can advance on the GL thread;
2. presents; if the present failed, runs the full re-bind cycle —
   `SDL_GL_MakeCurrent(window, NULL)` then `SDL_GL_MakeCurrent(window, ctx)`,
   the same cycle SDL itself performs on every pause/resume — and presents
   again;
3. logs a rate-limited `HSG100 present: N swap failure(s), M recovered by
   rebind, K skipped (no EGL surface yet)` line, so the next log bundle
   shows exactly what happened instead of 443 lines of
   `NO_BUFFER_AVAILABLE`.

Combined with 0002 (pumping SDL while the engine paints loading screens
during synchronous map loads), every known way for the engine to end up
painting into a dead surface is now covered deterministically, on the thread
that owns the GL context.

Sources: github.com/google/angle (project description, GLES 2.0/3.0/3.1 →
Vulkan translation), developer.android.com/about/versions/15/features
("Experimental: Enable ANGLE", ANGLE-on-Vulkan roadmap), github.com/valvesoftware/togl
(ToGL D3D9→GL translation layer), wiki.libsdl.org/SDL2/SDL_HINT_OPENGL_ES_DRIVER
(desktop-only driver selection hint).
