# v0.8.2 — background map crashes the material system; the proven config returns

## The v0.8.1 field bundle (2026-11-30 12:27-12:28)

Three native deaths in 34 seconds, all captured with tombstone data:

| time | pid | game | phase | evidence |
|---|---|---|---|---|
| 12:27:49 | 28139 | metastasis | engine teardown after a completed session | SIGABRT tombstone: frames in `libmaterialsystem.so` + `[anon:scudo:secondary]` + `libengine.so`, SDLThread waiting, reaper armed |
| 12:28:05 | 29089 | metastasis | ~15 s into the background01 load | last SRCENG lines: `***need to set $abovewater for material nature/water_minerva_beneath` (x4) then `sk_headcrab_fast_melee_dmg`; SIGSEGV at 357 MB PSS |
| 12:28:23 | 29090 | lostcoast | ~14 s into the background01 load | last SRCENG lines: `***need to set $abovewater for material lostcoast/nature/water_ati_*` (dozens); SIGSEGV at 300 MB PSS |

Diagnosis: the background map load walks the game data's WATER materials,
which are malformed (missing `$abovewater`) in BOTH the Minerva: Metastasis
install and the Lost Coast install, and this engine's togles/GLES material
system crashes in `libmaterialsystem.so` (scudo abort/segv) while building
them. Same subsystem aborts during engine teardown (`nativeQuit`) after a
completed session. These are engine-side bugs on top of malformed material
definitions in the game data — unreachable from launcher-side Java.

## What the exit records add

- 11:52:18 (pid 16330, the v0.8.0 headless-menu session): "user stop/swipe,
  status=0" — STABLE, the user swiped it.
- 09:12:13 (pid 3982, the v0.7.9 session whose screenshot showed the menu
  visible behind the console): "user stop/swipe, status=0" — STABLE.

So across every session on record: background map OFF = never crashed;
background map ON = crash today (and the water materials are the trigger).
The single config that is both stable AND shows the menu: **-console ON +
-nobackgroundlevel** (v0.7.9 09:11: menu interactive at 11.8 s, visible
behind the console panel, zero frames lost because the console panel
invalidates the vgui surface every frame).

## v0.8.2 change

- Default argv: `-console -condebug -novid -nobackgroundlevel` — the
  09:11 proven config, now chosen deliberately. The -console strip from
  v0.8.0 is gone; -console is appended when missing instead.
- Background map OFF by default (the crash path). Settings "fast menu"
  defaults checked; unchecking restores the cinematic background for game
  data with intact water materials.
- First-load dialog rewritten to set expectations honestly: black screen
  10-30 s, then the menu with the translucent diagnostic panel on top
  (harmless missing-sound lines), menu live under/around it, panel hides
  itself when a map starts, launcher auto-restarts after quitting.
- One-run-per-process reaper: unchanged.

## Engine-side follow-ups (out of launcher scope)

1. Water materials with missing `$abovewater` crash `libmaterialsystem.so`
   during background01 load (both game installs' copies are malformed).
   Fix candidates: repair/replace the water .vmt files in the game data,
   or patch the engine's WaterShader path. Needs the engine source.
2. `nativeQuit` teardown aborts in the same subsystem after a session.
   Mitigated in practice: the abort kills the process, so the next launch
   is a fresh one — the double-launch GL crash stays impossible either way.
