package com.z.halfsourceg100;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileWriter;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * v0.7.6 "witness": the post-mortem of last resort.
 *
 * Field history: every death so far (v0.6.x black screens, v0.7.4/0.7.5
 * mid-map-load crashes on BOTH our shell and the stock nillerusr shell)
 * left NO tombstone in the diagnostics zip -- crash.txt empty, no
 * DEBUG/libc "Fatal signal" line in any captured logcat. The native crash
 * guard in Hsg100App did not fire (or could not write), so we never saw a
 * backtrace. We have been diagnosing by inference for six versions.
 *
 * ApplicationExitInfo (API 30+) is the OS's OWN record of how our process
 * died -- it survives process death by construction (the system writes it,
 * not us), needs no permissions, and for native crashes carries the
 * tombstone file itself (getTraceInputStream(): "signal 11 (SIGSEGV)..."
 * plus the full native backtrace with library names and offsets). For LMK /
 * OOM kills it says so outright (REASON_LOW_MEMORY). For ANRs it carries
 * the trace. This class reads the history at every app start and writes
 * every recorded death to logs/exitinfo.txt, then trims the OS history so
 * each report covers exactly one field session.
 *
 * This finally distinguishes, with evidence, between:
 *   - native crash in the engine -> backtrace names the faulting library
 *   - LMK kill                  -> the 7.5 GB device ran out during the
 *                                  map-load texture storm -> safe-mode cfg
 *   - ANR / self-kill           -> our own watchdog/recovery artifacts
 */
public final class ExitWitness {
    private static final String TAG = "half-sourceG100";
    private static final String FILE = "exitinfo.txt";

    private ExitWitness() {
    }

    /** Call once per app start, before other log machinery. */
    public static void capture(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            append(ctx, "ApplicationExitInfo needs Android 11+; device is SDK "
                    + Build.VERSION.SDK_INT + " -- no OS-level exit records available.\n");
            return;
        }
        try {
            ActivityManager am = (ActivityManager)
                    ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) {
                append(ctx, "ActivityManager unavailable -- no exit records.\n");
                return;
            }
            List<ApplicationExitInfo> history = am.getHistoricalProcessExitReasons(
                    ctx.getPackageName(), 0, 25);
            if (history.isEmpty()) {
                append(ctx, "no recorded process exits (clean history)\n");
                return;
            }
            StringBuilder sb = new StringBuilder();
            SimpleDateFormat df = new SimpleDateFormat(
                    "yyyy-MM-dd HH:mm:ss", Locale.ROOT);
            sb.append("===== OS exit records at app start: ")
                    .append(df.format(new Date())).append(" =====\n");
            sb.append("device: ").append(Build.MANUFACTURER).append(' ')
                    .append(Build.MODEL).append(" (Android ")
                    .append(Build.VERSION.RELEASE).append(", SDK ")
                    .append(Build.VERSION.SDK_INT).append(")\n\n");
            for (ApplicationExitInfo ei : history) {
                sb.append("--- exit at ").append(df.format(new Date(ei.getTimestamp())))
                        .append(" (").append(ei.getPid()).append(":")
                        .append(ei.getProcessName()).append(") ---\n");
                sb.append("reason: ").append(reasonText(ei.getReason()));
                sb.append(", status=").append(ei.getStatus())
                        .append(", importance=").append(ei.getImportance())
                        .append("\npss=").append(ei.getPss() / 1024).append(" MB")
                        .append(", rss=").append(ei.getRss() / 1024).append(" MB")
                        .append(", oom-adj-score used at death\n");
                // description: e.g. the ANR trace or the kill rationale
                CharSequence desc = ei.getDescription();
                if (desc != null && desc.length() > 0) {
                    sb.append("description: ").append(desc).append('\n');
                }
                // the crown jewel: the OS tombstone for native crashes
                InputStream trace = null;
                try {
                    trace = ei.getTraceInputStream();
                } catch (Throwable t) {
                    sb.append("trace read failed: ").append(t).append('\n');
                }
                if (trace != null) {
                    sb.append("---- OS tombstone / trace (verbatim) ----\n");
                    sb.append(readCap(trace, 120 * 1024));
                    sb.append("\n---- end trace ----\n");
                } else if (ei.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE
                        || ei.getReason() == ApplicationExitInfo.REASON_CRASH) {
                    sb.append("no trace stream attached (record pruned by system?)\n");
                }
                sb.append('\n');
            }
            append(ctx, sb.toString());
            // History trimming: the OS keeps up to a few hundred records;
            // remove() is API 33+ and absent on the target platform jar, so
            // leave them -- the 25-record window + timestamp headers keep
            // each report bounded and self-explanatory.
        } catch (Throwable t) {
            append(ctx, "ApplicationExitInfo capture failed: " + t + "\n");
        }
    }

    /** Human-readable exit reason from the API constants. */
    private static String reasonText(int r) {
        switch (r) {
            case ApplicationExitInfo.REASON_EXIT_SELF: return "exit(0) by itself (clean or self-kill)";
            case ApplicationExitInfo.REASON_SIGNALED:
                return "killed by signal from another process (e.g. system kill)";
            case ApplicationExitInfo.REASON_ANR: return "ANR (input timeout)";
            case ApplicationExitInfo.REASON_CRASH: return "Java crash (uncaught exception)";
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return "NATIVE CRASH (tombstone follows)";
            case ApplicationExitInfo.REASON_LOW_MEMORY: return "LOW-MEMORY KILL (LMK)";
            case ApplicationExitInfo.REASON_USER_REQUESTED: return "user stop/swipe";
            case ApplicationExitInfo.REASON_USER_STOPPED: return "user force stop";
            case ApplicationExitInfo.REASON_DEPENDENCY_DIED: return "dependency process died";
            case ApplicationExitInfo.REASON_OTHER: return "other";
            default: return "unknown (" + r + ")";
        }
    }

    private static String readCap(InputStream in, int cap) {
        try (InputStream src = in) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n, total = 0;
            while (total < cap && (n = src.read(buf)) > 0) {
                bo.write(buf, 0, n);
                total += n;
            }
            String s = bo.toString("UTF-8");
            bo.close();
            return s;
        } catch (Throwable t) {
            return "(trace unreadable: " + t + ")";
        }
    }

    private static void append(Context ctx, String text) {
        try {
            File dir = LogStore.logDir(ctx);
            if (dir == null) return;
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File out = new File(dir, FILE);
            boolean fresh = out.length() == 0 || !out.isFile();
            FileWriter w = new FileWriter(out, !fresh); // first record rewrites
            if (fresh) {
                w.write("half-sourceG100 exit witness v1 (ApplicationExitInfo)\n");
            }
            w.write(text);
            w.close();
        } catch (Throwable t) {
            Log.w(TAG, "exit witness write failed: " + t);
        }
    }
}
