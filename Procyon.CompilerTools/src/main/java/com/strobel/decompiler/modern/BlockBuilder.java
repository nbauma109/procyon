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
        for (final AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof LabelNode) labels.put((LabelNode) instruction, code.size());
            if (instruction.getOpcode() >= 0) code.add(instruction);
        }
        final Set<Integer> leaders = new TreeSet<>();
        if (!code.isEmpty()) leaders.add(0);
        for (int index = 0; index < code.size(); index++) {
            final AbstractInsnNode instruction = code.get(index);
            if (instruction instanceof JumpInsnNode) {
                leaders.add(target((JumpInsnNode) instruction));
                if (index + 1 < code.size()) leaders.add(index + 1);
            }
            else if (terminal(instruction.getOpcode()) && index + 1 < code.size()) {
                leaders.add(index + 1);
            }
        }
        starts = new ArrayList<>(leaders);
        for (int i = 0; i < starts.size(); i++) blocks.put(starts.get(i), i);
    }

    static boolean terminal(final int opcode) {
        return opcode >= IRETURN && opcode <= RETURN || opcode == ATHROW;
    }

    int blockTarget(final JumpInsnNode jump) {
        return blocks.get(target(jump));
    }

    private int target(final JumpInsnNode jump) {
        final Integer index = labels.get(jump.label);
        if (index == null || index >= code.size())
            throw new UnsupportedOperationException("Modern engine: invalid branch target");
        return index;
    }

    int end(final int block) {
        return block + 1 < starts.size() ? starts.get(block + 1) : code.size();
    }
}
