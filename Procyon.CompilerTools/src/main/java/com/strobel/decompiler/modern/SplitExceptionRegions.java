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

/**
 * Split exception regions with several normal continuations. Keep original
 * instruction provenance until every enclosing handler has been checked.
 * Only exceptional cleanup and identical, edge-owned normal closes are removed.
 */
final class SplitExceptionRegions {
    private static final class Handler {
        final int target, firstOrder;
        int lastOrder;
        final String type;
        final BitSet protectedCode = new BitSet();
        final List<int[]> ranges = new ArrayList<>();
        Handler(final int target, final int order, final String type) {
            this.target = target;
            firstOrder = lastOrder = order;
            this.type = type;
        }
    }

    static final class Resource {
        final Handler body, suppression;
        final int start, slot, handlerEnd;
        final Type type;
        final Map<Integer, Integer> closes = new LinkedHashMap<>();
        final Map<Integer, Integer> continuations = new LinkedHashMap<>();
        final boolean ecj;
        Resource(final Handler body, final Handler suppression, final int slot, final int handlerEnd, final Type type, final boolean ecj) {
            this.body = body;
            this.suppression = suppression;
            start = body.ranges.get(0)[0];
            this.slot = slot;
            this.handlerEnd = handlerEnd;
            this.type = type;
            this.ecj = ecj;
        }
    }

    private final List<Handler> handlers;
    private final List<Resource> resources;
    private final Set<Integer> leaders = new TreeSet<>();

    private SplitExceptionRegions(final List<Handler> handlers, final List<Resource> resources) {
        this.handlers = handlers;
        this.resources = resources;
        for (final Resource r : resources) {
            leaders.add(r.handlerEnd);
            leaders.addAll(r.closes.values());
        }
    }

    Collection<Integer> leaders() { return leaders; }

    static SplitExceptionRegions recognize(final MethodNode method, final BlockBuilder g,
                                           final Frame<BasicValue>[] frames, final JavaTypeNames names) {
        final Map<Integer, Handler> groups = new LinkedHashMap<>();
        for (int i = 0; i < method.tryCatchBlocks.size(); i++) {
            final TryCatchBlockNode e = method.tryCatchBlocks.get(i);
            if (e.visibleTypeAnnotations != null && !e.visibleTypeAnnotations.isEmpty() ||
                e.invisibleTypeAnnotations != null && !e.invisibleTypeAnnotations.isEmpty()) return null;
            final int t = g.instructionBoundary(e.handler), a = g.instructionBoundary(e.start), b = g.instructionBoundary(e.end);
            Handler h = groups.get(t);
            if (h == null) groups.put(t, h = new Handler(t, i, e.type));
            if (!Objects.equals(h.type, e.type) || b > t || a >= b || h.protectedCode.nextSetBit(a) >= 0 &&
                h.protectedCode.nextSetBit(a) < b) return null;
            // Group ordering must not interleave with another handler.
            if (!h.ranges.isEmpty() && (h.lastOrder != i - 1 || h.ranges.get(h.ranges.size()-1)[1] > a)) return null;
            h.lastOrder = i;
            h.protectedCode.set(a, b);
            h.ranges.add(new int[]{a, b});
        }
        final List<Handler> handlers = new ArrayList<>(groups.values());
        final List<Resource> resources = new ArrayList<>();
        boolean split = false;
        for (int i = 0; i < handlers.size(); i++) {
            final Handler h = handlers.get(i);
            if (h.type != null && !"java/lang/Throwable".equals(h.type)) continue;
            if (++i >= handlers.size()) return null;
            final Handler s = handlers.get(i);
            if (!Objects.equals(h.type, s.type)) return null;
            final Resource r = h.type == null ? matchEcj(method, g, frames, names, h, s) : match(method, g, frames, names, h, s);
            if (r == null) return null;
            split |= r.closes.size() > 1;
            resources.add(r);
        }
        return split ? new SplitExceptionRegions(handlers, resources) : null;
    }

    private static Resource match(final MethodNode m, final BlockBuilder g, final Frame<BasicValue>[] frames,
                                  final JavaTypeNames names, final Handler h, final Handler s) {
        final List<AbstractInsnNode> c = g.code;
        if (s.ranges.size() != 1) return null;
        final int close = s.ranges.get(0)[0], closeEnd = s.ranges.get(0)[1],
            handler = h.target, suppress = s.target, rethrow = suppress + 4, limit = rethrow + 2;
        if (closeEnd != close + 2 || suppress != closeEnd + 1 || limit > c.size()) return null;
        final int r = ResourceRegion.variable(c, close, ALOAD), p = ResourceRegion.variable(c, handler, ASTORE),
            q = ResourceRegion.variable(c, suppress, ASTORE);
        final MethodInsnNode call = ResourceRegion.closeCall(c, close + 1);
        if (r < 0 || p < 0 || q < 0 || r == p || r == q || p == q || call == null ||
            !names.isAutoCloseable(call.owner) ||
            ResourceRegion.variable(c, suppress + 1, ALOAD) != p ||
            ResourceRegion.variable(c, suppress + 2, ALOAD) != q ||
            !ResourceRegion.suppresses(c.get(suppress + 3)) ||
            ResourceRegion.variable(c, rethrow, ALOAD) != p || c.get(rethrow + 1).getOpcode() != ATHROW ||
            !ResourceRegion.jumpTo(g, closeEnd, GOTO, rethrow)) return null;
        final boolean guarded = close != handler + 1;
        if (guarded && (close != handler + 3 || ResourceRegion.variable(c, handler + 1, ALOAD) != r ||
            !ResourceRegion.jumpTo(g, handler + 2, IFNULL, rethrow))) return null;
        if (!deadScratch(m, g, handler, p, handler, limit) || !deadScratch(m, g, suppress, q, handler, limit)) return null;
        final Type type = Type.getObjectType(call.owner);
        final Resource result = new Resource(h, s, r, limit, type, false);
        if (!guarded && !ResourceRegion.freshAllocation(m, g, frames, result.start, r, call.owner)) return null;
        final Frame<BasicValue> entry = ResourceRegion.frame(m, g, frames, result.start);
        if (entry == null || entry.getStackSize() != 0 || !type.equals(entry.getLocal(r).getType())) return null;
        for (final int[] range : h.ranges) {
            final int end = range[1], load = end + (guarded ? 2 : 0), after = load + 2;
            if (after > handler || ResourceRegion.variable(c, load, ALOAD) != r ||
                !ResourceRegion.sameClose(call, ResourceRegion.closeCall(c, load + 1))) {
                // A separated inner handler may end at the next handler entry.
                if (end != handler) return null;
                continue;
            }
            if (!normalClose(g, result, end, after, guarded)) return null;
            final Frame<BasicValue> before = ResourceRegion.frame(m, g, frames, end),
                  next = ResourceRegion.frame(m, g, frames, after);
            if (before == null || next == null || before.getStackSize() != 0 || next.getStackSize() != 0 ||
                !type.equals(before.getLocal(r).getType())) return null;

        }
        // A protected body cannot overwrite the captured resource.
        for (int at = h.protectedCode.nextSetBit(0); at >= 0; at = h.protectedCode.nextSetBit(at + 1)) {
            final AbstractInsnNode insn = c.get(at);
            final int op = insn.getOpcode();
            if (op >= IRETURN && op <= RETURN || insn instanceof VarInsnNode && op >= ISTORE && op <= ASTORE &&
                (((VarInsnNode)insn).var == r || (op == LSTORE || op == DSTORE) && ((VarInsnNode)insn).var + 1 == r) ||
                insn instanceof IincInsnNode && ((IincInsnNode)insn).var == r) return null;
        }
        return result.closes.isEmpty()? null : result;
    }

    /** A removed handler assignment must not be observed by user code
     * reached through an enclosing exception edge before a fresh store. */
    private static boolean deadScratch(final MethodNode method, final BlockBuilder g, final int store,
                                       final int slot, final int start, final int end) {
        final BitSet seen = new BitSet();
        final Deque<Integer> work = new ArrayDeque<>();
        work.add(store + 1);
        while (!work.isEmpty()) {
            final int i = work.removeFirst();
            if (i >= g.code.size() || seen.get(i)) continue;
            seen.set(i);
            final AbstractInsnNode insn = g.code.get(i);
            final int op = insn.getOpcode();
            if (insn instanceof VarInsnNode) {
                final int v = ((VarInsnNode) insn).var;
                if (op >= ILOAD && op <= ALOAD && (v == slot ||
                    (op == LLOAD || op == DLOAD) && v + 1 == slot) && (i < start || i >= end)) return false;
                if (op >= ISTORE && op <= ASTORE && (v == slot ||
                    (op == LSTORE || op == DSTORE) && v + 1 == slot)) continue;
            }
            if (insn instanceof IincInsnNode && ((IincInsnNode) insn).var == slot) return false;
            if (mayThrow(insn)) for (final TryCatchBlockNode h : method.tryCatchBlocks)
                if (i >= g.instructionBoundary(h.start) && i < g.instructionBoundary(h.end))
                    work.add(g.instructionBoundary(h.handler));
            if (insn instanceof JumpInsnNode) {
                work.add(g.instructionBoundary(((JumpInsnNode) insn).label));
                if (op != GOTO) work.add(i + 1);
            }
            else if (insn instanceof TableSwitchInsnNode) {
                final TableSwitchInsnNode sw = (TableSwitchInsnNode) insn;
                work.add(g.instructionBoundary(sw.dflt));
                for (final LabelNode label : sw.labels) work.add(g.instructionBoundary(label));
            }
            else if (insn instanceof LookupSwitchInsnNode) {
                final LookupSwitchInsnNode sw = (LookupSwitchInsnNode) insn;
                work.add(g.instructionBoundary(sw.dflt));
                for (final LabelNode label : sw.labels) work.add(g.instructionBoundary(label));
            }
            else if (!BlockBuilder.terminal(op)) work.add(i + 1);
        }
        return true;
    }

    private static boolean normalClose(final BlockBuilder g, final Resource r, final int start,
                                       final int after, final boolean guarded) {
        final List<AbstractInsnNode> c = g.code;
        int end = after, target = after;
        if (after<c.size() && c.get(after).getOpcode() == GOTO) {
            target = g.instructionBoundary(((JumpInsnNode)c.get(after)).label);
            end++;
        }
        if (guarded && (ResourceRegion.variable(c, start, ALOAD) != r.slot ||
            !ResourceRegion.jumpTo(g, start + 1, IFNULL, after) &&
            !ResourceRegion.jumpTo(g, start + 1, IFNULL, target))) return false;
        r.closes.put(start, end);
        r.continuations.put(start, target);
        return true;
    }

    private static Resource matchEcj(final MethodNode m, final BlockBuilder g, final Frame<BasicValue>[] frames,
                                     final JavaTypeNames names, final Handler h, final Handler s) {
        final List<AbstractInsnNode> c = g.code;
        final int handler = h.target, merge = s.target, limit = merge + 14;
        if (merge != handler + 7 || limit>c.size()) return null;
        final int p = ResourceRegion.variable(c, handler, ASTORE), q = ResourceRegion.variable(c, merge, ASTORE),
            r = ResourceRegion.variable(c, handler + 1, ALOAD);
        final MethodInsnNode call = ResourceRegion.closeCall(c, handler + 4);
        if (p<0 || q<0 || r<0 || p == q || p == r || q == r || call == null || !names.isAutoCloseable(call.owner) ||
            ResourceRegion.variable(c, handler + 3, ALOAD) != r ||
            !ResourceRegion.jumpTo(g, handler + 2, IFNULL, handler + 5) ||
            ResourceRegion.variable(c, handler + 5, ALOAD) != p || c.get(handler + 6).getOpcode() != ATHROW ||
            !EcjResourceRegion.merge(g, merge, p, q) || ResourceRegion.variable(c, merge + 12, ALOAD) != p ||
            c.get(merge + 13).getOpcode() != ATHROW) return null;
        final Type type = Type.getObjectType(call.owner);
        final Resource result = new Resource(h, s, r, limit, type, true);
        final int alloc = s.ranges.get(0)[0], init = alloc - 4;
        if (init<0 || c.get(init).getOpcode() != ACONST_NULL || ResourceRegion.variable(c, init + 1, ASTORE) != p ||
            c.get(init + 2).getOpcode() != ACONST_NULL || ResourceRegion.variable(c, init + 3, ASTORE) != q ||
            c.get(alloc).getOpcode() != NEW || !ResourceRegion.freshAllocation(m, g, frames, result.start, r, call.owner) ||
            !EcjResourceRegion.isolatedEntry(g, init, limit)) return null;
        for (final TryCatchBlockNode entry : m.tryCatchBlocks) {
            final int target = g.instructionBoundary(entry.handler);
            if (target > init && target < result.start) return null;
        }
        // The extra ECJ catch-all also intercepts constructor failure. Its
        // initial null primary makes that path a pure rethrow. No user access
        // to the scratch slots may observe the removed handler stores.
        for (int i = 0; i<c.size(); i++) {
            final AbstractInsnNode insn = c.get(i);
            if (insn instanceof VarInsnNode) {
                final int v = ((VarInsnNode)insn).var;
                if ((v == p || v == q) && i != init + 1 && i != init + 3 && (i<handler || i >= limit)) return null;
                if ((insn.getOpcode() == LSTORE || insn.getOpcode() == DSTORE) && (v + 1 == p || v + 1 == q)) return null;
            }
            if (insn instanceof IincInsnNode && (((IincInsnNode)insn).var == p || ((IincInsnNode)insn).var == q)) return null;
        }
        final BitSet expected = (BitSet)h.protectedCode.clone();
        expected.set(alloc, result.start);
        expected.set(handler, merge);
        for (final int[] range : h.ranges) {
            final int end = range[1], after = end + 4;
            if (after>handler || ResourceRegion.variable(c, end, ALOAD) != r ||
                ResourceRegion.variable(c, end + 2, ALOAD) != r ||
                !ResourceRegion.sameClose(call, ResourceRegion.closeCall(c, end + 3))) {
                if (end != handler) return null;
                continue;
            }
            if (!normalClose(g, result, end, after, true)) return null;
            expected.set(end, result.closes.get(end));
            final Frame<BasicValue> before = ResourceRegion.frame(m, g, frames, end),
                  next = ResourceRegion.frame(m, g, frames, result.continuations.get(end));
            if (before == null || next == null || before.getStackSize() != 0 || next.getStackSize() != 0 ||
                !type.equals(before.getLocal(r).getType())) return null;
        }
        final BitSet difference = (BitSet)expected.clone();
        difference.xor(s.protectedCode);
        for (int i = difference.nextSetBit(0); i >= 0; i = difference.nextSetBit(i + 1))
            if (mayThrow(c.get(i))) return null;
        for (int i = h.protectedCode.nextSetBit(0); i >= 0; i = h.protectedCode.nextSetBit(i + 1)) {
            final AbstractInsnNode insn = c.get(i);
            final int op = insn.getOpcode();
            if (op >= IRETURN && op <= RETURN || insn instanceof VarInsnNode && op >= ISTORE && op <= ASTORE &&
                (((VarInsnNode)insn).var == r || (op == LSTORE || op == DSTORE) && ((VarInsnNode)insn).var + 1 == r) ||
                insn instanceof IincInsnNode && ((IincInsnNode)insn).var == r) return null;
        }
        return result.closes.isEmpty()? null : result;
    }

    private static final class Node {
        final ILFunction.Block block;
        final BitSet code;
        Node(final ILFunction.Block block, final BitSet code) { this.block = block; this.code = code; }
    }

    List<ILFunction.Statement> structure(final List<ILFunction.Block> original, final BlockBuilder graph,
                                         final List<List<ILFunction.Expression>> stacks, final JavaTypeNames names,
                                         final List<ILFunction.Statement> locals,
                                         final Function<Resource, ILFunction.Expression> resource,
                                         final Function<String, String> name) {
        return new Contraction(original, graph, stacks, names, locals, resource, name).run();
    }

    private final class Contraction {
        final NavigableMap<Integer, Node> nodes = new TreeMap<>();
        final List<Handler> remaining = new ArrayList<>(handlers);
        final BlockBuilder g;
        final List<List<ILFunction.Expression>> stacks;
        final JavaTypeNames names;
        final List<ILFunction.Statement> locals;
        final Function<Resource, ILFunction.Expression> resource;
        final Function<String, String> name;
        final BitSet throwing = new BitSet();
        int nextId;

        Contraction(final List<ILFunction.Block> original, final BlockBuilder g,
                    final List<List<ILFunction.Expression>> stacks, final JavaTypeNames names,
                    final List<ILFunction.Statement> locals, final Function<Resource, ILFunction.Expression> resource,
                    final Function<String, String> name) {
            this.g = g; this.stacks = stacks; this.names = names; this.locals = locals; this.resource = resource; this.name = name;
            nextId = original.size()+1;
            for (final ILFunction.Block b: original) {
                final BitSet code = new BitSet();
                code.set(g.starts.get(b.index), g.end(b.index));
                nodes.put(b.index, new Node(b, code));
            }
            for (int i = 0; i<g.code.size(); i++) if (mayThrow(g.code.get(i))) throwing.set(i);
        }

        List<ILFunction.Statement> run() {
            while (!remaining.isEmpty()) {
                final Handler h = remaining.get(0);
                Resource r = null;
                for (final Resource candidate : resources) if (candidate.body == h) r = candidate;
                if (r != null) contractResource(r);
                else contractCatch(h);
            }
            return slice(nodes.keySet(), 0, Collections.emptyMap(), null);
        }

        int block(final int index) {
            final int id = g.starts.indexOf(index);
            if (id<0) throw unsupported("missing split cleanup boundary");
            return id;
        }

        Set<Integer> members(final BitSet bits) {
            final Set<Integer> result = new LinkedHashSet<>();
            for (final Node n : nodes.values()) if (n.code.intersects(bits)) {
                final BitSet outside = (BitSet)n.code.clone();
                outside.andNot(bits);
                outside.and(throwing);
                if (!outside.isEmpty()) throw unsupported("partial contracted protection");
                result.add(n.block.index);
            }
            return result;
        }

        Set<Integer> rawMembers(final int start, final int end) {
            final BitSet bits = new BitSet();
            bits.set(start, end);
            final Set<Integer> result = members(bits);
            final BitSet actual = code(result);
            if (!actual.equals(bits)) throw unsupported("cleanup is not isolated");
            for (final int id : result) {
                if (id >= g.starts.size()) throw unsupported("contracted cleanup");
                final BitSet original = new BitSet();
                original.set(g.starts.get(id), g.end(id));
                if (!nodes.get(id).code.equals(original)) throw unsupported("contracted cleanup");
            }
            return result;
        }

        BitSet code(final Collection<Integer> ids) {
            final BitSet result = new BitSet();
            for (final int id : ids) result.or(nodes.get(id).code);
            return result;
        }

        Set<Integer> exits(final Set<Integer> ids) {
            final Set<Integer> result = new LinkedHashSet<>();
            for (final int id : ids) for (final int target : targets(nodes.get(id).block))
                if (!ids.contains(target)) result.add(target);
            return result;
        }

        void verifyEntries(final Set<Integer> all, final int entry) {
            for (final Node n : nodes.values()) if (!all.contains(n.block.index))
                for (final int target : targets(n.block))
                    if (target != entry && all.contains(target)) throw unsupported("nonlocal entry");
        }

        void verifyProtection(final Set<Integer> all, final List<Handler> own) {
            final BitSet bits = code(all);
            final BitSet relevant = (BitSet)bits.clone();
            relevant.and(throwing);
            for (final Handler h : remaining) if (!own.contains(h)) {
                if (bits.get(h.target)) throw unsupported("unprocessed handler inside region");
                if (!relevant.intersects(h.protectedCode)) continue;
                final BitSet outside = (BitSet)relevant.clone();
                outside.andNot(h.protectedCode);
                if (!outside.isEmpty() || h.firstOrder<own.get(0).firstOrder)
                    throw unsupported("incompatible enclosing protection");
            }
        }

        void contractResource(final Resource r) {
            final Set<Integer> body = members(r.body.protectedCode);
            final int entry = block(r.start);
            final Set<Integer> all = new LinkedHashSet<>(body);
            final Map<Integer, Integer> routes = new LinkedHashMap<>();
            for (final Map.Entry<Integer, Integer> e : r.closes.entrySet()) {
                final Set<Integer> close = rawMembers(e.getKey(), e.getValue());
                final int first = block(e.getKey()), after = block(r.continuations.get(e.getKey()));
                if (!Collections.disjoint(all, close) || !exits(close).equals(Collections.singleton(after)))
                    throw unsupported("noncanonical close edge");
                all.addAll(close);
                routes.put(first, after);
            }
            final Set<Integer> exceptional = rawMembers(r.body.target, r.handlerEnd);
            if (!Collections.disjoint(all, exceptional) || !exits(exceptional).isEmpty()) throw unsupported("exceptional cleanup edge");
            all.addAll(exceptional);
            if (!exits(body).equals(routes.keySet())) throw unsupported("resource exits without verified close");
            verifyEntries(all, entry);
            // Cleanup may only be entered by its own protected body or its own
            // protocol. A branch to a later cleanup instruction is not an exit.
            for (final int id : body) for (final int target : targets(nodes.get(id).block))
                if (!body.contains(target) && !routes.containsKey(target)) throw unsupported("resource cleanup entry");
            if (r.ecj) {
                final BitSet allocation = new BitSet();
                allocation.set(r.suppression.ranges.get(0)[0], r.start);
                final Set<Integer> withAllocation = new LinkedHashSet<>(all);
                withAllocation.addAll(members(allocation));
                verifyProtection(withAllocation, Arrays.asList(r.body, r.suppression));
            }
            else verifyProtection(all, Arrays.asList(r.body, r.suppression));
            final Dispatch dispatch = new Dispatch(routes.values());
            final Map<Integer, Integer> redirect = new HashMap<>();
            routes.forEach((start, after)->redirect.put(start, dispatch.index(after)));
            final List<ILFunction.Statement> nested = slice(body, entry, redirect, dispatch.value);
            final ILFunction.Statement statement = new ILFunction.TryResource(nested, names.javaType(r.type),
                name.apply("procyonSplitResource"+r.start), resource.apply(r), r.ecj);
            replace(all, entry, statement, dispatch);
            remaining.remove(r.body);
            remaining.remove(r.suppression);
        }

        void contractCatch(final Handler h) {
            if (h.type == null || "java/lang/Throwable".equals(h.type)) throw unsupported("unmatched resource handler");
            final Set<Integer> body = members(h.protectedCode);
            final int entry = block(h.ranges.get(0)[0]), handler = block(h.target);
            // Catch bodies are bounded by an enclosing resource body. Stop
            // on its close edges or on a common continuation of the try.
            Resource enclosing = null;
            for (final Resource r : resources) if (remaining.contains(r.body) && r.body.protectedCode.get(h.target)) {
                if (enclosing == null || r.body.protectedCode.cardinality()<enclosing.body.protectedCode.cardinality()) enclosing = r;
            }
            if (enclosing == null) throw unsupported("split catch without enclosing resource");
            final Set<Integer> outer = members(enclosing.body.protectedCode);
            final Set<Integer> normal = exits(body), caught = new LinkedHashSet<>();
            final Deque<Integer> work = new ArrayDeque<>();
            work.add(handler);
            while (!work.isEmpty()) {
                final int id = work.removeFirst();
                if (normal.contains(id) || !outer.contains(id) || !caught.add(id)) continue;
                if (body.contains(id)) throw unsupported("catch reenters protected body");
                for (final int t : targets(nodes.get(id).block)) work.add(t);
            }
            if (caught.isEmpty()) throw unsupported("empty catch");
            final Set<Integer> all = new LinkedHashSet<>(body);
            all.addAll(caught);
            verifyEntries(all, entry);
            if (!Collections.disjoint(normal, caught) || exits(caught).stream().anyMatch(body::contains))
                throw unsupported("catch entry");
            verifyProtection(all, Collections.singletonList(h));
            final Set<Integer> destinations = exits(all);
            final Dispatch dispatch = new Dispatch(destinations);
            final Map<Integer, Integer> redirect = new HashMap<>();
            destinations.forEach(t->redirect.put(t, dispatch.index(t)));
            final List<ILFunction.Statement> a = slice(body, entry, redirect, dispatch.value);
            final ILFunction.Expression slot = stacks.get(handler).get(0);
            if (!Type.getObjectType(h.type).equals(slot.type())) throw unsupported("catch type");
            final ILFunction.Expression exception = new ILFunction.Value(slot.type(), name.apply("procyonSplitCaught"+h.target));
            final List<ILFunction.Statement> b = new ArrayList<>();
            b.add(new ILFunction.Assignment(slot, exception));
            b.addAll(slice(caught, handler, redirect, dispatch.value));
            replace(all, entry, new ILFunction.TryCatch(a, b, exception, names.javaType(exception.type())), dispatch);
            remaining.remove(h);
        }

        final class Dispatch {
            final List<Integer> destinations;
            final ILFunction.Expression value;
            Dispatch(final Collection<Integer> targets) {
                destinations = new ArrayList<>(new LinkedHashSet<>(targets));
                if (destinations.isEmpty()) throw unsupported("no normal continuation");
                value = destinations.size() == 1 ? null : new ILFunction.Value(Type.INT_TYPE, name.apply("procyonRegionExit"+nextId++));
                if (value != null) locals.add(new ILFunction.Declaration("int",value, integer(0)));
            }
            int index(final int target) { return destinations.indexOf(target); }
        }

        void replace(final Set<Integer> all, final int entry, final ILFunction.Statement statement, final Dispatch dispatch) {
            final BitSet bits = code(all);
            for (final int id : all) nodes.remove(id);
            ILFunction.Block b = new ILFunction.Block(entry);
            b.statements.add(statement);
            nodes.put(entry, new Node(b, bits));
            for (int i = 0; i<dispatch.destinations.size()-1; i++) {
                b.condition = new ILFunction.Binary(Type.BOOLEAN_TYPE, dispatch.value,"==",integer(i));
                b.taken = dispatch.destinations.get(i);
                b.notTaken = nextId++;
                b = new ILFunction.Block(b.notTaken);
                nodes.put(b.index, new Node(b, bits));
            }
            b.taken = dispatch.destinations.get(dispatch.destinations.size()-1);
        }

        List<ILFunction.Statement> slice(final Collection<Integer> ids, final int entry,
                                         final Map<Integer, Integer> redirect, final ILFunction.Expression route) {
            if (!ids.contains(entry)) throw unsupported("missing region entry");
            final Map<Integer, Integer> indices = new LinkedHashMap<>();
            indices.put(entry, 0);
            for (final int id : ids) if (id != entry) indices.put(id, indices.size());
            final List<ILFunction.Block> output = new ArrayList<>();
            final Map<Integer, Integer> terminal = new HashMap<>();
            for (final int id : indices.keySet()) {
                final ILFunction.Block src = nodes.get(id).block, b = new ILFunction.Block(indices.get(id));
                b.statements.addAll(src.statements);
                b.condition = src.condition; b.switchValue = src.switchValue;
                b.taken = remap(src.taken, indices, redirect, terminal);
                b.notTaken = remap(src.notTaken, indices, redirect, terminal);
                if (src.switchValue != null) {
                    b.defaultTarget = remap(src.defaultTarget, indices, redirect, terminal);
                    src.cases.forEach((k, v)->b.cases.put(k, remap(v, indices, redirect, terminal)));
                }
                output.add(b);
            }
            final String label = name.apply("procyonRegionEnd"+nextId++);
            final ILFunction.Block[] ends = new ILFunction.Block[terminal.size()];
            terminal.forEach((index, id)->{
                final ILFunction.Block b = new ILFunction.Block(id);
                if (route != null) b.statements.add(new ILFunction.Assignment(route, integer(index)));
                // A synthetic exit is not a JVM return. In a forward DAG
                // it must explicitly leave the slice instead of falling
                // through to the next continuation assignment.
                b.statements.add(new ILFunction.Jump("break",label));
                ends[id-indices.size()] = b;
            });
            output.addAll(Arrays.asList(ends));
            final List<ILFunction.Statement> statements = new ControlFlowStructurer(output, label + "_").structure();
            return terminal.isEmpty()? statements : Collections.singletonList(new ILFunction.LabeledBlock(label, statements));
        }
    }

    private static int remap(final int target, final Map<Integer, Integer> indices,
                             final Map<Integer, Integer> redirect, final Map<Integer, Integer> terminals) {
        if (target<0) return target;
        if (indices.containsKey(target)) return indices.get(target);
        final Integer index = redirect.get(target);
        if (index == null) throw unsupported("unmapped exit");
        return terminals.computeIfAbsent(index, k->indices.size()+terminals.size());
    }

    private static ILFunction.Expression integer(final int value) { return new ILFunction.Value(Type.INT_TYPE, Integer.toString(value)); }
    private static int[] targets(final ILFunction.Block b) {
        return Arrays.stream(b.successors(-1)).filter(t->t >= 0).toArray();
    }
    private static boolean mayThrow(final AbstractInsnNode insn) {
        final int op = insn.getOpcode();
        return !(op >= ACONST_NULL && op <= SIPUSH || op >= ILOAD && op <= ALOAD ||
            op >= ISTORE && op <= ASTORE || op == IINC || insn instanceof JumpInsnNode ||
            insn instanceof TableSwitchInsnNode || insn instanceof LookupSwitchInsnNode ||
            op >= IRETURN && op <= RETURN || op == NOP);
    }
    private static UnsupportedOperationException unsupported(final String reason) {
        return new UnsupportedOperationException("Modern engine: split exception handlers: "+reason);
    }
}
