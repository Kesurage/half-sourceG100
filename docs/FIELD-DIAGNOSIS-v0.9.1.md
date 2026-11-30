# v0.9.1 — the engine fix held; the menu gets its sounds back

## The 2026-11-30 15:25 session (v0.9.0, commit 0a63d2e CI build)

The first field session on the hardened engine. Engine header says it all:

```
Engine(arch:aarch64 commit:0a63d2e) ... Debian Clang 16.0.6
```

— our CI-built engine, not the stock pack. And the session itself:

| v0.8.2 symptom | v0.9.0 result |
|---|---|
| map-load SIGSEGV (VPK walk) | **gone — no crash at all** |
| `Requested non-existent write path MOD!` x30 | **gone** (patch 0003's mod_write mount) |
| menu interactive | yes — rollover/click attempts at [12.4]-[19.6 s] |
| `FORTIFY abort` | none in the record |

The engine-side work is DONE. What the user saw instead:

```
[12.4302] Failed to load sound "UI/buttonrollover.wav", file probably missing from disk/repository
[12.4381] Failed to load sound "UI/buttonclickrelease.wav", file probably missing from disk/repository
   (x4 rollover + x4 release in 8 seconds of menu use)
```

Plus the v0.8.2-era `-console` overlay still covering the menu with a
translucent panel of red "failed to load sound" lines — which is exactly
what the user means by "no sound ui or whatever": a silent menu that ALSO
looks broken, showing error text about the very sounds it fails to play.

## Why the sounds are missing

Cross-checked every search path in the generated gameinfo.txt (both the
metastasis and lostcoast installs) — no `sound/UI/` directory exists
anywhere in the user's game data, and no VPK on any mount carries HL2's
menu sounds (hl2_sound_misc_dir.vpk is not present in these minimal
installs). HL2 ships them in `hl2/sound/ui/buttonrollover.wav` etc.; the
user's copies lack that whole tree. Every UI interaction logs a failure
and plays nothing.

## The v0.9.1 fix (launcher-side, no engine change)

1. **UiSoundFirstAid** — two clean substitute WAVs bundled in the APK
   (`res/raw/buttonrollover.wav`, `res/raw/buttonclickrelease.wav`,
   synthesized: 55 ms soft tick / 75 ms rounder blip, 22050 Hz 16-bit
   mono, zero-crossing starts/ends) written into the active game dir as
   `sound/UI/*.wav` at launch. Loose files outrank every VPK in Source's
   search order, so the engine finds them regardless of gameinfo. Never
   overwrites (a real HL2 sound copy wins), failure is non-fatal.
2. **The cinematic menu returns** — with the hardened engine the
   background map is safe to load (it was never the water materials; see
   FIELD-DIAGNOSIS-v0.9.0.md), and the background scene is the menu's
   per-frame repaint heartbeat (v0.8.1 rule). Default argv is now
   `-condebug -novid` — **no `-console`**, so no overlay covering the
   menu and no wall of red text.
   - "Fast menu" (Settings) still skips the background map for the
     quickest menu; in that mode the console overlay is added back as
     the heartbeat (never the headless v0.8.0 combination).
   - `-console` in the extra_args field is respected (explicit user
     choice), and `background_level` default flips to false.
3. First-load dialog rewritten for the real experience: black screen
   10-30 s → menu over the background scene WITH sound → New Game loads
   30-60 s (normal).

## Verification

- v0.9.1 APK: versionCode 29, both WAVs in res/raw, UiSoundFirstAid in
  classes.dex (9 references), engine .so set byte-identical to the
  v0.9.0 release (sha256 match on libfilesystem_stdio.so).
- Local build from ENGINE_DIR (v0.9.0 hardened set) — CI rebuilds the
  engine from source on tag, same patches.

## What to watch in the next field session

- rollover/click sounds audible → UiSoundFirstAid wrote the files (log:
  `ui-sound first-aid installed 2 file(s)`)
- menu over live background scene, no console panel
- New Game → map loads → gameplay
