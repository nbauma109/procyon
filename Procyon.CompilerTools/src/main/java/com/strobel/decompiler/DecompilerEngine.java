/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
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
