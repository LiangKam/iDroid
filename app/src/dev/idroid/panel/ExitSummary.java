// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/** Treat all guest log text as private, including process names and signal details. */
final class ExitSummary {
    static String category(String line) {
        if (line == null) return "unknown";
        if (line.contains("guest breakpoint")) return "guest breakpoint";
        if (line.contains("panic")) return "panic";
        if (line.contains("abort")) return "abort";
        if (line.contains("exits, status")) return "exit";
        return "unknown";
    }

    static String describe(Integer status, long seconds, String line) {
        if (status == null) return "Kernel launch failed";
        if (status == 0) return null;
        return "Guest exited after " + seconds + " s (status " + status + ")\n"
                + "Last log category (may be unrelated) = " + category(line);
    }
}
