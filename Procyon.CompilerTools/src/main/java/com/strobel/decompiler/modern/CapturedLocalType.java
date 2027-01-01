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

/** Static-method local/anonymous classes whose only constructor arguments are
 * captured, unmodified enclosing parameters. Prove capture identity from the
 * allocation's operand sources, not from compiler-generated field names. */
final class CapturedLocalType {
    final ClassNode type;
    final MethodNode enclosing;
    final String sourceBase;
    final MethodNode constructor;
    final boolean anonymous;
    private final Map<String, Integer> captures = new HashMap<>();
    private final Map<Integer, String> sourceNames = new HashMap<>();

    CapturedLocalType(final ClassNode type, final InnerClassNode entry, final ClassNode parent,
                      final MethodNode enclosing) {
        this.type = type;
        this.enclosing = enclosing;
        anonymous = entry.innerName == null;
        if ((enclosing.access & ACC_STATIC) == 0 || enclosing.name.startsWith("<") ||
            enclosing.signature != null || type.signature != null || !"java/lang/Object".equals(type.superName) ||
            (!anonymous && !type.interfaces.isEmpty()) || type.interfaces.size() > 1 ||
            (type.access & ~(ACC_SUPER | ACC_FINAL)) != 0 ||
            (entry.access & ~ACC_FINAL) != 0 ||
            type.innerClasses.stream().anyMatch(i -> type.name.equals(i.outerName) ||
                (i.outerName == null && i.name.startsWith(type.name + "$"))))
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
        final Map<Integer, Integer> origins = allocationParameters(parent, enclosing, parameters);
        final Map<Integer, Integer> constructorSlots = new HashMap<>();
        int slot = 1;
        for (int i = 0; i < parameters.length; i++) {
            constructorSlots.put(slot, i);
            slot += parameters[i].getSize();
        }
        final List<AbstractInsnNode> code = new BlockBuilder(constructor).code;
        boolean superCall = false;
        final Set<Integer> used = new HashSet<>();
        for (int i = 0; i < code.size() - 1;) {
            if (!load(code.get(i), ALOAD, 0) || i + 1 >= code.size()) throw unsupported("constructor receiver");
            final AbstractInsnNode second = code.get(i + 1);
            if (second instanceof MethodInsnNode) {
                final MethodInsnNode call = (MethodInsnNode) second;
                if (superCall || call.getOpcode() != INVOKESPECIAL || call.itf ||
                    !"java/lang/Object".equals(call.owner) || !"<init>".equals(call.name) || !"()V".equals(call.desc))
                    throw unsupported("constructor delegation");
                superCall = true;
                i += 2;
                continue;
            }
            if (!(second instanceof VarInsnNode) || i + 2 >= code.size() ||
                !(code.get(i + 2) instanceof FieldInsnNode)) throw unsupported("capture store");
            final Integer argument = constructorSlots.get(((VarInsnNode) second).var);
            final FieldInsnNode store = (FieldInsnNode) code.get(i + 2);
            if (argument == null || !used.add(argument) || second.getOpcode() != parameters[argument].getOpcode(ILOAD) ||
                store.getOpcode() != PUTFIELD || !type.name.equals(store.owner) ||
                !parameters[argument].getDescriptor().equals(store.desc) ||
                captures.putIfAbsent(store.name + store.desc, origins.get(argument)) != null)
                throw unsupported("capture store");
            i += 3;
        }
        if (!superCall || code.isEmpty() || code.get(code.size() - 1).getOpcode() != RETURN ||
            used.size() != parameters.length) throw unsupported("constructor body");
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
            else if ((field.access & (ACC_STATIC | ACC_FINAL)) == ACC_FINAL)
                throw unsupported("uninitialized final instance field");
        }
        if (type.fields.stream().filter(f -> capture(f.name, f.desc) != null).count() != captures.size())
            throw unsupported("missing capture field");
    }

    private Map<Integer, Integer> allocationParameters(final ClassNode parent, final MethodNode method,
                                                        final Type[] parameters) {
        final Type[] enclosingTypes = Type.getArgumentTypes(method.desc);
        final Map<Integer, Integer> enclosingSlots = new HashMap<>();
        int slot = 0;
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
                if (!(source instanceof VarInsnNode) || source.getOpcode() != parameters[i].getOpcode(ILOAD))
                    throw unsupported("non-parameter capture");
                final int index = ((VarInsnNode) source).var;
                final Integer argument = enclosingSlots.get(index);
                if (argument == null || !parameters[i].equals(enclosingTypes[argument]) ||
                    modified(method, index, parameters[i].getSize()))
                    throw unsupported("mutable or incompatible capture");
                final Integer previous = mapping.putIfAbsent(i, argument);
                if (previous != null && !previous.equals(argument)) throw unsupported("inconsistent capture sites");
            }
        }
        if (allocations == 0 || anonymous && allocations != 1) throw unsupported("allocation count");
        return mapping;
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
    boolean capturesParameter(final int index) { return captures.containsValue(index); }
    boolean hasCaptures() { return !captures.isEmpty(); }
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
