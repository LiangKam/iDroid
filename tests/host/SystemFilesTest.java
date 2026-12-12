// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

public final class SystemFilesTest {
    private static final String[] SYSTEM = {
            "root/sbin/launchd", "root/private/var/mobile/document", "root.new/partial",
            "disks/data", "firmware/tree", "gpu/cache", "fwprep-scratch/image",
            "mac-guide-seen", "setup-by-script"
    };

    private static void check(boolean ok, Path path) {
        if (!ok) throw new AssertionError(path);
    }

    private static void write(Path path, int value) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, new byte[]{(byte)value});
    }

    private static void expect(Path path, int value) throws IOException {
        check(java.util.Arrays.equals(Files.readAllBytes(path), new byte[]{(byte)value}), path);
    }

    private static void reject(Path home) {
        try {
            SystemFiles.detach(home.toFile());
            throw new AssertionError("Unexpected removal of " + home);
        } catch (IOException expected) { }
    }

    private static void isolation(Path dir) throws IOException {
        Path files = dir.resolve("files"), ipsw = dir.resolve("Download/restore.ipsw");
        Path[] homes = {files, files.resolve("watch"), files.resolve("pad"), files.resolve("mac")};
        write(ipsw, 42);
        write(files.resolve("device"), 3);
        for (int i = 0; i < homes.length; i++) {
            for (String file : SYSTEM) write(homes[i].resolve(file), i);
            write(homes[i].resolve("unrelated/keep"), i);
        }
        for (int i = 0; i < homes.length; i++) {
            Path home = homes[i], trash = SystemFiles.detach(home.toFile());
            check(trash.equals(home.resolve(".removing-system")), trash);
            for (String file : SYSTEM) {
                Path original = home.resolve(file.split("/")[0]);
                check(Files.notExists(original, NOFOLLOW_LINKS), original);
                expect(trash.resolve(file), i);
            }
            reject(home);
            // 模拟清理中断后同一设备已重装，重试只能删除旧系统。
            Files.delete(trash.resolve("root/sbin/launchd"));
            for (String file : SYSTEM) write(home.resolve(file), i + 10);
            reject(home);  // Never reuse another removal's directory.
            SystemFiles.purge(trash);
            check(Files.notExists(trash, NOFOLLOW_LINKS), trash);
            for (int j = 0; j < homes.length; j++) {
                for (String file : SYSTEM) expect(homes[j].resolve(file), j <= i ? j + 10 : j);
                expect(homes[j].resolve("unrelated/keep"), j);
            }
            expect(files.resolve("device"), 3);
            expect(ipsw, 42);
        }
    }

    private static void links(Path dir) throws IOException {
        Path real = dir.resolve("files"), alias = dir.resolve("alias"), other = dir.resolve("other");
        try {
            Files.createSymbolicLink(alias, real);
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            System.out.println("SKIP symbolic links: " + e);
            return;
        }
        reject(alias);
        Files.createDirectory(other);
        Files.createSymbolicLink(other.resolve("root"), real.resolve("root"));
        reject(other);
        expect(real.resolve("root/sbin/launchd"), 10);

        Files.createSymbolicLink(real.resolve("root/link"), dir.resolve("Download"));
        Path trash = SystemFiles.detach(real.toFile());
        SystemFiles.purge(trash);
        check(Files.notExists(trash, NOFOLLOW_LINKS), trash);
        expect(dir.resolve("Download/restore.ipsw"), 42);
        reject(real);
    }

    private static void clean(Path path) throws IOException {
        if (Files.isDirectory(path, NOFOLLOW_LINKS)) {
            try (DirectoryStream<Path> children = Files.newDirectoryStream(path)) {
                for (Path child : children) clean(child);
            }
        }
        Files.deleteIfExists(path);
    }

    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("system-files-test");
        try {
            Path incomplete = dir.resolve("incomplete");
            write(incomplete.resolve("root/keep"), 7);
            reject(incomplete);
            expect(incomplete.resolve("root/keep"), 7);
            isolation(dir);
            links(dir);
            System.out.println("SystemFilesTest passed");
        } finally {
            clean(dir);
        }
    }
}
