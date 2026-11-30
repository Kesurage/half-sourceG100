package com.z.halfsourceg100;

import android.app.Activity;
import android.content.Context;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * v0.9.1 — UI sound first-aid.
 *
 * Field evidence (2026-11-30 15:25 session, v0.9.0 hardened engine): the
 * engine runs clean, the menu is interactive — but every menu sound fails:
 *
 *   Failed to load sound "UI/buttonrollover.wav", file probably missing
 *   Failed to load sound "UI/buttonclickrelease.wav", file probably missing
 *
 * The user's game-data copy (like many minimal HL2/TC installs) has no
 * sound/UI/ directory at all, and no base VPK carries the menu sounds
 * (checked every search path in the generated gameinfo.txt). HL2 without
 * menu sounds feels broken even when nothing crashes.
 *
 * Fix: ship two clean substitute WAVs inside the APK (res/raw) and write
 * them into the ACTIVE game directory as loose files before launch. Loose
 * files sit above every VPK in Source's search order, so the engine finds
 * them no matter which pack the game data claims to have. Writing is
 * idempotent (existing files are never overwritten — if a real HL2 install
 * is present its own sounds win) and failure is non-fatal (worst case the
 * log lines the user already has).
 *
 * Files: sound/UI/buttonrollover.wav (focus tick),
 *        sound/UI/buttonclickrelease.wav (activate blip).
 */
public final class UiSoundFirstAid {

    private static final String TAG = "half-sourceG100";

    /** res/raw name -> path under the game dir */
    private static final String[][] SOUNDS = {
            {"buttonrollover",     "sound/UI/buttonrollover.wav"},
            {"buttonclickrelease", "sound/UI/buttonclickrelease.wav"},
    };

    private UiSoundFirstAid() {}

    /**
     * Ensure the menu UI sounds exist in the game dir about to be launched.
     * @param gameDir name under /sdcard/srceng (e.g. "hl2", "metastasis")
     * @return number of files written (0 = nothing needed or all failed)
     */
    public static int install(Activity act, String gameDir) {
        int written = 0;
        try {
            File root = new File(ModScanner.ROOT);
            File dir = new File(root, gameDir);
            if (!dir.isDirectory()) {
                Log.w(TAG, "ui-sound first-aid: no such gamedir " + dir);
                return 0;
            }
            for (String[] pair : SOUNDS) {
                int resId = act.getResources().getIdentifier(
                        pair[0], "raw", act.getPackageName());
                if (resId == 0) {
                    Log.w(TAG, "ui-sound first-aid: res/raw/" + pair[0] + " missing from APK");
                    continue;
                }
                File out = new File(dir, pair[1]);
                if (out.isFile() && out.length() > 100) {
                    continue; // already there (ours or the game's own) — never overwrite
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    Log.w(TAG, "ui-sound first-aid: cannot mkdir " + parent);
                    continue;
                }
                try (InputStream in = act.getResources().openRawResource(resId);
                     FileOutputStream os = new FileOutputStream(out)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                    os.getFD().sync();
                }
                written++;
                Log.i(TAG, "ui-sound first-aid: wrote " + out.getPath()
                        + " (" + out.length() + " bytes)");
            }
        } catch (Throwable t) {
            Log.w(TAG, "ui-sound first-aid failed: " + t);
        }
        return written;
    }

    /** Quick diagnostic (Diagnostics screen): do the sounds exist yet? */
    public static String status(Context ctx, String gameDir) {
        StringBuilder sb = new StringBuilder();
        File dir = new File(new File(ModScanner.ROOT), gameDir);
        for (String[] pair : SOUNDS) {
            File f = new File(dir, pair[1]);
            sb.append(pair[1]).append(": ")
              .append(f.isFile() ? f.length() + " bytes" : "MISSING").append('\n');
        }
        return sb.toString();
    }
}
