// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;

import java.io.File;

/** Run with run-as and app_process on either reference device, passing "on" (or "off" on other hosts). */
public final class AutoVideoTest {
    private static LocalSocket connect(File dir, boolean admitted) throws Exception {
        LocalSocket peer = new LocalSocket();
        try {
            peer.connect(new LocalSocketAddress(new File(dir, "avc.sock").getPath(),
                    LocalSocketAddress.Namespace.FILESYSTEM));
            peer.setSoTimeout(3000);
            int mask = peer.getInputStream().read();
            if (admitted ? mask < 0 || (mask & 1) == 0 : mask != -1)
                throw new AssertionError("unexpected admission " + mask);
            return peer;
        } catch (Exception | AssertionError e) {
            peer.close();
            throw e;
        }
    }

    private static void verify(File dir, VideoDecoderLink link, boolean auto) throws Exception {
        if (link == null) throw new AssertionError("listener did not start");
        try (VideoDecoderLink listener = link;
                LocalSocket first = connect(dir, true);
                LocalSocket excess = connect(dir, false)) {
            if (auto) {
                // Release while the replacement is waiting for admission.
                Thread release = new Thread(() -> {
                    try {
                        Thread.sleep(40);
                        first.close();
                    } catch (Exception e) {
                        throw new AssertionError(e);
                    }
                });
                release.start();
                try (LocalSocket replacement = connect(dir, true)) {
                    release.join();
                    listener.close();
                    if (replacement.getInputStream().read() != -1)
                        throw new AssertionError("replacement still connected");
                }
            } else {
                listener.close();
                if (first.getInputStream().read() != -1) throw new AssertionError("peer still connected");
            }
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !("on".equals(args[0]) || "off".equals(args[0])))
            throw new IllegalArgumentException("expected on or off");
        for (int i = 0; i < 32; i++) {
            boolean actual = AutoVideo.enabled((i & 1) != 0, (i & 2) != 0, (i & 4) != 0,
                    (i & 8) == 0 ? "iPhone14,7" : "iPad14,1", (i & 16) == 0 ? "24B156" : "other");
            if (actual != (i == 0 && "on".equals(args[0])))
                throw new AssertionError("unexpected selection at " + i);
        }
        System.out.println("AutoVideo OK (32 cases)");
        if ("on".equals(args[0])) {
            File dir = java.nio.file.Files.createTempDirectory(
                    java.nio.file.Paths.get("files").toAbsolutePath(), "auto-avc").toFile();
            try {
                for (boolean auto : new boolean[]{false, true}) {
                    verify(dir, VideoDecoderLink.forBoot(dir, true, auto), auto);
                    verify(dir, VideoDecoderLink.reattach(dir), auto);
                }
                if (VideoDecoderLink.forBoot(dir, false, false) != null || VideoDecoderLink.reattach(dir) != null)
                    throw new AssertionError("disabled listener");
                System.out.println("Video slots, close and reattach OK");
            } finally {
                new File(dir, "avc.enabled").delete();
                dir.delete();
            }
        }
    }
}
