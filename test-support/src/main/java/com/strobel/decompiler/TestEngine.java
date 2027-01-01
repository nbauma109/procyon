/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's new engine, a Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM 9.11.1 replaces the legacy Mono.Cecil-derived metadata reader on the modern path.
 */

package com.strobel.decompiler;

import java.util.Arrays;

/**
 * Test-only engine selection for the historical API and CLI suites.
 * The application default remains modern; ordinary test runs remain legacy
 * until the common suite is ready. Both modes use the same test assertions.
 */
public final class TestEngine {
    private TestEngine() {}

    public static DecompilerEngine selected() {
        return DecompilerEngine.valueOf(System.getProperty("procyon.test.engine", "LEGACY"));
    }

    public static DecompilerSettings settings() {
        final DecompilerSettings settings = DecompilerSettings.javaDefaults();
        settings.setEngine(selected());
        return settings;
    }

    public static String[] arguments(final String... arguments) {
        if (selected() == DecompilerEngine.MODERN) return arguments;
        final String[] legacy = Arrays.copyOf(arguments, arguments.length + 1);
        System.arraycopy(legacy, 0, legacy, 1, arguments.length);
        legacy[0] = "-leg";
        return legacy;
    }
}
