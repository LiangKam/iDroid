// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.os.Build;

/** Only select AVC on tested host and guest combinations. */
final class AutoVideo {
    static boolean enabled(boolean safe, boolean configured, boolean customProgram, String model, String build) {
        if (safe || configured || customProgram) return false;
        if (!"iPhone14,7".equals(model) || !"24B156".equals(build)) return false;
        boolean tablet = Build.VERSION.SDK_INT == 36 && "vivo".equalsIgnoreCase(Build.MANUFACTURER)
                && "PA2671".equals(Build.MODEL);
        boolean phone = Build.VERSION.SDK_INT == 35 && "OnePlus".equalsIgnoreCase(Build.MANUFACTURER)
                && "PGP110".equals(Build.MODEL);
        return (tablet || phone) && VideoDecoderLink.hasTestedAvcDecoder();
    }
}
