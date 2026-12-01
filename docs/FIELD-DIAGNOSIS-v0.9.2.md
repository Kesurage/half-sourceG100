# FIELD DIAGNOSIS — v0.9.2: the water crash, finally fixed in the engine

Date: 2026-11-30/12-01 · Device: Infinix Hot 4G (X6882, Helio G100 / Mali-G57 MC2, Android 14, 7.5 GB)

## The evidence chain (all field reports re-read end to end)

1. **Two engine crash bugs ran in parallel since the stock-binary era:**
   - **A. VPK-walk FORTIFY abort** — `FORTIFY: vsprintf: prevented 77844-byte write into 260-byte buffer`, SIGABRT in `CCPackedStore::GetFileList` <- `BuildFindFirstCache` <- `Sys_FindFirst` <- `CServerPlugin::LoadPlugins` (libfilesystem_stdio.so). 14 identical dumps in exitinfo.txt. Killed every map spawn on the stock binaries. **Fixed in v0.9.0** (engine-patches/0001, self-built engine).
   - **B. Water-material SIGSEGV** — libmaterialsystem.so, immediately after the `***need to set $abovewater` warnings, on both Minerva (pid 29089) and Lost Coast (pid 29090) (v0.8.2 field tombs, 2026-11-30 12:27-12:28). **Never fixed — only dodged** (v0.8.2: background map OFF; v0.9.1: background map back ON -> walked straight back into it).
2. **The v0.9.x session (2026-11-30 22:01, engine commit 9c09694 = AruMoon@87150cc + patches 0001-0003):** metastasis launch, water materials begin (`water_minerva_beneath` x4 at [10.75 s]), skill.cfg exec at [12.36 s] — then instant silent death mid-spawn. FORTIFY is impossible on the fixed engine -> crash B.
3. Every session log in every era that touched water ends the same way: last line within 1-2 s of the $abovewater warnings, nothing after. No other material in the engine has this signature.

## Why water (and only water)

The Water shader's expensive path is the one code path only water walks:

- `LoadTexture(_rt_WaterRefraction/_rt_WaterReflection)` — procedural render-target loads inside the material system (matches the libmaterialsystem.so crash frame)
- the `water_vs20`/`water_ps20b` shader pair through ToGL
- `$forceexpensive` defaults to **1** on non-X360, so every water material took it

## The fix (engine-patches/0004 — water.cpp only, Android only)

- `SHADER_INIT_PARAMS`: force `$forceexpensive 0`, `$forcecheap 1` — `DrawReflectionRefraction` is never entered; `DrawCheapWater` (envmap + normalmap — the machinery every other working material uses) draws instead.
- `SHADER_INIT`: never load `REFRACTTEXTURE`/`REFLECTTEXTURE` (the `_rt_*` loads — the exact crash frame). With cheap forced they are never sampled (`DrawCheapWater` binds REFRACTTEXTURE only when `bRefraction && bBlend` — both false).

Cheap water = the classic HL2 low-detail reflective water. Verified against the pinned base (AruMoon/source-engine @ 87150cc, water.cpp blob f980030): `git apply --check` clean, preprocessor balanced, no other file touched; patches 0001-0003 do not touch water.cpp; comments ASCII-only.

## The full back-and-forth, explained

| Era | Config | Result | Why |
| --- | --- | --- | --- |
| v0.5.x-v0.6.3 | console on | menu visible (under console overlay), New Game crashes | crash A on map spawn |
| v0.7.4-v0.8.0 | console on/off, background off | black menu / no repaint | no repaint heartbeat (console + background both off) |
| v0.8.1 | background ON | crash ~12 s in | crash B (water) in the background map |
| v0.8.2 | background OFF, console ON | stable menu, New Game crashes | crash B dodged at the menu, still hit in-game |
| v0.9.0 | fast menu + console | menu stable 20+ s | crash A fixed |
| v0.9.1 | background ON | no UI, no sound, crash ~12 s | crash B re-entered |
| v0.9.2 | background ON + water fix | menu + sounds + New Game expected | A and B both dead |
