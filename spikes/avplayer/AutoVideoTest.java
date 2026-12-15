// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/** Run with app_process on the reference tablet, passing "on" (or "off" on other hosts). */
public final class AutoVideoTest {
    public static void main(String[] args) {
        if (args.length != 1 || !("on".equals(args[0]) || "off".equals(args[0])))
            throw new IllegalArgumentException("expected on or off");
        for (int i = 0; i < 32; i++) {
            boolean actual = AutoVideo.enabled((i & 1) != 0, (i & 2) != 0, (i & 4) != 0,
                    (i & 8) == 0 ? "iPhone14,7" : "iPad14,1", (i & 16) == 0 ? "24B156" : "other");
            if (actual != (i == 0 && "on".equals(args[0])))
                throw new AssertionError("unexpected selection at " + i);
        }
        System.out.println("AutoVideo OK (32 cases)");
    }
}
