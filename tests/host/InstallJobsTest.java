// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public final class InstallJobsTest {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }

    static void write(File f, String data) throws IOException {
        Files.createDirectories(f.getParentFile().toPath());
        Files.write(f.toPath(), data.getBytes(StandardCharsets.UTF_8));
    }

    public static void main(String[] args) throws Exception {
        File home = Files.createTempDirectory("ipa-job-test").toFile();
        try {
            InstallJobs store = new InstallJobs(home);
            String first = InstallJobs.newId(), second = InstallJobs.newId();
            check(first.compareTo(second) < 0);
            InstallJobs.Job a = new InstallJobs.Job(first, "更新\nReader.ipa");
            InstallJobs.Job b = new InstallJobs.Job(second, "Reader.ipa");
            File source = new File(home, "Download/Reader.ipa");
            File part = new File(store.inbox, first + ".part");
            File pending = new File(store.inbox, second);
            File rollback = new File(pending, ".previous/Info.plist");
            File receipt = new File(store.inbox, ".results/" + second);
            write(source, "original");
            write(new File(part, "Payload/tmp"), "partial");
            write(rollback, "keep");
            a.bytes = 32768;
            store.save(a, "unpacking", "");
            store.save(b, "waiting", "");
            File legacy = new File(store.inbox, "20250101-123456-888.part");
            check(legacy.mkdirs() && legacy.setLastModified(10000));
            File unrelated = new File(store.inbox, "other.part");
            check(unrelated.mkdirs() && unrelated.setLastModified(10000));
            // Emulate another process reopening the host while iOS is still offline.
            store = new InstallJobs(home);
            store.recover();
            check(!part.exists() && !legacy.exists() && unrelated.exists() && rollback.exists());
            check(store.list().get(0).stage.equals("waiting"));
            check(store.list().get(1).stage.equals("interrupted"));
            check(store.list().get(1).bytes == 32768 && store.list().get(1).name.equals("更新 Reader.ipa"));
            File phase = new File(pending, ".phase");
            write(phase, "restoring");
            check(store.list().get(0).stage.equals("restoring"));
            write(phase, "installed");
            check(store.list().get(0).stage.equals("waiting"));
            Files.delete(phase.toPath());
            for (String stage : new String[]{"checking","moving","registering","restoring","recovery","restored"}) {
                write(receipt, stage + "\nmessage");
                InstallJobs.Job updated = store.list().get(0);
                check(updated.id.equals(second) && updated.stage.equals(stage) && updated.detail.equals("message"));
                check(updated.finished() == stage.equals("restored"));
                check(store.list().get(1).stage.equals("interrupted"));
            }
            InstallJobs.Job noResult = new InstallJobs.Job(InstallJobs.newId(), "missing.ipa");
            store.save(noResult, "waiting", "");
            check(store.list().get(0).stage.equals("unknown"));
            for (int i = 0; i < 35; i++) {
                InstallJobs.Job job = new InstallJobs.Job(InstallJobs.newId(), "test.ipa");
                store.save(job, "unpack_failed", "bad ZIP");
            }
            store.recover();
            check(rollback.exists() && receipt.exists() && source.exists());
            check(store.list().size() == 33);
            check(new String(Files.readAllBytes(source.toPath()), StandardCharsets.UTF_8).equals("original"));
            System.out.println("InstallJobsTest passed: offline, interruption, isolation, retention and cleanup");
        } finally {
            InstallJobs.deletePart(home);
        }
    }
}
