# v0.8.0 — the screenshot that ended the hunt: the console overlay + the second-launch crash

## The evidence (2026-11-30 bundle)

The field screenshot (09:11:21) showed, for the first time, what the user
actually sees: a semi-transparent panel with red Source-engine console
text (`ConVarRef hap_HasDevice...`, `Failed to load sound
"UI/buttonrollover.wav"...`) — **the developer console overlay, wide open
on top of the main menu**, which is blurred behind it.

Same session's engine.log proves the menu was alive and interactive:
button-rollover sounds at [11.8 s], [13.2 s], [17.2 s] — the user was
tapping real menu items, around/under the console panel. The v0.7.9 fast
menu worked exactly as designed: menu interactive at ~12 s (vs 34.5 s
before).

## Root cause 1 — we passed `-console` since v0.5.0

`-console` means "open the developer console at startup". On this engine
build it opens ON TOP OF the menu and captures the screen. The user has
been staring at a wall of red error text — completely reasonably reading
it as "broken". `-condebug` (write console to console.log) is a separate
flag; we keep it. The stock app does not pass `-console`.

v0.8.0: default argv is `-condebug -novid -nobackgroundlevel`;
`-console` is stripped even from previously-stored Settings prefs
(otherwise the saved pref resurrected the overlay). The red "failed to
load sound" lines themselves are cosmetic: the touch-UI VPK does not ship
the PC menu sounds, and the engine falls back silently.

## Root cause 2 — second engine start in one process = SIGSEGV

The same bundle's exit records show the other half of the failure:

- pid 3548 (09:09): engine session ends, relaunch at 09:09:54 →
  **SIGSEGV at 09:09:58**, 3 s in, last line `SDL video target is 'Android'`
- pid 3550 (09:11): session 1 fine (menu interactive, clean quit at
  09:11:34, `Host_WriteConfiguration`), relaunch 09:11:38 → **SIGSEGV at
  09:11:41**, same signature. (Same one-off on 2026-11-29 22:44:37.)

The engine's .so set keeps one-time global state (EGL display,
materialsystem statics) that does not survive re-initialization in the
same process. First launch in a fresh process: always fine. Second
launch: always dead at GL context creation.

v0.8.0 fix: **one engine run per process.** When a COMPLETED engine
session ends (SDL thread joined = the engine's main() returned = the user
quit through the menu — not a swipe-away), SDLActivity.onDestroy
relaunches MainActivity with a clean task and then kills the app process.
The launcher reappears in ~1 s, and every engine start is a
first-in-process start. The dialog text tells the user this restart is
normal.

## Verification checklist (all done locally)

- both APK flavors build; 137/137 Tier-2 tests pass
- dexdump: `-console` absent from our launch path (strip literal +
  stock-internal uses only); `hsg100-process-reaper` present;
  `-condebug` default present
- argv logic table-tested for fresh install / old saved pref /
  custom-args cases
