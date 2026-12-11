// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

/** The phone's logical size and the pixels drawn per point, fixed for one boot. */
final class PhoneDisplay {
    static final String PREFS = "phone-display", WIDTH = "points", SCALE = "scale";
    static final int[] WIDTHS = {320, 346, 390, 460, 520};
    final int points, scale, width, height;

    PhoneDisplay(int requested, int quality) {
        int valid = 390;
        for (int w : WIDTHS) if (w == requested) valid = w;
        points = valid;
        scale = quality == 2 ? 2 : 3;
        width = points * scale;
        // Round in points first so both backing scales have the same layout and even pixels.
        height = 2 * Math.round(points * 422f / 390f) * scale;
    }

    boolean standard() { return points == 390 && scale == 3; }
    String mode() { return width + "x" + height; }
}
