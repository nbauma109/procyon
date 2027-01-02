/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.util.ArrayList;
import java.util.List;

/** A pre-nestmate bridge which only reads, writes or steps one private field, so that
 * each call can be written as the field expression the source had.
 */
final class FieldAccessor implements Opcodes {
    final FieldInsnNode field;
    /** The operator before and after the field name. */
    final String prefix, suffix;

    private FieldAccessor(final FieldInsnNode field, final String prefix, final String suffix) {
        this.field = field;
        this.prefix = prefix;
        this.suffix = suffix;
    }

    boolean isStatic() { return field.getOpcode() == GETSTATIC || field.getOpcode() == PUTSTATIC; }

    boolean isSetter() { return field.getOpcode() == PUTSTATIC || field.getOpcode() == PUTFIELD; }

    /** {@code static void access$1(Outer o, int v) { o.field = v; }} */
    private static FieldAccessor setter(final ClassNode owner, final MethodNode method,
                                        final List<AbstractInsnNode> code) {
        if (code.size() < 3 || code.get(code.size() - 1).getOpcode() != RETURN ||
            !(code.get(code.size() - 2) instanceof FieldInsnNode)) return null;
        final FieldInsnNode field = (FieldInsnNode) code.get(code.size() - 2);
        final boolean isStatic = field.getOpcode() == PUTSTATIC;
        if (!isStatic && field.getOpcode() != PUTFIELD || code.size() != (isStatic ? 3 : 4) ||
            !declared(owner, field, isStatic)) return null;
        final Type type = Type.getType(field.desc);
        final Type target = Type.getObjectType(owner.name);
        if (!Type.getMethodDescriptor(Type.VOID_TYPE, isStatic ? new Type[] {type} : new Type[] {target, type})
            .equals(method.desc)) return null;
        if (!isStatic && (code.get(0).getOpcode() != ALOAD || ((VarInsnNode) code.get(0)).var != 0)) return null;
        final AbstractInsnNode value = code.get(isStatic ? 0 : 1);
        return value.getOpcode() == type.getOpcode(ILOAD) && ((VarInsnNode) value).var == (isStatic ? 0 : 1) ?
            new FieldAccessor(field, "", "") : null;
    }

    private static boolean declared(final ClassNode owner, final FieldInsnNode field, final boolean isStatic) {
        return owner.name.equals(field.owner) && owner.fields.stream().anyMatch(f -> f.name.equals(field.name) &&
            f.desc.equals(field.desc) && (f.access & ACC_PRIVATE) != 0 && ((f.access & ACC_STATIC) != 0) == isStatic);
    }

    static FieldAccessor of(final ClassNode owner, final MethodNode method) {
        if (method.access != (ACC_STATIC | ACC_SYNTHETIC) || !method.name.matches("access\\$[0-9]+") ||
            !method.tryCatchBlocks.isEmpty()) return null;
        final List<AbstractInsnNode> code = new ArrayList<>();
        for (final AbstractInsnNode instruction : method.instructions)
            if (instruction.getOpcode() >= 0) code.add(instruction);
        final FieldAccessor setter = setter(owner, method, code);
        if (setter != null) return setter;
        if (code.size() < 2) return null;
        final boolean isStatic = code.get(0).getOpcode() == GETSTATIC;
        final int read = isStatic ? 0 : code.size() == 3 ? 1 : 2;
        if (read >= code.size() || !(code.get(read) instanceof FieldInsnNode)) return null;
        final FieldInsnNode field = (FieldInsnNode) code.get(read);
        if (field.getOpcode() != (isStatic ? GETSTATIC : GETFIELD) || !declared(owner, field, isStatic)) return null;
        final Type type = Type.getType(field.desc);
        final Type[] parameters = Type.getArgumentTypes(method.desc);
        if (!type.equals(Type.getReturnType(method.desc)) || parameters.length != (isStatic ? 0 : 1) ||
            !isStatic && !parameters[0].equals(Type.getObjectType(owner.name))) return null;
        final int returns = type.getOpcode(IRETURN), last = code.size() - 1;
        if (code.get(last).getOpcode() != returns || !isStatic && (code.get(0).getOpcode() != ALOAD ||
            ((VarInsnNode) code.get(0)).var != 0)) return null;
        if (code.size() == (isStatic ? 2 : 3)) return new FieldAccessor(field, "", "");
        // Only types which step without a narrowing conversion.
        if (type.getSort() != Type.INT && type.getSort() != Type.LONG && type.getSort() != Type.FLOAT &&
            type.getSort() != Type.DOUBLE || code.size() != (isStatic ? 6 : 8)) return null;
        if (!isStatic && code.get(1).getOpcode() != DUP) return null;
        final boolean wide = type.getSize() == 2;
        final int copy = isStatic ? wide ? DUP2 : DUP : wide ? DUP2_X1 : DUP_X1;
        final boolean post = code.get(read + 1).getOpcode() == copy;
        final int constant = read + (post ? 2 : 1), operation = constant + 1;
        if (!post && code.get(operation + 1).getOpcode() != copy) return null;
        final AbstractInsnNode store = code.get(post ? operation + 1 : operation + 2);
        if (!(store instanceof FieldInsnNode) || store.getOpcode() != (isStatic ? PUTSTATIC : PUTFIELD) ||
            !((FieldInsnNode) store).owner.equals(field.owner) || !((FieldInsnNode) store).name.equals(field.name) ||
            !((FieldInsnNode) store).desc.equals(field.desc)) return null;
        final int one = type.getSort() == Type.INT ? ICONST_1 : type.getSort() == Type.LONG ? LCONST_1 :
            type.getSort() == Type.FLOAT ? FCONST_1 : DCONST_1;
        if (code.get(constant).getOpcode() != one) return null;
        final String operator;
        if (code.get(operation).getOpcode() == type.getOpcode(IADD)) operator = "++";
        else if (code.get(operation).getOpcode() == type.getOpcode(ISUB)) operator = "--";
        else return null;
        return new FieldAccessor(field, post ? "" : operator, post ? operator : "");
    }
}
