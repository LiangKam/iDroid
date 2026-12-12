// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;

import static java.nio.file.FileVisitResult.CONTINUE;

/** Files owned by one installation. The phone's home is also the parent of the other systems. */
final class SystemFiles {
    private static final String TRASH = ".removing-system";
    private static final String[] PARTS = {
            "root", "disks", "firmware", "root.new", "fwprep-scratch", "gpu", "mac-guide-seen", "setup-by-script"
    };

    static Path trash(File home) {
        return home.toPath().resolve(TRASH);
    }

    static boolean pending(File home) {
        return Files.isDirectory(trash(home), LinkOption.NOFOLLOW_LINKS);
    }

    // 锁内只移动明确属于目标系统的项目。绝不递归删除 home，iPhone 和其他系统共用它。
    static Path detach(File home) throws IOException {
        Path dir = home.toPath(), root = dir.resolve("root");
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)
                || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)
                || !Files.exists(root.resolve("sbin/launchd"))) {
            throw new IOException("No installed system");
        }
        Path old = Files.createDirectory(trash(home));
        int i = 0;
        try {
            for (; i < PARTS.length; i++) {
                Path source = dir.resolve(PARTS[i]);
                if (i != 0 && Files.notExists(source, LinkOption.NOFOLLOW_LINKS)) continue;
                Files.move(source, old.resolve(PARTS[i]), StandardCopyOption.ATOMIC_MOVE);
            }
        } catch (IOException failure) {
            // Nothing has been deleted. Roll back before releasing the device selection lock.
            for (int j = i - 1; j >= 0; j--) {
                Path saved = old.resolve(PARTS[j]);
                try {
                    if (!Files.notExists(saved, LinkOption.NOFOLLOW_LINKS))
                        Files.move(saved, dir.resolve(PARTS[j]));
                } catch (IOException rollback) {
                    failure.addSuppressed(rollback);
                }
            }
            try { Files.delete(old); } catch (IOException e) { failure.addSuppressed(e); }
            throw failure;
        }
        return old;
    }

    /** Retry only the detached tree. Even a new installation at the old path is left alone. */
    static void purge(Path old) throws IOException {
        if (!old.getFileName().toString().equals(TRASH) ||
                !Files.isDirectory(old.getParent(), LinkOption.NOFOLLOW_LINKS) ||
                !Files.isDirectory(old, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Invalid removal directory");
        // 固件中存在绝对和相对链接。只删除链接本身，不跟随目标。
        Files.walkFileTree(old, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) throws IOException {
                File f = dir.toFile();
                if (!f.canWrite() && !f.setWritable(true)) throw new IOException("Read-only directory");
                return CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file);
                return CONTINUE;
            }

            @Override public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
                if (error != null) throw error;
                Files.delete(dir);
                return CONTINUE;
            }
        });
    }
}
