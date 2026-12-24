package org.ungoogled.bosdiag;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Environment;
import android.os.Process;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * BOS diagnostics (test only): local crash + checkpoint log for ColorOS clones
 * that die on the splash screen before any UI exists to report from.
 *
 * <p>Written by the opt-in "BOS diagnostics (test only)" patch into
 * {@code Android/data/<clone-package>/files/bos-diagnostics-1.0.41-candidate1.log} (external files
 * dir, no extra permission, retrievable in the Files app; internal files dir as
 * fallback). Append + flush + fsync on every line so the last checkpoint before
 * a crash survives process death. Capped at 256 KB with one {@code .old}
 * rotation.
 *
 * <p>Privacy contract: technical state only. No serial, IMEI, Android ID,
 * accounts, tokens, or user content of any kind (no event/note/file/photo
 * names, no search queries, no location keys, no calculator input, no audio).
 * The header carries package, app version, bundle version, manufacturer/model,
 * Android release/SDK and build display string. Crash blocks carry exception
 * class, message, cause chain and stack frames. The user reads the file and
 * sends it manually; nothing leaves the phone by itself. No network code.
 *
 * <p>Every entry point is wrapped so diagnostics can never crash the host app.
 * Reusable across clones: hooks call {@link #install(Context)} from
 * {@code Application.attachBaseContext} and the no-argument checkpoint wrappers
 * from Application/Activity lifecycle methods (no scratch registers needed in
 * the patched methods).
 */
public final class BosDiag {

    /**
     * Candidate/bundle this diagnostics build shipped in; bump with every
     * candidate and final bundle. The log filename carries the same id so a
     * stale log from an earlier bundle can never be mistaken for fresh
     * evidence (the 1.0.36 header/filename confusion on 2026-12-24).
     */
    private static final String BUNDLE_VERSION = "1.0.41-candidate1";

    private static final String LOG_NAME = "bos-diagnostics-" + BUNDLE_VERSION + ".log";
    private static final long MAX_BYTES = 256L * 1024L;
    private static final Object LOCK = new Object();

    private static volatile boolean installed;
    private static volatile File logFile;

    private BosDiag() {
    }

    /**
     * Installs the uncaught-exception handler and writes the header. Call at
     * {@code Application.attachBaseContext} entry: Android order is Application
     * constructor, attachBaseContext, ContentProvider onCreate, Application
     * onCreate, so this also catches provider-init crashes. A crash in the
     * Application {@code <clinit>}/constructor, appComponentFactory or native
     * code can still precede it; then no log file appears, which is itself the
     * signal.
     */
    public static void install(Context context) {
        try {
            if (installed) {
                checkpoint("install_again");
                return;
            }
            Context app = context.getApplicationContext();
            if (app == null) {
                app = context;
            }
            File dir = null;
            try {
                dir = app.getExternalFilesDir(null);
            } catch (Throwable ignored) {
                // Fall through to internal storage.
            }
            if (dir == null) {
                dir = app.getFilesDir();
            }
            if (dir == null) {
                return;
            }
            logFile = new File(dir, LOG_NAME);
            installed = true;
            writeHeader(app);
            final Thread.UncaughtExceptionHandler previous =
                    Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
                @Override
                public void uncaughtException(Thread thread, Throwable error) {
                    try {
                        writeCrash(thread, error);
                    } catch (Throwable ignored) {
                        // Diagnostics must never mask the original crash.
                    }
                    if (previous != null) {
                        previous.uncaughtException(thread, error);
                    } else {
                        Process.killProcess(Process.myPid());
                        System.exit(10);
                    }
                }
            });
            checkpoint("install");
        } catch (Throwable ignored) {
            // Diagnostics must never crash the host app.
        }
    }

    /** Records one named checkpoint line. Safe to call before install (no-op). */
    public static void checkpoint(String name) {
        try {
            append("checkpoint name=" + sanitize(name));
        } catch (Throwable ignored) {
            // Diagnostics must never crash the host app.
        }
    }

    // No-argument wrappers for bytecode hooks: patched lifecycle methods need
    // no scratch register to load a string constant.
    public static void checkpointAppOnCreateIn() {
        checkpoint("app_oncreate_in");
    }

    public static void checkpointAppOnCreateOut() {
        checkpoint("app_oncreate_out");
    }

    public static void checkpointActivityOnCreate() {
        checkpoint("activity_oncreate");
    }

    public static void checkpointActivityOnResume() {
        checkpoint("activity_onresume");
    }

    private static void writeHeader(Context app) {
        String versionName = "?";
        long versionCode = -1L;
        try {
            PackageInfo info = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            if (info != null) {
                versionName = String.valueOf(info.versionName);
                versionCode = Build.VERSION.SDK_INT >= 28
                        ? info.getLongVersionCode()
                        : info.versionCode;
            }
        } catch (Throwable ignored) {
            // Header is best-effort.
        }
        boolean accessNetworkStateDeclared = false;
        boolean manageExternalStorageDeclared = false;
        try {
            PackageInfo withPermissions = app.getPackageManager()
                    .getPackageInfo(app.getPackageName(), android.content.pm.PackageManager.GET_PERMISSIONS);
            if (withPermissions != null && withPermissions.requestedPermissions != null) {
                for (String permission : withPermissions.requestedPermissions) {
                    if ("android.permission.ACCESS_NETWORK_STATE".equals(permission)) {
                        accessNetworkStateDeclared = true;
                    }
                    if ("android.permission.MANAGE_EXTERNAL_STORAGE".equals(permission)) {
                        manageExternalStorageDeclared = true;
                    }
                }
            }
        } catch (Throwable ignored) {
            // Header is best-effort.
        }
        String allFilesManager = "na";
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                allFilesManager = String.valueOf(Environment.isExternalStorageManager());
            }
        } catch (Throwable ignored) {
            // Header is best-effort.
        }
        append("header candidate=" + BUNDLE_VERSION + " session=" + timestamp() + " package=" + sanitize(app.getPackageName())
                + " versionName=" + sanitize(versionName)
                + " versionCode=" + versionCode
                + " bundle=" + BUNDLE_VERSION
                + " manufacturer=" + sanitize(Build.MANUFACTURER)
                + " model=" + sanitize(Build.MODEL)
                + " android=" + sanitize(Build.VERSION.RELEASE)
                + " sdk=" + Build.VERSION.SDK_INT
                + " build=" + sanitize(Build.DISPLAY)
                + " accessNetworkStateDeclared=" + accessNetworkStateDeclared
                + " manageExternalStorageDeclared=" + manageExternalStorageDeclared
                + " allFilesManager=" + allFilesManager);
    }

    private static void writeCrash(Thread thread, Throwable error) {
        StringBuilder out = new StringBuilder();
        out.append("crash thread=").append(sanitize(thread.getName()))
                .append(" tid=").append(thread.getId()).append('\n');
        int depth = 0;
        for (Throwable cause = error; cause != null && depth < 10; cause = cause.getCause(), depth++) {
            out.append(depth == 0 ? "exception " : "caused_by ")
                    .append(cause.getClass().getName())
                    .append(": ").append(sanitize(String.valueOf(cause.getMessage())))
                    .append('\n');
            StackTraceElement[] frames = cause.getStackTrace();
            int limit = Math.min(frames.length, 60);
            for (int i = 0; i < limit; i++) {
                out.append("  at ").append(frames[i].toString()).append('\n');
            }
            if (frames.length > limit) {
                out.append("  ... ").append(frames.length - limit).append(" more\n");
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        appendBlock(out.toString());
    }

    private static void append(String line) {
        appendBlock(line + "\n");
    }

    private static void appendBlock(String block) {
        File file = logFile;
        if (file == null) {
            return;
        }
        synchronized (LOCK) {
            try {
                rotateIfNeeded(file);
                FileOutputStream stream = new FileOutputStream(file, true);
                try {
                    stream.write((timestamp()
                            + " pid=" + Process.myPid()
                            + " tid=" + Process.myTid()
                            + " " + block).getBytes("UTF-8"));
                    stream.flush();
                    try {
                        stream.getFD().sync();
                    } catch (Throwable ignored) {
                        // Flush already done; sync is best-effort.
                    }
                } finally {
                    stream.close();
                }
            } catch (Throwable ignored) {
                // Diagnostics must never crash the host app.
            }
        }
    }

    private static void rotateIfNeeded(File file) {
        try {
            if (file.length() > MAX_BYTES) {
                File old = new File(file.getParentFile(), LOG_NAME + ".old");
                if (old.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    old.delete();
                }
                //noinspection ResultOfMethodCallIgnored
                file.renameTo(old);
            }
        } catch (Throwable ignored) {
            // Rotation is best-effort; appending continues regardless.
        }
    }

    private static String timestamp() {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date());
    }

    /** Single-line, length-capped value; header/message text can contain anything. */
    private static String sanitize(String value) {
        if (value == null) {
            return "null";
        }
        String cleaned = value.replace('\n', ' ').replace('\r', ' ').trim();
        // Exception messages can embed user file paths; the dump must not carry them.
        cleaned = cleaned.replaceAll("/storage/[^\\s:]+", "/storage/<redacted>");
        cleaned = cleaned.replaceAll("/data/(?:data|user)/[^\\s:]+", "/data/<redacted>");
        if (cleaned.length() > 500) {
            cleaned = cleaned.substring(0, 500) + "...";
        }
        return cleaned.isEmpty() ? "-" : cleaned;
    }
}
