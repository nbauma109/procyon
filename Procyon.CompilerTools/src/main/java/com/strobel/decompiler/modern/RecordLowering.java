/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.util.*;

import static org.objectweb.asm.Opcodes.*;

/** Regenerate only record members whose bytecode and metadata match the implicit Java members. */
final class RecordLowering {
    private static final Handle OBJECT_METHODS = new Handle(H_INVOKESTATIC,
        "java/lang/runtime/ObjectMethods", "bootstrap",
        "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/TypeDescriptor;" +
        "Ljava/lang/Class;Ljava/lang/String;[Ljava/lang/invoke/MethodHandle;)Ljava/lang/Object;", false);

    private final Set<FieldNode> fields = new HashSet<>();
    private final Set<MethodNode> methods = new HashSet<>();
    final List<RecordComponentNode> components;
    final boolean varargs;
    final MethodNode canonical;
    final MethodSignature.ClassSignature signature;
    final List<String> componentTypes = new ArrayList<>();

    RecordLowering(final ClassNode type, final int access, final JavaTypeNames typeNames) {
        if (!"java/lang/Record".equals(type.superName) || (type.access & (ACC_FINAL | ACC_ABSTRACT | ACC_INTERFACE)) != ACC_FINAL) throw unsupported(type.name);
        signature = MethodSignature.parseClass(type, typeNames);
        components = type.recordComponents == null ? Collections.emptyList() : type.recordComponents;
        final Set<String> names = new HashSet<>();
        final Type[] arguments = new Type[components.size()];
        for (int i = 0; i < components.size(); i++) {
            final RecordComponentNode component = components.get(i);
            JavaSourceEmitter.identifier(component.name);
            if (!names.add(component.name) ||
                !empty(component.visibleAnnotations) || !empty(component.invisibleAnnotations) ||
                !empty(component.visibleTypeAnnotations) || !empty(component.invisibleTypeAnnotations) ||
                !empty(component.attrs)) throw unsupported(component.name);
            arguments[i] = Type.getType(component.descriptor);
            componentTypes.add(MethodSignature.fieldType(component.signature, arguments[i], typeNames, signature.variables));
            final FieldNode field = type.fields.stream().filter(f -> f.name.equals(component.name) &&
                f.desc.equals(component.descriptor)).findFirst().orElseThrow(() -> unsupported(component.name));
            if (field.access != (ACC_PRIVATE | ACC_FINAL) || field.value != null || !Objects.equals(field.signature, component.signature) ||
                !empty(field.visibleAnnotations) || !empty(field.invisibleAnnotations) ||
                !empty(field.visibleTypeAnnotations) || !empty(field.invisibleTypeAnnotations) ||
                !empty(field.attrs)) throw unsupported(component.name);
            fields.add(field);
            final MethodNode accessor = find(type, component.name, "()" + component.descriptor);
            final List<AbstractInsnNode> code = code(accessor);
            if (plain(accessor) && Objects.equals(accessor.signature, component.signature == null ? null : "()" + component.signature) && accessor.access == ACC_PUBLIC && code.size() == 3 &&
                variable(code.get(0), ALOAD, 0) && field(code.get(1), GETFIELD, type, component) &&
                code.get(2).getOpcode() == arguments[i].getOpcode(IRETURN)) methods.add(accessor);
        }
        for (final FieldNode field : type.fields)
            if ((field.access & ACC_STATIC) == 0 && !fields.contains(field)) throw unsupported(field.name);

        final MethodNode constructor = canonical = find(type, "<init>", Type.getMethodDescriptor(Type.VOID_TYPE, arguments));
        varargs = (constructor.access & ACC_VARARGS) != 0;
        if (varargs && (arguments.length == 0 || arguments[arguments.length - 1].getSort() != Type.ARRAY))
            throw unsupported("record varargs of " + type.name);
        final List<AbstractInsnNode> code = code(constructor);
        final int visibility = constructor.access & (ACC_PUBLIC | ACC_PRIVATE | ACC_PROTECTED);
        final int recordVisibility = access & (ACC_PUBLIC | ACC_PRIVATE | ACC_PROTECTED);
        if (!plain(constructor) || (constructor.access & ~(ACC_VARARGS | ACC_PUBLIC | ACC_PRIVATE | ACC_PROTECTED)) != 0 ||
            code.size() < 3 || !variable(code.get(0), ALOAD, 0) ||
            !(code.get(1) instanceof MethodInsnNode))
            throw unsupported("canonical constructor of " + type.name);
        final MethodInsnNode call = (MethodInsnNode) code.get(1);
        if (call.getOpcode() != INVOKESPECIAL || call.itf || !call.owner.equals("java/lang/Record") ||
            !call.name.equals("<init>") || !call.desc.equals("()V")) throw unsupported(type.name);
        final StringBuilder genericConstructor = new StringBuilder("(");
        boolean generic = false;
        for (final RecordComponentNode component : components) {
            generic |= component.signature != null;
            genericConstructor.append(component.signature == null ? component.descriptor : component.signature);
        }
        genericConstructor.append(")V");
        if (!Objects.equals(constructor.signature, generic ? genericConstructor.toString() : null))
            throw unsupported("canonical constructor signature of " + type.name);
        boolean implicit = visibility == recordVisibility && code.size() == 3 + 3 * components.size() &&
            code.get(code.size() - 1).getOpcode() == RETURN;
        int slot = 1;
        for (int i = 0; implicit && i < components.size(); i++) {
            final int offset = 2 + i * 3;
            implicit = variable(code.get(offset), ALOAD, 0) &&
                variable(code.get(offset + 1), arguments[i].getOpcode(ILOAD), slot) &&
                field(code.get(offset + 2), PUTFIELD, type, components.get(i));
            slot += arguments[i].getSize();
        }
        if (implicit) methods.add(constructor);
        else if (generic) throw unsupported("explicit generic canonical constructor of " + type.name);

        // A Comparable<Self<...>> record may contain exactly the synthetic
        // erasure bridge javac/ECJ will regenerate. Verify every instruction.
        if (signature.interfaces.contains("java.lang.Comparable<" + typeNames.javaType(Type.getObjectType(type.name)) +
            (signature.variables.isEmpty() ? "" : "<" + String.join(", ", signature.variables.keySet()) + ">") + ">")) {
            for (final MethodNode method : type.methods) {
                if (!method.name.equals("compareTo") || !method.desc.equals("(Ljava/lang/Object;)I") ||
                    method.access != (ACC_PUBLIC | ACC_BRIDGE | ACC_SYNTHETIC) || !plain(method) ||
                    method.signature != null) continue;
                final List<AbstractInsnNode> bridge = code(method);
                if (bridge.size() != 5 || !variable(bridge.get(0), ALOAD, 0) || !variable(bridge.get(1), ALOAD, 1) ||
                    !(bridge.get(2) instanceof TypeInsnNode) || bridge.get(2).getOpcode() != CHECKCAST ||
                    !type.name.equals(((TypeInsnNode) bridge.get(2)).desc) || !(bridge.get(3) instanceof MethodInsnNode) ||
                    bridge.get(4).getOpcode() != IRETURN) continue;
                final MethodInsnNode delegate = (MethodInsnNode) bridge.get(3);
                final String desc = "(L" + type.name + ";)I";
                if (delegate.getOpcode() != INVOKEVIRTUAL || delegate.itf || !type.name.equals(delegate.owner) ||
                    !method.name.equals(delegate.name) || !desc.equals(delegate.desc)) continue;
                final MethodNode target = find(type, method.name, desc);
                final StringBuilder genericTarget = new StringBuilder("(L").append(type.name).append('<');
                for (final String variable : signature.variables.keySet()) genericTarget.append('T').append(variable).append(';');
                genericTarget.append(">;)I");
                if (target.access == ACC_PUBLIC && Objects.equals(target.signature,
                    signature.variables.isEmpty() ? null : genericTarget.toString())) methods.add(method);
            }
        }

        objectMethod(type, "toString", "()Ljava/lang/String;", ARETURN);
        objectMethod(type, "hashCode", "()I", IRETURN);
        objectMethod(type, "equals", "(Ljava/lang/Object;)Z", IRETURN);
    }

    private void objectMethod(final ClassNode type, final String name, final String desc, final int ret) {
        final MethodNode method = find(type, name, desc);
        final List<AbstractInsnNode> code = code(method);
        final boolean equals = "equals".equals(name);
        final int index = equals ? 2 : 1;
        if (!plain(method) || method.signature != null || method.access != (ACC_PUBLIC | ACC_FINAL) ||
            code.size() != index + 2 || !variable(code.get(0), ALOAD, 0) ||
            (equals && !variable(code.get(1), ALOAD, 1)) ||
            !(code.get(index) instanceof InvokeDynamicInsnNode) || code.get(index + 1).getOpcode() != ret) return;
        final InvokeDynamicInsnNode indy = (InvokeDynamicInsnNode) code.get(index);
        final String expected = "(L" + type.name + ";" + desc.substring(1);
        if (!name.equals(indy.name) || !expected.equals(indy.desc) || !OBJECT_METHODS.equals(indy.bsm) ||
            indy.bsmArgs.length != components.size() + 2 ||
            !Type.getObjectType(type.name).equals(indy.bsmArgs[0])) return;
        final StringJoiner names = new StringJoiner(";");
        for (int i = 0; i < components.size(); i++) {
            final RecordComponentNode c = components.get(i);
            names.add(c.name);
            if (!new Handle(H_GETFIELD, type.name, c.name, c.descriptor, false).equals(indy.bsmArgs[i + 2])) return;
        }
        if (names.toString().equals(indy.bsmArgs[1])) methods.add(method);
    }

    boolean implicit(final FieldNode field) { return fields.contains(field); }
    boolean implicit(final MethodNode method) { return methods.contains(method); }

    private static MethodNode find(final ClassNode type, final String name, final String desc) {
        return type.methods.stream().filter(m -> m.name.equals(name) && m.desc.equals(desc))
            .findFirst().orElseThrow(() -> unsupported(name + desc));
    }

    private static boolean plain(final MethodNode method) {
        return empty(method.exceptions) && empty(method.tryCatchBlocks) &&
            empty(method.visibleAnnotations) && empty(method.invisibleAnnotations) &&
            empty(method.visibleTypeAnnotations) && empty(method.invisibleTypeAnnotations) &&
            empty(method.visibleLocalVariableAnnotations) && empty(method.invisibleLocalVariableAnnotations) &&
            method.visibleParameterAnnotations == null && method.invisibleParameterAnnotations == null &&
            method.annotationDefault == null && empty(method.attrs) &&
            code(method).stream().allMatch(i -> empty(i.visibleTypeAnnotations) && empty(i.invisibleTypeAnnotations));
    }

    private static List<AbstractInsnNode> code(final MethodNode method) {
        final List<AbstractInsnNode> result = new ArrayList<>();
        for (final AbstractInsnNode instruction : method.instructions)
            if (instruction.getOpcode() >= 0) result.add(instruction);
        return result;
    }

    private static boolean variable(final AbstractInsnNode instruction, final int opcode, final int slot) {
        return instruction instanceof VarInsnNode && instruction.getOpcode() == opcode &&
            ((VarInsnNode) instruction).var == slot;
    }

    private static boolean field(final AbstractInsnNode instruction, final int opcode, final ClassNode type,
                                 final RecordComponentNode component) {
        if (!(instruction instanceof FieldInsnNode) || instruction.getOpcode() != opcode) return false;
        final FieldInsnNode f = (FieldInsnNode) instruction;
        return f.owner.equals(type.name) && f.name.equals(component.name) && f.desc.equals(component.descriptor);
    }

    private static boolean empty(final Collection<?> values) { return values == null || values.isEmpty(); }

    private static UnsupportedOperationException unsupported(final String name) {
        return new UnsupportedOperationException("Modern engine: unsupported record structure: " + name);
    }
}
