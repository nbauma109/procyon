/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.objectweb.asm.Opcodes.*;

/** Local variables whose generic functional type the code itself proves: every
 * value stored is a lambda created with exactly those type arguments, and every
 * use is a call of the interface method whose result is cast accordingly. A
 * debug signature alone never changes how an expression is typed.
 */
final class GenericLocals {
    static final class Generic {
        final Type raw;
        final List<Type> arguments = new ArrayList<>();
        /** The interface method, as instantiated by the type arguments. */
        Type[] parameters;
        Type result;
        String method, descriptor;

        Generic(final Type raw) { this.raw = raw; }

        String sourceType(final JavaTypeNames names) {
            final StringJoiner result = new StringJoiner(", ", names.javaType(raw) + "<", ">");
            for (final Type argument : arguments) result.add(names.javaType(argument));
            return result.toString();
        }
    }

    private static final Pattern SIGNATURE = Pattern.compile("L([^<>;.]+)<((?:L[^<>;.*+\\-]+;)+)>;");
    private static final Pattern ARGUMENT = Pattern.compile("L([^;]+);");

    final Map<LocalNames.Variable, Generic> variables = new IdentityHashMap<>();
    final Map<AbstractInsnNode, Generic> invocations = new IdentityHashMap<>();

    static GenericLocals of(final String owner, final MethodNode method, final LocalNames locals,
                            final JavaTypeNames names) {
        final GenericLocals result = new GenericLocals();
        Frame<SourceValue>[] frames = null;
        // A proof may rest on another call, so repeat while one succeeds.
        final Set<LocalNames.Variable> candidates = new LinkedHashSet<>(locals.accesses.values());
        for (boolean progress = true; progress; ) {
            progress = false;
            for (final LocalNames.Variable variable : candidates) {
                if (locals.parameters.containsValue(variable) || result.variables.containsKey(variable)) continue;
                final Generic generic = declared(variable, names);
                if (generic == null) continue;
                if (frames == null) {
                    try { frames = new Analyzer<>(new SourceInterpreter()).analyze(owner, method); }
                    catch (AnalyzerException exception) { return result; }
                }
                result.prove(variable, generic, method, frames, locals);
                progress |= result.variables.containsKey(variable);
            }
        }
        return result;
    }

    /** The type named by the debug signature, for a plain functional interface. */
    private static Generic declared(final LocalNames.Variable variable, final JavaTypeNames names) {
        if (variable.signature == null) return null;
        final Matcher signature = SIGNATURE.matcher(variable.signature);
        if (!signature.matches()) return null;
        final ClassNode type = names.load(signature.group(1));
        if (type == null || type.signature == null || (type.access & ACC_INTERFACE) == 0 ||
            !type.interfaces.isEmpty() || names.capture(type.name) != null) return null;
        final Generic result = new Generic(Type.getObjectType(type.name));
        final Matcher argument = ARGUMENT.matcher(signature.group(2));
        while (argument.find()) {
            if (names.capture(argument.group(1)) != null) return null;
            result.arguments.add(Type.getObjectType(argument.group(1)));
        }
        // Only formals bounded by Object: any class is then a valid argument.
        final Matcher formals = Pattern.compile("<((?:[^:<>;]+:Ljava/lang/Object;)+)>Ljava/lang/Object;")
            .matcher(type.signature);
        if (!formals.matches()) return null;
        final Map<String, Type> values = new HashMap<>();
        int index = 0;
        for (final String formal : formals.group(1).split(":Ljava/lang/Object;")) {
            if (index == result.arguments.size()) return null;
            values.put("T" + formal + ";", result.arguments.get(index++));
        }
        if (index != result.arguments.size()) return null;
        MethodNode single = null;
        for (final MethodNode candidate : type.methods)
            if ((candidate.access & ACC_ABSTRACT) != 0) {
                if (single != null) return null;
                single = candidate;
            }
        if (single == null) return null;
        result.method = single.name;
        result.descriptor = single.desc;
        final String generics = single.signature == null ? single.desc : single.signature;
        final Matcher parts = Pattern.compile("\\(|\\)|T[^;]+;|\\[*(?:[ZBCSIJFDV]|L[^;<]+;)").matcher(generics);
        final List<Type> parameters = new ArrayList<>();
        int end = 0;
        boolean returning = false;
        while (parts.find()) {
            if (parts.start() != end) return null;
            end = parts.end();
            final String part = parts.group();
            if ("(".equals(part)) continue;
            if (")".equals(part)) { returning = true; continue; }
            final Type value = part.startsWith("T") ? values.get(part) : Type.getType(part);
            if (value == null) return null;
            if (returning) result.result = value;
            else parameters.add(value);
        }
        if (end != generics.length() || result.result == null) return null;
        result.parameters = parameters.toArray(new Type[0]);
        return result;
    }

    private void prove(final LocalNames.Variable variable, final Generic generic, final MethodNode method,
                       final Frame<SourceValue>[] frames, final LocalNames locals) {
        final Set<AbstractInsnNode> loads = new HashSet<>();
        final Map<AbstractInsnNode, Generic> calls = new IdentityHashMap<>();
        for (final AbstractInsnNode instruction : method.instructions) {
            if (locals.accesses.get(instruction) != variable) continue;
            if (instruction.getOpcode() == ALOAD) loads.add(instruction);
            else if (instruction.getOpcode() != ASTORE || !creates(previous(instruction), generic)) return;
        }
        for (int i = 0; i < method.instructions.size(); i++) {
            final AbstractInsnNode instruction = method.instructions.get(i);
            if (instruction.getOpcode() != INVOKEINTERFACE || frames[i] == null) continue;
            final MethodInsnNode call = (MethodInsnNode) instruction;
            if (!call.owner.equals(generic.raw.getInternalName()) || !call.name.equals(generic.method) ||
                !call.desc.equals(generic.descriptor)) continue;
            final Frame<SourceValue> frame = frames[i];
            final Set<AbstractInsnNode> receiver = frame.getStack(
                frame.getStackSize() - 1 - Type.getArgumentTypes(call.desc).length).insns;
            if (receiver.size() != 1 || !loads.remove(receiver.iterator().next())) continue;
            // The compiler casts the result wherever the argument type matters.
            if (!generic.result.equals(Type.getReturnType(call.desc))) {
                final AbstractInsnNode next = next(instruction);
                if (next.getOpcode() != POP && (next.getOpcode() != CHECKCAST ||
                    !Type.getObjectType(((TypeInsnNode) next).desc).equals(generic.result)) &&
                    !passedAsArgument(instruction, generic.result, method, frames)) return;
            }
            calls.put(instruction, generic);
        }
        if (!loads.isEmpty()) return;
        variables.put(variable, generic);
        invocations.putAll(calls);
    }

    /** javac 8 omits the cast when the result only becomes the argument of an
     * already proven call, which takes the same type argument. */
    private boolean passedAsArgument(final AbstractInsnNode value, final Type type, final MethodNode method,
                                     final Frame<SourceValue>[] frames) {
        for (final Map.Entry<AbstractInsnNode, Generic> consumer : invocations.entrySet()) {
            final Frame<SourceValue> frame = frames[method.instructions.indexOf(consumer.getKey())];
            final Type[] parameters = consumer.getValue().parameters;
            for (int i = 0; i < parameters.length; i++) {
                final Set<AbstractInsnNode> sources = frame.getStack(frame.getStackSize() - parameters.length + i).insns;
                if (sources.size() == 1 && sources.contains(value) && parameters[i].equals(type)) return true;
            }
        }
        return false;
    }

    private static boolean creates(final AbstractInsnNode instruction, final Generic generic) {
        if (!(instruction instanceof InvokeDynamicInsnNode)) return false;
        final InvokeDynamicInsnNode lambda = (InvokeDynamicInsnNode) instruction;
        if (!LambdaLowering.isMetafactory(lambda) || !"metafactory".equals(lambda.bsm.getName()) ||
            lambda.bsmArgs.length != 3 || !lambda.name.equals(generic.method) ||
            !Type.getReturnType(lambda.desc).equals(generic.raw) ||
            !(lambda.bsmArgs[0] instanceof Type) || !(lambda.bsmArgs[2] instanceof Type)) return false;
        return ((Type) lambda.bsmArgs[0]).getDescriptor().equals(generic.descriptor) &&
            lambda.bsmArgs[2].equals(Type.getMethodType(generic.result, generic.parameters));
    }

    private static AbstractInsnNode previous(AbstractInsnNode instruction) {
        do instruction = instruction.getPrevious();
        while (instruction != null && instruction.getOpcode() < 0);
        return instruction;
    }

    private static AbstractInsnNode next(AbstractInsnNode instruction) {
        do instruction = instruction.getNext();
        while (instruction.getOpcode() < 0);
        return instruction;
    }
}
