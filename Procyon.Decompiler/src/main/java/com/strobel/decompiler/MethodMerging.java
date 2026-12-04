/*
 * MethodMerging.java
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.decompiler;

import com.strobel.assembler.ir.attributes.AttributeNames;
import com.strobel.assembler.ir.attributes.LineNumberTableAttribute;
import com.strobel.assembler.ir.attributes.LineNumberTableEntry;
import com.strobel.assembler.ir.attributes.SourceAttribute;
import com.strobel.assembler.metadata.MethodDefinition;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Chooses the methods whose variables are merged to make room while stretching lines.  As a filter
 * it notes the original line numbers of each method which gets decompiled, which is how methods are
 * found again in the output, and picks those chosen so far: none at first.
 */
final class MethodMerging implements Predicate<MethodDefinition> {

    private final Map<String, Set<Integer>> _lines = new LinkedHashMap<>();
    private final Set<String> _chosen = new HashSet<>();

    @Override
    public boolean test(final MethodDefinition method) {
        final String key = method.getDeclaringType().getInternalName() + '.' +
                           method.getName() + method.getErasedSignature();

        _lines.computeIfAbsent(key, k -> originalLines(method));

        return _chosen.contains(key);
    }

    /**
     * Chooses the methods which are laid out more cheaply with their variables merged.  Tells
     * whether that makes for a layout different from both of those compared: one merging nowhere,
     * and one merging everywhere and, if {@code collapsedImports}, collapsing imports as well.
     */
    boolean choose(
        final AbstractLineNumberFormatter unmerged,
        final AbstractLineNumberFormatter merged,
        final boolean collapsedImports) {

        for (final Map.Entry<String, Set<Integer>> method : _lines.entrySet()) {
            if (merged.getCost(method.getValue()) < unmerged.getCost(method.getValue())) {
                _chosen.add(method.getKey());
            }
        }

        return _chosen.size() < _lines.size() && (collapsedImports || !_chosen.isEmpty());
    }

    private static Set<Integer> originalLines(final MethodDefinition method) {
        final Set<Integer> lines = new HashSet<>();
        final LineNumberTableAttribute table =
            SourceAttribute.find(AttributeNames.LineNumberTable, method.getSourceAttributes());

        if (table != null) {
            for (final LineNumberTableEntry entry : table.getEntries()) {
                lines.add(entry.getLineNumber());
            }
        }

        return lines;
    }
}
