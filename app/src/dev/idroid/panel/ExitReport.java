// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;

/** Keep only the last unexpected exit, independent of the panel Activity lifetime. */
final class ExitReport {
    private static final String KEY = "latest";
    private static Process watched; // guarded by Kernel.class
    private static long started;

    static void watch(Context context, Process child) {
        Context app = context.getApplicationContext();
        watched = child;
        started = SystemClock.elapsedRealtime();
        new Thread(() -> {
            try {
                child.waitFor();
                synchronized (Kernel.class) {
                    if (child == watched) finish(app);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "guest-exit").start();
    }

    // Called under the same lock before the next boot can truncate ikernel.log.
    static void finish(Context c) {
        Process child = watched;
        watched = null;
        if (child == null || child.isAlive()) return;
        int code = child.exitValue();
        if (code != 0) save(c, ExitSummary.describe(code,
                (SystemClock.elapsedRealtime() - started) / 1000, Kernel.why(c)));
    }

    static void cancel() {
        watched = null;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("guest-exit", Context.MODE_PRIVATE);
    }

    static synchronized void save(Context c, String description) {
        String report = "iDroid " + UpdateCheck.currentVersion(c) + " / Android API "
                + Build.VERSION.SDK_INT + " / " + Device.current(c).name() + "\n"
                + java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
                + "\n" + description;
        prefs(c).edit().putString(KEY, report).apply();
    }

    static void preview(Activity a) {
        String text = prefs(a).getString(KEY, null);
        AlertDialog.Builder dialog = new AlertDialog.Builder(a).setTitle(R.string.exit_title)
                .setNegativeButton(android.R.string.cancel, null);
        if (text == null) dialog.setMessage(R.string.exit_empty);
        else dialog.setMessage(text)
                .setPositiveButton(R.string.exit_share, (d, w) -> LogShare.shareSummary(a, text))
                .setNeutralButton(R.string.exit_clear, (d, w) -> {
                    synchronized (ExitReport.class) {
                        if (text.equals(prefs(a).getString(KEY, null))) prefs(a).edit().remove(KEY).apply();
                    }
                });
        dialog.show();
    }
}
