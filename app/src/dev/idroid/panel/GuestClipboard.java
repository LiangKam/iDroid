// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.widget.Toast;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.concurrent.atomic.AtomicBoolean;

/** User-initiated text transfers only. Never reads a URI, listens or runs in the background. */
final class GuestClipboard {
    private static final AtomicBoolean busy = new AtomicBoolean();
    // One direction/status byte and an eight-byte request identifier.
    private static final int HEADER = 9, LIMIT = 4096;

    static void menu(Activity a) {
        new android.app.AlertDialog.Builder(a).setTitle(R.string.clip_title)
                .setItems(new String[]{a.getString(R.string.clip_send), a.getString(R.string.clip_get),
                        a.getString(R.string.clip_install)}, (dialog, i) -> {
                    if (i == 2) Installer.installClip(a);
                    else copy(a, i == 0);
                }).show();
    }

    static void copy(Activity a, boolean toGuest) {
        if (!busy.compareAndSet(false, true)) return;
        ClipboardManager manager = a.getSystemService(ClipboardManager.class);
        CharSequence content = null;
        if (toGuest) {
            ClipData clip = manager.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) content = clip.getItemAt(0).getText();
            if (content == null || content.length() == 0) {
                busy.set(false);
                Toast.makeText(a, R.string.clip_failed, Toast.LENGTH_SHORT).show();
                return;
            }
        }
        String text = content == null ? "" : content.toString();
        new Thread(() -> {
            byte[] reply = new byte[LIMIT];
            int result;
            try { result = launch(a, text, reply); }
            catch (IOException | ErrnoException ex) { result = 0; }
            final int count = result;
            a.runOnUiThread(() -> {
                busy.set(false);
                if (a.isDestroyed() || a.isFinishing() || !a.hasWindowFocus()) return;
                if (count > HEADER && !toGuest)
                    manager.setPrimaryClip(ClipData.newPlainText("iOS",
                            new String(reply, HEADER, count - HEADER, StandardCharsets.UTF_8)));
                Toast.makeText(a, count < 0 ? R.string.clip_long : count == 0 ? R.string.clip_failed :
                        R.string.clip_ok, Toast.LENGTH_SHORT).show();
            });
        }, "Clipboard transfer").start();
    }

    private static int launch(Activity a, String text, byte[] reply) throws IOException, ErrnoException {
        if (text.getBytes(StandardCharsets.UTF_8).length > LIMIT - HEADER) return -1;
        File root = new File(a.getFilesDir(), "root/private/var");
        File inbox = new File(root, "mobile/Media/iDroidInbox");
        FileDescriptor wake = pipe(inbox, ".wake", OsConstants.O_WRONLY);
        try { Os.write(wake, new byte[]{'C'}, 0, 1); }
        finally { Os.close(wake); }
        File apps = new File(root, "mobile/Containers/Data/Application").getCanonicalFile();
        long end = SystemClock.elapsedRealtime() + 12000;
        while (SystemClock.elapsedRealtime() < end) {
            SystemClock.sleep(240);
            if (a.isDestroyed() || a.isFinishing()) return 0;
            File[] containers = apps.listFiles();
            if (containers == null) return 0;
            for (File container : containers) {
                File dir = new File(container, "Library/Caches");
                if (!new File(dir, "idroid-clip-in").exists()) continue;
                if (!dir.equals(dir.getCanonicalFile())) continue;
                File metadata = new File(container, ".com.apple.mobile_container_manager.metadata.plist");
                if (!metadata.isFile() || metadata.length() > 65536 || !metadata.equals(metadata.getCanonicalFile())) continue;
                if (!new String(java.nio.file.Files.readAllBytes(metadata.toPath()),
                        StandardCharsets.ISO_8859_1).contains("dev.idroid.clip")) continue;
                try {
                    int n = exchange(dir, text, reply);
                    if (n != -2) return n;
                } catch (ErrnoException e) {
                    if (e.errno != OsConstants.ENXIO && e.errno != OsConstants.ENOENT) throw e;
                }
            }
        }
        return 0;
    }

    private static FileDescriptor pipe(File dir, String name, int mode) throws ErrnoException, IOException {
        FileDescriptor fd = Os.open(new File(dir, name).getPath(),
                mode | OsConstants.O_NONBLOCK | OsConstants.O_NOFOLLOW | OsConstants.O_CLOEXEC, 0);
        if (OsConstants.S_ISFIFO(Os.fstat(fd).st_mode)) return fd;
        Os.close(fd);
        throw new IOException();
    }

    private static int exchange(File dir, String text, byte[] reply) throws IOException, ErrnoException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > LIMIT - HEADER) return -1;
        long token = new SecureRandom().nextLong();
        byte[] packet = ByteBuffer.allocate(HEADER + bytes.length)
                .put((byte)(bytes.length == 0 ? 'R' : 'W')).putLong(token).put(bytes).array();
        FileDescriptor input = pipe(dir, "idroid-clip-out", OsConstants.O_RDONLY);
        try {
            FileDescriptor output = pipe(dir, "idroid-clip-in", OsConstants.O_WRONLY);
            try {
                if (Os.write(output, packet, 0, packet.length) != packet.length) return 0;
            } finally { Os.close(output); }
            long deadline = SystemClock.elapsedRealtime() + 15000;
            while (SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(40);
                try {
                    int n = Os.read(input, reply, 0, reply.length);
                    if (n >= HEADER && ByteBuffer.wrap(reply).getLong(1) == token)
                        return reply[0] == 1 ? n : reply[0] == 2 ? -1 : reply[0] == 3 ? -2 : 0;
                } catch (ErrnoException e) { if (e.errno != OsConstants.EAGAIN) throw e; }
            }
            return 0;
        } finally { Os.close(input); }
    }
}
