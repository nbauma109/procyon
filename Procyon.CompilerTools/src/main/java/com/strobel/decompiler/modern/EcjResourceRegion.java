/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.Frame;

import java.util.*;
import java.util.function.Function;

import static org.objectweb.asm.Opcodes.*;

/** Recognizes ECJ's shared-exception resource cleanup chains, including
 * return paths with a value carried across the normal close sequence. */
final class EcjResourceRegion {
    final int start, end, normalEnd, handler, handlerEnd, exceptionalEnd, continuation, resource;
    final Type resourceType;
    private final Protection body, suppress;
    /** Whether javac's try-with-resources behaves exactly like this region. */
    private boolean plainSyntax;
    /** The first of the four instructions clearing ECJ's exception locals, for
     * the outermost resource of a chain; otherwise negative. */
    private int cleared = -1;

    /** JDK classes whose close() only releases memory. It cannot throw the
     * body's exception again, the one case where ECJ and javac differ. */
    private static final Set<String> SILENT_CLOSE = new HashSet<>(Arrays.asList(
        "java/io/StringReader", "java/io/StringWriter", "java/io/CharArrayReader", "java/io/CharArrayWriter",
        "java/io/ByteArrayInputStream", "java/io/ByteArrayOutputStream"));

    /** {@code R r = new R(loads...)} directly before the region, so that the
     * runtime class is exactly the listed one. */
    private static boolean createsSilentResource(final List<AbstractInsnNode> code, final int start,
                                                 final int resource, final String type) {
        if (!SILENT_CLOSE.contains(type) || variable(code, start - 1, ASTORE) != resource ||
            opcode(code, start - 2) != INVOKESPECIAL) return false;
        final MethodInsnNode constructor = (MethodInsnNode) code.get(start - 2);
        if (!"<init>".equals(constructor.name) || !type.equals(constructor.owner)) return false;
        int at = start - 3;
        while (at >= 0 && (opcode(code, at) >= ACONST_NULL && opcode(code, at) <= ALOAD)) at--;
        return opcode(code, at) == DUP && opcode(code, at - 1) == NEW &&
            type.equals(((TypeInsnNode) code.get(at - 1)).desc);
    }

    private EcjResourceRegion(final int start, final int end, final int normalEnd, final int handler,
                              final int handlerEnd, final int exceptionalEnd, final int continuation,
                              final int resource, final Type resourceType, final Protection body,
                              final Protection suppress) {
        this.start = start;
        this.end = end;
        this.normalEnd = normalEnd;
        this.handler = handler;
        this.handlerEnd = handlerEnd;
        this.exceptionalEnd = exceptionalEnd;
        this.continuation = continuation;
        this.resource = resource;
        this.resourceType = resourceType;
        this.body = body;
        this.suppress = suppress;
    }

    private static final class Range {
        final int start, end;
        Range(final int start, final int end) { this.start = start; this.end = end; }
    }

    private static final class Protection {
        final int handler, order;
        int lastOrder;
        final List<Range> ranges = new ArrayList<>();
        Protection(final int handler, final int order) {
            this.handler = handler;
            this.order = order;
            this.lastOrder = order;
        }
        boolean covers(final int instruction) {
            for (final Range r : ranges)
                if (r.start <= instruction && instruction < r.end) return true;
            return false;
        }
        boolean uniformlyCovers(final int start, final int end, final boolean covered) {
            int overlap = 0;
            for (final Range r : ranges)
                overlap += Math.max(0, Math.min(end, r.end) - Math.max(start, r.start));
            return overlap == (covered ? end - start : 0);
        }
    }

    private static List<Protection> protections(final MethodNode method, final BlockBuilder graph) {
        final List<Protection> groups = new ArrayList<>();
        final Set<Integer> seen = new HashSet<>();
        for (int order = 0; order < method.tryCatchBlocks.size(); order++) {
            final TryCatchBlockNode entry = method.tryCatchBlocks.get(order);
            if (entry.type != null) break;
            if (entry.visibleTypeAnnotations != null && !entry.visibleTypeAnnotations.isEmpty() ||
                entry.invisibleTypeAnnotations != null && !entry.invisibleTypeAnnotations.isEmpty())
                return Collections.emptyList();
            final int handler = boundary(graph, entry.handler);
            final Range range = new Range(boundary(graph, entry.start), boundary(graph, entry.end));
            if (range.start >= range.end || range.end > handler) return Collections.emptyList();
            Protection group = groups.isEmpty() ? null : groups.get(groups.size() - 1);
            if (group == null || group.handler != handler) {
                if (!seen.add(handler)) return Collections.emptyList();
                groups.add(group = new Protection(handler, order));
            }
            if (group.ranges.size() >= 2 || !group.ranges.isEmpty() &&
                group.ranges.get(group.ranges.size() - 1).end > range.start)
                return Collections.emptyList();
            group.lastOrder = order;
            group.ranges.add(range);
        }
        return groups;
    }

    static List<EcjResourceRegion> recognize(final MethodNode method, final BlockBuilder graph,
                                            final Frame<BasicValue>[] frames, final JavaTypeNames names,
                                            final MixedExceptionRegions.TerminalFinally cleanup) {
        final List<Protection> table = protections(method, graph);
        if (table.size() < 2) return Collections.emptyList();
        final List<EcjResourceRegion> regions = new ArrayList<>();
        final Map<Integer, Set<Integer>> scratch = new HashMap<>();
        final Map<Integer, List<int[]>> lifetimes = new HashMap<>();
        final List<AbstractInsnNode> code = graph.code;
        for (int i = 0; i < table.size();) {
            final int first = i, firstHandler = table.get(i).handler;
            final int primary = variable(code, firstHandler, ASTORE);
            if (primary < 0 || table.get(i).ranges.size() != 1) return Collections.emptyList();
            int secondary = -1;
            final Set<Integer> chainScratch = new HashSet<>();
            for (;;) {
                if (i + 1 >= table.size()) return Collections.emptyList();
                final Protection h = table.get(i), next = table.get(i + 1);
                final int start = h.ranges.get(0).start, end = h.ranges.get(0).end,
                    handler = h.handler, nextHandler = next.handler;
                final int exceptionalClose = i == first ? handler + 1 : handler + 12;
                final int handlerEnd = exceptionalClose + 6, closeEnd = end + 4;
                final boolean jumps = closeEnd + 1 == handler && opcode(code, closeEnd) == GOTO;
                if (start >= end || closeEnd >= handler || handlerEnd > code.size()) return Collections.emptyList();
                final int resource = variable(code, end, ALOAD);
                final MethodInsnNode close = close(code, end + 3);
                final MethodInsnNode exceptional = close(code, exceptionalClose + 3);
                if (resource < 0 || close == null || exceptional == null || resource == primary ||
                    !same(close, exceptional) || !names.isAutoCloseable(close.owner) ||
                    variable(code, end + 2, ALOAD) != resource ||
                    variable(code, exceptionalClose, ALOAD) != resource ||
                    variable(code, exceptionalClose + 2, ALOAD) != resource ||
                    !jump(graph, exceptionalClose + 1, IFNULL, exceptionalClose + 4) ||
                    variable(code, exceptionalClose + 4, ALOAD) != primary ||
                    opcode(code, exceptionalClose + 5) != ATHROW) return Collections.emptyList();
                final int candidateSecondary = variable(code, nextHandler, ASTORE);
                if (candidateSecondary < 0 || candidateSecondary == primary || candidateSecondary == resource ||
                    secondary >= 0 && secondary != candidateSecondary ||
                    !merge(graph, nextHandler, primary, candidateSecondary)) return Collections.emptyList();
                secondary = candidateSecondary;
                final int nextStart = next.ranges.get(0).start;
                if (nextStart > start || nextHandler < handlerEnd) return Collections.emptyList();
                // ECJ splits the enclosing range around the normal return
                // corridor. Both copies of inner close must remain protected.
                if (jumps) {
                    if (next.ranges.size() != 1 || next.ranges.get(0).end != handlerEnd)
                        return Collections.emptyList();
                }
                else {
                    if (next.ranges.size() != 2 || next.ranges.get(0).end != closeEnd ||
                        next.ranges.get(1).start != firstHandler || next.ranges.get(1).end != handlerEnd)
                        return Collections.emptyList();
                }
                final boolean last = nextHandler == handlerEnd &&
                    variable(code, nextHandler + 12, ALOAD) == primary &&
                    opcode(code, nextHandler + 13) == ATHROW;
                if (jumps && nextHandler == handlerEnd && !last) return Collections.emptyList();
                final int exceptionalEnd = last ? nextHandler + 14 : handlerEnd;
                final int normalEnd = jumps ? handler : closeEnd;
                final int continuation = jumps ? exceptionalEnd : closeEnd;
                if (exceptionalEnd > code.size() ||
                    !jump(graph, end + 1, IFNULL, continuation) ||
                    jumps && !jump(graph, closeEnd, GOTO, continuation)) return Collections.emptyList();
                if (!jumps && last && (closeEnd + 1 != firstHandler ||
                    opcode(code, closeEnd) < IRETURN || opcode(code, closeEnd) > RETURN) &&
                    (cleanup == null || !cleanup.copies.contains(closeEnd)))
                    return Collections.emptyList();

                final Type type = Type.getObjectType(close.owner);
                if (!validFrames(method, graph, frames, start, end, continuation, resource, type, jumps))
                    return Collections.emptyList();
                for (final Range range : h.ranges) {
                    for (int at = range.start; at < range.end; at++) {
                        final AbstractInsnNode insn = code.get(at);
                        final int op = insn.getOpcode();
                        if (op >= IRETURN && op <= RETURN || writes(insn, resource)) return Collections.emptyList();
                    }
                }
                // The shared locals may occur only in this chain's synthetic
                // handlers and initial null stores, never in the user body.
                for (int at = handler; at < handlerEnd; at++) chainScratch.add(at);
                final EcjResourceRegion region = new EcjResourceRegion(start, end, normalEnd, handler, handlerEnd,
                    exceptionalEnd, continuation, resource, type, h, next);
                region.plainSyntax = createsSilentResource(code, start, resource, close.owner);
                regions.add(region);
                if (last) {
                    if (nextStart < 4 || opcode(code, nextStart - 4) != ACONST_NULL ||
                        variable(code, nextStart - 3, ASTORE) != primary ||
                        opcode(code, nextStart - 2) != ACONST_NULL ||
                        variable(code, nextStart - 1, ASTORE) != secondary) return Collections.emptyList();
                    final int init = nextStart - 4;
                    if (!isolatedEntry(graph, init, exceptionalEnd) ||
                        !registerLifetime(lifetimes, primary, init, exceptionalEnd) ||
                        !registerLifetime(lifetimes, secondary, init, exceptionalEnd))
                        return Collections.emptyList();
                    region.cleared = init;
                    for (int at = init; at < nextStart; at++) chainScratch.add(at);
                    for (int at = nextHandler; at < exceptionalEnd; at++) chainScratch.add(at);
                    scratch.computeIfAbsent(primary, k -> new HashSet<>()).addAll(chainScratch);
                    scratch.computeIfAbsent(secondary, k -> new HashSet<>()).addAll(chainScratch);
                    i += 2;
                    break;
                }
                i++;
            }
        }
        for (int i = 0; i < code.size(); i++) {
            final AbstractInsnNode insn = code.get(i);
            if (insn instanceof VarInsnNode) {
                final Set<Integer> allowed = scratch.get(((VarInsnNode) insn).var);
                if (allowed != null && !allowed.contains(i) &&
                    !safeOutsideScratch(graph, lifetimes.get(((VarInsnNode)insn).var), i, ((VarInsnNode)insn).var))
                    return Collections.emptyList();
                final int op = insn.getOpcode(), slot = ((VarInsnNode) insn).var;
                if ((op == LSTORE || op == DSTORE) && scratch.containsKey(slot + 1))
                    return Collections.emptyList();
            }
            if (insn instanceof IincInsnNode && scratch.containsKey(((IincInsnNode) insn).var))
                return Collections.emptyList();
        }
        return regions;
    }

    private static boolean safeOutsideScratch(final BlockBuilder graph, final List<int[]> lifetimes,
                                              final int index, final int slot) {
        for (final int[] lifetime : lifetimes)
            if (index >= lifetime[0] && index < lifetime[1]) return false;
        final int op = graph.code.get(index).getOpcode();
        if (op == ASTORE) return true;
        if (op != ALOAD) return false;
        // A compiler may reuse the scratch slot in a later typed catch.
        // Permit its reads only after a new store in the same basic block.
        int start = index;
        while (start > 0 && !graph.starts.contains(start)) start--;
        for (int i = index - 1; i >= start; i--) {
            if (variable(graph.code, i, ASTORE) == slot) {
                for (final int[] lifetime : lifetimes)
                    if (i >= lifetime[0] && i < lifetime[1]) return false;
                return true;
            }
        }
        return false;
    }

    private static boolean registerLifetime(final Map<Integer, List<int[]>> lifetimes,
                                            final int slot, final int start, final int end) {
        final List<int[]> ranges = lifetimes.computeIfAbsent(slot, key -> new ArrayList<>());
        for (final int[] r : ranges)
            if (r[0] < end && r[1] > start) return false;
        ranges.add(new int[]{start, end});
        return true;
    }

    static boolean isolatedEntry(final BlockBuilder graph, final int init, final int limit) {
        for (int i = 0; i < graph.code.size(); i++) {
            final AbstractInsnNode insn = graph.code.get(i);
            final List<LabelNode> targets = new ArrayList<>();
            if (insn instanceof JumpInsnNode) targets.add(((JumpInsnNode) insn).label);
            if (insn instanceof TableSwitchInsnNode) {
                final TableSwitchInsnNode sw = (TableSwitchInsnNode) insn;
                targets.add(sw.dflt);
                targets.addAll(sw.labels);
            }
            if (insn instanceof LookupSwitchInsnNode) {
                final LookupSwitchInsnNode sw = (LookupSwitchInsnNode) insn;
                targets.add(sw.dflt);
                targets.addAll(sw.labels);
            }
            for (final LabelNode label : targets) {
                final int target = boundary(graph, label);
                if (target > init && target < limit &&
                    (i < init || i >= limit || target < init + 4)) return false;
            }
        }
        return true;
    }

    static boolean merge(final BlockBuilder g, final int h, final int p, final int s) {
        final List<AbstractInsnNode> c = g.code;
        if (h + 12 > c.size() || variable(c, h + 1, ALOAD) != p || !jump(g, h + 2, IFNONNULL, h + 6) ||
            variable(c, h + 3, ALOAD) != s || variable(c, h + 4, ASTORE) != p ||
            !jump(g, h + 5, GOTO, h + 12) || variable(c, h + 6, ALOAD) != p ||
            variable(c, h + 7, ALOAD) != s || !jump(g, h + 8, IF_ACMPEQ, h + 12) ||
            variable(c, h + 9, ALOAD) != p || variable(c, h + 10, ALOAD) != s ||
            !(c.get(h + 11) instanceof MethodInsnNode)) return false;
        final MethodInsnNode call = (MethodInsnNode)c.get(h + 11);
        return call.getOpcode() == INVOKEVIRTUAL && !call.itf && "java/lang/Throwable".equals(call.owner) &&
            "addSuppressed".equals(call.name) && "(Ljava/lang/Throwable;)V".equals(call.desc);
    }

    private static boolean writes(final AbstractInsnNode insn, final int slot) {
        if (insn instanceof IincInsnNode) return ((IincInsnNode) insn).var == slot;
        if (!(insn instanceof VarInsnNode)) return false;
        final int op = insn.getOpcode(), var = ((VarInsnNode) insn).var;
        return op >= ISTORE && op <= ASTORE && (var == slot || (op == LSTORE || op == DSTORE) && var + 1 == slot);
    }

    private static boolean validFrames(final MethodNode method, final BlockBuilder graph,
                                       final Frame<BasicValue>[] frames, final int start, final int end,
                                       final int continuation, final int resource, final Type type, final boolean jumps) {
        if (continuation >= graph.code.size()) return false;
        final Frame<BasicValue> entry = frames[method.instructions.indexOf(graph.code.get(start))];
        final Frame<BasicValue> before = frames[method.instructions.indexOf(graph.code.get(end))];
        final Frame<BasicValue> after = frames[method.instructions.indexOf(graph.code.get(continuation))];
        if (entry == null || before == null || after == null || entry.getStackSize() != 0 ||
            before.getStackSize() != after.getStackSize() ||
            before.getStackSize() > (jumps ? 0 : 1) ||
            !resourceType(entry.getLocal(resource).getType(), type) ||
            !resourceType(before.getLocal(resource).getType(), type)) return false;
        for (int i = 0; i < before.getStackSize(); i++)
            if (!before.getStack(i).equals(after.getStack(i))) return false;
        return true;
    }

    private static boolean resourceType(final Type actual, final Type expected) {
        return expected.equals(actual) || org.objectweb.asm.tree.analysis.BasicInterpreter.NULL_TYPE.equals(actual);
    }

    void collectHandlers(final Set<Integer> handlers) {
        handlers.add(body.handler);
        handlers.add(suppress.handler);
    }

    private static int boundary(final BlockBuilder graph, final LabelNode label) {
        final int b = graph.blockBoundary(label);
        return b == graph.starts.size() ? graph.code.size() : graph.starts.get(b);
    }

    private static int opcode(final List<AbstractInsnNode> code, final int i) {
        return i >= 0 && i < code.size() ? code.get(i).getOpcode() : -1;
    }

    private static int variable(final List<AbstractInsnNode> code, final int index, final int op) {
        return opcode(code, index) == op ? ((VarInsnNode) code.get(index)).var : -1;
    }

    private static boolean jump(final BlockBuilder g, final int i, final int op, final int target) {
        return opcode(g.code, i) == op && boundary(g, ((JumpInsnNode) g.code.get(i)).label) == target;
    }

    private static MethodInsnNode close(final List<AbstractInsnNode> code, final int i) {
        if (!(code.get(i) instanceof MethodInsnNode)) return null;
        final MethodInsnNode m = (MethodInsnNode) code.get(i);
        return (m.getOpcode() == INVOKEVIRTUAL || m.getOpcode() == INVOKEINTERFACE) &&
            "close".equals(m.name) && "()V".equals(m.desc) ? m : null;
    }

    private static boolean same(final MethodInsnNode a, final MethodInsnNode b) {
        return a.getOpcode() == b.getOpcode() && a.owner.equals(b.owner) && a.itf == b.itf;
    }

    static void contractAll(final NavigableMap<Integer, ILFunction.Block> blocks, final int exit,
                            final BlockBuilder graph, final MethodNode method, final List<EcjResourceRegion> regions,
                            final List<List<ILFunction.Expression>> stacks, final JavaTypeNames names,
                            final Function<EcjResourceRegion, ILFunction.Expression> resource,
                            final Function<EcjResourceRegion, String> resourceName,
                            final List<MixedExceptionRegions.Protection> external) {
        final List<Protection> protections = protections(method, graph);
        final Set<Integer> consumed = new HashSet<>();
        for (final EcjResourceRegion r : regions) {
            final int start = block(graph, r.start), end = block(graph, r.end),
                normalEnd = block(graph, r.normalEnd), handler = block(graph, r.handler),
                exceptionalEnd = block(graph, r.exceptionalEnd), continuation = block(graph, r.continuation);
            if (!blocks.containsKey(start) || !blocks.containsKey(end) || !blocks.containsKey(handler) ||
                !blocks.containsKey(continuation)) throw unsupported();
            // The split handler corridor must already have been absorbed by
            // preceding, higher-priority resource contractions.
            for (int i = 1; i < r.body.ranges.size(); i++) {
                final Range part = r.body.ranges.get(i);
                if (!blocks.subMap(block(graph, part.start), true, block(graph, part.end), false).isEmpty())
                    throw unsupported();
            }
            final NavigableMap<Integer, ILFunction.Block> normal = blocks.subMap(start, true, normalEnd, false);
            final NavigableMap<Integer, ILFunction.Block> exceptional = blocks.subMap(handler, true, exceptionalEnd, false);
            for (final ILFunction.Block b : blocks.values()) {
                final boolean inside = normal.containsKey(b.index) || exceptional.containsKey(b.index);
                for (final int target : b.successors(exit)) {
                    final boolean targetInside = normal.containsKey(target) || exceptional.containsKey(target);
                    if (!inside && targetInside && target != start ||
                        inside && !targetInside && target != continuation && target != exit ||
                        normal.containsKey(b.index) && exceptional.containsKey(target)) throw unsupported();
                }
            }
            // All still-active exception regions must enclose both copies
            // of cleanup uniformly, or be disjoint.
            for (final Protection other : protections) {
                if (other.order == r.body.order || other.order == r.suppress.order ||
                    consumed.contains(other.order)) continue;
                final boolean covered = other.covers(r.start);
                if (other.handler >= r.start && other.handler < r.normalEnd ||
                    other.handler >= r.handler && other.handler < r.exceptionalEnd ||
                    covered && other.order < r.body.order ||
                    !other.uniformlyCovers(r.start, r.normalEnd, covered) ||
                    !other.uniformlyCovers(r.handler, r.exceptionalEnd, covered))
                    throw unsupported();
            }
            for (final MixedExceptionRegions.Protection protection : external) {
                if (protection.handler >= r.start && protection.handler < r.normalEnd ||
                    protection.handler >= r.handler && protection.handler < r.exceptionalEnd ||
                    !protection.compatible(r.start, r.normalEnd, r.handler, r.exceptionalEnd,
                        r.suppress.lastOrder)) throw unsupported();
            }
            final List<ILFunction.Statement> body = TypedExceptionStructurer.slice(blocks, start, end, end, -1);
            final ILFunction.Block replacement = new ILFunction.Block(start);
            replacement.statements.add(new ILFunction.TryResource(body, names.javaType(r.resourceType),
                resourceName.apply(r), resource.apply(r), !r.plainSyntax));
            // The removed close sequence carried the already evaluated
            // return value unchanged. Restore its edge copy only after close.
            final List<ILFunction.Expression> from = stacks.get(end), to = stacks.get(continuation);
            if (from.size() != to.size()) throw unsupported();
            for (int i = 0; i < from.size(); i++) {
                if (!from.get(i).type().equals(to.get(i).type())) throw unsupported();
                replacement.statements.add(new ILFunction.Assignment(to.get(i), from.get(i)));
            }
            replacement.taken = continuation;
            normal.clear();
            exceptional.clear();
            blocks.put(start,replacement);
            if (r.plainSyntax) {
                final int last = opcode(graph.code, r.end - 1);
                returnFromBody(blocks, exit, replacement, body, from, to, last < ILOAD || last > ALOAD);
                if (r.cleared >= 0) removeClearing(blocks, graph, r.cleared);
            }
            consumed.add(r.body.order);
            if (r.exceptionalEnd != r.handlerEnd) consumed.add(r.suppress.order);
        }
    }

    /** {@code try { t = value; } s = t; return s;} returns from the body. */
    private static void returnFromBody(final NavigableMap<Integer, ILFunction.Block> blocks, final int exit,
                                       final ILFunction.Block replacement, final List<ILFunction.Statement> body,
                                       final List<ILFunction.Expression> from, final List<ILFunction.Expression> to,
                                       final boolean unnamed) {
        final ILFunction.Block after = blocks.get(replacement.taken);
        if (from.size() != 1 || body.isEmpty() || !(body instanceof ArrayList) || after.statements.size() != 1 ||
            !(body.get(body.size() - 1) instanceof ILFunction.Assignment) ||
            ((ILFunction.Assignment) body.get(body.size() - 1)).target != from.get(0) ||
            !(after.statements.get(0) instanceof ILFunction.Return) ||
            ((ILFunction.Return) after.statements.get(0)).value != to.get(0)) return;
        for (final ILFunction.Block other : blocks.values())
            if (other != replacement && Arrays.stream(other.successors(exit)).anyMatch(target -> target == after.index)) return;
        ILFunction.Expression result = ((ILFunction.Assignment) body.remove(body.size() - 1)).value;
        // Fold the evaluation spill, {@code t = call(); return t;}.
        if (unnamed && !body.isEmpty()) {
            final ILFunction.Statement spill = body.get(body.size() - 1);
            if (spill instanceof ILFunction.Assignment && ((ILFunction.Assignment) spill).target == result) {
                result = ((ILFunction.Assignment) spill).value;
                body.remove(body.size() - 1);
            }
            else if (spill instanceof ILFunction.Declaration && ((ILFunction.Declaration) spill).variable == result) {
                result = ((ILFunction.Declaration) spill).initial;
                body.remove(body.size() - 1);
            }
        }
        body.add(new ILFunction.Return(result));
        replacement.statements.subList(1, replacement.statements.size()).clear();
        replacement.taken = -1;
        blocks.remove(after.index);
    }

    /** javac's syntax has no source for the two null stores ahead of it. */
    private static void removeClearing(final NavigableMap<Integer, ILFunction.Block> blocks,
                                       final BlockBuilder graph, final int init) {
        int index = 0;
        while (index + 1 < graph.starts.size() && graph.starts.get(index + 1) <= init) index++;
        final ILFunction.Block holder = blocks.get(index);
        if (holder == null || graph.end(index) != init + 4) return;
        final List<ILFunction.Statement> statements = holder.statements;
        final int size = statements.size();
        if (size < 2) return;
        for (int i = size - 2; i < size; i++)
            if (!(statements.get(i) instanceof ILFunction.Assignment) ||
                !((ILFunction.Assignment) statements.get(i)).value.render()
                    .matches("[(]*([(]java[.]lang[.]Object[)] )?null[)]*")) return;
        statements.subList(size - 2, size).clear();
    }

    private static int block(final BlockBuilder graph, final int index) {
        if (index == graph.code.size()) return graph.starts.size();
        final int block = graph.starts.indexOf(index);
        if (block < 0) throw unsupported();
        return block;
    }

    private static UnsupportedOperationException unsupported() {
        return new UnsupportedOperationException("Modern engine: unsupported ECJ resource region");
    }
}
