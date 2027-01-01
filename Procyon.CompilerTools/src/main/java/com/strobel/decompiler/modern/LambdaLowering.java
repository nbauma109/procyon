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
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import java.util.ArrayList;
import java.util.List;

import static org.objectweb.asm.Opcodes.*;

/** Lower supported LambdaMetafactory contracts to a typed Java lambda.
 * Captures have already been snapshotted at the invokedynamic instruction.
 * The body invokes the original implementation with descriptor-directed adaptations,
 * rather than inlining effects into the creation site.
 */
final class LambdaLowering {
    private static final String METAFACTORY_DESC =
        "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;" +
        "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;";
    private static final String ALT_DESC =
        "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;[Ljava/lang/Object;)Ljava/lang/invoke/CallSite;";
    private static final int FLAG_SERIALIZABLE = 1, FLAG_MARKERS = 2, FLAG_BRIDGES = 4;
    private static final Type SERIALIZABLE = Type.getObjectType("java/io/Serializable");
    private final JavaTypeNames names;
    private final String owner;

    LambdaLowering(final JavaTypeNames names, final String owner) {
        this.names = names;
        this.owner = owner;
    }

    static boolean isMetafactory(final InvokeDynamicInsnNode instruction) {
        final Handle bootstrap = instruction.bsm;
        return bootstrap.getTag() == H_INVOKESTATIC &&
            "java/lang/invoke/LambdaMetafactory".equals(bootstrap.getOwner()) &&
            (("metafactory".equals(bootstrap.getName()) && METAFACTORY_DESC.equals(bootstrap.getDesc())) ||
             ("altMetafactory".equals(bootstrap.getName()) && ALT_DESC.equals(bootstrap.getDesc())));
    }

    static boolean instanceHandle(final Handle handle) {
        return handle.getTag() == H_INVOKEVIRTUAL || handle.getTag() == H_INVOKEINTERFACE ||
            handle.getTag() == H_INVOKESPECIAL;
    }

    static Handle implementation(final InvokeDynamicInsnNode instruction) {
        if (!isMetafactory(instruction) || instruction.bsmArgs.length < 3 ||
            !(instruction.bsmArgs[0] instanceof Type) || !(instruction.bsmArgs[1] instanceof Handle) ||
            !(instruction.bsmArgs[2] instanceof Type) ||
            ((Type) instruction.bsmArgs[0]).getSort() != Type.METHOD ||
            ((Type) instruction.bsmArgs[2]).getSort() != Type.METHOD)
            throw unsupported("bootstrap signature");
        intersectionTypes(instruction);
        final Handle handle = (Handle) instruction.bsmArgs[1];
        if (!instanceHandle(handle) && handle.getTag() != H_INVOKESTATIC && handle.getTag() != H_NEWINVOKESPECIAL)
            throw unsupported("implementation handle kind");
        return handle;
    }

    static boolean serializable(final InvokeDynamicInsnNode instruction) {
        return "altMetafactory".equals(instruction.bsm.getName()) &&
            instruction.bsmArgs.length >= 4 && instruction.bsmArgs[3] instanceof Integer &&
            (((Integer) instruction.bsmArgs[3]) & FLAG_SERIALIZABLE) != 0;
    }

    private static List<Type> intersectionTypes(final InvokeDynamicInsnNode instruction) {
        final Object[] args = instruction.bsmArgs;
        final List<Type> result = new ArrayList<>();
        if ("metafactory".equals(instruction.bsm.getName())) {
            if (args.length != 3) throw unsupported("standard bootstrap arity");
            return result;
        }
        if (args.length < 4 || !(args[3] instanceof Integer)) throw unsupported("alternate bootstrap flags");
        final int flags = (Integer) args[3];
        if ((flags & ~(FLAG_SERIALIZABLE | FLAG_MARKERS | FLAG_BRIDGES)) != 0)
            throw unsupported("unknown alternate bootstrap flags");
        int index = 4;
        if ((flags & FLAG_MARKERS) != 0) {
            final int count = count(args, index++);
            if (count > args.length - index) throw unsupported("marker count");
            for (int i = 0; i < count; i++) {
                final Object value = args[index++];
                if (!(value instanceof Type) || ((Type) value).getSort() != Type.OBJECT ||
                    Type.getReturnType(instruction.desc).equals(value) || result.contains(value))
                    throw unsupported("marker type");
                result.add((Type) value);
            }
        }
        if ((flags & FLAG_BRIDGES) != 0) {
            final int count = count(args, index++);
            // A raw source intersection cannot in general reproduce extra
            // bridge signatures. Empty lists (javac emits them) are safe.
            if (count != 0) throw unsupported("additional bridge signatures");
        }
        if (index != args.length) throw unsupported("alternate bootstrap arity");
        if ((flags & FLAG_SERIALIZABLE) != 0) {
            if (!result.contains(SERIALIZABLE)) result.add(SERIALIZABLE);
        }
        else if (result.contains(SERIALIZABLE)) throw unsupported("serializable marker without serialization flag");
        return result;
    }

    private static int count(final Object[] args, final int index) {
        if (index >= args.length || !(args[index] instanceof Integer) || (Integer) args[index] < 0)
            throw unsupported("alternate bootstrap count");
        return (Integer) args[index];
    }

    ILFunction.Expression lower(final InvokeDynamicInsnNode instruction, final ILFunction.Expression[] captures) {
        final Handle handle = implementation(instruction);
        final Type functional = Type.getReturnType(instruction.desc);
        if (functional.getSort() != Type.OBJECT) throw unsupported("functional interface type");
        JavaSourceEmitter.identifier(instruction.name);
        final Type sam = (Type) instruction.bsmArgs[0];
        final Type instantiated = (Type) instruction.bsmArgs[2];
        final Type[] samArgs = sam.getArgumentTypes(), actualArgs = instantiated.getArgumentTypes();
        final boolean bridge = names.instanceBridge(handle.getOwner(), handle.getName(), handle.getDesc());
        final Type[] originalArgs = Type.getArgumentTypes(handle.getDesc());
        final boolean staticized = names.staticizedInterfaceHelper(handle.getOwner(), handle.getName(), handle.getDesc());
        final Type[] implArgs;
        if (staticized) {
            implArgs = new Type[originalArgs.length + 1];
            implArgs[0] = Type.getObjectType(handle.getOwner());
            System.arraycopy(originalArgs, 0, implArgs, 1, originalArgs.length);
        }
        else implArgs = bridge ? java.util.Arrays.copyOfRange(originalArgs, 1, originalArgs.length) : originalArgs;
        final boolean instance = !staticized && (instanceHandle(handle) || bridge);
        if (samArgs.length != actualArgs.length ||
            captures.length + samArgs.length != implArgs.length + (instance ? 1 : 0))
            throw unsupported("implementation arity");
        final List<ILFunction.Expression> inputs = new ArrayList<>();
        java.util.Collections.addAll(inputs, captures);
        final List<Type> markers = intersectionTypes(instruction);
        final StringBuilder lambda = new StringBuilder("((").append(names.javaType(functional));
        for (final Type marker : markers)
            lambda.append(" & ").append(names.javaType(marker));
        lambda.append(") ((");
        for (int i = 0; i < samArgs.length; i++) {
            if (i > 0) lambda.append(", ");
            final String parameter = "lambdaArg" + i;
            lambda.append(parameter);
            inputs.add(adapt(new ILFunction.Value(samArgs[i], parameter), actualArgs[i]));
        }
        lambda.append(") -> ");
        final Type declaringType = Type.getObjectType(handle.getOwner());
        final String target;
        if (instance) {
            if (handle.getTag() == H_INVOKESPECIAL &&
                (!owner.equals(handle.getOwner()) || !names.privateMethod(owner, handle.getName(), handle.getDesc())))
                throw unsupported("non-private special implementation");
            target = "(" + adapt(inputs.remove(0), declaringType).render() + ")";
        }
        else target = names.javaType(declaringType);

        final List<ILFunction.Expression> args = new ArrayList<>();
        for (int i = 0; i < implArgs.length; i++) args.add(adapt(inputs.get(i), implArgs[i]));
        final ILFunction.Expression call;
        if (handle.getTag() == H_NEWINVOKESPECIAL) {
            if (!"<init>".equals(handle.getName()) || !Type.VOID_TYPE.equals(Type.getReturnType(handle.getDesc())))
                throw unsupported("constructor handle");
            call = new ILFunction.NewObject(names.constructionType(declaringType), declaringType, args);
        }
        else {
            call = new ILFunction.Call(Type.getReturnType(handle.getDesc()), target,
                names.methodName(handle.getOwner(), handle.getName(), handle.getDesc()), args);
        }

        if (Type.VOID_TYPE.equals(sam.getReturnType())) {
            if (!Type.VOID_TYPE.equals(instantiated.getReturnType())) throw unsupported("instantiated void return");
            lambda.append("{ ").append(call.render()).append("; }");
        }
        else {
            if (Type.VOID_TYPE.equals(call.type()) || Type.VOID_TYPE.equals(instantiated.getReturnType()))
                throw unsupported("missing lambda return value");
            lambda.append(adapt(adapt(call, instantiated.getReturnType()), sam.getReturnType()).render());
        }
        final String expression = lambda.append("))").toString();
        // The JVM operand type is the primary functional interface, not the
        // source intersection. Narrow to it before overload resolution.
        return new ILFunction.Value(functional, markers.isEmpty() ? expression :
            "((" + names.javaType(functional) + ") " + expression + ")");
    }

    private ILFunction.Expression adapt(final ILFunction.Expression value, final Type to) {
        final Type from = value.type();
        if (from.equals(to)) return value;
        if (Type.VOID_TYPE.equals(from) || Type.VOID_TYPE.equals(to)) throw unsupported("void adaptation");
        if (reference(from) && reference(to))
            return cast(value, to);
        if (!reference(from) && reference(to)) {
            final Type boxed = wrapper(from);
            final ILFunction.Expression result = new ILFunction.Value(boxed,
                names.javaType(boxed) + ".valueOf(" + value.render() + ")");
            return boxed.equals(to) ? result : cast(result, to);
        }
        if (reference(from)) {
            Type primitive = null;
            for (final Type candidate : new Type[] {Type.BOOLEAN_TYPE, Type.BYTE_TYPE, Type.CHAR_TYPE, Type.SHORT_TYPE,
                    Type.INT_TYPE, Type.LONG_TYPE, Type.FLOAT_TYPE, Type.DOUBLE_TYPE}) {
                if (wrapper(candidate).equals(from)) { primitive = candidate; break; }
            }
            if (primitive == null) primitive = to;
            final Type boxed = wrapper(primitive);
            final String receiver = boxed.equals(from) ? value.render() : cast(value, boxed).render();
            return adapt(new ILFunction.Value(primitive, "(" + receiver + ")." + primitive.getClassName() + "Value()"), to);
        }
        if (!widening(from, to)) throw unsupported("primitive adaptation " + from + " to " + to);
        return cast(value, to);
    }

    private ILFunction.Expression cast(final ILFunction.Expression value, final Type to) {
        return new ILFunction.Value(to, "((" + names.javaType(to) + ") " + value.render() + ")");
    }

    private static boolean reference(final Type type) {
        return type.getSort() == Type.OBJECT || type.getSort() == Type.ARRAY;
    }

    private static Type wrapper(final Type type) {
        final String name;
        switch (type.getSort()) {
            case Type.BOOLEAN: name = "Boolean"; break;
            case Type.BYTE: name = "Byte"; break;
            case Type.CHAR: name = "Character"; break;
            case Type.SHORT: name = "Short"; break;
            case Type.INT: name = "Integer"; break;
            case Type.LONG: name = "Long"; break;
            case Type.FLOAT: name = "Float"; break;
            case Type.DOUBLE: name = "Double"; break;
            default: throw unsupported("boxing " + type);
        }
        return Type.getObjectType("java/lang/" + name);
    }

    private static boolean widening(final Type from, final Type to) {
        final int f = from.getSort(), t = to.getSort();
        if (f == Type.BOOLEAN || t == Type.BOOLEAN || t == Type.CHAR) return false;
        if (f == Type.CHAR) return t >= Type.INT && t <= Type.DOUBLE;
        return t > f && t <= Type.DOUBLE;
    }

    private static UnsupportedOperationException unsupported(final String reason) {
        return new UnsupportedOperationException("Modern engine: unsupported lambda " + reason);
    }
}
