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
import org.objectweb.asm.tree.MethodNode;
import javax.lang.model.SourceVersion;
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
    /** Names already in scope where the lambda is written. */
    private final java.util.Set<String> enclosing;

    LambdaLowering(final JavaTypeNames names, final String owner, final java.util.Set<String> enclosing) {
        this.enclosing = enclosing;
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
        final StringBuilder targetType = new StringBuilder(names.javaType(functional));
        for (final Type marker : markers)
            targetType.append(" & ").append(names.javaType(marker));
        final MethodNode helper = serializable(instruction) ? null : names.inlinableHelper(owner, handle);
        final String[] parameterNames = lambdaNames(helper, captures, samArgs.length);
        final StringBuilder lambda = new StringBuilder();
        if (samArgs.length != 1) lambda.append('(');
        for (int i = 0; i < samArgs.length; i++) {
            if (i > 0) lambda.append(", ");
            lambda.append(parameterNames[i]);
            inputs.add(adapt(new ILFunction.Value(samArgs[i], parameterNames[i]), actualArgs[i]));
        }
        if (samArgs.length != 1) lambda.append(')');
        lambda.append(" -> ");
        final Type declaringType = Type.getObjectType(handle.getOwner());
        final String target;
        if (instance) {
            if (handle.getTag() == H_INVOKESPECIAL &&
                (!owner.equals(handle.getOwner()) || !names.privateMethod(owner, handle.getName(), handle.getDesc())))
                throw unsupported("non-private special implementation");
            target = Precedence.operand(adapt(inputs.remove(0), declaringType).render());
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

        final boolean isVoid = Type.VOID_TYPE.equals(sam.getReturnType());
        if (isVoid && !Type.VOID_TYPE.equals(instantiated.getReturnType()))
            throw unsupported("instantiated void return");
        // The compiler's own body, when it is one expression.
        final String inlined = helper == null || instance && !"this".equals(target) ? null :
            inline(helper, handle, args, inputs, isVoid, parameterNames);
        if (isVoid) {
            if (inlined != null) lambda.append(inlined);
            else lambda.append("{ ").append(call.render()).append("; }");
        }
        else {
            if (Type.VOID_TYPE.equals(call.type()) || Type.VOID_TYPE.equals(instantiated.getReturnType()))
                throw unsupported("missing lambda return value");
            final ILFunction.Expression body = inlined == null ? call :
                new ILFunction.Value(call.type(), inlined);
            // The value must suit a generic target too: convert to the
            // instantiated type, which any Object method then accepts.
            ILFunction.Expression value = reference(body.type()) &&
                names.widens(body.type(), instantiated.getReturnType()) ? body :
                adapt(body, instantiated.getReturnType());
            if (!"Ljava/lang/Object;".equals(sam.getReturnType().getDescriptor()))
                value = adapt(value, sam.getReturnType());
            lambda.append(Precedence.bare(value.render()));
        }
        final ILFunction.Expression result = new ILFunction.Lambda(functional, targetType.toString(),
            lambda.toString(), captures.length == 0 && !bridge && !staticized ? reference(handle, instantiated) : null);
        // The JVM operand type is the primary functional interface, not the
        // source intersection. Narrow to it before overload resolution.
        return markers.isEmpty() ? result : new ILFunction.Value(functional,
            "((" + names.javaType(functional) + ") " + result.render() + ")");
    }

    /** {@code Type::method}, when no argument or result needs adapting. */
    private String reference(final Handle handle, final Type instantiated) {
        final boolean isStatic = handle.getTag() == H_INVOKESTATIC;
        if (!isStatic && handle.getTag() != H_INVOKEVIRTUAL && handle.getTag() != H_INVOKEINTERFACE ||
            handle.getName().startsWith("lambda$")) return null;
        final Type declaring = Type.getObjectType(handle.getOwner());
        final List<Type> expected = new ArrayList<>();
        if (!isStatic) expected.add(declaring);
        java.util.Collections.addAll(expected, Type.getArgumentTypes(handle.getDesc()));
        if (!expected.equals(java.util.Arrays.asList(instantiated.getArgumentTypes())) ||
            !Type.getReturnType(handle.getDesc()).equals(instantiated.getReturnType()) ||
            !names.referenceable(handle.getOwner(), handle.getName(), expected.size())) return null;
        return names.javaType(declaring) + "::" +
            names.methodName(handle.getOwner(), handle.getName(), handle.getDesc());
    }

    /** The source names of the lambda's parameters, if they cannot clash. */
    private String[] lambdaNames(final MethodNode helper, final ILFunction.Expression[] captures, final int count) {
        final String[] result = new String[count];
        int next = 0;
        for (int i = 0; i < count; i++) {
            while (names.lambdaScope.contains("lambdaArg" + next)) next++;
            result[i] = "lambdaArg" + next++;
            if (helper == null || helper.parameters == null || helper.parameters.size() < count) continue;
            final String name = helper.parameters.get(helper.parameters.size() - count + i).name;
            if (SourceVersion.isIdentifier(name) && !SourceVersion.isKeyword(name) && !enclosing.contains(name) && !names.lambdaScope.contains(name) &&
                java.util.Arrays.stream(captures).noneMatch(c -> name.equals(c.render())))
                result[i] = name;
        }
        return result;
    }

    /** The helper's returned expression or only statement, with the lambda's
     * values in place of its parameters. */
    private String inline(final MethodNode helper, final Handle handle, final List<ILFunction.Expression> args,
                          final List<ILFunction.Expression> inputs, final boolean isVoid,
                          final String[] parameterNames) {
        final List<String> values = new ArrayList<>();
        for (final ILFunction.Expression arg : args) values.add(Precedence.operand(arg.render()));
        if (Type.getArgumentTypes(helper.desc).length != values.size() || !names.beginInlining(helper)) return null;
        final java.util.Set<String> added = new java.util.HashSet<>(enclosing);
        java.util.Collections.addAll(added, parameterNames);
        added.removeAll(names.lambdaScope);
        names.lambdaScope.addAll(added);
        try {
            final ILFunction body = new ILReader(owner, names.superName(owner), helper, names, values).read();
            if (!body.locals.isEmpty() || body.body.size() != (isVoid ? 2 : 1)) return null;
            final ILFunction.Statement last = body.body.get(body.body.size() - 1);
            if (!(last instanceof ILFunction.Return)) return null;
            final ILFunction.Expression value;
            if (isVoid) {
                if (((ILFunction.Return) last).value != null ||
                    !(body.body.get(0) instanceof ILFunction.ExpressionStatement)) return null;
                value = ((ILFunction.ExpressionStatement) body.body.get(0)).expression;
            }
            else value = ((ILFunction.Return) last).value;
            final String source = Precedence.bare(value.render());
            // A conversion of an argument must still happen, and exactly once.
            for (int i = 0; i < args.size(); i++) {
                if (args.get(i) == inputs.get(i) ||
                    args.get(i).render().equals(inputs.get(i).render())) continue;
                final int first = source.indexOf(values.get(i));
                if (first < 0 || source.indexOf(values.get(i), first + 1) >= 0 || source.contains(" ? ") ||
                    source.contains("&&") || source.contains("||")) return null;
            }
            names.inlined(helper);
            return source;
        }
        catch (UnsupportedOperationException kept) {
            return null;
        }
        finally {
            names.lambdaScope.removeAll(added);
            names.endInlining(helper);
        }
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
