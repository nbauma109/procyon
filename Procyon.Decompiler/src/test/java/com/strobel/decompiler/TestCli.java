/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 */

package com.strobel.decompiler;

import static org.junit.Assert.assertEquals;

/** Run the same command line in either engine without exiting the JUnit worker. */
final class TestCli {
    private TestCli() {}

    static void run(final String... arguments) {
        assertEquals("CLI exit status", 0, DecompilerDriver.run(TestEngine.arguments(arguments)));
    }
}
