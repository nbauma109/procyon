/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's new engine, a Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM 9.11.1 replaces the legacy Mono.Cecil-derived metadata reader on the modern path.
 */

package com.strobel.decompiler;

import com.strobel.assembler.flowanalysis.ControlFlowGraph;
import com.strobel.assembler.flowanalysis.ModernDominance;

/**
 * Selects the decompiler's analysis pipeline. Modern currently shares the JVM
 * reader and Java AST with Legacy while individual analysis passes are migrated.
 */
public enum DecompilerEngine {
    MODERN,
    LEGACY;

    public void computeDominance(final ControlFlowGraph graph) {
        if (this == LEGACY) {
            graph.computeDominance();
        }
        else {
            ModernDominance.compute(graph, null);
        }
    }
}
