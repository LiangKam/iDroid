// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;

final class BootDiagnostics {
    static void show(Activity a) {
        AlertDialog dialog = new AlertDialog.Builder(a).setTitle(R.string.diag_title)
                .setMessage("").setPositiveButton(android.R.string.ok, null).show();
        android.view.View view = dialog.getWindow().getDecorView();
        Runnable tick = new Runnable() {
            public void run() {
                if (!dialog.isShowing() || a.isDestroyed() || a.isFinishing()) return;
                dialog.setMessage(summary(a));
                view.postDelayed(this, 1000);
            }
        };
        dialog.setOnDismissListener(d -> view.removeCallbacks(tick));
        tick.run();
    }

    private static String seconds(long stamp, long base) {
        return stamp < 0 ? "—" : String.format("%.1f s", Math.max(0, stamp - base) / 1000.0);
    }

    private static String summary(Activity a) {
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        a.getSystemService(ActivityManager.class).getMemoryInfo(m);
        String heat = "—";
        if (Build.VERSION.SDK_INT >= 29) {
            int status = a.getSystemService(PowerManager.class).getCurrentThermalStatus();
            String[] levels = a.getResources().getStringArray(R.array.diag_heat);
            if (status >= 0 && status < levels.length) heat = levels[status];
        }
        String host = a.getString(R.string.diag_host, m.availMem >> 20, m.totalMem >> 20, heat);
        BootStats b = Kernel.stats;
        String boot = a.getString(R.string.diag_none);
        if (b != null) synchronized (b) {
            long now = SystemClock.elapsedRealtime();
            boot = a.getString(R.string.diag_boot,
                    b.failed || Kernel.ended() ? a.getString(R.string.diag_ended) : seconds(now, b.start),
                    seconds(b.launched, b.start), seconds(b.connected, b.start),
                    seconds(b.first, b.start), seconds(b.ready, b.start),
                    b.last < 0 ? "—" : seconds(now, b.last),
                    b.fps < 0 ? "—" : Long.toString(b.fps),
                    b.sampled < 0 ? "—" : seconds(now, b.sampled),
                    b.launched < 0 ? "—" : b.gpu ? "GPU" : "CPU");
        }
        return boot + "\n\n" + host;
    }
}
