package com.z.halfsourceg100;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Process-wide crash trap — installed before ANYTHING else (v0.4.1).
 *
 * The v0.4.0 reports were "it crashes and there is no log anywhere". Root
 * cause of the silence: the bundled engine dies inside nativeInit() where
 * neither Android (no READ_LOGS, no tombstone access) nor the engine
 * (-condebug never set) leaves a user-reachable trace.
 *
 * This class owns three layers:
 *
 *   1. Native signal guard (libtier2jni.so, jni/guard.cpp): SIGSEGV/SIGABRT/
 *      SIGBUS/SIGFPE/SIGILL write signal/pc to the crash file with open+write
 *      only — async-signal-safe, no malloc.
 *   2. Java uncaught-exception handler: full stack trace to the same file.
 *   3. logcat capture: on every engine launch, "logcat -d" is dumped to the
 *      logs dir by LogStore so even pre-guard messages survive.
 *
 * All files live under /sdcard/srceng/logs/ (best effort — before storage
 * permission is granted they land in the app's external files dir instead,
 * which Diagnostics reads first).
 */
public class Hsg100App extends Application {

    public static final String TAG = "half-sourceG100";

    @Override
    public void onCreate() {
        super.onCreate();

        // v0.9.1 one-time prefs migration. The v0.8.2-v0.9.0 launcher wrote
        // its defaults into SharedPreferences ("extra_args" = "-console
        // -condebug", "background_level" = true). A fresh v0.9.1 install
        // defaults to the cinematic menu (no -console, background map on) —
        // but an UPGRADE would silently keep the old persisted values and
        // look like "nothing changed". Flip stored defaults to the new ones
        // exactly once (marker pref); anything the user actually edited in
        // Settings is preserved (only the exact old default strings move,
        // and -console is preserved only if background_level stays true).
        SharedPreferences p = getSharedPreferences("hsg100", MODE_PRIVATE);
        if (!p.getBoolean("migrated_v091_menu", false)) {
            boolean oldBg = p.getBoolean("background_level", true);
            if (oldBg) {
                // stored value was the old default (fast menu) — take the
                // new default (cinematic menu); leave false alone (that was
                // already an explicit user choice)
                p.edit().putBoolean("background_level", false).apply();
            }
            String args = p.getString("extra_args", "");
            if (args.trim().equals("-console -condebug")
                    || args.trim().equals("-condebug")) {
                p.edit().putString("extra_args", "-condebug").apply();
            }
            p.edit().putBoolean("migrated_v091_menu", true).apply();
            Log.i(TAG, "v0.9.1 menu migration applied (fast-menu default off, console overlay off)");
        }

        // v0.7.6 "witness": read the OS's own record of how the previous
        // process died (ApplicationExitInfo: native tombstone backtrace,
        // LMK reason, ANR trace) BEFORE any of our machinery can muddle
        // the evidence. Six versions of field crashes left no tombstone of
        // their own; this is the post-mortem of last resort.
        ExitWitness.capture(this);

        // v0.4.2: if the previous run was SIGKILLed (ANR), its logcat died
        // with it — capture the ring NOW, while the traces of the kill are
        // still in the buffer. Must run before anything logs this session.
        LogStore.capturePostMortem(this);

        // v0.6.6: log-handler bloat fix — after the (possible) post-mortem
        // capture, prune the logs dir so old sessions stop accumulating and
        // stop being re-bundled by the diagnostics zip.
        LogStore.cleanupAtLaunch(this);

        File dir = LogStore.logDir(this);
        boolean inShared = dir != null
                && dir.getAbsolutePath().startsWith("/sdcard");
        File crash = LogStore.crashFile(this);

        // v0.4.1 field case: permission was granted mid-session, so run 1
        // wrote logs into the app-private fallback and run 2 into shared —
        // half the evidence invisible in Diagnostics. Migrate once.
        LogStore.migrateFallbackToShared(this);

        // 1. native signal guard — only if libtier2jni.so is present and the
        //    crash file is reachable (shared storage needs All-Files-Access)
        if (crash != null) {
            try {
                System.loadLibrary("tier2jni");
                installGuard(crash.getAbsolutePath());
                Log.i(TAG, "native crash guard armed: " + crash);
            } catch (Throwable t) {
                Log.w(TAG, "native guard unavailable: " + t);
            }
        }

        // 2. Java crash trap — always on, works even without any native lib
        installJavaTrap();

        Log.i(TAG, "hsg100 app up; logs dir = " + (dir != null ? dir : "null")
                + (inShared ? " (shared storage)" : " (app-private fallback)"));
    }

    /**
     * Chained handler: keeps a reference to the platform handler so our trap
     * can delegate after writing the crash file.
     */
    private static volatile Thread.UncaughtExceptionHandler previous;

    /** Install the Java trap, remembering the platform handler to chain to. */
    private void installJavaTrap() {
        previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            writeJavaCrash(LogStore.crashFile(this), thread, throwable);
            if (previous != null) {
                previous.uncaughtException(thread, throwable);
            } else {
                android.os.Process.killProcess(android.os.Process.myPid());
                System.exit(10);
            }
        });
    }

    private static void writeJavaCrash(File file, Thread thread, Throwable t) {
        if (file == null) return;
        try {
            File parent = file.getParentFile();
            if (parent != null) parent.mkdirs();
            SimpleDateFormat df =
                    new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT);
            StringWriter sw = new StringWriter();
            t.printStackTrace(new PrintWriter(sw));
            String record = "\n=== hsg100 Java crash === "
                    + df.format(new Date()) + "\n"
                    + "thread: " + thread.getName() + "\n"
                    + sw + "\n";
            FileWriter w = new FileWriter(file, true);
            w.write(record);
            w.close();
        } catch (Throwable ignored) {
            // a crash trap must never throw
        }
    }

    private static native void installGuard(String path);
}
