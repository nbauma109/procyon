/*
 * CompilerHelper.java
 *
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by Claude Sonnet 5.6
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.util.ArrayList;
import java.util.List;

/** Synthetic methods which stand for an expression the source had, so that their
 * calls are written as that expression and the methods are left out.
 */
final class CompilerHelper implements Opcodes {
    private CompilerHelper() {}

    /** A string concatenation desugared to a method, as an indy recipe. */
    static final class Concatenation {
        final String recipe;
        final Object[] constants;

        private Concatenation(final String recipe, final Object[] constants) {
            this.recipe = recipe;
            this.constants = constants;
        }
    }

    /** A call to the private method which {@code access$N} only forwards to, or null. */
    static MethodInsnNode forwarded(final ClassNode owner, final MethodNode method) {
        if (method.access != (ACC_STATIC | ACC_SYNTHETIC) || !method.name.matches("access\\$[0-9]+") ||
            method.signature != null || !method.tryCatchBlocks.isEmpty()) return null;
        final List<AbstractInsnNode> code = code(method);
        final int last = code.size() - 1;
        if (last < 1 || !(code.get(last - 1) instanceof MethodInsnNode) ||
            code.get(last).getOpcode() != Type.getReturnType(method.desc).getOpcode(IRETURN) ||
            !loads(code.subList(0, last - 1), Type.getArgumentTypes(method.desc))) return null;
        final MethodInsnNode call = (MethodInsnNode) code.get(last - 1);
        final boolean isStatic = call.getOpcode() == INVOKESTATIC;
        if (!owner.name.equals(call.owner) || call.name.startsWith("<")) return null;
        final String expected = isStatic ? call.desc :
            "(L" + owner.name + ";" + call.desc.substring(1);
        if (!expected.equals(method.desc)) return null;
        for (final MethodNode target : owner.methods)
            if (target.name.equals(call.name) && target.desc.equals(call.desc))
                return (target.access & ACC_PRIVATE) != 0 && ((target.access & ACC_STATIC) != 0) == isStatic ?
                    new MethodInsnNode(isStatic ? INVOKESTATIC : INVOKEVIRTUAL, owner.name, call.name, call.desc,
                                       call.itf) : null;
        return null;
    }

    /** {@code stringConcat$N}, which only appends its parameters and some literals in order. */
    static Concatenation concatenation(final ClassNode owner, final MethodNode method) {
        if (method.access != (ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC) ||
            !method.name.matches("stringConcat\\$[0-9]+") || !method.tryCatchBlocks.isEmpty() ||
            !Type.getReturnType(method.desc).getDescriptor().equals("Ljava/lang/String;")) return null;
        final List<AbstractInsnNode> code = code(method);
        final int size = code.size();
        if (size < 5 || code.get(0).getOpcode() != NEW || code.get(1).getOpcode() != DUP ||
            !builderCall(code.get(2), INVOKESPECIAL, "<init>", "()V") ||
            !builderCall(code.get(size - 2), INVOKEVIRTUAL, "toString", "()Ljava/lang/String;") ||
            code.get(size - 1).getOpcode() != ARETURN) return null;
        final Type[] parameters = Type.getArgumentTypes(method.desc);
        final StringBuilder recipe = new StringBuilder();
        final List<Object> constants = new ArrayList<>();
        int parameter = 0, slot = 0;
        for (int i = 3; i < size - 2; i += 2) {
            if (i + 1 >= size - 2 || !(code.get(i + 1) instanceof MethodInsnNode)) return null;
            final MethodInsnNode append = (MethodInsnNode) code.get(i + 1);
            if (!builderCall(append, INVOKEVIRTUAL, "append", append.desc)) return null;
            final Type[] appended = Type.getArgumentTypes(append.desc);
            if (appended.length != 1) return null;
            final AbstractInsnNode value = code.get(i);
            if (value instanceof LdcInsnNode && ((LdcInsnNode) value).cst instanceof String) {
                recipe.append((char) 2);
                constants.add(((LdcInsnNode) value).cst);
                continue;
            }
            if (parameter >= parameters.length || !load(value, parameters[parameter], slot) ||
                !appends(appended[0], parameters[parameter])) return null;
            recipe.append((char) 1);
            slot += parameters[parameter++].getSize();
        }
        return parameter == parameters.length ? new Concatenation(recipe.toString(), constants.toArray()) : null;
    }

    /** Whether appending converts the parameter as {@code +} would. */
    private static boolean appends(final Type appended, final Type parameter) {
        final int sort = parameter.getSort();
        if (sort == Type.ARRAY || sort == Type.OBJECT)
            return appended.getDescriptor().equals("Ljava/lang/Object;") ||
                appended.equals(parameter) && appended.getDescriptor().equals("Ljava/lang/String;");
        return sort == Type.BYTE || sort == Type.SHORT ? appended == Type.INT_TYPE : appended.equals(parameter);
    }

    private static boolean builderCall(final AbstractInsnNode instruction, final int opcode, final String name,
                                       final String descriptor) {
        if (instruction.getOpcode() != opcode) return false;
        final MethodInsnNode call = (MethodInsnNode) instruction;
        return "java/lang/StringBuilder".equals(call.owner) && name.equals(call.name) && descriptor.equals(call.desc);
    }

    private static boolean loads(final List<AbstractInsnNode> code, final Type[] parameters) {
        if (code.size() != parameters.length) return false;
        int slot = 0;
        for (int i = 0; i < parameters.length; i++) {
            if (!load(code.get(i), parameters[i], slot)) return false;
            slot += parameters[i].getSize();
        }
        return true;
    }

    private static boolean load(final AbstractInsnNode instruction, final Type type, final int slot) {
        return instruction.getOpcode() == type.getOpcode(ILOAD) && ((VarInsnNode) instruction).var == slot;
    }

    private static List<AbstractInsnNode> code(final MethodNode method) {
        final List<AbstractInsnNode> code = new ArrayList<>();
        for (final AbstractInsnNode instruction : method.instructions)
            if (instruction.getOpcode() >= 0) code.add(instruction);
        return code;
    }
}
