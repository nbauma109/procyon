/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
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

/** The JDK 8 compiler tracks the primary exception of try-with-resources in a
 * local and closes the resource in a catch-all. Once that protocol is matched
 * exactly, rewrite it into the shape of later compilers, on a copy of the
 * method. Anything unexpected leaves the method untouched. */
final class LegacyResourceShape {
    private static final int GROUP = 14;

    private static final class Resource {
        final int primary, resource;
        final List<Integer> closes = new ArrayList<>();
        int catchThrowable, catchAll;
        Resource(final int primary, final int resource) { this.primary = primary; this.resource = resource; }
    }

    private final MethodNode method;
    private final List<AbstractInsnNode> code = new ArrayList<>();
    private final Map<AbstractInsnNode, Integer> positions = new IdentityHashMap<>();

    private LegacyResourceShape(final MethodNode method) {
        this.method = method;
        for (final AbstractInsnNode instruction : method.instructions) {
            if (instruction.getOpcode() < 0) continue;
            positions.put(instruction, code.size());
            code.add(instruction);
        }
    }

    /** @param origins receives the original ordinal of every instruction of a
     *                rewritten copy which survives, for the debug tables. */
    static MethodNode normalize(final MethodNode method, final Map<AbstractInsnNode, Integer> origins) {
        if (method.tryCatchBlocks.stream().noneMatch(h -> h.type == null)) return method;
        final MethodNode copy = new MethodNode(method.access, method.name, method.desc, method.signature,
            method.exceptions == null ? null : method.exceptions.toArray(new String[0]));
        method.accept(copy);
        final Map<AbstractInsnNode, Integer> positions = new LegacyResourceShape(copy).positions;
        boolean changed = false;
        // Each rewrite moves instructions, so find resources one at a time.
        while (new LegacyResourceShape(copy).rewriteOne()) changed = true;
        if (changed) origins.putAll(positions);
        return changed ? copy : method;
    }

    /** Move debug ranges to the instructions which now begin and follow them. */
    static List<LocalNames.Range> relocate(final List<LocalNames.Range> ranges, final MethodNode normalized,
                                           final Map<AbstractInsnNode, Integer> origins) {
        final NavigableMap<Integer, Integer> moved = new TreeMap<>();
        int position = 0;
        for (final AbstractInsnNode instruction : normalized.instructions) {
            if (instruction.getOpcode() < 0) continue;
            final Integer origin = origins.get(instruction);
            if (origin != null) moved.put(origin, position);
            position++;
        }
        final List<LocalNames.Range> result = new ArrayList<>();
        for (final LocalNames.Range range : ranges) {
            final Map.Entry<Integer, Integer> start = moved.ceilingEntry(range.start), end = moved.ceilingEntry(range.end);
            final int from = start != null ? start.getValue() : position, to = end != null ? end.getValue() : position;
            if (from < to)
                result.add(new LocalNames.Range(range.slot, range.name, range.desc, range.signature, from, to));
        }
        return result;
    }

    private int position(final LabelNode label) {
        for (AbstractInsnNode node = label; node != null; node = node.getNext())
            if (node.getOpcode() >= 0) return positions.get(node);
        return code.size();
    }

    private boolean load(final int at, final int opcode, final int variable) {
        return at >= 0 && at < code.size() && code.get(at).getOpcode() == opcode &&
            ((VarInsnNode) code.get(at)).var == variable;
    }

    private int variable(final int at, final int opcode) {
        return at >= 0 && at < code.size() && code.get(at).getOpcode() == opcode ?
            ((VarInsnNode) code.get(at)).var : -1;
    }

    private boolean jump(final int at, final int opcode, final int target) {
        return at < code.size() && code.get(at).getOpcode() == opcode &&
            position(((JumpInsnNode) code.get(at)).label) == target;
    }

    private boolean protects(final int start, final int end, final int handler) {
        return method.tryCatchBlocks.stream().anyMatch(h -> "java/lang/Throwable".equals(h.type) &&
            position(h.start) == start && position(h.end) == end && position(h.handler) == handler);
    }

    /** if (r != null) if (p != null) try { r.close(); } catch (Throwable s)
     * { p.addSuppressed(s); } else r.close(); Every exit reaches the same
     * join, directly or through one shared goto after the group. */
    private boolean closeGroup(final int at, final Resource r) {
        if (at + GROUP >= code.size() || !load(at, ALOAD, r.resource) || code.get(at + 1).getOpcode() != IFNULL)
            return false;
        final int next = position(((JumpInsnNode) code.get(at + 1)).label);
        if (next != at + GROUP && !jump(at + GROUP, GOTO, next) || !load(at + 2, ALOAD, r.primary) ||
            !jump(at + 3, IFNULL, at + 12) || !load(at + 4, ALOAD, r.resource)) return false;
        final MethodInsnNode close = ResourceRegion.closeCall(code, at + 5);
        final int secondary = variable(at + 7, ASTORE);
        return close != null && jump(at + 6, GOTO, next) && secondary >= 0 &&
            load(at + 8, ALOAD, r.primary) && load(at + 9, ALOAD, secondary) &&
            ResourceRegion.suppresses(code.get(at + 10)) && jump(at + 11, GOTO, next) &&
            load(at + 12, ALOAD, r.resource) && ResourceRegion.sameClose(close, ResourceRegion.closeCall(code, at + 13)) &&
            protects(at + 4, at + 6, at + 7);
    }

    private boolean rewriteOne() {
        for (int handler = 0; handler + 5 + 1 + GROUP + 2 <= code.size(); handler++) {
            // catch (Throwable t) { p = t; throw t; }
            final int caught = variable(handler, ASTORE), primary = variable(handler + 2, ASTORE);
            if (caught < 0 || primary < 0 || !load(handler + 1, ALOAD, caught) ||
                !load(handler + 3, ALOAD, caught) || code.get(handler + 4).getOpcode() != ATHROW) continue;
            final int all = handler + 5, pending = variable(all, ASTORE);
            final int resource = variable(all + 1, ALOAD);
            if (pending < 0 || resource < 0 || resource == primary) continue;
            final Resource r = new Resource(primary, resource);
            r.catchThrowable = handler;
            r.catchAll = all;
            if (!closeGroup(all + 1, r) || !load(all + 1 + GROUP, ALOAD, pending) ||
                code.get(all + 2 + GROUP).getOpcode() != ATHROW) continue;
            if (rewrite(r)) return true;
        }
        return false;
    }

    private boolean rewrite(final Resource r) {
        // The body is what the two handlers protect; both must agree on it.
        final Set<Integer> typed = new HashSet<>(), any = new HashSet<>();
        for (final TryCatchBlockNode h : method.tryCatchBlocks) {
            final int target = position(h.handler);
            if (target != r.catchThrowable && target != r.catchAll) continue;
            if (target == r.catchThrowable ? !"java/lang/Throwable".equals(h.type) : h.type != null) return false;
            for (int i = position(h.start); i < position(h.end); i++)
                if (i < r.catchThrowable || i > r.catchAll) (target == r.catchAll ? any : typed).add(i);
        }
        if (typed.isEmpty() || !typed.equals(any)) return false;
        final int start = Collections.min(typed);
        if (start < 2 || variable(start - 1, ASTORE) != r.primary || code.get(start - 2).getOpcode() != ACONST_NULL)
            return false;
        final int allCopy = r.catchAll + 1;
        for (int i = 0; i + GROUP <= code.size(); i++)
            if (i != allCopy && closeGroup(i, r)) r.closes.add(i);
        // The primary local belongs to this protocol and nothing else.
        for (int i = 0; i < code.size(); i++) {
            final AbstractInsnNode instruction = code.get(i);
            if (!(instruction instanceof VarInsnNode) || ((VarInsnNode) instruction).var != r.primary) continue;
            final int at = i;
            if (at == start - 1 || at == r.catchThrowable + 2 || within(allCopy, at) ||
                r.closes.stream().anyMatch(c -> within(c, at))) continue;
            // javac reuses slots after the statement ends.
            if (at < start - 2 || at >= r.catchAll + GROUP + 3) continue;
            return false;
        }
        final InsnList instructions = method.instructions;
        final List<TryCatchBlockNode> table = new ArrayList<>(method.tryCatchBlocks);
        table.removeIf(h -> position(h.handler) == r.catchAll || position(h.handler) == allCopy + 7 ||
            r.closes.stream().anyMatch(c -> position(h.handler) == c + 7));

        // The new suppression entry ranks right after the last body entry.
        TryCatchBlockNode lastBody = null;
        for (final TryCatchBlockNode h : table) if (position(h.handler) == r.catchThrowable) lastBody = h;

        // Normal completion: only the null check and the close remain.
        for (final int close : r.closes) {
            for (int i = close + 2; i < close + 12; i++) instructions.remove(code.get(i));
        }

        // Exceptional completion, in the order of later compilers.
        final int caught = ((VarInsnNode) code.get(r.catchThrowable)).var;
        final int secondary = ((VarInsnNode) code.get(allCopy + 7)).var;
        final LabelNode closeStart = new LabelNode(), closeEnd = new LabelNode(),
            suppression = new LabelNode(), rethrow = new LabelNode();
        final InsnList handler = new InsnList();
        handler.add(new VarInsnNode(ASTORE, caught));
        handler.add(new VarInsnNode(ALOAD, r.resource));
        handler.add(new JumpInsnNode(IFNULL, rethrow));
        handler.add(closeStart);
        handler.add(new VarInsnNode(ALOAD, r.resource));
        handler.add(code.get(allCopy + 13).clone(null));
        handler.add(closeEnd);
        handler.add(new JumpInsnNode(GOTO, rethrow));
        handler.add(suppression);
        handler.add(new VarInsnNode(ASTORE, secondary));
        handler.add(new VarInsnNode(ALOAD, caught));
        handler.add(new VarInsnNode(ALOAD, secondary));
        handler.add(code.get(allCopy + 10).clone(null));
        handler.add(rethrow);
        handler.add(new VarInsnNode(ALOAD, caught));
        handler.add(new InsnNode(ATHROW));
        final AbstractInsnNode last = code.get(r.catchAll + GROUP + 2);
        instructions.insert(last, handler);
        for (int i = r.catchThrowable; i <= r.catchAll + GROUP + 2; i++) instructions.remove(code.get(i));
        instructions.remove(code.get(start - 2));
        instructions.remove(code.get(start - 1));

        table.add(table.indexOf(lastBody) + 1,
            new TryCatchBlockNode(closeStart, closeEnd, suppression, "java/lang/Throwable"));
        method.tryCatchBlocks = table;
        return true;
    }

    private static boolean within(final int group, final int at) { return at >= group && at < group + GROUP; }
}
