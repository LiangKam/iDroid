// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.app.Activity;
import android.content.SharedPreferences;
import android.view.Window;
import android.view.WindowManager;
import android.widget.SeekBar;

/** Overrides only the panel's own window. No WRITE_SETTINGS or global changes. */
final class WindowBrightness {
    private static final String KEY = "windowBrightness";

    private static SharedPreferences prefs(Activity a) {
        return a.getSharedPreferences("panel", Activity.MODE_PRIVATE);
    }

    private static void set(Window w, int value) {
        WindowManager.LayoutParams p = w.getAttributes();
        p.screenBrightness = value < 0 ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                : Math.max(.04f, value / 100f);
        w.setAttributes(p);
    }

    static void apply(Activity a) {
        set(a.getWindow(), prefs(a).getInt(KEY, -1));
    }

    static void reset(Activity a, Window overlay) {
        prefs(a).edit().remove(KEY).apply();
        set(a.getWindow(), -1);
        if (overlay != null) set(overlay, -1);
    }

    static int systemLevel(Activity a) {
        int level = android.provider.Settings.System.getInt(a.getContentResolver(),
                android.provider.Settings.System.SCREEN_BRIGHTNESS, 128);
        return Math.max(0, Math.min(100, Math.round(level * 100f / 255)));
    }

    static SeekBar slider(Activity a, Window overlay) {
        SeekBar bar = new SeekBar(a);
        bar.setContentDescription(a.getString(R.string.panel_brightness));
        bar.setMax(100);
        bar.setProgress(prefs(a).getInt(KEY, systemLevel(a)));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar view, int value, boolean user) {
                if (!user) return;
                set(a.getWindow(), value);
                if (overlay != null) set(overlay, value);
                prefs(a).edit().putInt(KEY, value).apply();
            }
            public void onStartTrackingTouch(SeekBar view) {}
            public void onStopTrackingTouch(SeekBar view) {}
        });
        return bar;
    }
}
