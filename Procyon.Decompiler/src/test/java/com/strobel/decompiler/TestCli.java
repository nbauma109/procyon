/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's new engine, a Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM 9.11.1 replaces the legacy Mono.Cecil-derived metadata reader on the modern path.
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
