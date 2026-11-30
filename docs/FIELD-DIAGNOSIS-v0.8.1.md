# v0.8.1 — the presentation heartbeat: why the v0.8.0 menu ran headless

## The v0.8.0 field session (2026-11-30 11:51, pid 16330)

argv `-condebug -novid -nobackgroundlevel` (first build ever without
`-console`). Engine boot perfect: modules load, GL context on the Mali-G57
in 0.3 s, fonts found, menu logic up at ~9 s. The user interacted the
whole time — rollover/click sounds at [14.5], [16.5], [18.9], [28.8],
[31.4 s], the New Game dialog opened (hap_HasDevice ConVarRef probe at
[28.9 s]). **Not one frame reached the screen** — watchdog dump: 644
collapsed BLASTBufferQueue NO_BUFFER_AVAILABLE lines. Black screen with a
fully functional invisible menu. (The 932 "Failed to load custom font"
lines are the touch-scheme retrying non-critical fonts — cosmetic.)

## The rule across every session that ever presented frames

| session | console overlay | background map | frames presented? |
|---|---|---|---|
| 12:56 (v0.6.x) | yes | yes | YES — healthy 7.6 s map load |
| 09:11 (v0.7.9) | YES | NO | YES — menu visible behind the console (field screenshot) |
| 11:51 (v0.8.0) | no | NO | **NO — zero frames** |

The vgui surface reaches the screen only when something invalidates it
every frame: the console panel (blinking cursor) or a live background
scene. HL2's main menu over a static image is a panel that never
invalidates — with neither heartbeat the surface is painted once (if at
all) before it matters and then never again. v0.8.0 was the first build
with both heartbeats off at once; it ran the menu headless. No engine
rewrite needed — one flag.

(The NO_BUFFER flood itself is not a reliable metric — the healthy 09:11
session showed the same flood while visibly presenting. The user-visible
outcome is the ground truth.)

## v0.8.1 change

- `-nobackgroundlevel` is OFF by default again: the background map
  (background01) is the engine's own heartbeat and how HL2 is meant to
  show the menu. Cost: a silent black window while it loads — the warm
  cache did it in 7.6 s; first launch can take up to a minute. The
  first-load dialog now says so, and nothing auto-restarts mid-load
  anymore (observer-only watchdog + one-run-per-process reaper).
- `-console` stays OFF (v0.8.0).
- Settings "fast menu" toggle now defaults to unchecked; the tooltip
  explains the tradeoff (shorter load, possible black menu).

## Verification

- argv table: default now `-condebug -novid` (+ background map enabled
  by absence of the flag); "fast menu" ON re-adds -nobackgroundlevel.
- 137/137 Tier-2 tests; both flavors build; dexdump verified.
