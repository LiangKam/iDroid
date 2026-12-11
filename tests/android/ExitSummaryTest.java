// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

public class ExitSummaryTest {
    public static void main(String[] args) {
        String secret = "/private/user/Alice 192.0.2.4 0xaabbcc Serial=1234 https://private.invalid";
        for (String category : new String[]{"abort", "panic", "guest breakpoint", "exit", "unknown"}) {
            String line = secret + (category.equals("exit") ? "exits, status" : category) + secret;
            if (!category.equals(ExitSummary.category(line))) throw new AssertionError();
        }
        if (ExitSummary.describe(0, 40, secret) != null
                || !"unknown".equals(ExitSummary.category(null))
                || !ExitSummary.describe(9, 40, secret).equals(ExitSummary.describe(9, 40, null))
                || !"Kernel launch failed".equals(ExitSummary.describe(null, 0, secret)))
            throw new AssertionError();
        System.out.println("ExitSummary OK");
    }
}
