# v0.7.9 — the black screen was never broken: forensics and the fast menu

## The finding

Every analyzable "dead renderer" session tells the same story, and the
2026-11-29 logs finally made it legible:

**The healthy session (17:28, metastasis, pid 5370):**
- `[9.2 s]` the fog_* cheat-cvar block — the last console output of a
  normal boot (config.cfg exec, autoexec, GameUI init)
- `[9.2 → 34.5 s]` **25 seconds of total silence.** This is
  `startupmenu` → `map_background background01`: the engine loads a
  full BSP behind the menu, with no console output and no frames.
- `[34.5 s]` first glyph line — the menu paints
- `[60–73 s]` button-rollover sounds — the user was tapping a visible,
  interactive menu
- `[81 s]` user swipes the app away (pss 339 MB, healthy)

**Every dead session (22:44 lostcoast pid 14346; 22:45 metastasis pid
14939; 19:07 pid 28834; 19:08 pid 29356):**
- identical boot, identical fog-cvar last line at ~[10 s]
- the user swipes the app away **15–20 s in** — inside the silent
  window, before the menu ever painted
- the watchdog's `NO_BUFFER_AVAILABLE` counts were real but were
  counting a *legitimately not-yet-first-frame* surface

The engine was never dead. The "dead renderer signature" was the
engine's normal, silent, 25-second background-map load.

## The fix — the engine's own switch

`engine/cl_main.cpp`, `CL_ShouldLoadBackgroundLevel()`:

```cpp
if ( developer.GetInt() ||
     CommandLine()->CheckParm("-console") ||
     CommandLine()->CheckParm("-dev") ||
     CommandLine()->CheckParm("-nobackgroundlevel") )
    return false;
```

(Checked in that order — our `-console` means the background map is
ALREADY skipped in stock form... which is why the stock app's menu
appears fast for players who pass -console. Our launcher passes
`-console -condebug` too, but condebug + the config exec still leaves
the silent window while GameUI builds the menu; -nobackgroundlevel
makes the intent explicit and immune to arg edits.)

v0.7.9 appends **`-nobackgroundlevel`** to the engine argv (Settings →
"Fast menu", on by default). The menu paints over the static console
background image in seconds.

## The second fix — expectations

A one-time dialog before the first launch: "the screen will go BLACK
for a while — do not swipe the app away." Field evidence: the user
killed every session 15–20 s in. The first launch of a game also pays
one-time shader/model caches on top of the fixed init, so even with the
fast menu the first run can take 30–60 s of black.

## Font notes (no action)

- `Couldn't find custom font file 'resource/GorDIN-*.ttf'` — Minerva
  Metastasis's own UI font, missing from the user's TC copy. Cosmetic;
  VGUI falls back to DejaVu Sans (extracted to filesDir since v0.5.1).
- `m_face->glyph->bitmap.width is 0 for ch:32` — the space glyph in
  DejaVu Sans; ch:32 IS the space character. Harmless freetype noise.
- The pinned engine VPK ships HALFLIFE2.ttf / HL2EP2.ttf (HL2's title
  font) — already covered.

## What this does NOT explain

The 22:44:37 SIGSEGV (pid 13327) at GL context creation ("SDL video
target is 'Android'" was its last line) — a one-off crash at
eglCreateContext time, 4 s into launch, before the menu. If it recurs,
the post-mortem logcat + exitinfo tombstone will capture it; that would
be a separate defect (Mali driver / Transsion SurfaceFactory interplay),
not the black-screen saga.
