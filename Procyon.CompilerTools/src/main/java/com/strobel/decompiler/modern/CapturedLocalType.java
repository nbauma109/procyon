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
import org.objectweb.asm.tree.analysis.*;
import java.util.*;
import static org.objectweb.asm.Opcodes.*;

/** Local/anonymous classes whose only constructor arguments are the enclosing
 * instance and captured, unmodified enclosing parameters. Prove capture
 * identity from operand sources, not from compiler-generated field names. */
final class CapturedLocalType {
    final ClassNode type;
    final MethodNode enclosing;
    final String sourceBase;
    final MethodNode constructor;
    final boolean anonymous;
    final int prefix;
    private static final int OUTER = -1;
    /** Origins at or below this index a capture field of the enclosing capturing class. */
    private static final int INHERITED = -2;
    final CapturedLocalType parentCapture;
    private final List<String> inherited = new ArrayList<>();
    private final String outerSimpleName;
    private final Map<Integer, Integer> origins;
    private final Map<String, Integer> captures = new HashMap<>();
    private final Map<Integer, String> sourceNames = new HashMap<>();

    CapturedLocalType(final ClassNode type, final InnerClassNode entry, final ClassNode parent,
                      final MethodNode enclosing, final CapturedLocalType parentCapture) {
        this.type = type;
        this.parentCapture = parentCapture;
        this.enclosing = enclosing;
        anonymous = entry.innerName == null;
        final boolean instance = (enclosing.access & ACC_STATIC) == 0;
        // JDK 8 javac marks anonymous types declared in static methods as
        // ACC_STATIC in InnerClasses; later javac and ECJ use zero.
        final int entryFlags = ACC_FINAL | (anonymous && !instance ? ACC_STATIC : 0);
        final InnerClassNode parentEntry = parent.innerClasses.stream().filter(i -> parent.name.equals(i.name))
            .findFirst().orElse(null);
        outerSimpleName = parentEntry == null ? parent.name.substring(parent.name.lastIndexOf('/') + 1) : parentEntry.innerName;
        // An anonymous enclosing class has no source name; that only matters
        // if the body actually reads it, which sourceReference rejects.
        if (enclosing.name.startsWith("<") || instance && outerSimpleName == null && parentCapture == null ||
            !anonymous && (enclosing.signature != null || type.signature != null) ||
            !"java/lang/Object".equals(type.superName) ||
            (!anonymous && !type.interfaces.isEmpty()) || type.interfaces.size() > 1 ||
            (type.access & ~(ACC_SUPER | ACC_FINAL)) != 0 ||
            (entry.access & ~entryFlags) != 0 ||
            type.innerClasses.stream().anyMatch(i -> type.name.equals(i.outerName) ||
                (i.outerName == null && i.name.startsWith(type.name + "$") &&
                    (!anonymous || i.innerName != null))))
            throw unsupported("class shape");
        sourceBase = type.interfaces.isEmpty() ? "java/lang/Object" : type.interfaces.get(0);
        final List<MethodNode> constructors = new ArrayList<>();
        for (final MethodNode method : type.methods) if ("<init>".equals(method.name)) constructors.add(method);
        if (constructors.size() != 1) throw unsupported("constructor count");
        constructor = constructors.get(0);
        if (constructor.access != 0 || (constructor.signature != null && !"()V".equals(constructor.signature)) ||
            !constructor.tryCatchBlocks.isEmpty() || !empty(constructor.exceptions) ||
            !empty(constructor.visibleAnnotations) || !empty(constructor.invisibleAnnotations) ||
            !empty(constructor.visibleTypeAnnotations) || !empty(constructor.invisibleTypeAnnotations) ||
            constructor.visibleParameterAnnotations != null || constructor.invisibleParameterAnnotations != null ||
            !empty(constructor.attrs))
            throw unsupported("constructor metadata");
        final Type[] parameters = Type.getArgumentTypes(constructor.desc);
        if (instance && (parameters.length == 0 || !parameters[0].equals(Type.getObjectType(parent.name))))
            throw unsupported("missing enclosing instance argument");
        origins = allocationParameters(parent, enclosing, parameters);
        final Map<Integer, Integer> constructorSlots = new HashMap<>();
        int slot = 1;
        for (int i = 0; i < parameters.length; i++) {
            constructorSlots.put(slot, i);
            slot += parameters[i].getSize();
        }
        final BlockBuilder graph = new BlockBuilder(constructor);
        if (graph.starts.isEmpty()) throw unsupported("empty constructor");
        final List<AbstractInsnNode> code = graph.code;
        final int end = graph.end(0);
        boolean superCall = false;
        final Set<Integer> used = new HashSet<>();
        int i = 0;
        boolean checked = false;
        for (; i + 1 < end;) {
            // javac 25 checks the enclosing argument, discarding it here when unused.
            if (instance && !superCall && !checked && i + 4 < end &&
                EnclosingInstance.nullChecked(type, graph, i, end) && code.get(i + 4).getOpcode() == POP) {
                checked = true;
                i += 5;
                continue;
            }
            if (!load(code.get(i), ALOAD, 0)) break;
            final AbstractInsnNode second = code.get(i + 1);
            if (!superCall && second instanceof MethodInsnNode) {
                final MethodInsnNode call = (MethodInsnNode) second;
                if (call.getOpcode() != INVOKESPECIAL || call.itf ||
                    !"java/lang/Object".equals(call.owner) || !"<init>".equals(call.name) || !"()V".equals(call.desc))
                    throw unsupported("constructor delegation");
                superCall = true;
                i += 2;
                continue;
            }
            // ...or checks it between loading and storing the enclosing field.
            final int check = instance && !superCall && !checked &&
                EnclosingInstance.nullChecked(type, graph, i + 1, end) ? 3 : 0;
            if (i + 2 + check >= end || !(code.get(i + 2 + check) instanceof FieldInsnNode)) break;
            final FieldInsnNode store = (FieldInsnNode) code.get(i + 2 + check);
            if (store.getOpcode() != PUTFIELD || !type.name.equals(store.owner) ||
                type.fields.stream().noneMatch(f -> f.name.equals(store.name) && f.desc.equals(store.desc) &&
                    (f.access & ACC_SYNTHETIC) != 0)) break;
            if (!(second instanceof VarInsnNode)) throw unsupported("capture store");
            final Integer argument = constructorSlots.get(((VarInsnNode) second).var);
            if (argument == null || check != 0 && argument != 0 || !used.add(argument) || second.getOpcode() != parameters[argument].getOpcode(ILOAD) ||
                !parameters[argument].getDescriptor().equals(store.desc) ||
                captures.putIfAbsent(store.name + store.desc, origins.get(argument)) != null)
                throw unsupported("capture store");
            checked |= check != 0;
            i += 3 + check;
        }
        // Recent javac may omit the unused enclosing field. ECJ also omits
        // capture fields for values consumed only during initialization.
        if (!superCall || i >= end) throw unsupported("constructor capture store");
        prefix = i;
        for (final Map.Entry<Integer, Integer> argument : constructorSlots.entrySet()) {
            final int local = argument.getKey(), ordinal = argument.getValue();
            if (modified(constructor, local, parameters[ordinal].getSize()))
                throw unsupported("mutable hidden constructor argument");
            if (used.contains(ordinal) || instance && ordinal == 0) continue;
            // Accept a constructor-only binding only if its actual source
            // is an invariant enclosing parameter and it is read in the
            // remaining initializer. Never discard arbitrary arguments.
            final int opcode = parameters[ordinal].getOpcode(ILOAD);
            if (code.subList(prefix, code.size()).stream().noneMatch(insn -> load(insn, opcode, local)))
                throw unsupported("constructor capture store");
        }
        for (final FieldNode field : type.fields) {
            if (capture(field.name, field.desc) != null) {
                if ((field.access & ~(ACC_PRIVATE | ACC_SYNTHETIC | ACC_FINAL)) != 0 ||
                    (field.access & (ACC_SYNTHETIC | ACC_FINAL)) != (ACC_SYNTHETIC | ACC_FINAL) ||
                    field.signature != null || field.value != null || !empty(field.visibleAnnotations) ||
                    !empty(field.invisibleAnnotations) || !empty(field.visibleTypeAnnotations) ||
                    !empty(field.invisibleTypeAnnotations) || !empty(field.attrs))
                    throw unsupported("capture field metadata");
            }
            else if ((field.access & ACC_SYNTHETIC) != 0) throw unsupported("unrecognized synthetic field");

        }
        if (type.fields.stream().filter(f -> capture(f.name, f.desc) != null).count() != captures.size())
            throw unsupported("missing capture field");
    }

    private Map<Integer, Integer> allocationParameters(final ClassNode parent, final MethodNode method,
                                                        final Type[] parameters) {
        final Type[] enclosingTypes = Type.getArgumentTypes(method.desc);
        final Map<Integer, Integer> enclosingSlots = new HashMap<>();
        final boolean instance = (method.access & ACC_STATIC) == 0;
        int slot = instance ? 1 : 0;
        for (int i = 0; i < enclosingTypes.length; i++) {
            enclosingSlots.put(slot, i);
            slot += enclosingTypes[i].getSize();
        }
        final Frame<SourceValue>[] frames;
        try { frames = new Analyzer<>(new SourceInterpreter()).analyze(parent.name, method); }
        catch (AnalyzerException e) { throw unsupported("allocation dataflow"); }
        final Map<Integer, Integer> mapping = new HashMap<>();
        int allocations = 0;
        for (final AbstractInsnNode instruction : method.instructions) {
            if (!(instruction instanceof MethodInsnNode)) continue;
            final MethodInsnNode call = (MethodInsnNode) instruction;
            if (!type.name.equals(call.owner) || !"<init>".equals(call.name)) continue;
            if (call.getOpcode() != INVOKESPECIAL || call.itf || !constructor.desc.equals(call.desc))
                throw unsupported("allocation descriptor");
            allocations++;
            final Frame<SourceValue> frame = frames[method.instructions.indexOf(call)];
            if (frame == null || frame.getStackSize() <= parameters.length) throw unsupported("allocation stack");
            for (int i = 0; i < parameters.length; i++) {
                final SourceValue value = frame.getStack(frame.getStackSize() - parameters.length + i);
                if (value.insns.size() != 1) throw unsupported("ambiguous capture argument");
                final AbstractInsnNode source = value.insns.iterator().next();
                if (source.getOpcode() == GETFIELD && !(instance && i == 0)) {
                    final Integer previous = mapping.get(i);
                    final int origin = inheritedCapture(parent, method, frames, (FieldInsnNode) source, parameters[i]);
                    if (previous != null && previous != origin) throw unsupported("inconsistent capture sites");
                    mapping.put(i, origin);
                    continue;
                }
                if (!(source instanceof VarInsnNode) || source.getOpcode() != parameters[i].getOpcode(ILOAD))
                    throw unsupported("non-parameter capture");
                final int index = ((VarInsnNode) source).var;
                final Integer argument;
                if (instance && i == 0) {
                    if (index != 0 || !parameters[i].equals(Type.getObjectType(parent.name)) || modified(method, 0, 1))
                        throw unsupported("invalid enclosing receiver");
                    argument = OUTER;
                }
                else {
                    argument = enclosingSlots.get(index);
                    if (argument == null || !parameters[i].equals(enclosingTypes[argument]) ||
                        modified(method, index, parameters[i].getSize()))
                        throw unsupported("mutable or incompatible capture");
                }
                final Integer previous = mapping.putIfAbsent(i, argument);
                if (previous != null && !previous.equals(argument)) throw unsupported("inconsistent capture sites");
            }
        }
        if (allocations == 0 || anonymous && allocations != 1) throw unsupported("allocation count");
        return mapping;
    }

    /** A nested anonymous class receives an outer capture re-read from the
     * verified capture field of the class which encloses it. */
    private int inheritedCapture(final ClassNode parent, final MethodNode method, final Frame<SourceValue>[] frames,
                                 final FieldInsnNode read, final Type parameter) {
        final Frame<SourceValue> frame = frames[method.instructions.indexOf(read)];
        if (parentCapture == null || !parent.name.equals(read.owner) ||
            parentCapture.capture(read.name, read.desc) == null || !parameter.getDescriptor().equals(read.desc) ||
            frame == null || modified(method, 0, 1))
            throw unsupported("non-parameter capture");
        final SourceValue receiver = frame.getStack(frame.getStackSize() - 1);
        if (receiver.insns.size() != 1 || !load(receiver.insns.iterator().next(), ALOAD, 0))
            throw unsupported("capture receiver");
        final String key = read.name + read.desc;
        if (!inherited.contains(key)) inherited.add(key);
        return INHERITED - inherited.indexOf(key);
    }

    private static boolean modified(final MethodNode method, final int slot, final int width) {
        for (final AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof IincInsnNode) {
                final int index = ((IincInsnNode) instruction).var;
                if (index >= slot && index < slot + width) return true;
            }
            if (instruction instanceof VarInsnNode && instruction.getOpcode() >= ISTORE && instruction.getOpcode() <= ASTORE) {
                final int index = ((VarInsnNode) instruction).var;
                final int size = instruction.getOpcode() == LSTORE || instruction.getOpcode() == DSTORE ? 2 : 1;
                if (index < slot + width && index + size > slot) return true;
            }
        }
        return false;
    }

    boolean owns(final String owner, final MethodNode method) {
        return owner.equals(type.outerClass) && method.name.equals(enclosing.name) && method.desc.equals(enclosing.desc);
    }

    Integer capture(final String name, final String descriptor) { return captures.get(name + descriptor); }
    boolean capturesParameter(final int index) { return origins.containsValue(index); }
    boolean hasCaptures() { return origins.values().stream().anyMatch(i -> i >= 0); }
    String constructorArgument(final int index) { return sourceReference(origins.get(index)); }
    boolean unnameableOrigin(final int origin) {
        return origin == OUTER && outerSimpleName == null && parentCapture != null;
    }
    boolean unnameable(final int index) { return unnameableOrigin(origins.get(index)); }
    String sourceReference(final int index) {
        if (index <= INHERITED)
            return parentCapture.sourceReference(parentCapture.captures.get(inherited.get(INHERITED - index)));
        if (index != OUTER) return parameterName(index);
        if (outerSimpleName == null) throw unsupported("anonymous enclosing instance reference");
        return outerSimpleName + ".this";
    }
    void parameterName(final int index, final String name) { sourceNames.put(index, name); }
    String parameterName(final int index) {
        final String name = sourceNames.get(index);
        if (name == null) throw unsupported("unassigned capture source name");
        return name;
    }

    private static boolean load(final AbstractInsnNode instruction, final int opcode, final int index) {
        return instruction instanceof VarInsnNode && instruction.getOpcode() == opcode &&
            ((VarInsnNode) instruction).var == index;
    }

    private static boolean empty(final Collection<?> values) { return values == null || values.isEmpty(); }
    private UnsupportedOperationException unsupported(final String feature) {
        return new UnsupportedOperationException("Modern engine: unsupported local capture " + feature + ": " + type.name);
    }
}
