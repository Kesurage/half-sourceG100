# v0.9.0 — the tombstone finally spoke: it was never the water

## The 2026-11-30 12:43 bundle (engine.log + screenshot + srceng.zip)

For the first time the bundle contained the full post-mortem set:
`exitinfo.txt` (ApplicationExitInfo traces with every native thread's
stack), two postmortem logcats, the watchdog dumps, and a screenshot taken
25 s into the run — the console overlay visibly rendering on the Mali-G57.

The screenshot alone retired two theories at once: the v0.8.2 config did
apply (console up, engine alive at 12:44:20), and the renderer presents
frames fine when something repaints. The crash came AFTER, in the same
place as the 12:27/12:28 deaths: map loading.

## The smoking gun

`exitinfo.txt`'s 2026-11-27 20:41 tombstone record contains the faulting
thread verbatim:

```
FORTIFY: vsprintf: prevented 77844-byte write into 260-byte buffer
abort ← __fortify_fatal ← __sprintf_chk
     ← CCPackedStore::GetFileList        (libfilesystem_stdio.so)
     ← CPackedStore::BuildFindFirstCache
     ← CBaseFileSystem::FindFirstHelper
     ← Sys_FindFirst ← CServerPlugin::LoadPlugins ← Host_Init
```

`CCPackedStore::GetFileList` walks the VPK directory tree (extension →
directory → file names, all NUL-terminated strings packed back to back)
and formats each with **`sprintf` into `MAX_PATH` stack buffers with no
bounds check** (`packedstore.cpp:1737/1746/1757/1761` in the upstream
tree). When a name runs long — or a tree is subtly off — `strlen` runs
past the buffer and `__sprintf_chk` writes 77 KB into a 260-byte buffer.
With fortify: SIGABRT. Without: stack smash → SIGSEGV.

**Why this is THE map-load crash:** every map load enumerates materials
through the filesystem (FindFirst over the VPKs). The 12:27/12:28 SIGSEGVs
died mid-enumeration right after the water-material warnings — the water
`.vmt`s were simply the last files printed before the walk ran off the
rails. The v0.8.2 "malformed water materials" diagnosis was wrong: the
`$abovewater` warnings are benign stock behavior for those materials.

**Why it worked in v0.6.3 and broke again:** v0.6.3's engine
(engine-patches/0001) carries the bounds-checked walk
(`VpkNextTreeString` / `VpkSkipEntryBounded` / `V_snprintf` everywhere).
v0.7.4 rolled back to the stock pinned v1.17.0025 binaries over CI build
nondeterminism — a reproducibility concern, never a functional one — and
silently re-introduced the bug. Every crash since (the "water crash",
the teardown aborts, the New Game deaths) is that regression.

## The v0.9.0 fix

Ship **our own build of the engine again**: AruMoon/source-engine @
87150cc0 (the exact commit the stock binaries report) + engine-patches
0001–0003, on the same toolchain the stock binaries were built with
(NDK r10e sysroot, clang/lld 16.0.6, togl GLES3).

- 0001: bounds-checked VPK walk + never-fatal background art (the crash fix)
- 0002: Android surface-churn survival + SP cheat-cvar noise
- 0003: deterministic present-path recovery + MOD write path

Launcher side: version 0.9.0 (code 28), ENGINE_ID identifies the hardened
build, dialog/Settings copy updated (the "fast menu guards a crash" claim
is gone — it is a load-time preference again). The v0.8.2 argv config
(-console -condebug -novid -nobackgroundlevel default) is unchanged: it
is the proven visible-and-stable configuration, and with the walk fixed
the background map is also safe to re-enable from Settings.

## Verification

- Bounded-walk symbols present in the shipped `libfilesystem_stdio.so`
  (checked in the packaged APK, not just the build tree)
- Engine .so set complete (launcher/engine/filesystem/materialsystem/
  stdshader_dx9/vphysics/... same module list as the pinned pack)
- Tier-2 test suite green; both APK flavors build
