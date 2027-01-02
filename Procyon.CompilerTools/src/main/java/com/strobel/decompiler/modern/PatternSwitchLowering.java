/*
 * Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
 *
 * Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
 * Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
 * Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
 * ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
 */

package com.strobel.decompiler.modern;

import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;

import static org.objectweb.asm.Opcodes.H_INVOKESTATIC;

/** Semantic lowering of Java 21 SwitchBootstraps typeSwitch and enumSwitch.
 * Retain the bytecode's restart index and numeric case dispatch, including
 * repeated labels used for guarded patterns. Do not execute arbitrary condy.
 */
final class PatternSwitchLowering {
    private static final String OWNER = "java/lang/runtime/SwitchBootstraps";
    private static final String BOOTSTRAP_DESC =
        "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;[Ljava/lang/Object;)Ljava/lang/invoke/CallSite;";
    private static final Handle CONSTANT_INVOKE = new Handle(H_INVOKESTATIC, "java/lang/invoke/ConstantBootstraps", "invoke",
        "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/Class;Ljava/lang/invoke/MethodHandle;[Ljava/lang/Object;)Ljava/lang/Object;", false);
    private static final Handle ENUM_DESC = new Handle(H_INVOKESTATIC, "java/lang/Enum$EnumDesc", "of",
        "(Ljava/lang/constant/ClassDesc;Ljava/lang/String;)Ljava/lang/Enum$EnumDesc;", false);
    private static final Handle CLASS_DESC = new Handle(H_INVOKESTATIC, "java/lang/constant/ClassDesc", "of",
        "(Ljava/lang/String;)Ljava/lang/constant/ClassDesc;", true);

    private static final Handle PRIMITIVE_CLASS = new Handle(H_INVOKESTATIC, "java/lang/invoke/ConstantBootstraps",
        "primitiveClass", "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Class;", false);

    static boolean isSwitch(final InvokeDynamicInsnNode instruction) {
        return OWNER.equals(instruction.bsm.getOwner());
    }

    static Type selectorType(final InvokeDynamicInsnNode instruction, final JavaTypeNames names) {
        final Type[] parameters = Type.getArgumentTypes(instruction.desc);
        final boolean enumSwitch = "enumSwitch".equals(instruction.name);
        if ((!enumSwitch && !"typeSwitch".equals(instruction.name)) ||
            !new Handle(H_INVOKESTATIC, OWNER, instruction.name, BOOTSTRAP_DESC, false).equals(instruction.bsm) ||
            parameters.length != 2 ||
            StackType.of(parameters[0]) != StackType.OBJ && !unconditionalPrimitive(instruction, parameters[0]) ||
            !Type.INT_TYPE.equals(parameters[1]) ||
            !Type.INT_TYPE.equals(Type.getReturnType(instruction.desc)) ||
            (enumSwitch && (parameters[0].getSort() != Type.OBJECT || !names.knownEnum(parameters[0].getInternalName()))))
            throw unsupported("bootstrap signature");
        return parameters[0];
    }

    /** javac 23 and later test a primitive record component with an exact
     * primitive label, which every value of that type matches. */
    private static boolean unconditionalPrimitive(final InvokeDynamicInsnNode instruction, final Type selector) {
        if (!"typeSwitch".equals(instruction.name) || instruction.bsmArgs.length == 0) return false;
        for (final Object label : instruction.bsmArgs) {
            if (!(label instanceof ConstantDynamic)) return false;
            final ConstantDynamic constant = (ConstantDynamic) label;
            if (!PRIMITIVE_CLASS.equals(constant.getBootstrapMethod()) || constant.getBootstrapMethodArgumentCount() != 0 ||
                !"Ljava/lang/Class;".equals(constant.getDescriptor()) ||
                !selector.getDescriptor().equals(constant.getName())) return false;
        }
        return true;
    }

    /** The first label at or after the restart index, as every label matches. */
    static ILFunction.Expression restartedAt(final InvokeDynamicInsnNode instruction, final String restart) {
        final StringBuilder expression = new StringBuilder("(");
        for (int i = 0; i < instruction.bsmArgs.length; i++)
            expression.append(restart).append(" <= ").append(i).append(" ? ").append(i).append(" : ");
        return new ILFunction.Value(Type.INT_TYPE, expression.append(instruction.bsmArgs.length).append(')').toString());
    }

    static ILFunction.Expression lower(final InvokeDynamicInsnNode instruction, final JavaTypeNames names,
                                       final String selector, final String restart) {
        final StringBuilder expression = new StringBuilder("(").append(selector).append(" == null ? -1 : ");
        final java.util.Set<Object> constantLabels = new java.util.HashSet<>();
        final Type selectorType = Type.getArgumentTypes(instruction.desc)[0];
        for (int i = 0; i < instruction.bsmArgs.length; i++) {
            // Adjacent duplicate constants can be coalesced by the runtime;
            // do not speculate about repeated Number.intValue()/equals() effects.
            final Object label = instruction.bsmArgs[i];
            if ((label instanceof Integer || label instanceof String) && !constantLabels.add(label))
                throw unsupported("duplicate constant label");
            expression.append('(').append(restart).append(" <= ").append(i).append(" && ")
                .append("enumSwitch".equals(instruction.name) ? enumMatch(instruction.bsmArgs[i], selectorType, selector) :
                    matches(instruction.bsmArgs[i], names, selector)).append(") ? ").append(i).append(" : ");
        }
        return new ILFunction.Value(Type.INT_TYPE, expression.append(instruction.bsmArgs.length).append(')').toString());
    }

    private static String enumMatch(final Object label, final Type enumType, final String selector) {
        if (enumType.equals(label)) return "true";
        if (label instanceof String)
            return ILReader.quote((String) label) + ".equals(((java.lang.Enum<?>) " + selector + ").name())";
        throw unsupported("enum switch label " + label);
    }

    private static String matches(final Object label, final JavaTypeNames names, final String selector) {
        if (label instanceof Type && StackType.of((Type) label) == StackType.OBJ)
            return selector + " instanceof " + names.javaType((Type) label);
        if (label instanceof String)
            return "java.util.Objects.equals(" + selector + ", " + ILReader.quote((String) label) + ")";
        if (label instanceof Integer)
            return "((" + selector + " instanceof java.lang.Number && ((java.lang.Number) " + selector +
                ").intValue() == " + label + ") || (" + selector + " instanceof java.lang.Character && ((java.lang.Character) " +
                selector + ").charValue() == " + label + "))";
        if (label instanceof ConstantDynamic) {
            final ConstantDynamic constant = (ConstantDynamic) label;
            if (!isInvoke(constant, "Ljava/lang/Enum$EnumDesc;", ENUM_DESC, 3) ||
                !(constant.getBootstrapMethodArgument(1) instanceof ConstantDynamic) ||
                !(constant.getBootstrapMethodArgument(2) instanceof String)) throw unsupported("enum descriptor");
            final ConstantDynamic type = (ConstantDynamic) constant.getBootstrapMethodArgument(1);
            if (!isInvoke(type, "Ljava/lang/constant/ClassDesc;", CLASS_DESC, 2) ||
                !(type.getBootstrapMethodArgument(1) instanceof String)) throw unsupported("enum class descriptor");
            final String binaryName = (String) type.getBootstrapMethodArgument(1);
            final String internalName = binaryName.replace('.', '/');
            if (!names.knownEnum(internalName)) throw unsupported("enum descriptor outside source unit");
            final String enumType = names.javaType(Type.getObjectType(internalName));
            // Matching an existing enum value by declaring class and name avoids
            // initializing unrelated enums or referring to an absent constant.
            return "(" + selector + " instanceof java.lang.Enum && ((java.lang.Enum<?>) " + selector +
                ").getDeclaringClass() == " + enumType + ".class && " +
                ILReader.quote((String) constant.getBootstrapMethodArgument(2)) +
                ".equals(((java.lang.Enum<?>) " + selector + ").name()))";
        }
        throw unsupported("label " + label);
    }

    private static boolean isInvoke(final ConstantDynamic value, final String descriptor, final Handle target, final int arity) {
        return "invoke".equals(value.getName()) && descriptor.equals(value.getDescriptor()) &&
            CONSTANT_INVOKE.equals(value.getBootstrapMethod()) && value.getBootstrapMethodArgumentCount() == arity &&
            target.equals(value.getBootstrapMethodArgument(0));
    }

    private static UnsupportedOperationException unsupported(final String feature) {
        return new UnsupportedOperationException("Modern engine: unsupported pattern switch " + feature);
    }
}
