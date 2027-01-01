/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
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
