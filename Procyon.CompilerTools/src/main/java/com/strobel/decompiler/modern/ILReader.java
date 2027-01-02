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
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

import static org.objectweb.asm.Opcodes.*;

/** Imports a currently supported subset of JVM instructions into the new IR.
 *  Unsupported instructions are rejected, never sent to the classic optimizer.
 */
final class ILReader {
    // A physical JVM slot can have separate lifetimes in distinct verification
    // categories. Keep one mutable Java carrier per slot/category.
    private final Map<String, ILFunction.Expression> locals = new HashMap<>();
    private org.objectweb.asm.tree.analysis.Frame<org.objectweb.asm.tree.analysis.BasicValue>[] frames;
    private final Deque<ILFunction.Expression> stack = new ArrayDeque<>();
    private final MethodNode method;
    private final java.util.Set<MethodInsnNode> protectedAccessors;
    private final String owner, superName;
    private final JavaTypeNames names;
    private final EnclosingInstance enclosing;
    private final CapturedLocalType captureConstructor;
    private final ILFunction function = new ILFunction();
    private int temporary;
    private final java.util.List<String> parameterNames;
    private final LocalNames localNames;
    private final java.util.List<LocalNames.Range> ranges;
    private final java.util.Set<String> reserved;
    private final GenericLocals generics;
    private final Map<LocalNames.Variable, ILFunction.Expression> variables = new HashMap<>();
    private final Map<String, ILFunction.Expression> directParameters = new HashMap<>();
    private java.util.List<java.util.List<ILFunction.Expression>> entryStacks;
    private ILFunction.Block block;

    ILReader(final String owner, final String superName, final MethodNode method, final JavaTypeNames names) {
        this(owner, superName, method, names, java.util.Collections.emptyList());
    }

    ILReader(final String owner, final String superName, final MethodNode method, final JavaTypeNames names,
             final java.util.List<String> parameterNames) {
        this(owner, superName, method, names, parameterNames, null, java.util.Collections.emptySet());
    }

    ILReader(final String owner, final String superName, final MethodNode method, final JavaTypeNames names,
             final java.util.List<String> parameterNames, final java.util.List<LocalNames.Range> ranges,
             final java.util.Set<String> reserved) {
        this.parameterNames = parameterNames;
        this.ranges = ranges;
        this.reserved = reserved;
        this.owner = owner;
        this.superName = superName;
        this.names = names;
        this.enclosing = "<init>".equals(method.name) ? names.enclosingInstance(owner) : null;
        this.captureConstructor = "<init>".equals(method.name) ? names.capture(owner) : null;
        final RecordPatternHandlers pattern = RecordPatternHandlers.recognize(method, names);
        final Map<AbstractInsnNode, Integer> origins = new java.util.IdentityHashMap<>();
        final MethodNode normalized = pattern == null ? LegacyResourceShape.normalize(method, origins) : null;
        this.method = pattern == null ? ExceptionRanges.coalesceReturns(normalized) : pattern.method;
        this.protectedAccessors = pattern == null ? java.util.Collections.emptySet() : pattern.accessors;
        // The tables address instructions by position.
        this.localNames = localNames(sameCode(method, this.method) ? ranges :
            ranges != null && !origins.isEmpty() && sameCode(normalized, this.method) ?
                LegacyResourceShape.relocate(ranges, this.method, origins) : null, reserved);
        this.generics = GenericLocals.of(owner, this.method, localNames, names);
        int slot = (method.access & ACC_STATIC) != 0 ? 0 : 1;
        if (slot != 0) locals.put(localKey(0, StackType.OBJ), new ILFunction.Value(Type.getObjectType(owner), "this"));
        int argument = 0;
        for (final Type type : Type.getArgumentTypes(method.desc)) {
            // The receiver of an anonymous enclosing class has no source name.
            // Leave it unbound, so that any use of it fails.
            final boolean capturedArgument = captureConstructor != null &&
                captureConstructor.hiddenArgument(method.desc, argument);
            if (capturedArgument && captureConstructor.unnameable(method.desc, argument)) {
                argument++;
                slot += type.getSize();
                continue;
            }
            if (capturedArgument) {
                final ILFunction.Expression value = new ILFunction.Value(type,
                    captureConstructor.constructorArgument(method.desc, argument++));
                locals.put(localKey(slot, StackType.of(type)), value);
                directParameters.put(localKey(slot, StackType.of(type)), value);
                slot += type.getSize();
                continue;
            }
            if (enclosing != null && argument == 0) {
                final ILFunction.Expression value = new ILFunction.Value(type, enclosing.outerSimpleName + ".this");
                locals.put(localKey(slot, StackType.OBJ), value);
                directParameters.put(localKey(slot, StackType.OBJ), value);
                argument++;
                slot += type.getSize();
                continue;
            }
            final String parameterName = parameterNames.isEmpty() ? "p" + argument : parameterNames.get(argument);
            argument++;
            final ILFunction.Expression parameter = new ILFunction.Value(type, parameterName);
            directParameters.put(localKey(slot, StackType.of(type)), parameter);
            final Type carrier = carrierType(type);
            final LocalNames.Variable source = localNames.parameters.get(slot);
            if (source != null) {
                variables.put(source, parameter);
                locals.put(localKey(slot, StackType.of(type)), parameter);
                slot += type.getSize();
                continue;
            }
            // A reference parameter which is never written needs no carrier.
            // Generic methods keep it: the source type would narrow overloads
            // and inference below the erasure which the bytecode was bound to.
            if (carrier.equals(type) || StackType.of(type) == StackType.OBJ && method.signature == null &&
                    !written(method, slot))
                locals.put(localKey(slot, StackType.of(type)), parameter);
            else {
                final ILFunction.Expression variable = new ILFunction.Value(carrier, freshName(localKey(slot, StackType.of(type))));
                locals.put(localKey(slot, StackType.of(type)), variable);
                function.locals.add(new ILFunction.Declaration(names.javaType(variable.type()), variable, convert(parameter, carrier)));
            }
            slot += type.getSize();
        }
    }

    private static boolean sameCode(final MethodNode first, final MethodNode second) {
        return first == second || java.util.Arrays.equals(opcodes(first), opcodes(second));
    }

    private static int[] opcodes(final MethodNode method) {
        return java.util.Arrays.stream(method.instructions.toArray()).mapToInt(AbstractInsnNode::getOpcode)
            .filter(opcode -> opcode >= 0).toArray();
    }

    /** Debug names apply only where the source types are the erased ones. */
    private LocalNames localNames(final java.util.List<LocalNames.Range> ranges,
                                  final java.util.Set<String> reserved) {
        if (method.signature != null || captureConstructor != null || enclosing != null ||
            names.capture(owner) != null) return LocalNames.of(method, null, reserved);
        final java.util.Set<String> unavailable = new java.util.HashSet<>(reserved);
        final LocalNames result = LocalNames.of(method, ranges, unavailable);
        for (final LocalNames.Variable variable : result.accesses.values()) {
            final Type type = variable.type.getSort() == Type.ARRAY ? variable.type.getElementType() : variable.type;
            if (type.getSort() == Type.OBJECT && names.capture(type.getInternalName()) != null)
                return LocalNames.of(method, null, reserved);
        }
        // A parameter must keep the name and type of its declaration.
        int slot = (method.access & ACC_STATIC) != 0 ? 0 : 1, argument = 0;
        for (final Type type : Type.getArgumentTypes(method.desc)) {
            final LocalNames.Variable variable = result.parameters.get(slot);
            if (variable != null && (parameterNames.size() <= argument ||
                !variable.name.equals(parameterNames.get(argument)) || !variable.type.equals(type)))
                return LocalNames.of(method, null, reserved);
            argument++;
            slot += type.getSize();
        }
        return result;
    }

    private static boolean written(final MethodNode method, final int slot) {
        for (final AbstractInsnNode instruction : method.instructions)
            if (instruction instanceof VarInsnNode && instruction.getOpcode() >= ISTORE &&
                ((VarInsnNode) instruction).var == slot) return true;
        return false;
    }

    private String genericReturn;
    private java.util.Map<String, String> variableFields = java.util.Collections.emptyMap();
    private java.util.Map<String, String> declaredParameters = java.util.Collections.emptyMap();
    private java.util.Map<String, java.util.Map<Integer, String>> variableArguments = java.util.Collections.emptyMap();

    private java.util.Map<String, String> variableExceptions = java.util.Collections.emptyMap();

    ILReader throwing(final java.util.Map<String, String> exceptions) {
        variableExceptions = exceptions;
        return this;
    }

    /** The fields declared as a type variable or an array of one, and the
     * source types of the parameters, both keyed as they are written. */
    ILReader storing(final java.util.Map<String, String> fields, final java.util.Map<String, String> parameters,
                     final java.util.Map<String, java.util.Map<Integer, String>> methods) {
        variableFields = fields;
        declaredParameters = parameters;
        variableArguments = methods;
        return this;
    }

    ILReader returning(final String sourceType) {
        genericReturn = sourceType;
        return this;
    }

    ILFunction read() {
        BlockBuilder graph = new BlockBuilder(method);
        if (graph.starts.isEmpty()) throw unsupported("empty method");
        function.constructor = "<init>".equals(method.name);
        if (function.constructor && !method.tryCatchBlocks.isEmpty()) throw unsupported("constructor exception handlers");
        frames = StackFrames.analyze(owner, method);
        if (!function.constructor && genericReturn == null && patternReturn(graph)) return function;
        // Its handlers are all its own, so no other recognizer applies.
        final SynchronizedRegions monitors = SynchronizedRegions.recognize(method, graph);
        final MixedExceptionRegions.TerminalFinally candidateFinally = monitors != null ? null :
            MixedExceptionRegions.TerminalFinally.recognize(method, graph, frames);
        final java.util.List<EcjResourceRegion> ecjResources = monitors != null ? java.util.Collections.emptyList() :
            EcjResourceRegion.recognize(method, graph, frames, names, candidateFinally);
        final java.util.List<ResourceRegion> resourceRegions = monitors != null ? java.util.Collections.emptyList() :
            ResourceRegion.recognize(method, graph, frames, names);
        final SplitExceptionRegions splitRegions = monitors != null ? null :
            SplitExceptionRegions.recognize(method, graph, frames, names);
        final FinallyBlocks finallyShape = monitors == null && splitRegions == null && ecjResources.isEmpty() &&
            resourceRegions.isEmpty() ? FinallyBlocks.recognize(method, graph) : null;
        final MixedExceptionRegions.TerminalFinally terminalFinally =
            resourceRegions.isEmpty() && ecjResources.isEmpty() ? null : candidateFinally;
        if (monitors == null && finallyShape == null && splitRegions == null && ecjResources.isEmpty() && terminalFinally == null && method.tryCatchBlocks.size() > 1 &&
            method.tryCatchBlocks.stream().anyMatch(h -> h.type == null))
            throw unsupported("overlapping exception handlers");
        // The narrower recognizer only sees what the general one leaves.
        final FinallyRegion finallyRegion = monitors != null || finallyShape != null ? null :
            FinallyRegion.recognize(method, graph, frames);
        final GuardedRegions guarded = monitors != null ? monitors : finallyShape;
        if (guarded == null && !method.tryCatchBlocks.isEmpty() && method.tryCatchBlocks.get(0).type == null && finallyRegion == null && ecjResources.isEmpty() && splitRegions == null)
            throw unsupported("unrecognized finally exception handler");
        final java.util.List<Integer> leaders = new java.util.ArrayList<>();
        if (finallyRegion != null) leaders.add(finallyRegion.cleanupEnd);
        else for (final ResourceRegion region : resourceRegions) leaders.add(region.closeEnd);
        if (terminalFinally != null) leaders.addAll(terminalFinally.leaders());
        if (splitRegions != null) leaders.addAll(splitRegions.leaders());
        final Map<Integer, AllocationExpression.Diamond> diamonds = new HashMap<>();
        final java.util.Set<Integer> folded = new java.util.HashSet<>();
        // Constructor delegation has its own strict straight-line importer.
        if (!function.constructor) {
            for (final AllocationExpression allocation : AllocationExpression.recognize(method, graph)) {
                for (final AllocationExpression.Diamond diamond : allocation.diamonds.values()) {
                    if (leaders.stream().anyMatch(leader -> leader > diamond.index && leader <= diamond.index + 4))
                        continue;
                    diamonds.put(diamond.index, diamond);
                    for (int k = 1; k <= 4; k++) folded.add(diamond.index + k);
                }
            }
        }
        if (!leaders.isEmpty() || !folded.isEmpty()) graph = new BlockBuilder(method, leaders, folded);
        final int firstInstruction = function.constructor ?
            (captureConstructor != null ? (captureConstructor.delegating(method.desc) ? importConstructorPrefix(graph) :
                captureConstructor.prefix(method.desc)) :
                enclosing == null || enclosing.delegating(method.desc) ? importConstructorPrefix(graph) : enclosing.prefix(method.desc)) : 0;
        final BlockBuilder blocks = graph;
        // Exception regions address blocks by position, so keep their dispatch.
        final SwitchRecovery switches = !function.constructor && method.tryCatchBlocks.isEmpty() ?
            SwitchRecovery.recognize(graph, names) : null;
        initializeEntryStacks(StackFrames.entries(frames, method, graph));
        final java.util.Set<Integer> handlerBlocks = guarded == null ? java.util.Collections.emptySet() :
            guarded.handlerBlocks(graph);
        if (finallyShape != null) {
            block = new ILFunction.Block(0);
            importRange(graph, finallyShape.cleanup, finallyShape.cleanup + finallyShape.length);
            if (!stack.isEmpty()) throw unsupported("cleanup leaves a value");
            finallyShape.cleanup(block.statements);
            final BlockBuilder shape = graph;
            finallyShape.catches((guardedBlocks, exit) -> new TypedExceptionStructurer(guardedBlocks, exit, finallyShape.catches,
                shape, entryStacks, names, java.util.Collections.emptySet()).ignoring(finallyShape::skips).contractAll());
        }
        for (int i = 0; i < graph.starts.size(); i++) {
            block = new ILFunction.Block(i);
            function.blocks.add(block);
            if (switches != null && switches.removed.contains(i) || handlerBlocks.contains(i)) continue;
            for (final ILFunction.Expression value : entryStacks.get(i)) stack.push(value);
            final int start = i == 0 ? firstInstruction : graph.starts.get(i);
            for (int index = start; index < graph.end(i); index++) {
                final AllocationExpression.Diamond diamond = diamonds.get(index);
                if (diamond != null) {
                    final ILFunction.Expression condition = comparison((JumpInsnNode) graph.code.get(index));
                    stack.push(new ILFunction.Value(Type.INT_TYPE, "(" + condition.render() +
                        " ? " + diamond.taken + " : " + diamond.notTaken + ")"));
                    index += 3;
                    continue;
                }
                if (switches != null && switches.skipped.contains(index)) continue;
                if (switches != null && index == graph.end(i) - 1 && switches.rewrites.containsKey(i)) {
                    recovered(switches.rewrites.get(i));
                    continue;
                }
                if (guarded != null) {
                    if (guarded.skips(index)) continue;
                    if (monitors != null && monitors.enters(index)) {
                        monitors.lock(index, pop());
                        if (!stack.isEmpty()) throw unsupported("monitor entered inside an expression");
                        continue;
                    }
                }
                final int stepped = tryImportFieldStep(graph, index, graph.end(i));
                if (stepped > index) {
                    index = stepped;
                    continue;
                }
                if (tryEnclosingNullCheck(graph, index, graph.end(i))) {
                    index += 2;
                    continue;
                }
                final int lastInitializer = tryImportArrayInitializer(graph, index, graph.end(i));
                if (lastInitializer > index) index = lastInitializer;
                else importInstruction(graph, graph.code.get(index));
            }
            final int last = graph.code.get(graph.end(i) - 1).getOpcode();
            if (!(graph.code.get(graph.end(i) - 1) instanceof JumpInsnNode) && block.switchValue == null &&
                !BlockBuilder.terminal(last)) {
                if (i + 1 == graph.starts.size()) throw unsupported("fallthrough out of method");
                block.taken = i + 1;
            }
            transferStack();
        }
        if (switches != null) remove(switches.removed);
        if (guarded != null) {
            guarded.bind(graph, function.blocks);
            remove(handlerBlocks);
        }
        if (guarded != null)
            function.body = guarded.structure(function.blocks);
        else if (method.tryCatchBlocks.isEmpty())
            function.body = new ControlFlowStructurer(function.blocks).structure();
        else if (splitRegions != null)
            function.body = splitRegions.structure(function.blocks, graph, entryStacks, names, function.locals,
                r -> resourceValue(blocks, r.start, r.slot, r.type), this::freshName);
        else if (finallyRegion != null)
            function.body = new ExceptionRegionStructurer(function.blocks, names).structureFinally(graph, finallyRegion);
        else if (!resourceRegions.isEmpty() || !ecjResources.isEmpty())
            function.body = MixedExceptionRegions.structure(function.blocks, graph, method, resourceRegions, ecjResources,
                entryStacks, names, terminalFinally, region -> resourceValue(blocks, region.start, region.resource, region.resourceType),
                region -> freshName("procyonResource" + region.start),
                region -> resourceValue(blocks, region.start, region.resource, region.resourceType),
                region -> freshName("procyonResource" + region.handler));
        else if (method.tryCatchBlocks.size() > 1)
            function.body = new TypedExceptionStructurer(function.blocks, method, graph, entryStacks, names).structure();
        else {
            final TryCatchBlockNode handler = method.tryCatchBlocks.get(0);
            final int target = graph.blockTarget(handler.handler);
            if ((handler.visibleTypeAnnotations != null && !handler.visibleTypeAnnotations.isEmpty()) ||
                (handler.invisibleTypeAnnotations != null && !handler.invisibleTypeAnnotations.isEmpty()) ||
                entryStacks.get(target).size() != 1)
                throw unsupported("exception handler metadata");
            final ILFunction.Expression slot = entryStacks.get(target).get(0);
            final Type type = Type.getObjectType(handler.type);
            if (!type.equals(slot.type())) throw unsupported("exception handler stack type");
            function.body = new ExceptionRegionStructurer(function.blocks, names).structure(
                graph.blockBoundary(handler.start), graph.blockBoundary(handler.end), target, slot);
        }
        Cleanup.apply(function);
        LocalDeclarations.sink(function);
        return function;
    }

    /** Set while a switch expression is read, which admits no temporaries. */
    private boolean rebuildingSwitch;

    /** The result of {@code lcmp} and the like, kept whole for the test which follows. */
    private static final class Compared implements ILFunction.Expression {
        final ILFunction.Expression left, right;
        /** What the instruction pushes for NaN; zero for long. */
        final int unordered;

        Compared(final ILFunction.Expression left, final ILFunction.Expression right, final int unordered) {
            this.left = left;
            this.right = right;
            this.unordered = unordered;
        }

        public Type type() { return Type.INT_TYPE; }

        public String render() { throw new UnsupportedOperationException("Modern engine: unsupported comparison use"); }

        /** The condition {@code result <test> 0}. */
        ILFunction.Expression test(final int test) {
            // NaN passes this test although no ordering of it holds.
            final boolean passes = unordered > 0 ? test == IFGT || test == IFGE :
                unordered < 0 && (test == IFLT || test == IFLE);
            final int written = passes ? opposite(test) : test;
            final ILFunction.Expression comparison = new ILFunction.Binary(Type.BOOLEAN_TYPE, left,
                new String[] {"==", "!=", "<", ">=", ">", "<="}[written - IFEQ], right);
            return passes ? new ILFunction.Value(Type.BOOLEAN_TYPE, "(!" + comparison.render() + ")") : comparison;
        }
    }

    /** The pattern variables of the switch case being read, by slot. */
    private final Map<Integer, ILFunction.Expression> bindings = new HashMap<>();

    /** Rebuild {@code return switch (selector) { case pattern -> value; };}. */
    private boolean patternReturn(final BlockBuilder graph) {
        final PatternSwitchRecovery recovery = PatternSwitchRecovery.recognize(method, graph, names, protectedAccessors);
        if (recovery == null) return false;
        final int locals = function.locals.size();
        rebuildingSwitch = true;
        try {
            final Type result = Type.getReturnType(method.desc);
            block = new ILFunction.Block(0);
            importRange(graph, 0, recovery.selectorEnd);
            // Keep the loaded type: the bootstrap only takes it as Object.
            final ILFunction.Expression selector = pop();
            final java.util.List<ILFunction.SwitchReturn.Arm> arms = new java.util.ArrayList<>();
            for (final PatternSwitchRecovery.Case source : recovery.cases) {
                bindings.clear();
                final String label;
                if (source.type == null) label = "default";
                else if (source.components == null)
                    label = "case " + names.javaType(source.type) + " " + bind(source.variable);
                else {
                    final StringBuilder record = new StringBuilder("case ").append(names.javaType(source.type)).append('(');
                    for (int i = 0; i < source.components.size(); i++) {
                        if (i != 0) record.append(", ");
                        final PatternSwitchRecovery.Binding component = source.components.get(i);
                        record.append(names.javaType(component.type)).append(' ').append(bind(component));
                    }
                    label = record.append(')').toString();
                }
                final String guard = source.guard == null ? null : guard(graph, source.guard, false, true);
                importRange(graph, source.bodyStart, source.bodyEnd);
                arms.add(new ILFunction.SwitchReturn.Arm(guard == null ? label : label + " when " + guard,
                    Precedence.bare(convert(pop(), result).render())));
                if (!stack.isEmpty()) throw unsupported("switch result stack");
            }
            if (!block.statements.isEmpty()) throw unsupported("statement in a switch expression");
            function.body = new java.util.ArrayList<>();
            function.body.add(new ILFunction.SwitchReturn(Precedence.bare(selector.render()), arms));
            return true;
        }
        catch (final UnsupportedOperationException unrecognized) {
            return false;
        }
        finally {
            // Only pattern variables were read besides the parameters.
            while (function.locals.size() > locals) function.locals.remove(function.locals.size() - 1);
            bindings.clear();
            stack.clear();
            rebuildingSwitch = false;
        }
    }

    /** A guard with only the parentheses precedence needs. javac before 25
     * reads a guard which opens with a group, as in {@code (a || b) && c}, as a
     * type, so such a leading group is written as {@code !(!a && !b)}. */
    private String guard(final BlockBuilder graph, final PatternSwitchRecovery.Guard guard,
                         final boolean inAnd, final boolean leading) {
        if (guard.left == null) {
            importRange(graph, guard.start, guard.jump);
            JumpInsnNode test = (JumpInsnNode) graph.code.get(guard.jump);
            if (guard.negated) test = new JumpInsnNode(opposite(test.getOpcode()), test.label);
            return Precedence.bare(comparison(test).render()).replaceFirst("^!\\((\\w+)\\)$", "!$1");
        }
        final boolean group = inAnd && !guard.and;
        if (group && leading) return "!(" + guard(graph, guard.not(), false, false) + ")";
        final String source = guard(graph, guard.left, guard.and, leading && !group) +
            (guard.and ? " && " : " || ") + guard(graph, guard.right, guard.and, false);
        return group ? "(" + source + ")" : source;
    }

    private String bind(final PatternSwitchRecovery.Binding binding) {
        final String recorded = recordedName(binding.store);
        final String name = recorded != null ? recorded : "procyonBinding" + binding.store.var;
        bindings.put(binding.store.var, new ILFunction.Value(binding.type, name));
        return name;
    }

    /** The debug name of the variable whose lifetime this store begins. Handler
     * removal only drops a suffix, so positions still agree with the table. */
    private String recordedName(final VarInsnNode store) {
        if (ranges == null) return null;
        int position = 0;
        for (final AbstractInsnNode instruction : method.instructions) {
            if (instruction == store) break;
            if (instruction.getOpcode() >= 0) position++;
        }
        for (final LocalNames.Range range : ranges)
            if (range.slot == store.var && range.start == position + 1)
                return javax.lang.model.SourceVersion.isIdentifier(range.name) &&
                    !javax.lang.model.SourceVersion.isKeyword(range.name) && !reserved.contains(range.name) &&
                    !parameterNames.contains(range.name) ? range.name : null;
        return null;
    }

    /** The conditional jump which is taken exactly when this one is not. */
    private static int opposite(final int opcode) {
        return opcode >= IFNULL ? opcode ^ 1 : ((opcode + 1) ^ 1) - 1;
    }

    private void importRange(final BlockBuilder graph, final int start, final int end) {
        for (int i = start; i < end; i++) importInstruction(graph, graph.code.get(i));
    }

    private void recovered(final SwitchRecovery.Rewrite rewrite) {
        block.switchValue = pop();
        block.defaultTarget = rewrite.defaultTarget;
        for (final Map.Entry<String, Integer> target : rewrite.targets.entrySet()) {
            final int key = block.cases.size();
            block.cases.put(key, target.getValue());
            block.labels.put(key, rewrite.strings ? literal(target.getKey()).render() : target.getKey());
        }
    }

    private void remove(final java.util.Set<Integer> removed) {
        if (removed.isEmpty()) return;
        final int[] position = new int[function.blocks.size()];
        final java.util.List<ILFunction.Block> kept = new java.util.ArrayList<>();
        for (final ILFunction.Block candidate : function.blocks)
            if (!removed.contains(candidate.index)) {
                position[candidate.index] = kept.size();
                kept.add(candidate);
            }
        for (final ILFunction.Block candidate : kept) {
            candidate.index = position[candidate.index];
            if (candidate.taken >= 0) candidate.taken = position[candidate.taken];
            if (candidate.notTaken >= 0) candidate.notTaken = position[candidate.notTaken];
            if (candidate.defaultTarget >= 0) candidate.defaultTarget = position[candidate.defaultTarget];
            candidate.cases.replaceAll((key, target) -> position[target]);
        }
        function.blocks.clear();
        function.blocks.addAll(kept);
    }

    /** {@code DUP GETFIELD 1 IADD DUP_X1 PUTFIELD} is {@code ++target.field}, and
     * with the copy taken before the step it is {@code target.field++}.
     * @return the last instruction consumed, or the given index */
    private int tryImportFieldStep(final BlockBuilder graph, final int index, final int end) {
        if (index + 5 >= end || graph.code.get(index).getOpcode() != DUP) return index;
        final AbstractInsnNode read = graph.code.get(index + 1);
        final FieldInsnNode source = stepped(read, false);
        if (source == null) return index;
        final Type type = Type.getType(source.desc);
        // Only types which step without a narrowing conversion.
        if (type.getSort() != Type.INT && type.getSort() != Type.LONG && type.getSort() != Type.FLOAT &&
            type.getSort() != Type.DOUBLE) return index;
        final int copy = type.getSize() == 2 ? DUP2_X1 : DUP_X1;
        final int one = type.getSort() == Type.INT ? ICONST_1 : type.getSort() == Type.LONG ? LCONST_1 :
            type.getSort() == Type.FLOAT ? FCONST_1 : DCONST_1;
        final boolean post = graph.code.get(index + 2).getOpcode() == copy;
        final int constant = index + (post ? 3 : 2), operation = graph.code.get(constant + 1).getOpcode();
        if (graph.code.get(constant).getOpcode() != one ||
            operation != type.getOpcode(IADD) && operation != type.getOpcode(ISUB) ||
            !post && graph.code.get(constant + 2).getOpcode() != copy) return index;
        final FieldInsnNode target = stepped(graph.code.get(index + 5), true);
        if (target == null || !target.owner.equals(source.owner) || !target.name.equals(source.name) ||
            !target.desc.equals(source.desc)) return index;
        importInstruction(graph, read);
        final String field = pop().render(), operator = operation == type.getOpcode(IADD) ? "++" : "--";
        stack.push(new ILFunction.Value(type, post ? field + operator : operator + field));
        return index + 5;
    }

    /** The instance field a step reads or writes, directly or through a bridge. */
    private FieldInsnNode stepped(final AbstractInsnNode instruction, final boolean write) {
        if (instruction.getOpcode() == (write ? PUTFIELD : GETFIELD)) return (FieldInsnNode) instruction;
        if (instruction.getOpcode() != INVOKESTATIC) return null;
        final MethodInsnNode call = (MethodInsnNode) instruction;
        final FieldAccessor accessor = names.fieldAccessor(call.owner, call.name, call.desc);
        return accessor != null && !accessor.isStatic() && accessor.isSetter() == write &&
            accessor.prefix.isEmpty() && accessor.suffix.isEmpty() ? accessor.field : null;
    }

    private void importInstruction(final BlockBuilder graph, final AbstractInsnNode instruction) {
        final int op = instruction.getOpcode();
        switch (op) {
            case NOP: break;
            case ACONST_NULL: stack.push(new ILFunction.Value(Type.getObjectType("java/lang/Object"), "null")); break;
            case ILOAD: case LLOAD: case FLOAD: case DLOAD: case ALOAD:
                load((VarInsnNode) instruction); break;
            case ISTORE: case LSTORE: case FSTORE: case DSTORE: case ASTORE:
                store((VarInsnNode) instruction); break;
            case IINC:
                increment((IincInsnNode) instruction); break;
            case ICONST_M1: case ICONST_0: case ICONST_1: case ICONST_2:
            case ICONST_3: case ICONST_4: case ICONST_5:
                constant(op - ICONST_0); break;
            case LCONST_0: case LCONST_1: constant((long) (op - LCONST_0)); break;
            case FCONST_0: case FCONST_1: case FCONST_2: constant((float) (op - FCONST_0)); break;
            case DCONST_0: case DCONST_1: constant((double) (op - DCONST_0)); break;
            case BIPUSH: case SIPUSH: constant(((IntInsnNode) instruction).operand); break;
            case LDC: constant(((LdcInsnNode) instruction).cst); break;
            case IADD: case LADD: case FADD: case DADD: binary(op - IADD, "+"); break;
            case ISUB: case LSUB: case FSUB: case DSUB: binary(op - ISUB, "-"); break;
            case IMUL: case LMUL: case FMUL: case DMUL: binary(op - IMUL, "*"); break;
            case IDIV: case LDIV: case FDIV: case DDIV: binary(op - IDIV, "/"); break;
            case IREM: case LREM: case FREM: case DREM: binary(op - IREM, "%"); break;
            case IAND: case LAND: binary(op - IAND, "&"); break;
            case IOR: case LOR: binary(op - IOR, "|"); break;
            case IXOR: case LXOR: binary(op - IXOR, "^"); break;
            case INEG: case LNEG: case FNEG: case DNEG:
                negate(op - INEG); break;
            case I2B: castNumeric(Type.INT_TYPE, Type.BYTE_TYPE); break;
            case I2C: castNumeric(Type.INT_TYPE, Type.CHAR_TYPE); break;
            case I2S: castNumeric(Type.INT_TYPE, Type.SHORT_TYPE); break;
            case I2L: castNumeric(Type.INT_TYPE, Type.LONG_TYPE); break;
            case I2F: castNumeric(Type.INT_TYPE, Type.FLOAT_TYPE); break;
            case I2D: castNumeric(Type.INT_TYPE, Type.DOUBLE_TYPE); break;
            case L2I: castNumeric(Type.LONG_TYPE, Type.INT_TYPE); break;
            case L2F: castNumeric(Type.LONG_TYPE, Type.FLOAT_TYPE); break;
            case L2D: castNumeric(Type.LONG_TYPE, Type.DOUBLE_TYPE); break;
            case F2I: castNumeric(Type.FLOAT_TYPE, Type.INT_TYPE); break;
            case F2L: castNumeric(Type.FLOAT_TYPE, Type.LONG_TYPE); break;
            case F2D: castNumeric(Type.FLOAT_TYPE, Type.DOUBLE_TYPE); break;
            case D2I: castNumeric(Type.DOUBLE_TYPE, Type.INT_TYPE); break;
            case D2L: castNumeric(Type.DOUBLE_TYPE, Type.LONG_TYPE); break;
            case D2F: castNumeric(Type.DOUBLE_TYPE, Type.FLOAT_TYPE); break;
            case IFEQ: case IFNE: case IFLT: case IFGE: case IFGT: case IFLE:
            case IF_ICMPEQ: case IF_ICMPNE: case IF_ICMPLT: case IF_ICMPGE: case IF_ICMPGT: case IF_ICMPLE:
            case IF_ACMPEQ: case IF_ACMPNE: case IFNULL: case IFNONNULL:
                conditional(graph, (JumpInsnNode) instruction); break;
            case TABLESWITCH:
                final TableSwitchInsnNode table = (TableSwitchInsnNode) instruction;
                block.switchValue = convert(pop(), Type.INT_TYPE);
                block.defaultTarget = graph.blockTarget(table.dflt);
                for (int i = 0; i < table.labels.size(); i++)
                    block.cases.put(table.min + i, graph.blockTarget(table.labels.get(i)));
                break;
            case LOOKUPSWITCH:
                final LookupSwitchInsnNode lookup = (LookupSwitchInsnNode) instruction;
                block.switchValue = convert(pop(), Type.INT_TYPE);
                block.defaultTarget = graph.blockTarget(lookup.dflt);
                for (int i = 0; i < lookup.labels.size(); i++)
                    block.cases.put(lookup.keys.get(i), graph.blockTarget(lookup.labels.get(i)));
                break;
            case GOTO:
                block.taken = graph.blockTarget((JumpInsnNode) instruction); break;
            case IRETURN: case LRETURN: case FRETURN: case DRETURN: case ARETURN:
                final Type result = Type.getReturnType(method.desc);
                final ILFunction.Expression value = pop();
                if (loadOpcode(result) + (IRETURN - ILOAD) != op)
                    throw unsupported("return opcode");
                ILFunction.Expression returned = convert(value, result);
                if (genericReturn != null && !"null".equals(value.render())) {
                    // The declared type is narrower than the erasure used here.
                    returned = new ILFunction.Value(result,
                        "((" + genericReturn + ") (java.lang.Object) " + returned.render() + ")");
                }
                else if (genericReturn != null) returned = value;
                block.statements.add(new ILFunction.Return(returned));
                break;
            case RETURN:
                if (!Type.VOID_TYPE.equals(Type.getReturnType(method.desc))) throw unsupported("void return");
                block.statements.add(new ILFunction.Return(null)); break;
            case ATHROW:
                final ILFunction.Expression exception = pop();
                if (exception.type().getSort() != Type.OBJECT ||
                    (!"null".equals(exception.render()) && Type.getObjectType("java/lang/Object").equals(exception.type())))
                    throw unsupported("throw without exception type");
                // JVM discards any older operands. Their evaluation may still
                // have effects and must happen before the thrown expression.
                spillStack();
                stack.clear();
                // A type variable's erasure is only throwable as the variable.
                final String thrown = "null".equals(exception.render()) ? null :
                    variableExceptions.get(exception.type().getInternalName());
                block.statements.add(new ILFunction.Throw(thrown == null ? exception :
                    new ILFunction.Value(exception.type(),
                        "(" + thrown + ") (java.lang.Object) " + exception.render())));
                break;
            case NEW:
                stack.push(new ILFunction.Uninitialized(Type.getObjectType(((TypeInsnNode) instruction).desc)));
                break;
            case NEWARRAY: newPrimitiveArray(((IntInsnNode) instruction).operand); break;
            case ANEWARRAY: newArray(Type.getObjectType(((TypeInsnNode) instruction).desc)); break;
            case MULTIANEWARRAY:
                multiArray((MultiANewArrayInsnNode) instruction); break;
            case ARRAYLENGTH:
                final ILFunction.Expression array = pop();
                if (array.type().getSort() != Type.ARRAY) throw unsupported("array length type");
                stack.push(new ILFunction.Value(Type.INT_TYPE, "(" + array.render() + ").length"));
                break;
            case IALOAD: case LALOAD: case FALOAD: case DALOAD: case AALOAD: case BALOAD: case CALOAD: case SALOAD:
                arrayAccess(op, false); break;
            case IASTORE: case LASTORE: case FASTORE: case DASTORE: case AASTORE: case BASTORE: case CASTORE: case SASTORE:
                arrayAccess(op - (IASTORE - IALOAD), true); break;
            case CHECKCAST:
                stack.push(convert(pop(), Type.getObjectType(((TypeInsnNode) instruction).desc))); break;
            case INSTANCEOF:
                final ILFunction.Expression reference = convert(pop(), Type.getObjectType("java/lang/Object"));
                stack.push(new ILFunction.Value(Type.BOOLEAN_TYPE, "(" + reference.render() + " instanceof " +
                    names.javaType(Type.getObjectType(((TypeInsnNode) instruction).desc)) + ")"));
                break;
            case LCMP: case FCMPL: case FCMPG: case DCMPL: case DCMPG:
                compare(op); break;
            case ISHL: case ISHR: case IUSHR: case LSHL: case LSHR: case LUSHR:
                shift(op); break;
            case GETSTATIC: case GETFIELD: case PUTSTATIC: case PUTFIELD:
                field((FieldInsnNode) instruction); break;
            case INVOKESTATIC: case INVOKEVIRTUAL: case INVOKEINTERFACE:
                names.readsSwitchTable((MethodInsnNode) instruction);
                if (protectedAccessors.contains(instruction)) recordAccessor((MethodInsnNode) instruction);
                else invoke((MethodInsnNode) instruction);
                break;
            case INVOKESPECIAL:
                final MethodInsnNode special = (MethodInsnNode) instruction;
                if ("<init>".equals(special.name)) construct(special);
                else invoke(special);
                break;
            case INVOKEDYNAMIC:
                final InvokeDynamicInsnNode indy = (InvokeDynamicInsnNode) instruction;
                if (LambdaLowering.isMetafactory(indy)) lambda(indy);
                else if (PatternSwitchLowering.isSwitch(indy)) patternSwitch(indy);
                else stringConcat(indy);
                break;
            case DUP: duplicate(1, 0); break;
            case DUP_X1: duplicate(1, 1); break;
            case DUP_X2: duplicate(1, 2); break;
            case DUP2: duplicate(2, 0); break;
            case DUP2_X1: duplicate(2, 1); break;
            case DUP2_X2: duplicate(2, 2); break;
            case SWAP: swap(); break;
            case POP: case POP2:
                spillStack();
                popSlots(op == POP ? 1 : 2);
                break;
            default: throw unsupported("opcode " + op);
        }
    }

    /**
     * The initial invokespecial must be a Java constructor invocation, before
     * any hoisted locals. Import only a straight-line expression prefix using
     * the original parameters, not their post-initialization mutable carriers.
     */
    private int importConstructorPrefix(final BlockBuilder graph) {
        if (graph.end(0) < 3 || !(graph.code.get(0) instanceof VarInsnNode) ||
            graph.code.get(0).getOpcode() != ALOAD || ((VarInsnNode) graph.code.get(0)).var != 0)
            throw unsupported("constructor delegation");
        final boolean memberDelegation = enclosing != null && enclosing.delegating(method.desc);
        final boolean captureDelegation = captureConstructor != null;
        final int hidden = memberDelegation ? 1 : captureDelegation ? captureConstructor.leadingArguments() : 0;
        final Map<String, ILFunction.Expression> saved = new HashMap<>(locals);
        locals.putAll(directParameters);
        final int localCount = function.locals.size();
        block = new ILFunction.Block(0);
        // Keep the receiver separate: no subsequent instruction may access the
        // uninitialized this. Accepted arguments are ordinary parameter expressions.
        for (int i = 1 + hidden; i < graph.end(0); i++) {
            final AbstractInsnNode instruction = graph.code.get(i);
            final int op = instruction.getOpcode();
            if (op == INVOKESPECIAL && instruction instanceof MethodInsnNode) {
                final MethodInsnNode call = (MethodInsnNode) instruction;
                if (!"<init>".equals(call.name) || call.itf ||
                    !(owner.equals(call.owner) || superName.equals(call.owner)))
                    throw unsupported("constructor delegation");
                final Type[] parameters = Type.getArgumentTypes(call.desc);
                if (memberDelegation && (!owner.equals(call.owner) || !enclosing.constructor(call.desc) ||
                    parameters.length == 0 || !Type.getObjectType(enclosing.outer).equals(parameters[0]) ||
                    enclosing.prefix(method.desc) != i + 1))
                    throw unsupported("unverified member constructor delegation");
                if (stack.size() != parameters.length - hidden || i + 1 >= graph.end(0))
                    throw unsupported("constructor argument stack");
                final java.util.List<ILFunction.Expression> args = new java.util.ArrayList<>();
                for (int j = parameters.length - 1; j >= hidden; j--) args.add(0, convert(pop(), parameters[j]));
                final boolean self = owner.equals(call.owner);
                // Forwarded captures were verified and are not written in source.
                if (captureDelegation) {
                    for (int j = captureConstructor.trailingArguments(); j > 0; j--) args.remove(args.size() - 1);
                }
                if (self && method.desc.equals(call.desc)) throw unsupported("recursive constructor delegation");
                if (self) function.delegatedConstructorDescriptor = call.desc;
                if (self || parameters.length != 0) {
                    final StringBuilder invocation = new StringBuilder(self ? "this(" : "super(");
                    for (int j = 0; j < args.size(); j++) {
                        if (j != 0) invocation.append(", ");
                        invocation.append(args.get(j).render());
                    }
                    function.constructorInvocation = invocation.append(");").toString();
                }
                locals.clear();
                locals.putAll(saved);
                return i + 1;
            }
            // No statements, permutations, or control flow in the prefix.
            // In particular, never move evaluation across the super/this call.
            if (!((op >= ILOAD && op <= ALOAD) || (op >= ACONST_NULL && op <= LDC) ||
                  (op >= IADD && op <= LXOR) || (op >= I2L && op <= I2S) ||
                  op == CHECKCAST || op == GETSTATIC || op == INVOKESTATIC ||
                  op == INVOKEVIRTUAL || op == INVOKEINTERFACE))
                throw unsupported("constructor argument opcode " + op);
            if (instruction instanceof VarInsnNode && ((VarInsnNode) instruction).var == 0)
                throw unsupported("uninitialized this in constructor arguments");
            importInstruction(graph, instruction);
            if (!block.statements.isEmpty() || function.locals.size() != localCount)
                throw unsupported("constructor argument statements");
        }
        throw unsupported("constructor delegation");
    }

    private String freshName(final String base) {
        String name = base;
        while (parameterNames.contains(name) || ("<clinit>".equals(method.name) && names.blankStaticFinal(owner, name))) name += "$";
        return name;
    }

    private void conditional(final BlockBuilder graph, final JumpInsnNode jump) {
        block.condition = comparison(jump);
        block.taken = graph.blockTarget(jump);
        block.notTaken = block.index + 1;
        if (block.notTaken >= graph.starts.size()) throw unsupported("conditional fallthrough");
    }

    private ILFunction.Expression comparison(final JumpInsnNode jump) {
        final int op = jump.getOpcode();
        if (op == IFNULL || op == IFNONNULL || op == IF_ACMPEQ || op == IF_ACMPNE) {
            final Type object = Type.getObjectType("java/lang/Object");
            final ILFunction.Expression right = op == IF_ACMPEQ || op == IF_ACMPNE ?
                convert(pop(), object) : new ILFunction.Value(object, "null");
            // Any reference compares with null; a guard needs no cast for it.
            final boolean againstNull = rebuildingSwitch && (op == IFNULL || op == IFNONNULL);
            final ILFunction.Expression left = againstNull ? pop() : convert(pop(), object);
            return new ILFunction.Binary(Type.BOOLEAN_TYPE, left,
                op == IFNULL || op == IF_ACMPEQ ? "==" : "!=", right);
        }
        final boolean pair = op >= IF_ICMPEQ;
        if (!pair && stack.peek() instanceof Compared) return ((Compared) pop()).test(op);
        if ((op == IFEQ || op == IFNE) && !stack.isEmpty() && Type.BOOLEAN_TYPE.equals(stack.peek().type())) {
            final ILFunction.Expression flag = pop();
            return op == IFNE ? flag :
                new ILFunction.Value(Type.BOOLEAN_TYPE, "(!(" + flag.render() + "))");
        }
        final ILFunction.Expression right = pair ? convert(pop(), Type.INT_TYPE) : new ILFunction.Value(Type.INT_TYPE, "0");
        final ILFunction.Expression left = convert(pop(), Type.INT_TYPE);
        final String comparison = new String[] {"==", "!=", "<", ">=", ">", "<="}[op - (pair ? IF_ICMPEQ : IFEQ)];
        return new ILFunction.Binary(Type.BOOLEAN_TYPE, left, comparison, right);
    }

    private void load(final VarInsnNode instruction) {
        final Type type = StackFrames.localType(frames[method.instructions.indexOf(instruction)], instruction.var);
        if (loadOpcode(type) != instruction.getOpcode()) throw unsupported("local type");
        // On ALOAD the analyzer's incoming descriptor determines the exact
        // reference view. Cast from the Object carrier only at the actual load,
        // never on an untaken edge or at a store.
        if (bindings.containsKey(instruction.var)) {
            stack.push(bindings.get(instruction.var));
            return;
        }
        if (localNames.accesses.containsKey(instruction)) {
            // The declared type already satisfies every verified use.
            stack.push(named(localNames.accesses.get(instruction)));
            return;
        }
        final ILFunction.Expression variable = local(instruction.var, type);
        // An anonymous class cannot be named: view a stored instance as its
        // supertype. Any use of its own members then fails to convert.
        final CapturedLocalType declared = type.getSort() == Type.OBJECT ? names.capture(type.getInternalName()) : null;
        stack.push(convert(variable, declared != null && declared.anonymous && !type.equals(variable.type()) ?
            Type.getObjectType(declared.sourceBase) : type));
    }

    private void store(final VarInsnNode instruction) {
        final ILFunction.Expression value = pop();
        final int opcode = instruction.getOpcode() - (ISTORE - ILOAD);
        final LocalNames.Variable source = localNames.accesses.get(instruction);
        final ILFunction.Expression local = source != null ? named(source) :
            local(instruction.var, opcode == ALOAD ? value.type() : opcodeType(opcode));
        if ("this".equals(local.render())) throw unsupported("assignment to this");
        spillStack();
        // The variable gives a lambda its type.
        if (source != null && value instanceof ILFunction.Lambda && value.type().equals(local.type())) {
            final ILFunction.Lambda created = (ILFunction.Lambda) value;
            block.statements.add(new ILFunction.Assignment(local, new ILFunction.Value(local.type(),
                generics.variables.containsKey(source) && created.reference != null ?
                    created.reference : created.lambda)));
            return;
        }
        block.statements.add(new ILFunction.Assignment(local, source != null &&
            StackType.of(local.type()) == StackType.OBJ && names.widens(value.type(), local.type()) ?
            value : convert(value, local.type())));
    }

    /** The variable last stored in the slot before the resource region. */
    private ILFunction.Expression resourceValue(final BlockBuilder graph, final int start, final int slot,
                                                final Type type) {
        for (int i = start - 1; i >= 0; i--) {
            final AbstractInsnNode instruction = graph.code.get(i);
            if (instruction.getOpcode() == ASTORE && ((VarInsnNode) instruction).var == slot) {
                final LocalNames.Variable source = localNames.accesses.get(instruction);
                if (source == null) break;
                final ILFunction.Expression variable = named(source);
                return names.widens(variable.type(), type) ? variable : convert(variable, type);
            }
        }
        return convert(local(slot, type), type);
    }

    private ILFunction.Expression named(final LocalNames.Variable source) {
        ILFunction.Expression variable = variables.get(source);
        if (variable == null) {
            variable = new ILFunction.Value(source.type, freshName(source.name));
            variables.put(source, variable);
            declare(variable, initialValue(source.type));
            final GenericLocals.Generic generic = generics.variables.get(source);
            if (generic != null) {
                final ILFunction.Declaration raw =
                    (ILFunction.Declaration) function.locals.remove(function.locals.size() - 1);
                final ILFunction.Declaration typed =
                    new ILFunction.Declaration(generic.sourceType(names), variable, raw.initial);
                typed.placeholder = true;
                function.locals.add(typed);
            }
        }
        return variable;
    }

    private void declare(final ILFunction.Expression variable, final ILFunction.Expression initial) {
        final ILFunction.Declaration declaration =
            new ILFunction.Declaration(names.javaType(variable.type()), variable, initial);
        declaration.placeholder = true;
        function.locals.add(declaration);
    }

    private void increment(final IincInsnNode instruction) {
        final LocalNames.Variable source = localNames.accesses.get(instruction);
        final ILFunction.Expression local = source != null ? named(source) : local(instruction.var, Type.INT_TYPE);
        spillStack();
        block.statements.add(new ILFunction.Assignment(local, convert(new ILFunction.Binary(Type.INT_TYPE,
            convert(local, Type.INT_TYPE), "+",
            new ILFunction.Value(Type.INT_TYPE, Integer.toString(instruction.incr))), local.type())));
    }

    private Type opcodeType(final int opcode) {
        switch (opcode) {
            case ILOAD: return Type.INT_TYPE;
            case LLOAD: return Type.LONG_TYPE;
            case FLOAD: return Type.FLOAT_TYPE;
            case DLOAD: return Type.DOUBLE_TYPE;
            default: throw unsupported("local opcode " + opcode);
        }
    }

    private static String localKey(final int slot, final StackType category) {
        return "v" + slot + "_" + category.name().toLowerCase(java.util.Locale.ROOT);
    }

    private static Type carrierType(final Type type) {
        if (StackType.of(type) == StackType.OBJ) return Type.getObjectType("java/lang/Object");
        if (StackType.of(type) == StackType.I4) return Type.INT_TYPE;
        return type;
    }

    private ILFunction.Expression local(final int slot, final Type type) {
        final String key = localKey(slot, StackType.of(type));
        final ILFunction.Expression existing = locals.get(key);
        if (existing != null) return existing;
        final Type carrier = carrierType(type);
        final ILFunction.Expression variable = new ILFunction.Value(carrier, freshName(key));
        locals.put(key, variable);
        declare(variable, initialValue(carrier));
        return variable;
    }

    private ILFunction.Expression initialValue(final Type type) {
        final String initial;
        switch (type.getSort()) {
            case Type.BOOLEAN: initial = "false"; break;
            case Type.BYTE: case Type.CHAR: case Type.SHORT: case Type.INT: initial = "0"; break;
            case Type.LONG: initial = "0L"; break;
            case Type.FLOAT: initial = "0f"; break;
            case Type.DOUBLE: initial = "0d"; break;
            case Type.ARRAY: case Type.OBJECT: initial = "null"; break;
            default: throw unsupported("local type " + type);
        }
        return new ILFunction.Value(type, initial);
    }

    private void initializeEntryStacks(final java.util.List<java.util.List<Type>> entries) {
        entryStacks = new java.util.ArrayList<>();
        for (int b = 0; b < entries.size(); b++) {
            final java.util.List<ILFunction.Expression> values = new java.util.ArrayList<>();
            for (final Type type : entries.get(b)) {
                final ILFunction.Expression variable = new ILFunction.Value(type, freshName("s" + b + "_" + values.size()));
                declare(variable, initialValue(type));
                values.add(variable);
            }
            entryStacks.add(values);
        }
    }

    private void transferStack() {
        if (block.switchValue != null) {
            if (!stack.isEmpty()) {
                spillStack();
                block.switchValue = temporary(block.switchValue);
            }
            for (final int target : block.successors(function.blocks.size())) copyStack(target);
            stack.clear();
            return;
        }
        if (block.taken < 0) {
            if (!stack.isEmpty()) throw unsupported("nonempty stack at return");
            return;
        }
        // Snapshot all carried values before evaluating the branch or overwriting any
        // destination slot (including loop backedges). Copies cannot affect user state.
        if (!stack.isEmpty()) {
            spillStack();
            if (block.condition != null) block.condition = temporary(block.condition);
        }
        copyStack(block.taken);
        if (block.notTaken >= 0 && block.notTaken != block.taken) copyStack(block.notTaken);
        stack.clear();
    }

    private void copyStack(final int target) {
        final java.util.List<ILFunction.Expression> destination = entryStacks.get(target);
        if (destination.size() != stack.size()) throw unsupported("inconsistent stack heights");
        final java.util.Iterator<ILFunction.Expression> values = stack.descendingIterator();
        for (final ILFunction.Expression variable : destination) {
            final ILFunction.Expression value = values.next();
            if (value.stackType() != variable.stackType()) throw unsupported("inconsistent stack types");
            // Only descriptor-compatible references or widening to Object are accepted
            // here; a speculative cast on the non-taken edge must never throw.
            if (variable.stackType() == StackType.OBJ && !variable.type().equals(value.type()) &&
                !Type.getObjectType("java/lang/Object").equals(variable.type()) &&
                !"null".equals(value.render()))
                throw unsupported("reference stack join requires hierarchy resolution");
            block.statements.add(new ILFunction.Assignment(variable, convert(value, variable.type())));
        }
    }

    // Before statements with effects or local writes, evaluate older pending stack values
    // bottom-to-top. This preserves JVM evaluation order and snapshots mutable locals.
    private void spillStack() { spillStack(false); }

    // Stack permutations may move or duplicate an allocation token before <init>.
    // Such tokens have no Java expression yet; preserve their identity, not a local.
    // Ordinary side-effect barriers and block boundaries must still reject them.
    private void spillStack(final boolean permutation) {
        final java.util.List<ILFunction.Expression> saved = new java.util.ArrayList<>();
        boolean pendingAllocation = false;
        while (!stack.isEmpty()) {
            final ILFunction.Expression value = stack.removeLast();
            if (permutation && value instanceof ILFunction.Uninitialized) {
                pendingAllocation = true;
                saved.add(value);
                continue;
            }
            final String source = value.render();
            // Don't move a potentially effectful argument before an allocation:
            // NEW can trigger class initialization. The ECJ permutation only
            // moves stack values already snapshotted below the token.
            if (pendingAllocation && !source.matches("this|null|[tp][0-9]+|v[0-9]+_[a-z0-9]+"))
                throw unsupported("effectful stack permutation across uninitialized object");
            // An anonymous class has no denotable type for a temporary.
            // Its immutable receiver does not require a snapshot.
            final CapturedLocalType captured = names.capture(owner);
            saved.add("null".equals(source) || "this".equals(source) && captured != null && captured.anonymous ?
                value : temporary(value));
        }
        for (final ILFunction.Expression expression : saved) stack.push(expression);
    }

    private ILFunction.Expression temporary(final ILFunction.Expression expression) {
        final ILFunction.Expression variable = new ILFunction.Value(expression.type(), freshName("t" + temporary++));
        block.statements.add(new ILFunction.Declaration(names.javaType(variable.type()), variable, expression));
        return variable;
    }

    /** Stack-manipulation opcodes name JVM slots rather than expression count.
     * Spill first so duplicated expressions are evaluated exactly once in bytecode order.
     */
    private java.util.List<ILFunction.Expression> popSlots(int slots) {
        final java.util.List<ILFunction.Expression> values = new java.util.ArrayList<>();
        while (slots > 0) {
            final ILFunction.Expression value = pop();
            values.add(value);
            slots -= value.type().getSize();
        }
        if (slots != 0) throw unsupported("invalid stack permutation category");
        return values;
    }

    private void pushGroup(final java.util.List<ILFunction.Expression> values) {
        for (int i = values.size() - 1; i >= 0; i--) stack.push(values.get(i));
    }

    private void duplicate(final int slots, final int below) {
        if (slots == 1 && below == 0 && stack.peek() instanceof ILFunction.Uninitialized) {
            stack.push(stack.peek());
            return;
        }
        spillStack(true);
        final java.util.List<ILFunction.Expression> top = popSlots(slots), middle = popSlots(below);
        pushGroup(top);
        pushGroup(middle);
        pushGroup(top);
    }

    private void swap() {
        spillStack(true);
        final java.util.List<ILFunction.Expression> top = popSlots(1), below = popSlots(1);
        pushGroup(top);
        pushGroup(below);
    }

    /**
     * Recover literal array initialization as one expression. This keeps
     * an array used as a constructor argument inside the allocation expression.
     * Only increasing, in-bounds constant stores to the fresh array are folded.
     * Reference constants are limited to known assignment-compatible types.
     */
    private int tryImportArrayInitializer(final BlockBuilder graph, final int index, final int end) {
        final AbstractInsnNode instruction = graph.code.get(index);
        final boolean ints = instruction.getOpcode() == NEWARRAY && ((IntInsnNode) instruction).operand == T_INT;
        final boolean strings = instruction.getOpcode() == ANEWARRAY &&
            ("java/lang/String".equals(((TypeInsnNode) instruction).desc) ||
             "java/lang/Object".equals(((TypeInsnNode) instruction).desc));
        if ((!ints && !strings) || index == 0 || stack.isEmpty()) return index;
        final Integer length = intConstant(graph.code.get(index - 1));
        if (length == null || length <= 0 || length > 1024 ||
            !Integer.toString(length).equals(stack.peek().render())) return index;

        final String[] values = new String[length];
        java.util.Arrays.fill(values, ints ? "0" : "null");
        int cursor = index + 1, previous = -1;
        while (cursor + 3 < end && graph.code.get(cursor).getOpcode() == DUP &&
               graph.code.get(cursor + 3).getOpcode() == (ints ? IASTORE : AASTORE)) {
            final Integer offset = intConstant(graph.code.get(cursor + 1));
            if (offset == null || offset <= previous || offset >= length) break;
            final AbstractInsnNode value = graph.code.get(cursor + 2);
            if (ints) {
                final Integer constant = intConstant(value);
                if (constant == null) break;
                values[offset] = constant.toString();
            }
            else if (value.getOpcode() == ACONST_NULL) values[offset] = "null";
            else if (value instanceof LdcInsnNode && ((LdcInsnNode) value).cst instanceof String)
                values[offset] = quote((String) ((LdcInsnNode) value).cst);
            else break;
            previous = offset;
            cursor += 4;
        }
        if (cursor == index + 1) return index;
        pop();
        final Type arrayType = ints ? Type.getType("[I") :
            Type.getType("[L" + ((TypeInsnNode) instruction).desc + ";");
        stack.push(new ILFunction.Value(arrayType,
            "new " + names.javaType(arrayType) + " {" + String.join(", ", values) + "}"));
        return cursor - 1;
    }

    private static Integer intConstant(final AbstractInsnNode instruction) {
        final int opcode = instruction.getOpcode();
        if (opcode >= ICONST_M1 && opcode <= ICONST_5) return opcode - ICONST_0;
        if (opcode == BIPUSH || opcode == SIPUSH) return ((IntInsnNode) instruction).operand;
        if (opcode == LDC && ((LdcInsnNode) instruction).cst instanceof Integer)
            return (Integer) ((LdcInsnNode) instruction).cst;
        return null;
    }

    private void newPrimitiveArray(final int operand) {
        final Type element;
        switch (operand) {
            case T_BOOLEAN: element = Type.BOOLEAN_TYPE; break;
            case T_BYTE: element = Type.BYTE_TYPE; break;
            case T_CHAR: element = Type.CHAR_TYPE; break;
            case T_SHORT: element = Type.SHORT_TYPE; break;
            case T_INT: element = Type.INT_TYPE; break;
            case T_LONG: element = Type.LONG_TYPE; break;
            case T_FLOAT: element = Type.FLOAT_TYPE; break;
            case T_DOUBLE: element = Type.DOUBLE_TYPE; break;
            default: throw unsupported("primitive array type");
        }
        newArray(element);
    }

    private void newArray(final Type element) {
        final Type type = Type.getType("[" + element.getDescriptor());
        allocateArray(type, 1);
    }

    private void multiArray(final MultiANewArrayInsnNode instruction) {
        allocateArray(Type.getType(instruction.desc), instruction.dims);
    }

    private void allocateArray(final Type type, final int dimensions) {
        if (dimensions < 1 || dimensions > type.getDimensions()) throw unsupported("array dimensions");
        final ILFunction.Expression[] sizes = new ILFunction.Expression[dimensions];
        for (int i = dimensions - 1; i >= 0; i--) sizes[i] = convert(pop(), Type.INT_TYPE);
        final StringBuilder source = new StringBuilder("new ").append(names.javaType(type.getElementType()));
        for (final ILFunction.Expression size : sizes) source.append('[').append(size.render()).append(']');
        for (int i = dimensions; i < type.getDimensions(); i++) source.append("[]");
        stack.push(new ILFunction.Value(type, source.toString()));
    }

    private void arrayAccess(final int load, final boolean write) {
        final ILFunction.Expression value = write ? pop() : null;
        final ILFunction.Expression index = convert(pop(), Type.INT_TYPE);
        ILFunction.Expression array = pop();
        if (array.type().getSort() != Type.ARRAY) throw unsupported("array operand type");
        Type element = Type.getType(array.type().getDescriptor().substring(1));
        final boolean compatible;
        switch (load) {
            case IALOAD: compatible = Type.INT_TYPE.equals(element); break;
            case LALOAD: compatible = Type.LONG_TYPE.equals(element); break;
            case FALOAD: compatible = Type.FLOAT_TYPE.equals(element); break;
            case DALOAD: compatible = Type.DOUBLE_TYPE.equals(element); break;
            case BALOAD: compatible = Type.BYTE_TYPE.equals(element) || Type.BOOLEAN_TYPE.equals(element); break;
            case CALOAD: compatible = Type.CHAR_TYPE.equals(element); break;
            case SALOAD: compatible = Type.SHORT_TYPE.equals(element); break;
            case AALOAD: compatible = StackType.of(element) == StackType.OBJ; break;
            default: throw unsupported("array opcode");
        }
        if (!compatible) throw unsupported("array element type");
        if (write && load == AALOAD) {
            // aastore checks the runtime component type and throws ArrayStoreException;
            // narrowing the RHS with a source-level cast would change that exception.
            array = convert(array, Type.getType("[Ljava/lang/Object;"));
            element = Type.getObjectType("java/lang/Object");
        }
        final ILFunction.Expression elementAccess = new ILFunction.Value(element,
            "(" + array.render() + ")[" + index.render() + "]");
        if (write) {
            spillStack();
            block.statements.add(new ILFunction.Assignment(elementAccess, convert(value, element)));
        }
        else stack.push(elementAccess);
    }

    private void compare(final int opcode) {
        final Type type = opcode == LCMP ? Type.LONG_TYPE :
            opcode == FCMPL || opcode == FCMPG ? Type.FLOAT_TYPE : Type.DOUBLE_TYPE;
        final ILFunction.Expression right = convert(pop(), type), left = convert(pop(), type);
        if (rebuildingSwitch) {
            stack.push(new Compared(left, right, opcode == LCMP ? 0 : opcode == FCMPG || opcode == DCMPG ? 1 : -1));
            return;
        }
        spillStack();
        final ILFunction.Expression a = temporary(left), b = temporary(right);
        // JVM fcmp/dcmp use different NaN directions, and treat signed zeros as equal.
        // Float.compare/Double.compare would not have the same ordering.
        final boolean greaterOnNaN = opcode == FCMPG || opcode == DCMPG;
        final String x = a.render(), y = b.render();
        final String expression = greaterOnNaN ?
            "(" + x + " < " + y + " ? -1 : " + x + " == " + y + " ? 0 : 1)" :
            "(" + x + " > " + y + " ? 1 : " + x + " == " + y + " ? 0 : -1)";
        stack.push(new ILFunction.Value(Type.INT_TYPE, expression));
    }

    private void shift(final int opcode) {
        final Type type = (opcode & 1) == 0 ? Type.INT_TYPE : Type.LONG_TYPE;
        final ILFunction.Expression distance = convert(pop(), Type.INT_TYPE), value = convert(pop(), type);
        final String operator = new String[] {"<<", ">>", ">>>"}[(opcode - ISHL) / 2];
        stack.push(new ILFunction.Binary(type, value, operator, distance));
    }

    /** The compiler checks a qualified enclosing instance before evaluating
     * the visible arguments. Fold only the complete check on the pending
     * allocation's first argument; the marker cannot escape as a value. */
    private static final class CheckedEnclosing implements ILFunction.Expression {
        final ILFunction.Expression value;
        CheckedEnclosing(final ILFunction.Expression value) { this.value = value; }
        public Type type() { return value.type(); }
        public String render() { throw new UnsupportedOperationException("Modern engine: enclosing check escaped allocation"); }
    }

    /** The enclosing instance of a nested anonymous class. Only a capture
     * field read may consume it, because source code cannot name it. */
    private static final class AnonymousEnclosing implements ILFunction.Expression {
        final CapturedLocalType declaration;
        AnonymousEnclosing(final CapturedLocalType declaration) { this.declaration = declaration; }
        public Type type() { return Type.getObjectType(declaration.type.name); }
        public String render() {
            throw new UnsupportedOperationException("Modern engine: unsupported local capture " +
                "anonymous enclosing instance reference: " + declaration.type.name);
        }
    }

    private boolean tryEnclosingNullCheck(final BlockBuilder graph, final int index, final int end) {
        if (index + 2 >= end || graph.code.get(index).getOpcode() != DUP ||
            !(graph.code.get(index + 1) instanceof MethodInsnNode) || graph.code.get(index + 2).getOpcode() != POP ||
            stack.size() < 2) return false;
        final java.util.Iterator<ILFunction.Expression> values = stack.iterator();
        final ILFunction.Expression outer = values.next(), allocation = values.next();
        if (!(allocation instanceof ILFunction.Uninitialized)) return false;
        final EnclosingInstance member = names.enclosingInstance(allocation.type().getInternalName());
        if (member == null || !Type.getObjectType(member.outer).equals(outer.type())) return false;
        final MethodInsnNode check = (MethodInsnNode) graph.code.get(index + 1);
        if (check.itf || !((check.getOpcode() == INVOKESTATIC && "java/util/Objects".equals(check.owner) &&
            "requireNonNull".equals(check.name) && "(Ljava/lang/Object;)Ljava/lang/Object;".equals(check.desc)) ||
            (check.getOpcode() == INVOKEVIRTUAL && "java/lang/Object".equals(check.owner) &&
            "getClass".equals(check.name) && "()Ljava/lang/Class;".equals(check.desc)))) return false;
        stack.pop();
        stack.push(new CheckedEnclosing(outer));
        return true;
    }

    private void field(final FieldInsnNode instruction) {
        final CapturedLocalType capture = names.capture(instruction.owner);
        final Integer parameter = capture == null ? null : capture.capture(instruction.name, instruction.desc);
        if (parameter != null) {
            if (instruction.getOpcode() != GETFIELD) throw unsupported("capture field access");
            // javac before 25 reads an outer capture through the enclosing
            // anonymous instance instead of copying it into the nested class.
            final ILFunction.Expression top = stack.peek();
            if (top instanceof AnonymousEnclosing && ((AnonymousEnclosing) top).declaration == capture) pop();
            else if (!owner.equals(instruction.owner) || !"this".equals(receiver(instruction.owner)))
                throw unsupported("capture field access");
            stack.push(capture.unnameableOrigin(parameter) ? new AnonymousEnclosing(capture.parentCapture) :
                new ILFunction.Value(Type.getType(instruction.desc), capture.sourceReference(parameter)));
            return;
        }
        final EnclosingInstance member = names.enclosingInstance(instruction.owner);
        if (member != null && member.matches(instruction)) {
            if (instruction.getOpcode() != GETFIELD) throw unsupported("enclosing field write");
            final String target = receiver(instruction.owner);
            stack.push(new ILFunction.Value(Type.getType(instruction.desc), "this".equals(target) ?
                member.outerSimpleName + ".this" : member.read(target)));
            return;
        }
        JavaSourceEmitter.identifier(instruction.name);
        final Type type = Type.getType(instruction.desc);
        final int opcode = instruction.getOpcode();
        final boolean write = opcode == PUTFIELD || opcode == PUTSTATIC;
        final ILFunction.Expression value = write ? convert(pop(), type) : null;
        String target = opcode == GETSTATIC || opcode == PUTSTATIC ?
            names.staticFieldOwner(instruction) : receiver(instruction.owner);
        final boolean finalInstance = (opcode == GETFIELD || opcode == PUTFIELD) &&
            names.finalInstanceField(instruction.owner, instruction.name, instruction.desc);
        if (finalInstance && write &&
            (!function.constructor || !owner.equals(instruction.owner) || !"this".equals(target)))
            throw unsupported("final instance field write " + instruction.name);
        // JVM bytecode may read a blank final's default value via an aliased
        // receiver. A cast of this preserves that behavior without imposing
        // Java's simple-this definite-assignment rule on the read.
        if (finalInstance && !write && function.constructor && "this".equals(target))
            target = "((" + names.javaType(Type.getObjectType(owner)) + ") this)";
        final ILFunction.Expression field = opcode == PUTSTATIC && owner.equals(instruction.owner) &&
            "<clinit>".equals(method.name) && names.blankStaticFinal(owner, instruction.name) ?
            new ILFunction.Value(type, instruction.name) : new ILFunction.Field(type, target, instruction.name);
        if (write) {
            spillStack();
            final String variable = owner.equals(instruction.owner) ? variableFields.get(instruction.name) : null;
            // The value only has the erasure of the field's type here.
            final ILFunction.Expression stored = variable == null || "null".equals(value.render()) ||
                variable.equals(declaredParameters.get(value.render())) ? value :
                new ILFunction.Value(type, "((" + variable + ") (java.lang.Object) " + value.render() + ")");
            block.statements.add(new ILFunction.Assignment(field, stored, finalInstance ? instruction.name : null));
        }
        else if (names.genericField(instruction.owner, instruction.name, instruction.desc))
            stack.push(erasedView(field, type));
        else stack.push(field);
    }

    private ILFunction.Expression erasedView(final ILFunction.Expression expression, final Type descriptor) {
        return new ILFunction.Value(descriptor, "((" + names.javaType(descriptor) + ") " + expression.render() + ")");
    }

    private void construct(final MethodInsnNode instruction) {
        if (!"<init>".equals(instruction.name)) {
            throw unsupported("nonvirtual dispatch");
        }
        Type[] parameters = Type.getArgumentTypes(instruction.desc);
        final String accessed = names.constructorAccessor(instruction.owner, instruction.desc);
        if (accessed != null) {
            if (!"null".equals(pop().render())) throw unsupported("constructor accessor tag");
            parameters = Type.getArgumentTypes(accessed);
        }
        final ILFunction.Expression[] arguments = new ILFunction.Expression[parameters.length];
        for (int i = parameters.length - 1; i >= 0; i--) {
            arguments[i] = convert(pop(), parameters[i]);
            if (names.genericRecordArgument(instruction.owner, instruction.desc, i))
                arguments[i] = erasedView(arguments[i], parameters[i]);
        }
        final ILFunction.Expression instance = pop();
        if (!(instance instanceof ILFunction.Uninitialized) ||
            !Type.getObjectType(instruction.owner).equals(instance.type()))
            throw unsupported("constructor receiver");
        final EnclosingInstance member = names.enclosingInstance(instruction.owner);
        final ILFunction.Expression result;
        final CapturedLocalType capture = names.capture(instruction.owner);
        if (capture != null) {
            if (!capture.owns(owner, method) || !capture.constructor(instruction.desc))
                throw unsupported("capture allocation outside enclosing method");
            // Captured arguments were verified as pure, unmodified parameter
            // loads at every allocation in the lexical enclosing method.
            if (capture.anonymous) {
                for (int i = 0; i < arguments.length; i++) {
                    final String copy = capture.localCopy(instruction.desc, i);
                    if (copy == null) continue;
                    // Pending expressions cannot assign a local, so copying it
                    // ahead of their evaluation reads the same value.
                    block.statements.add(new ILFunction.Declaration("final " + names.javaType(parameters[i]),
                        new ILFunction.Value(parameters[i], copy), convert(arguments[i], parameters[i])));
                }
                result = new ILFunction.Value(instance.type(),
                    "new " + names.anonymousBase(capture) + "(" + java.util.Arrays.stream(arguments,
                        capture.leadingArguments(), arguments.length - capture.trailingArguments())
                        .map(ILFunction.Expression::render).collect(java.util.stream.Collectors.joining(", ")) +
                    ") " + names.anonymousBody(instruction.owner));
            }
            else result = new ILFunction.NewObject(names.javaType(instance.type()), instance.type(),
                java.util.Arrays.asList(arguments).subList(capture.leadingArguments(),
                    arguments.length - capture.trailingArguments()));
        }
        else if (member != null) {
            if (!member.constructor(instruction.desc) || arguments.length == 0)
                throw unsupported("unverified member constructor");
            final ILFunction.Expression outer = arguments[0];
            final ILFunction.Expression qualifier;
            if (outer instanceof CheckedEnclosing) qualifier = ((CheckedEnclosing) outer).value;
            else if ("this".equals(outer.render()) || outer.render().equals(member.outerSimpleName + ".this"))
                qualifier = outer;
            else throw unsupported("unchecked enclosing instance");
            result = new ILFunction.NewObject(member.simpleName, instance.type(),
                java.util.Arrays.asList(arguments).subList(1, arguments.length), qualifier);
        }
        else result = new ILFunction.NewObject(names.constructionType(instance.type()), instance.type(), java.util.Arrays.asList(arguments));
        if (stack.peek() == instance) {
            stack.pop();
            if (stack.contains(instance)) throw unsupported("multiple constructor aliases");
            stack.push(result);
        }
        else {
            if (stack.contains(instance)) throw unsupported("nonadjacent constructor alias");
            spillStack();
            block.statements.add(new ILFunction.ExpressionStatement(result));
        }
    }

    private void lambda(final InvokeDynamicInsnNode instruction) {
        final java.util.Set<String> scope = new java.util.HashSet<>(parameterNames);
        for (final LocalNames.Variable variable : localNames.accesses.values()) scope.add(variable.name);
        final LambdaLowering lowering = new LambdaLowering(names, owner, scope);
        final org.objectweb.asm.Handle handle = LambdaLowering.implementation(instruction);
        final Type[] parameters = Type.getArgumentTypes(instruction.desc);
        final ILFunction.Expression[] captures = new ILFunction.Expression[parameters.length];
        for (int i = parameters.length - 1; i >= 0; i--) captures[i] = convert(pop(), parameters[i]);
        // "this" and parameters which are never written may be captured directly.
        if (!java.util.Arrays.stream(captures).allMatch(this::unchanging) ||
            LambdaLowering.instanceHandle(handle) && captures.length != 0 && !"this".equals(captures[0].render())) {
            spillStack();
            for (int i = 0; i < captures.length; i++) captures[i] = temporary(captures[i]);
            // A bound implementation receiver is required non-null when the
            // call site creates the function, not when it is later invoked.
            if (LambdaLowering.instanceHandle(handle)) {
                if (captures[0].stackType() != StackType.OBJ) throw unsupported("lambda receiver");
                final ILFunction.Expression receiver = captures[0];
                captures[0] = temporary(new ILFunction.Value(receiver.type(),
                    "java.util.Objects.requireNonNull(" + receiver.render() + ")"));
            }
        }
        stack.push(lowering.lower(instruction, captures));
    }

    private boolean unchanging(final ILFunction.Expression expression) {
        for (final Map.Entry<String, ILFunction.Expression> parameter : directParameters.entrySet())
            if (parameter.getValue() == expression)
                return !written(method, Integer.parseInt(parameter.getKey().substring(1,
                    parameter.getKey().indexOf('_'))));
        return "this".equals(expression.render());
    }

    private void patternSwitch(final InvokeDynamicInsnNode instruction) {
        final Type selectorType = PatternSwitchLowering.selectorType(instruction, names);
        final ILFunction.Expression restart = convert(pop(), Type.INT_TYPE);
        final boolean primitive = StackType.of(selectorType) != StackType.OBJ;
        final ILFunction.Expression typed = convert(pop(), selectorType);
        final ILFunction.Expression selector = primitive ? typed : convert(typed, Type.getObjectType("java/lang/Object"));
        spillStack();
        final ILFunction.Expression value = temporary(selector);
        final ILFunction.Expression index = temporary(new ILFunction.Value(Type.INT_TYPE,
            "java.util.Objects.checkIndex(" + restart.render() + ", " + (instruction.bsmArgs.length + 1) + ")"));
        stack.push(primitive ? PatternSwitchLowering.restartedAt(instruction, index.render()) :
            PatternSwitchLowering.lower(instruction, names, value.render(), index.render()));
    }

    private void stringConcat(final InvokeDynamicInsnNode instruction) {
        final org.objectweb.asm.Handle bootstrap = instruction.bsm;
        if (bootstrap.getTag() != H_INVOKESTATIC || !"java/lang/invoke/StringConcatFactory".equals(bootstrap.getOwner()) ||
            !Type.getObjectType("java/lang/String").equals(Type.getReturnType(instruction.desc)))
            throw unsupported("invokedynamic bootstrap " + bootstrap.getOwner());
        final Type[] parameters = Type.getArgumentTypes(instruction.desc);
        final ILFunction.Expression[] arguments = new ILFunction.Expression[parameters.length];
        for (int i = parameters.length - 1; i >= 0; i--) arguments[i] = convert(pop(), parameters[i]);
        if ("makeConcat".equals(bootstrap.getName()) && instruction.bsmArgs.length == 0) {
            final StringBuilder markers = new StringBuilder();
            for (int i = 0; i < arguments.length; i++) markers.append((char) 1);
            concatenate(parameters, arguments, markers.toString(), instruction.bsmArgs, 0);
        }
        else if ("makeConcatWithConstants".equals(bootstrap.getName()) && instruction.bsmArgs.length > 0 &&
                 instruction.bsmArgs[0] instanceof String)
            concatenate(parameters, arguments, (String) instruction.bsmArgs[0], instruction.bsmArgs, 1);
        else throw unsupported("string concatenation bootstrap " + bootstrap.getName());
    }

    /** The recipe's {@code \1} takes the next argument and {@code \2} the next constant. */
    private void concatenate(final Type[] parameters, final ILFunction.Expression[] arguments, final String recipe,
                             final Object[] constants, final int firstConstant) {
        // JVM evaluates every argument before the bootstrap's string conversion. Snapshot
        // them in source order so an object's toString cannot move before another argument.
        // Inside an allocation expression a statement would move evaluation before NEW.
        // Inline only when every nonfinal operand has a side-effect-free conversion.
        // Strings and primitives convert without effects, so such operands stay in place.
        final boolean inert = java.util.Arrays.stream(parameters).allMatch(p -> StackType.of(p) != StackType.OBJ ||
            Type.getObjectType("java/lang/String").equals(p));
        final boolean pendingAllocation = stack.stream().anyMatch(v -> v instanceof ILFunction.Uninitialized);
        if (pendingAllocation) {
            for (int i = 0; i + 1 < parameters.length; i++) {
                final Type parameter = parameters[i];
                if (StackType.of(parameter) == StackType.OBJ &&
                    !Type.getObjectType("java/lang/String").equals(parameter))
                    throw unsupported("effectful concatenation inside allocation");
            }
        }
        else if (!inert) {
            spillStack();
            for (int i = 0; i < arguments.length; i++) arguments[i] = temporary(arguments[i]);
        }
        int constantIndex = firstConstant;

        final java.util.List<String> parts = new java.util.ArrayList<>();
        // Which of the parts are already strings.
        final java.util.List<Boolean> strings = new java.util.ArrayList<>();
        final StringBuilder literal = new StringBuilder();
        int argumentIndex = 0;
        for (int i = 0; i < recipe.length(); i++) {
            final char c = recipe.charAt(i);
            if (c != 1 && c != 2) {
                literal.append(c);
                continue;
            }
            appendConcatLiteral(parts, strings, literal);
            if (c == 1) {
                if (argumentIndex >= arguments.length) throw unsupported("invalid concat recipe");
                final ILFunction.Expression argument = arguments[argumentIndex++];
                final ILFunction.Expression operand = argumentIndex == arguments.length ? trailing(argument) : argument;
                parts.add(Precedence.operand(operand.render()));
                strings.add(Type.getObjectType("java/lang/String").equals(operand.type()));
            }
            else {
                if (constantIndex >= constants.length) throw unsupported("invalid concat constant");
                final Object value = constants[constantIndex++];
                if (!(value instanceof String || value instanceof Integer || value instanceof Long ||
                    value instanceof Float || value instanceof Double)) throw unsupported("concat constant " + value);
                literal.append(value.toString());
            }
        }
        if (argumentIndex != arguments.length || constantIndex != constants.length)
            throw unsupported("concat recipe arity");
        appendConcatLiteral(parts, strings, literal);
        if (parts.size() < 2 || !strings.get(0) && !strings.get(1)) parts.add(0, "\"\"");
        stack.push(new ILFunction.Value(Type.getObjectType("java/lang/String"),
            "(" + String.join(" + ", parts) + ")"));
    }

    private static void appendConcatLiteral(final java.util.List<String> parts, final java.util.List<Boolean> strings,
                                            final StringBuilder literal) {
        if (literal.length() != 0) {
            parts.add(quote(literal.toString()));
            strings.add(true);
            literal.setLength(0);
        }
    }

    private void recordAccessor(final MethodInsnNode instruction) {
        final Type result = Type.getReturnType(instruction.desc);
        final ILFunction.Expression receiver = convert(pop(), Type.getObjectType(instruction.owner));
        // Catch only the original invocation, not the receiver evaluation or
        // earlier pending operand-stack values.
        spillStack();
        final ILFunction.Expression target = temporary(receiver);
        final ILFunction.Expression value = new ILFunction.Value(result, freshName("t" + temporary++));
        block.statements.add(new ILFunction.Declaration(names.javaType(result), value, initialValue(result)));
        final ILFunction.Call call = new ILFunction.Call(result, target.render(),
            names.methodName(instruction.owner, instruction.name, instruction.desc), java.util.Collections.emptyList());
        final ILFunction.Expression exception = new ILFunction.Value(Type.getObjectType("java/lang/Throwable"), freshName("t" + temporary++));
        final ILFunction.Expression wrapped = new ILFunction.Value(Type.getObjectType("java/lang/MatchException"),
            "new java.lang.MatchException(" + exception.render() + ".toString(), " + exception.render() + ")");
        block.statements.add(new ILFunction.TryCatch(
            java.util.Collections.singletonList(new ILFunction.Assignment(value, call)),
            java.util.Collections.singletonList(new ILFunction.Throw(wrapped)), exception, "java.lang.Throwable"));
        stack.push(value);
    }

    private void invoke(final MethodInsnNode original) {
        final CompilerHelper.Concatenation desugared = names.concatenationHelper(original);
        if (desugared != null) {
            final Type[] parameters = Type.getArgumentTypes(original.desc);
            final ILFunction.Expression[] arguments = new ILFunction.Expression[parameters.length];
            for (int i = parameters.length - 1; i >= 0; i--) arguments[i] = convert(pop(), parameters[i]);
            concatenate(parameters, arguments, desugared.recipe, desugared.constants, 0);
            return;
        }
        final MethodInsnNode forwarded = names.forwarded(original);
        final MethodInsnNode instruction = forwarded == null ? original : forwarded;
        final EnclosingInstance member = names.enclosingInstance(instruction.owner);
        if (member != null && member.accessor(instruction.name, instruction.desc)) {
            if (instruction.getOpcode() != INVOKESTATIC || instruction.itf) throw unsupported("enclosing accessor dispatch");
            final String target = receiver(instruction.owner);
            stack.push(new ILFunction.Value(Type.getObjectType(member.outer),
                member.read(target)));
            return;
        }
        final FieldAccessor accessor = instruction.getOpcode() == INVOKESTATIC ?
            names.fieldAccessor(instruction.owner, instruction.name, instruction.desc) : null;
        if (accessor != null && accessor.isSetter()) {
            final ILFunction.Expression value = convert(pop(), Type.getType(accessor.field.desc));
            final String target = accessor.isStatic() ?
                names.javaType(Type.getObjectType(instruction.owner)) : receiver(instruction.owner);
            spillStack();
            block.statements.add(new ILFunction.Assignment(new ILFunction.Value(value.type(),
                target + "." + accessor.field.name), value));
            return;
        }
        if (accessor != null) {
            final String target = accessor.isStatic() ?
                names.javaType(Type.getObjectType(instruction.owner)) : receiver(instruction.owner);
            stack.push(new ILFunction.Value(Type.getType(accessor.field.desc),
                accessor.prefix + target + "." + accessor.field.name + accessor.suffix));
            return;
        }
        final String methodName = names.methodName(instruction.owner, instruction.name, instruction.desc);
        final Type[] parameters = Type.getArgumentTypes(instruction.desc);
        final ILFunction.Expression[] arguments = new ILFunction.Expression[parameters.length];
        final GenericLocals.Generic generic = generics.invocations.get(original);
        for (int i = parameters.length - 1; i >= 0; i--) {
            if (generic == null) arguments[i] = argument(pop(), instruction, parameters, i);
            else {
                final ILFunction.Expression value = pop();
                arguments[i] = !"null".equals(value.render()) && names.widens(value.type(), generic.parameters[i]) ?
                    value : convert(value, generic.parameters[i]);
            }
        }
        ILFunction.Expression object = null;
        final String target;
        final boolean bridge = names.instanceBridge(instruction.owner, instruction.name, instruction.desc);
        final boolean staticized = names.staticizedInterfaceHelper(instruction.owner, instruction.name, instruction.desc);
        final java.util.List<ILFunction.Expression> callArguments = new java.util.ArrayList<>(
            java.util.Arrays.asList(bridge ? java.util.Arrays.copyOfRange(arguments, 1, arguments.length) : arguments));
        if (staticized) {
            if (instruction.getOpcode() == INVOKESTATIC) throw unsupported("static invocation of interface receiver helper");
            callArguments.add(0, convert(pop(), Type.getObjectType(instruction.owner)));
            target = names.javaType(Type.getObjectType(instruction.owner));
        }
        else if (bridge) target = "(" + arguments[0].render() + ")";
        else if (instruction.getOpcode() == INVOKESTATIC)
            // An anonymous class cannot qualify what it inherits by its own name.
            target = owner.equals(instruction.owner) && (names.anonymous(owner) ||
                names.unqualified(owner, instruction.name, instruction.desc)) ? null :
                names.staticMethodOwner(instruction);
        else if (instruction.getOpcode() == INVOKESPECIAL) {
            if (owner.equals(instruction.owner) && names.privateMethod(owner, instruction.name, instruction.desc))
                target = receiver(instruction.owner);
            else if (superName.equals(instruction.owner) && "this".equals(pop().render()))
                target = "super";
            else throw unsupported("nonvirtual dispatch");
        }
        else {
            // The static type of getClass follows its receiver: Object would widen it.
            object = "getClass".equals(instruction.name) && "()Ljava/lang/Class;".equals(instruction.desc) &&
                "java/lang/Object".equals(instruction.owner) && !stack.isEmpty() &&
                stack.peek().type().getSort() == Type.ARRAY ? pop() :
                convert(pop(), Type.getObjectType(instruction.owner));
            target = Precedence.operand(object.render());
        }
        // Only through this are the class's type variables known to be the parameters' types.
        if (owner.equals(instruction.owner) && "this".equals(target) && !bridge && !staticized)
            variableArguments.getOrDefault(instruction.name + instruction.desc, java.util.Collections.emptyMap())
                .forEach((i, variable) -> {
                    final String argument = callArguments.get(i).render();
                    if (!"null".equals(argument) && !variable.equals(declaredParameters.get(argument)))
                        callArguments.set(i, new ILFunction.Value(parameters[i],
                            "((" + variable + ") (java.lang.Object) " + argument + ")"));
                });
        final ILFunction.Call call = new ILFunction.Call(
            generic == null ? Type.getReturnType(instruction.desc) : generic.result, target, methodName,
                                                         callArguments);
        call.receiver = object;
        final ILFunction.Expression concatenation = concatenation(instruction, call);
        if (concatenation != null) {
            stack.push(concatenation);
            return;
        }
        if (Type.VOID_TYPE.equals(call.type())) {
            spillStack();
            block.statements.add(new ILFunction.ExpressionStatement(call));
        }
        else stack.push(call);
    }

    /** An argument without a cast to the parameter type, when the name and
     * arity of the method leave only one candidate to bind. */
    private ILFunction.Expression argument(final ILFunction.Expression value, final MethodInsnNode instruction,
                                           final Type[] parameters, final int index) {
        final Type parameter = parameters[index];
        if (StackType.of(parameter) == StackType.OBJ && value.stackType() == StackType.OBJ &&
            !(value instanceof CheckedEnclosing) && !(value instanceof ILFunction.Uninitialized) &&
            !"null".equals(value.render()) && !value.render().contains("->") &&
            names.widens(value.type(), parameter) &&
            (names.soleCandidate(instruction.owner, instruction.name, parameters.length) ||
                referenceArray(value.type()) && referenceArray(parameter) &&
                names.onlyReferenceArrayCandidate(instruction.owner, instruction.name, parameters.length, index)))
            return value;
        return convert(value, parameter);
    }

    private static boolean referenceArray(final Type type) {
        return type.getSort() == Type.ARRAY &&
            (type.getDimensions() > 1 || type.getElementType().getSort() == Type.OBJECT);
    }

    /** The argument of {@code String.valueOf(argument)}, or null. */
    private static ILFunction.Expression valueOf(final ILFunction.Expression expression) {
        if (!(expression instanceof ILFunction.Call)) return null;
        final ILFunction.Call call = (ILFunction.Call) expression;
        return "valueOf".equals(call.name) && "java.lang.String".equals(call.target) && call.arguments.size() == 1 ?
            call.arguments.get(0) : null;
    }

    /** Newer compilers convert a trailing Object themselves, as + does. */
    private static ILFunction.Expression trailing(final ILFunction.Expression operand) {
        final ILFunction.Expression argument = valueOf(operand);
        return argument != null && "java/lang/Object".equals(argument.type().getInternalName()) ? argument : operand;
    }

    /** A first operand whose conversion has no effect, so + may do it later. */
    private static ILFunction.Expression leading(final ILFunction.Expression initial) {
        ILFunction.Expression argument = valueOf(initial);
        if (argument == null) return null;
        if (argument instanceof ILFunction.Cast && "java/lang/Object".equals(argument.type().getInternalName()))
            argument = ((ILFunction.Cast) argument).operand;
        final Type type = argument.type();
        return type.getSort() == Type.ARRAY || type.getSort() == Type.OBJECT &&
            !"java/lang/String".equals(type.getInternalName()) ? null : argument;
    }

    /** {@code new StringBuilder().append(a).append(b).toString()} as {@code a + b},
     * where converting the operands later cannot be observed. */
    private ILFunction.Expression concatenation(final MethodInsnNode instruction, final ILFunction.Call call) {
        final String builder = "java/lang/StringBuilder";
        if (!builder.equals(instruction.owner) || !"toString".equals(instruction.name) ||
            !"()Ljava/lang/String;".equals(instruction.desc)) return null;
        final java.util.LinkedList<ILFunction.Expression> operands = new java.util.LinkedList<>();
        ILFunction.Expression current = call.receiver;
        while (current instanceof ILFunction.Call) {
            final ILFunction.Call append = (ILFunction.Call) current;
            if (!"append".equals(append.name) || append.arguments.size() != 1) return null;
            final Type type = append.arguments.get(0).type();
            // An Object may only come last, where converting it later changes nothing.
            if (type.getSort() == Type.ARRAY || type.getSort() == Type.OBJECT &&
                !"java/lang/String".equals(type.getInternalName()) &&
                !(operands.isEmpty() && "java/lang/Object".equals(type.getInternalName()))) return null;
            operands.addFirst(append.arguments.get(0));
            current = append.receiver;
        }
        if (!(current instanceof ILFunction.NewObject) || !builder.equals(current.type().getInternalName()))
            return null;
        // ECJ passes the first operand to the constructor.
        final java.util.List<ILFunction.Expression> initial = ((ILFunction.NewObject) current).arguments;
        if (!initial.isEmpty()) {
            final ILFunction.Expression first = initial.size() == 1 ? leading(initial.get(0)) : null;
            if (first == null) return null;
            operands.addFirst(first);
        }
        if (operands.size() < 2) return null;
        // Constants alone would fold into one shared instance.
        if (operands.stream().allMatch(o -> o.render().matches("(?s)\".*\"|'.*'|-?[0-9].*|true|false"))) return null;
        if (!operands.isEmpty()) operands.set(operands.size() - 1, trailing(operands.peekLast()));
        final Type string = Type.getObjectType("java/lang/String");
        final StringBuilder source = new StringBuilder("(");
        if (!string.equals(operands.get(0).type()) && !string.equals(operands.get(1).type()))
            source.append("\"\" + ");
        for (int i = 0; i < operands.size(); i++) {
            if (i != 0) source.append(" + ");
            source.append(operands.get(i).render());
        }
        return new ILFunction.Value(string, source.append(')').toString());
    }

    private String receiver(final String declaringType) {
        final ILFunction.Expression value = convert(pop(), Type.getObjectType(declaringType));
        return Precedence.operand(value.render());
    }

    private ILFunction.Expression convert(final ILFunction.Expression expression, final Type type) {
        if (expression instanceof CheckedEnclosing && type.equals(expression.type())) return expression;
        if (expression instanceof ILFunction.Uninitialized) throw unsupported("uninitialized reference use");
        if (type.equals(expression.type()) &&
            !(StackType.of(type) == StackType.OBJ && "null".equals(expression.render()))) return expression;
        if (StackType.of(type) == StackType.I4 && expression.stackType() == StackType.I4) {
            if (Type.BOOLEAN_TYPE.equals(type) && ("0".equals(expression.render()) || "1".equals(expression.render())))
                return new ILFunction.Value(type, "1".equals(expression.render()) ? "true" : "false");
            final String value = Type.BOOLEAN_TYPE.equals(expression.type()) ?
                "(" + expression.render() + " ? 1 : 0)" : expression.render();
            if (Type.BOOLEAN_TYPE.equals(type))
                return new ILFunction.Value(type, "((" + value + " & 1) != 0)");
            if (Type.INT_TYPE.equals(type))
                return new ILFunction.Value(type, Type.BOOLEAN_TYPE.equals(expression.type()) ? value : "(int) (" + value + ")");
            return new ILFunction.Value(type, "((" + names.javaType(type) + ") " + value + ")");
        }
        // An anonymous subclass of Object alone needs no cast to Object.
        if ("java/lang/Object".equals(type.getInternalName()) && names.plainAnonymous(expression.type()))
            return new ILFunction.Value(type, expression.render());
        if (StackType.of(type) == StackType.OBJ && expression.stackType() == StackType.OBJ)
            return new ILFunction.Cast(type, names.javaType(type), expression);
        throw unsupported("conversion " + expression.type() + " to " + type);
    }

    private void castNumeric(final Type from, final Type to) {
        final ILFunction.Expression value = convert(pop(), from);
        stack.push(new ILFunction.Value(to, "((" + names.javaType(to) + ") " + value.render() + ")"));
    }

    private void negate(final int kind) {
        final Type type = new Type[] {Type.INT_TYPE, Type.LONG_TYPE, Type.FLOAT_TYPE, Type.DOUBLE_TYPE}[kind];
        final ILFunction.Expression value = convert(pop(), type);
        stack.push(new ILFunction.Value(type, "(-(" + value.render() + "))"));
    }

    private int loadOpcode(final Type type) {
        if (StackType.of(type) == StackType.I4) return ILOAD;
        if (Type.LONG_TYPE.equals(type)) return LLOAD;
        if (Type.FLOAT_TYPE.equals(type)) return FLOAD;
        if (Type.DOUBLE_TYPE.equals(type)) return DLOAD;
        if (type.getSort() == Type.OBJECT || type.getSort() == Type.ARRAY) return ALOAD;
        throw unsupported("type " + type);
    }

    private ILFunction.Expression pop() {
        if (stack.isEmpty()) throw unsupported("stack underflow");
        return stack.pop();
    }

    private void binary(final int kind, final String operator) {
        final Type type = new Type[] {Type.INT_TYPE, Type.LONG_TYPE, Type.FLOAT_TYPE, Type.DOUBLE_TYPE}[kind];
        final ILFunction.Expression right = convert(pop(), type), left = convert(pop(), type);
        // Parenthesization preserves JVM evaluation order and numeric promotion.
        stack.push(new ILFunction.Binary(left, operator, right));
    }

    private void constant(final Object value) {
        if (value instanceof Type && (((Type) value).getSort() == Type.OBJECT || ((Type) value).getSort() == Type.ARRAY))
            stack.push(new ILFunction.Value(Type.getObjectType("java/lang/Class"), names.javaType((Type) value) + ".class"));
        else stack.push(literal(value));
    }

    static ILFunction.Expression literal(final Object value) {
        final Type type;
        final String source;
        if (value instanceof Integer) { type = Type.INT_TYPE; source = value.toString(); }
        else if (value instanceof Long) { type = Type.LONG_TYPE; source = value + "L"; }
        else if (value instanceof Float) {
            type = Type.FLOAT_TYPE;
            final float f = (Float) value;
            source = Float.isNaN(f) ? "java.lang.Float.NaN" :
                f == Float.POSITIVE_INFINITY ? "java.lang.Float.POSITIVE_INFINITY" :
                f == Float.NEGATIVE_INFINITY ? "java.lang.Float.NEGATIVE_INFINITY" : f + "f";
        }
        else if (value instanceof Double) {
            type = Type.DOUBLE_TYPE;
            final double d = (Double) value;
            source = Double.isNaN(d) ? "java.lang.Double.NaN" :
                d == Double.POSITIVE_INFINITY ? "java.lang.Double.POSITIVE_INFINITY" :
                d == Double.NEGATIVE_INFINITY ? "java.lang.Double.NEGATIVE_INFINITY" : d + "d";
        }
        else if (value instanceof String) {
            type = Type.getObjectType("java/lang/String");
            source = quote((String) value);
        }
        else throw new UnsupportedOperationException("Modern engine: unsupported constant " + value);
        return new ILFunction.Value(type, source);
    }

    static String quote(final String text) {
        final StringBuilder result = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            if (c == '\\' || c == '"') result.append('\\').append(c);
            else if (c < 32 || c == 127) result.append(String.format("\\%03o", (int) c));
            else if (c > 126) result.append(String.format("\\u%04x", (int) c));
            else result.append(c);
        }
        return result.append('"').toString();
    }

    private UnsupportedOperationException unsupported(final String feature) {
        return new UnsupportedOperationException("Modern engine: " + method.name + method.desc + ": " + feature);
    }
}
