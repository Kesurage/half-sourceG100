package com.z.halfsourceg100;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;
import java.io.File;
import java.io.FileWriter;

import me.nillerusr.G100Bridge;

/**
 * Bundled-engine launch path — ONE APK, engine inside (docs/ENGINE-PACK.md).
 *
 * Since v0.5.0 the bundled engine is the modern nillerusr-lineage build
 * (v1.17.0025, aarch64, togl/GLES3, liblauncher.so entry) — the same engine
 * generation AruMoon's "Source Engine for Android" app ships. It replaces the
 * old 32-bit debug port that hung on startup on Android 14 (see v0.4.2 notes).
 *
 * Startup contract (recovered from srceng-android, verified against the
 * shipped dex of v1.17.0025):
 *
 *   MainActivity (ours) -> EngineHost.launch()
 *       writes SharedPreferences "mod":
 *         gamepath = /sdcard/srceng     (VALVE_GAME_PATH, content root)
 *         argv     = <user args>        (fallback when no intent extra)
 *         env      = KEY=VALUE pairs    (optional)
 *       -> G100Bridge.prepare()         (engine-side statics)
 *       -> ExtractAssets.extractVPK()   (assets/extras_dir.vpk -> filesDir,
 *                                        touch UI; first run only)
 *       -> startActivity(org.libsdl.app.SDLActivity)
 *            extras: gamedir     (hl2 / episodic / ep2 / <tc>)
 *                    gamelibdir  (nativeLibraryDir: bundled client/server)
 *                    vpk         (filesDir/extras_dir.vpk)
 *                    argv        (-console -condebug -novid ...)
 *            -> SDLActivity.init()
 *                 loads SDL2 + launcher (liblauncher.so)
 *                 -> ValveActivity2.preInit()  (gameinfo.txt must exist)
 *                 -> ValveActivity2.initNatives()
 *                      setenv APP_LIB_PATH / APP_DATA_PATH / VALVE_GAME_PATH
 *                      setenv APP_MOD_LIB (gamelibdir) / EXTRAS_VPK_PATH (vpk)
 *                      argv = "-game <gamedir> " + argv
 *                 -> SDLMain -> LauncherMainAndroid (native)
 *
 * TC mods pass gamedir=<tc>; a content-only TC falls back to the bundled HL2
 * client/server code (Tier-2). Regular mods ride hl2/custom/ (engine mounts).
 */
public final class EngineHost {

    private static final String TAG = "half-sourceG100";
    private static final String PREFS = "mod"; // engine-side SharedPreferences

    /** Engine build identifier, shown in diagnostics.
     * v0.9.0: OUR hardened build of the open-source tree (AruMoon/source-engine
     * @ 87150cc0 + engine-patches 0001-0003), replacing the stock v1.17.0025
     * pinned binaries. The stock binaries' VPK directory walk ran sprintf
     * with NO bounds checking ("FORTIFY: vsprintf: prevented 77844-byte write
     * into 260-byte buffer" -> abort, proven in the 2026-11-27/30 field
     * tombstones) — the crash behind every map-load death. Patch 0001 makes
     * the walk bounds-checked; 0002/0003 add the Android surface/present
     * self-heal and menu-cvar/write-path fixes. */
    public static final String ENGINE_ID = "srceng v0.9.0-hsg100 (aarch64/togles, hardened build)";

    private EngineHost() {}

    /** True when this APK carries the engine .so set (lib/arm64-v8a/liblauncher.so). */
    public static boolean bundled(Activity act) {
        try {
            String dir = act.getApplicationInfo().nativeLibraryDir;
            return dir != null && new File(dir, "liblauncher.so").isFile();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 64-bit (arm64-v8a) device support is required by the bundled engine. */
    public static boolean deviceAbiOk() {
        String[] abis = android.os.Build.SUPPORTED_ABIS;
        if (abis == null) return false;
        for (String a : abis)
            if (a.contains("arm64-v8a")) return true;
        return false;
    }

    public static boolean sdlPresent() {
        try {
            Class.forName("org.libsdl.app.SDLActivity");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * GLES 3.0 minimum for the togl renderer (Mali-G57 MC2: GLES 3.2 — fine).
     */
    public static boolean gles3Ok(Activity act) {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager)
                    act.getSystemService(android.content.Context.ACTIVITY_SERVICE);
            android.content.pm.ConfigurationInfo ci = am.getDeviceConfigurationInfo();
            return ci != null && ci.reqGlEsVersion >= 0x30000;
        } catch (Throwable t) {
            return true; // cannot tell — let the engine try
        }
    }

    /** Normalize a TC/base-game lineage into a launchable gamedir. */
    public static String gameDirOf(String tcDir, String lineage) {
        boolean isTc = tcDir != null && !tcDir.isEmpty();
        if (!isTc) return "hl2";
        // base games are launched by their own dir name
        if (tcDir.equals("hl2") || tcDir.equals("episodic") || tcDir.equals("ep2") || tcDir.equals("portal"))
            return tcDir;
        return tcDir; // TC: engine gets -game <tcdir>; content-only TCs use
                      // the generated gameinfo.txt + bundled HL2 code
    }

    /**
     * Start the bundled engine.
     *
     * v0.6.0 CONTRACT: gamedir must be argv-safe — the engine's Android entry
     * tokenizes the command line with strtok(argv, " ") and has NO quoting,
     * so a name with a space ("Minerva Metastasis") becomes "-game Minerva"
     * + junk and the engine dies with a fatal missing-gameinfo Error before
     * the first frame. MainActivity runs TcFirstAid (rename + gameinfo regen)
     * before calling this; the guard below is the last line of defense.
     *
     * @param tcDir     "" for vanilla Half-Life 2, else the TC folder under /sdcard/srceng
     * @param tcLineage the TC's base-game lineage (informational; the new engine
     *                  resolves everything through -game <dir> + gameinfo.txt)
     */
    public static void launch(Activity act, String tcDir, String tcLineage) {
        boolean isTc = tcDir != null && !tcDir.isEmpty();
        String gameDir = gameDirOf(tcDir, tcLineage);
        if (TcFirstAid.needsRename(gameDir)) {
            // never reachable through MainActivity (TcFirstAid renames first) —
            // refuse rather than start an engine that is guaranteed to die
            Log.e(TAG, "refusing to launch with argv-unsafe gamedir '" + gameDir + "'");
            return;
        }

        SharedPreferences hsg = act.getSharedPreferences("hsg100", Activity.MODE_PRIVATE);
        // v0.8.0: NO -console. The 2026-11-30 field screenshot (09:11:21)
        // finally showed what the user was actually looking at: the
        // v0.8.2 — BACK TO THE ONLY PROVEN-STABLE-AND-VISIBLE CONFIG.
        // The v0.8.1 field bundle (2026-11-30 12:27-12:28) settled it with
        // hard data:
        //   - background map ON (our v0.8.1 default, the "heartbeat"): the
        //     engine SIGSEGVs ~14-15 s into the background01 load, inside
        //     libmaterialsystem.so right after malformed water materials
        //     ("need to set $abovewater for nature/water_minerva_beneath" /
        //     "water_ati_*") — on BOTH metastasis (pid 29089, 357 MB) and
        //     lostcoast (pid 29090, 300 MB). Engine-level bug + broken
        //     water material defs in the game data; nothing the launcher
        //     can patch from Java.
        //   - a third abort (pid 28139) hit the same subsystem during
        //     engine teardown after a completed session (nativeQuit ->
        //     materialsystem/scudo).
        //   - meanwhile the exit records confirm every background-OFF
        //     session was stable: v0.7.9 09:11 (console ON) — menu VISIBLE
        //     behind the console panel, interactive at 11.8 s, no crash,
        //     clean swipe at 09:12; v0.8.0 11:51 (console OFF) — no crash
        //     but a headless menu (no repaint heartbeat).
        // So the default is now exactly the 09:11 config: -console (the
        // heartbeat that makes the menu paint — the translucent panel with
        // a few red missing-sound lines at the top is EXPECTED; the menu is
        // live under/around it and the console hides itself once a map
        // starts), background map OFF (skips the crashing water path), and
        // the v0.8.0 one-run-per-process reaper for clean relaunches.
        // v0.9.1 — THE REAL MENU, NOW THAT THE ENGINE IS FIXED.
        // The -console overlay (v0.7.9-v0.9.0) was a workaround for two
        // problems that no longer exist: (1) the map-load crash that made
        // the background map dangerous is fixed by the hardened engine
        // (bounds-checked VPK walk, see FIELD-DIAGNOSIS-v0.9.0.md); (2) the
        // "static menu never repaints" rule (v0.8.1) is covered by the
        // background map, which repaints every frame. With the console on,
        // the diagnostic panel sits on top of the menu and the red
        // missing-sound lines look like errors — the single biggest "it's
        // broken" signal in user reports. Default is now: no console, no
        // nobackgroundlevel — the menu HL2 was meant to show, with the
        // background scene as the presentation heartbeat.
        String extraArgs = hsg.getString("extra_args", "").trim();
        if (extraArgs.isEmpty()) extraArgs = "-condebug";

        // -condebug: engine writes console.log — the single most valuable file
        // when a run dies. -novid: skip the Bink intro (old hang point, and the
        // new engine still pays startup time for it).
        if (!extraArgs.contains("-condebug")) extraArgs = extraArgs + " -condebug";
        if (!extraArgs.contains("-novid")) extraArgs = extraArgs + " -novid";
        // strip a user-kept -console ONLY when the background map is allowed
        // (the console stays available as an explicit Settings override when
        // fast-menu is on: one heartbeat or the other, never neither)
        boolean skipBackground = hsg.getBoolean("background_level", false);

        // v0.8.1 — THE PRESENTATION HEARTBEAT. The v0.8.0 field session
        // (2026-11-30 11:51, argv "-condebug -novid -nobackgroundlevel")
        // finally isolated the real presentation rule on this device:
        //   - engine boots fine, menu interactive (rollover sounds at
        //     [14.5]-[31.4 s], New Game dialog opens) — vgui LOGIC alive
        //   - but ZERO frames reached the screen (watchdog: 644 collapsed
        //     NO_BUFFER_AVAILABLE lines; user: black screen, "somehow
        //     clickable" menu)
        // Cross-checking every session that ever PRESENTED frames:
        //   - v0.7.9 09:11 (console overlay ON): menu visible BEHIND the
        //     console — the console panel invalidates the vgui surface every
        //     frame (blinking cursor) and the whole surface repaints
        //   - 12:56 session (background map ON): live 3D scene repaints
        //     every frame — healthy 7.6 s map load, frames presented
        // The rule: the vgui surface only reaches the screen when SOMETHING
        // forces a repaint each frame. Without -console and without a
        // background map, HL2's main menu is a static panel that never
        // invalidates — v0.8.0 was the first build with NEITHER heartbeat,
        // and it ran the menu headless.
        //
        // v0.9.1: background map ON by default (skipBackground=false) — with
        // the hardened engine the load is safe, and the background scene is
        // the menu's presentation heartbeat. "Fast menu" in Settings still
        // skips it for the fastest possible menu; that setting ALSO keeps
        // the console overlay allowed, so there is always at least one
        // repaint source (never the headless v0.8.0 combination).
        if (skipBackground) {
            if (!extraArgs.contains("-nobackgroundlevel"))
                extraArgs = extraArgs + " -nobackgroundlevel";
            // fast menu: no background map, so the console overlay becomes
            // the heartbeat again — add it if the user did not set anything
            if (!extraArgs.contains("-console"))
                extraArgs = extraArgs + " -console";
        } else if (extraArgs.contains("-console")) {
            // cinematic menu: strip -console unless the user put it in
            // Settings explicitly (extra_args) — the diagnostic panel on
            // top of the background scene reads as "broken".
            String prefs = hsg.getString("extra_args", "");
            if (!prefs.contains("-console"))
                extraArgs = extraArgs.replace("-console", "").replace("  ", " ").trim();
        }
        String argv = extraArgs;

        // The new engine takes env vars through the "env" pref (KEY=VALUE).
        // Regal-era knobs are gone; keep it empty unless the user sets one.
        String env = hsg.getString("engine_env", "").trim();

        SharedPreferences p = act.getSharedPreferences(PREFS, Activity.MODE_PRIVATE);
        // v0.7.8: the v0.7.6 low-memory autoexec.cfg is GONE. Two reasons:
        // (1) the stock app never writes one, and we are now stock-parity
        //     everywhere on the engine path (the only way left to explain
        //     the dead renderer is a delta from stock — every one must go);
        // (2) the engine log shows "Unknown command cl_forcepreload" — that
        //     cvar does not exist in this engine build, so the file was
        //     partly inert anyway. If the LMK suspicion returns, re-add it
        //     as an explicit user-facing toggle, never a silent write.
        p.edit()
                .putString("gamepath", ModScanner.ROOT)
                .putString("argv", argv)
                .putString("env", env)
                .putBoolean("immersive_mode", true)
                .apply();

        // engine-side statics (LauncherActivity.PKG_NAME) before SDLActivity
        G100Bridge.prepare(act);

        // touch-UI VPK: extract assets/extras_dir.vpk -> filesDir (first run)
        String vpkPath = "";
        try {
            me.nillerusr.ExtractAssets.extractVPK(act, false);
            vpkPath = act.getFilesDir().getPath() + "/" + me.nillerusr.ExtractAssets.VPK_NAME;
        } catch (Throwable t) {
            Log.w(TAG, "extractVPK failed: " + t);
        }

        // v0.5.1 fix: VGUI fopen()s its fonts from filesDir — without this
        // copy the menu renders invisible (black screen with a live engine)
        try {
            boolean fontsOk = me.nillerusr.ExtractAssets.extractFonts(act);
            Log.i(TAG, "engine fonts extracted: " + fontsOk);
        } catch (Throwable t) {
            Log.w(TAG, "font extraction failed: " + t);
        }

        // v0.9.1: menu UI sounds — the game-data copies in the field have no
        // sound/UI/ at all ("Failed to load sound UI/buttonrollover.wav" x48
        // in the 2026-11-30 15:25 session). Ship clean substitutes as loose
        // files in the game dir (they outrank every VPK). Idempotent, and
        // never overwrites a sound the game data actually has.
        try {
            int n = UiSoundFirstAid.install(act, gameDir);
            if (n > 0) Log.i(TAG, "ui-sound first-aid installed " + n + " file(s)");
        } catch (Throwable t) {
            Log.w(TAG, "ui-sound first-aid failed: " + t);
        }

        Log.i(TAG, "engine launch: game=" + gameDir + " argv=" + argv + " vpk=" + vpkPath);

        // crash-report pipeline: prove how far the launch got
        LogStore.writeLaunchMarker(act, "launch " + new java.util.Date()
                + "\nengine=" + ENGINE_ID
                + "\ngame=" + gameDir
                + "\nargv=" + argv
                + "\nenv=" + env
                + "\nroot=" + ModScanner.ROOT
                + "\nvpk=" + vpkPath);

        // run-state marker + hang watchdog: SIGKILL leaves no trace of its own
        SharedPreferencesEngine.markEngineStart(act);
        Watchdog.arm(act, gameDir);
        LogStore.captureLogcat(act);

        Intent it = new Intent(act, org.libsdl.app.SDLActivity.class);
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        it.putExtra("gamedir", gameDir);
        it.putExtra("argv", argv);
        // bundled HL2 client/server game code (Tier-2 fallback for TCs)
        it.putExtra("gamelibdir", act.getApplicationInfo().nativeLibraryDir);
        if (!vpkPath.isEmpty()) it.putExtra("vpk", vpkPath);

        // v0.7.8: STOCK LAUNCH. startActivity, no orientation manipulation,
        // no delays - exactly the stock nillerusr flow that works on this
        // device: portrait launcher -> sensorLandscape engine activity ->
        // the task rotates -> the stock SDL state machine handles it. The
        // v0.7.7 experiment proved rotation is NOT the killer (surface
        // created once, zero churn, still 0 frames), so there is nothing
        // left to time against: every non-stock delta is now gone.
        act.startActivity(it);
    }
}
