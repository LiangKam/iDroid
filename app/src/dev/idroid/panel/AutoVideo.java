// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Build;

/** Limit automatic selection to the host and guest tested together in Safari and Photos. */
final class AutoVideo {
    static boolean enabled(boolean safe, boolean configured, boolean customProgram, String model, String build) {
        if (safe || configured || customProgram) return false;
        if (!"iPhone14,7".equals(model) || !"24B156".equals(build)
                || Build.VERSION.SDK_INT != 36 || !"vivo".equalsIgnoreCase(Build.MANUFACTURER)
                || !"PA2671".equals(Build.MODEL)) return false;
        try {
            MediaCodecList list = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
            return matches(list, MediaFormat.MIMETYPE_VIDEO_AVC, "c2.qti.avc.decoder")
                    && matches(list, MediaFormat.MIMETYPE_VIDEO_HEVC, "c2.qti.hevc.decoder");
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static boolean matches(MediaCodecList list, String mime, String name) {
        MediaFormat sample = MediaFormat.createVideoFormat(mime, 1280, 720);
        for (MediaCodecInfo info : list.getCodecInfos()) {
            if (info.isEncoder() || info.isAlias() || !info.isHardwareAccelerated()
                    || info.isSoftwareOnly()) continue;
            for (String type : info.getSupportedTypes()) {
                if (mime.equalsIgnoreCase(type) && info.getCapabilitiesForType(type).isFormatSupported(sample))
                    return name.equals(info.getName());
            }
        }
        return false;
    }
}
