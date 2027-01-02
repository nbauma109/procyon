/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.tree.*;
import java.util.*;
import static org.objectweb.asm.Opcodes.*;

/** Splits JVM instructions at labels targeted by branches and after terminators. */
final class BlockBuilder {
    final List<AbstractInsnNode> code = new ArrayList<>();
    private final Map<LabelNode, Integer> labels = new IdentityHashMap<>();
    final List<Integer> starts;
    private final Map<Integer, Integer> blocks = new HashMap<>();

    BlockBuilder(final MethodNode method) {
        this(method, Collections.emptyList());
    }

    BlockBuilder(final MethodNode method, final int additionalLeader) {
        this(method, Collections.singletonList(additionalLeader));
    }

    BlockBuilder(final MethodNode method, final Collection<Integer> additionalLeaders) {
        this(method, additionalLeaders, Collections.emptySet());
    }

    BlockBuilder(final MethodNode method, final Collection<Integer> additionalLeaders,
                 final Set<Integer> foldedLeaders) {
        for (final AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof LabelNode) labels.put((LabelNode) instruction, code.size());
            if (instruction.getOpcode() >= 0) code.add(instruction);
        }
        final Set<Integer> leaders = new TreeSet<>();
        if (!code.isEmpty()) leaders.add(0);
        for (int index = 0; index < code.size(); index++) {
            final AbstractInsnNode instruction = code.get(index);
            if (instruction instanceof JumpInsnNode) {
                leaders.add(target(((JumpInsnNode) instruction).label));
                if (index + 1 < code.size()) leaders.add(index + 1);
            }
            else if (instruction instanceof TableSwitchInsnNode || instruction instanceof LookupSwitchInsnNode) {
                final LabelNode defaultLabel = instruction instanceof TableSwitchInsnNode ?
                    ((TableSwitchInsnNode) instruction).dflt : ((LookupSwitchInsnNode) instruction).dflt;
                final List<LabelNode> targets = instruction instanceof TableSwitchInsnNode ?
                    ((TableSwitchInsnNode) instruction).labels : ((LookupSwitchInsnNode) instruction).labels;
                leaders.add(target(defaultLabel));
                for (final LabelNode label : targets) leaders.add(target(label));
                if (index + 1 < code.size()) leaders.add(index + 1);
            }
            else if (terminal(instruction.getOpcode()) && index + 1 < code.size()) {
                leaders.add(index + 1);
            }
        }
        // Exception ranges are half-open. Split at both boundaries even if
        // normal control flow would otherwise keep these instructions together.
        for (final TryCatchBlockNode handler : method.tryCatchBlocks) {
            leaders.add(target(handler.start));
            final int end = boundary(handler.end);
            if (end < code.size()) leaders.add(end);
            leaders.add(target(handler.handler));
        }
        for (final int additionalLeader : additionalLeaders)
            if (additionalLeader >= 0 && additionalLeader < code.size()) leaders.add(additionalLeader);
        leaders.removeAll(foldedLeaders);
        starts = new ArrayList<>(leaders);
        for (int i = 0; i < starts.size(); i++) blocks.put(starts.get(i), i);
    }

    static boolean terminal(final int opcode) {
        return opcode >= IRETURN && opcode <= RETURN || opcode == ATHROW;
    }

    int blockTarget(final JumpInsnNode jump) {
        return blockTarget(jump.label);
    }

    int blockTarget(final LabelNode label) {
        return blocks.get(target(label));
    }

    int blockBoundary(final LabelNode label) {
        final int index = boundary(label);
        return index == code.size() ? starts.size() : blocks.get(index);
    }

    int instructionBoundary(final LabelNode label) { return boundary(label); }

    private int boundary(final LabelNode label) {
        final Integer index = labels.get(label);
        if (index == null || index > code.size())
            throw new UnsupportedOperationException("Modern engine: invalid exception or branch boundary");
        return index;
    }

    private int target(final LabelNode label) {
        final int index = boundary(label);
        if (index >= code.size())
            throw new UnsupportedOperationException("Modern engine: invalid branch target");
        return index;
    }

    int end(final int block) {
        return block + 1 < starts.size() ? starts.get(block + 1) : code.size();
    }
}
