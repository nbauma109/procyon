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

import java.util.*;

import static org.objectweb.asm.Opcodes.*;

/** Recognizes compiler-generated enum machinery and verified constructor/constant-body shapes. */
final class EnumLowering {
    private final Set<FieldNode> fields = new HashSet<>();
    private final Set<MethodNode> methods = new HashSet<>();
    final List<String> constants = new ArrayList<>();
    final Map<String, List<String>> constantArguments = new LinkedHashMap<>();
    final Map<String, ClassNode> constantBodies = new LinkedHashMap<>();
    private final Map<ClassNode, MethodNode> bodyConstructors = new LinkedHashMap<>();
    private final Map<String, Integer> assignments = new LinkedHashMap<>();
    private final Set<String> writableInstanceFields = new HashSet<>();
    final Set<String> constructorSentinels = new HashSet<>();
    private final Type[] sourceParameters;
    final String backingField;
    private final String owner, descriptor, array;

    EnumLowering(final ClassNode type, final Map<String, ClassNode> types, final JavaTypeNames names,
                 final Set<String> verifiedSwitchMaps) {
        owner = type.name;
        descriptor = "L" + owner + ";";
        array = "[" + descriptor;
        if (!"java/lang/Enum".equals(type.superName) ||
            (type.access & (ACC_ENUM | ACC_INTERFACE)) != ACC_ENUM)
            throw unsupported("class flags");
        final StringBuilder signature = new StringBuilder("Ljava/lang/Enum<").append(descriptor).append(">;");
        for (final String iface : type.interfaces) signature.append('L').append(iface).append(';');
        if (!signature.toString().equals(type.signature)) throw unsupported("generic declaration");

        final Map<String, FieldNode> enumFields = new LinkedHashMap<>();
        FieldNode backing = null;
        for (final FieldNode field : type.fields) {
            if ((field.access & ACC_ENUM) != 0) {
                if (field.access != (ACC_ENUM | ACC_PUBLIC | ACC_STATIC | ACC_FINAL) ||
                    !descriptor.equals(field.desc) || !plain(field) || enumFields.put(field.name, field) != null)
                    throw unsupported("constant field " + field.name);
                JavaSourceEmitter.identifier(field.name);
                fields.add(field);
            }
            else if (field.access == (ACC_PRIVATE | ACC_STATIC | ACC_FINAL | ACC_SYNTHETIC) &&
                     array.equals(field.desc)) {
                if (backing != null || !plain(field)) throw unsupported("values field");
                backing = field;
                fields.add(field);
            }
        }
        if (backing == null) throw unsupported("missing values field");
        backingField = backing.name;

        final List<MethodNode> constructors = new ArrayList<>();
        for (final MethodNode method : type.methods)
            if ("<init>".equals(method.name) && (method.access & ACC_SYNTHETIC) == 0) constructors.add(method);
        if (constructors.size() != 1) throw unsupported("multiple source constructors");
        final MethodNode ctor = constructors.get(0);
        final Type[] parameters = Type.getArgumentTypes(ctor.desc);
        if (parameters.length < 2 || !Type.getObjectType("java/lang/String").equals(parameters[0]) ||
            !Type.INT_TYPE.equals(parameters[1]) || ctor.access != ACC_PRIVATE)
            throw unsupported("hidden constructor parameters");
        sourceParameters = Arrays.copyOfRange(parameters, 2, parameters.length);
        if (ctor.signature != null && !Type.getMethodDescriptor(Type.VOID_TYPE, sourceParameters).equals(ctor.signature))
            throw unsupported("constructor generic signature");
        Cursor c = cursor(ctor);
        c.var(ALOAD, 0); c.var(ALOAD, 1); c.var(ILOAD, 2);
        c.call(INVOKESPECIAL, "java/lang/Enum", "<init>", "(Ljava/lang/String;I)V");
        // Preserve the common direct field initializers, using JVM slots
        // rather than matching by type (source parameters may also be String,int).
        final Map<Integer, Integer> sourceSlots = new HashMap<>();
        int slot = 3;
        for (int i = 0; i < sourceParameters.length; i++) {
            sourceSlots.put(slot, i);
            slot += sourceParameters[i].getSize();
        }
        while (c.peek() == ALOAD) {
            c.var(ALOAD, 0);
            final AbstractInsnNode load = c.next();
            if (!(load instanceof VarInsnNode) || !sourceSlots.containsKey(((VarInsnNode) load).var))
                throw unsupported("constructor source parameter");
            final int argument = sourceSlots.get(((VarInsnNode) load).var);
            if (load.getOpcode() != sourceParameters[argument].getOpcode(ILOAD)) throw unsupported("constructor load");
            final AbstractInsnNode put = c.next();
            if (!(put instanceof FieldInsnNode) || put.getOpcode() != PUTFIELD) throw unsupported("constructor field assignment");
            final FieldInsnNode write = (FieldInsnNode) put;
            if (!owner.equals(write.owner) || !sourceParameters[argument].getDescriptor().equals(write.desc) ||
                assignments.putIfAbsent(write.name, argument) != null) throw unsupported("constructor field descriptor");
            final FieldNode declared = type.fields.stream().filter(f -> f.name.equals(write.name) && f.desc.equals(write.desc))
                .findFirst().orElseThrow(() -> unsupported("constructor field missing"));
            if ((declared.access & ACC_STATIC) != 0 || !plain(declared)) throw unsupported("constructor field metadata");
            writableInstanceFields.add(write.name);
        }
        c.op(RETURN); c.end();
        methods.add(ctor);

        // Older javac/ECJ pass an extra null dummy to a synthetic access
        // constructor. Require an exact forwarding body and a verified
        // constant-specific constructor call before dropping it.
        final Map<String, MethodNode> bridges = new LinkedHashMap<>();
        for (final MethodNode method : type.methods) {
            if (!"<init>".equals(method.name) || method == ctor) continue;
            final Type[] bridgeParams = Type.getArgumentTypes(method.desc);
            if (method.access != ACC_SYNTHETIC || method.signature != null ||
                bridgeParams.length != parameters.length + 1 ||
                !Arrays.equals(parameters, Arrays.copyOf(bridgeParams, parameters.length)) ||
                bridgeParams[parameters.length].getSort() != Type.OBJECT)
                throw unsupported("constructor bridge descriptor");
            final String dummy = bridgeParams[parameters.length].getInternalName();
            if (!dummy.equals(owner)) {
                final ClassNode sentinel = types.get(dummy);
                if (sentinel == null || sentinel.access != (ACC_SYNTHETIC | ACC_SUPER) ||
                    (!verifiedSwitchMaps.contains(dummy) && (!sentinel.fields.isEmpty() || !sentinel.methods.isEmpty())) ||
                    !sentinel.interfaces.isEmpty() || !"java/lang/Object".equals(sentinel.superName))
                    throw unsupported("constructor bridge dummy type");
                constructorSentinels.add(dummy);
            }
            final Cursor bridge = cursor(method);
            bridge.var(ALOAD, 0);
            int bridgeSlot = 1;
            for (final Type parameter : parameters) {
                bridge.var(parameter.getOpcode(ILOAD), bridgeSlot);
                bridgeSlot += parameter.getSize();
            }
            bridge.call(INVOKESPECIAL, owner, "<init>", ctor.desc);
            bridge.op(RETURN); bridge.end();
            bridges.put(method.desc, method);
        }

        final MethodNode initializer = find(type, "<clinit>", "()V");
        if (initializer.access != ACC_STATIC || initializer.signature != null)
            throw unsupported("initializer flags");
        c = cursor(initializer);
        for (int ordinal = 0; ordinal < enumFields.size(); ordinal++) {
            final AbstractInsnNode allocation = c.next();
            if (!(allocation instanceof TypeInsnNode) || allocation.getOpcode() != NEW)
                throw unsupported("constant allocation");
            final String allocated = ((TypeInsnNode) allocation).desc;
            c.op(DUP);
            final Object name = c.constant();
            if (!(name instanceof String) || !enumFields.containsKey(name) || constants.contains(name))
                throw unsupported("constant name");
            constants.add((String) name);
            c.integer(ordinal);
            final List<String> arguments = new ArrayList<>();
            for (final Type parameter : sourceParameters) arguments.add(c.argument(parameter, names));
            constantArguments.put((String) name, arguments);
            c.call(INVOKESPECIAL, allocated, "<init>", ctor.desc);
            if (!owner.equals(allocated)) {
                final ClassNode body = types.get(allocated);
                if (body == null || !owner.equals(body.superName) ||
                    !allocated.equals(owner + "$" + (constantBodies.size() + 1)) ||
                    constantBodies.containsValue(body)) throw unsupported("constant-specific subclass");
                verifyBody(body, ctor, parameters, bridges);
                constantBodies.put((String) name, body);
            }
            c.field(PUTSTATIC, owner, (String) name, descriptor);
        }

        if (constantBodies.isEmpty() != ((type.access & ACC_FINAL) != 0))
            throw unsupported("enum final flag");
        if (!empty(type.permittedSubclasses) &&
            !new HashSet<>(type.permittedSubclasses).equals(new HashSet<>(constantBodies.values().stream()
                .map(b -> b.name).collect(java.util.stream.Collectors.toList()))))
            throw unsupported("enum permitted subclasses");
        for (final ClassNode child : types.values())
            if (owner.equals(child.superName) && !constantBodies.containsValue(child))
                throw unsupported("unreferenced constant subclass");
        if (bridges.values().stream().anyMatch(m -> !methods.contains(m))) throw unsupported("unused constructor bridge");
        // JDK 9+ javac factors the array construction into a synthetic helper;
        // earlier javac and ECJ construct it directly in <clinit>.
        if (c.peek() == INVOKESTATIC) {
            final AbstractInsnNode instruction = c.next();
            if (!(instruction instanceof MethodInsnNode)) throw unsupported("values factory");
            final MethodInsnNode call = (MethodInsnNode) instruction;
            if (call.itf || !owner.equals(call.owner) || !("()" + array).equals(call.desc))
                throw unsupported("values factory");
            final MethodNode helper = find(type, call.name, call.desc);
            if (helper.access != (ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC) || helper.signature != null)
                throw unsupported("values factory flags");
            final Cursor h = cursor(helper);
            array(h); h.op(ARETURN); h.end();
            methods.add(helper);
        }
        else array(c);
        c.field(PUTSTATIC, owner, backingField, array); c.op(RETURN); c.end();
        methods.add(initializer);

        final MethodNode values = find(type, "values", "()" + array);
        final MethodNode valueOf = find(type, "valueOf", "(Ljava/lang/String;)" + descriptor);
        for (final MethodNode method : Arrays.asList(values, valueOf))
            if (method.access != (ACC_PUBLIC | ACC_STATIC) || method.signature != null)
                throw unsupported("implicit method flags");
        c = cursor(values);
        c.field(GETSTATIC, owner, backingField, array);
        if (c.peek() == INVOKEVIRTUAL) {
            c.call(INVOKEVIRTUAL, array, "clone", "()Ljava/lang/Object;");
            c.type(CHECKCAST, array);
        }
        else {
            // ECJ returns a fresh array using System.arraycopy.
            c.op(DUP); c.var(ASTORE, 0); c.integer(0); c.var(ALOAD, 0);
            c.op(ARRAYLENGTH); c.op(DUP); c.var(ISTORE, 1);
            c.type(ANEWARRAY, owner); c.op(DUP); c.var(ASTORE, 2);
            c.integer(0); c.var(ILOAD, 1);
            c.call(INVOKESTATIC, "java/lang/System", "arraycopy", "(Ljava/lang/Object;ILjava/lang/Object;II)V");
            c.var(ALOAD, 2);
        }
        c.op(ARETURN); c.end();
        c = cursor(valueOf);
        if (!Type.getObjectType(owner).equals(c.constant())) throw unsupported("valueOf class");
        c.var(ALOAD, 0);
        c.call(INVOKESTATIC, "java/lang/Enum", "valueOf", "(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/Enum;");
        c.type(CHECKCAST, owner); c.op(ARETURN); c.end();
        methods.add(values); methods.add(valueOf);
    }

    private void verifyBody(final ClassNode body, final MethodNode ctor, final Type[] parameters,
                            final Map<String, MethodNode> bridges) {
        if ((body.access & ~(ACC_ENUM | ACC_FINAL | ACC_SUPER)) != 0 || (body.access & ACC_ENUM) == 0 ||
            !owner.equals(body.outerClass) || body.outerMethod != null || body.signature != null ||
            !body.fields.isEmpty() || !body.interfaces.isEmpty() ||
            !empty(body.visibleAnnotations) || !empty(body.invisibleAnnotations) ||
            !empty(body.visibleTypeAnnotations) || !empty(body.invisibleTypeAnnotations) || !empty(body.attrs))
            throw unsupported("constant subclass structure");
        final MethodNode constructor = find(body, "<init>", ctor.desc);
        if ((constructor.access & ~ACC_PRIVATE) != 0 || constructor.signature != null ||
            body.methods.stream().filter(m -> "<init>".equals(m.name)).count() != 1)
            throw unsupported("constant subclass constructor");
        final Cursor c = cursor(constructor);
        c.var(ALOAD, 0);
        int slot = 1;
        for (final Type parameter : parameters) {
            c.var(parameter.getOpcode(ILOAD), slot);
            slot += parameter.getSize();
        }
        if (c.peek() == ACONST_NULL) {
            c.op(ACONST_NULL);
            final AbstractInsnNode instruction = c.next();
            if (!(instruction instanceof MethodInsnNode)) throw unsupported("constant subclass bridge");
            final MethodInsnNode call = (MethodInsnNode) instruction;
            final MethodNode bridge = bridges.get(call.desc);
            if (bridge == null || call.getOpcode() != INVOKESPECIAL || call.itf ||
                !owner.equals(call.owner) || !"<init>".equals(call.name)) throw unsupported("constant subclass bridge");
            methods.add(bridge);
        }
        else c.call(INVOKESPECIAL, owner, "<init>", ctor.desc);
        c.op(RETURN); c.end();
        bodyConstructors.put(body, constructor);
    }

    boolean assignedInstanceField(final FieldNode field) { return writableInstanceFields.contains(field.name); }

    void emitConstructor(final StringBuilder out, final String simpleName, final JavaTypeNames names) {
        if (sourceParameters.length == 0 && assignments.isEmpty()) return;
        out.append("    private ").append(simpleName).append('(');
        for (int i = 0; i < sourceParameters.length; i++) {
            if (i != 0) out.append(", ");
            out.append(names.javaType(sourceParameters[i])).append(" p").append(i);
        }
        out.append(") {\n");
        for (final Map.Entry<String, Integer> assignment : assignments.entrySet())
            out.append("        this.").append(assignment.getKey()).append(" = p").append(assignment.getValue()).append(";\n");
        out.append("    }\n");
    }

    void emitBody(final ClassNode body, final StringBuilder out, final JavaTypeNames names) {
        for (final MethodNode method : body.methods) {
            if (method == bodyConstructors.get(body)) continue;
            if (method.name.startsWith("<") || method.signature != null ||
                (method.access & ~(ACC_PUBLIC | ACC_PROTECTED | ACC_FINAL | ACC_SYNCHRONIZED)) != 0)
                throw unsupported("constant-specific method " + method.name);
            // Metadata checks, but the ILReader may handle a typed catch body.
            if (!empty(method.visibleAnnotations) || !empty(method.invisibleAnnotations) ||
                !empty(method.visibleTypeAnnotations) || !empty(method.invisibleTypeAnnotations) ||
                method.visibleParameterAnnotations != null || method.invisibleParameterAnnotations != null ||
                !empty(method.visibleLocalVariableAnnotations) || !empty(method.invisibleLocalVariableAnnotations) ||
                method.annotationDefault != null || !empty(method.attrs)) throw unsupported("constant-specific method metadata");
            final ILFunction function = new ILReader(body.name, owner, method, names).read();
            out.append("        ");
            if ((method.access & ACC_PUBLIC) != 0) out.append("public ");
            if ((method.access & ACC_PROTECTED) != 0) out.append("protected ");
            if ((method.access & ACC_FINAL) != 0) out.append("final ");
            if ((method.access & ACC_SYNCHRONIZED) != 0) out.append("synchronized ");
            out.append(names.javaType(Type.getReturnType(method.desc))).append(' ').append(names.methodName(body.name, method.name, method.desc)).append('(');
            final Type[] parameters = Type.getArgumentTypes(method.desc);
            for (int i = 0; i < parameters.length; i++) {
                if (i != 0) out.append(", ");
                out.append(names.javaType(parameters[i])).append(" p").append(i);
            }
            out.append(')');
            if (!empty(method.exceptions)) {
                out.append(" throws ");
                for (int i = 0; i < method.exceptions.size(); i++) {
                    if (i != 0) out.append(", ");
                    out.append(names.javaType(Type.getObjectType(method.exceptions.get(i))));
                }
            }
            out.append(" {\n");
            ILFunction.emitAll(function.locals, out, "            ");
            ILFunction.emitAll(function.body, out, "            ");
            out.append("        }\n");
        }
    }

    private void array(final Cursor c) {
        c.integer(constants.size()); c.type(ANEWARRAY, owner);
        for (int i = 0; i < constants.size(); i++) {
            c.op(DUP); c.integer(i); c.field(GETSTATIC, owner, constants.get(i), descriptor); c.op(AASTORE);
        }
    }

    boolean implicit(final FieldNode field) { return fields.contains(field); }
    boolean implicit(final MethodNode method) { return methods.contains(method); }

    /** Do not remove private implementation members if another method directly references them. */
    void verifyReferences(final Collection<ClassNode> types, final ClassNode declaration) {
        for (final ClassNode type : types) for (final MethodNode method : type.methods) {
            if ((type == declaration && methods.contains(method)) || bodyConstructors.get(type) == method) continue;
            for (final AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof FieldInsnNode) {
                    final FieldInsnNode field = (FieldInsnNode) instruction;
                    if (owner.equals(field.owner) && backingField.equals(field.name)) throw unsupported("explicit values field reference");
                }
                if (instruction instanceof TypeInsnNode && constructorSentinels.contains(((TypeInsnNode) instruction).desc))
                    throw unsupported("explicit constructor sentinel reference");
                if (instruction instanceof MethodInsnNode) {
                    final MethodInsnNode call = (MethodInsnNode) instruction;
                    if (constructorSentinels.contains(call.owner)) throw unsupported("explicit constructor sentinel call");
                    if (owner.equals(call.owner) && hiddenMethod(call.name, call.desc)) throw unsupported("explicit enum helper reference");
                }
                if (instruction instanceof InvokeDynamicInsnNode) {
                    final InvokeDynamicInsnNode indy = (InvokeDynamicInsnNode) instruction;
                    checkHandle(indy.bsm);
                    for (final Object argument : indy.bsmArgs) checkHandle(argument);
                }
                if (instruction instanceof LdcInsnNode) checkHandle(((LdcInsnNode) instruction).cst);
            }
        }
    }

    private boolean hiddenMethod(final String name, final String desc) {
        return methods.stream().anyMatch(m -> m.name.equals(name) && m.desc.equals(desc) &&
            (m.access & ACC_PRIVATE) != 0);
    }

    private void checkHandle(final Object value) {
        if (!(value instanceof org.objectweb.asm.Handle)) return;
        final org.objectweb.asm.Handle handle = (org.objectweb.asm.Handle) value;
        if (constructorSentinels.contains(handle.getOwner())) throw unsupported("explicit constructor sentinel handle");
        if (owner.equals(handle.getOwner()) && (backingField.equals(handle.getName()) ||
            hiddenMethod(handle.getName(), handle.getDesc()))) throw unsupported("explicit enum implementation handle");
    }

    private MethodNode find(final ClassNode type, final String name, final String desc) {
        return type.methods.stream().filter(m -> name.equals(m.name) && desc.equals(m.desc)).findFirst()
            .orElseThrow(() -> unsupported("missing member " + name));
    }

    private Cursor cursor(final MethodNode method) {
        if (!empty(method.exceptions) || !empty(method.tryCatchBlocks) || !empty(method.attrs) ||
            !empty(method.visibleAnnotations) || !empty(method.invisibleAnnotations) ||
            !empty(method.visibleTypeAnnotations) || !empty(method.invisibleTypeAnnotations) ||
            !empty(method.visibleLocalVariableAnnotations) || !empty(method.invisibleLocalVariableAnnotations) ||
            method.visibleParameterAnnotations != null || method.invisibleParameterAnnotations != null ||
            method.annotationDefault != null) throw unsupported("method metadata " + method.name);
        return new Cursor(method);
    }

    private static boolean plain(final FieldNode f) {
        return f.value == null && f.signature == null && empty(f.attrs) &&
            empty(f.visibleAnnotations) && empty(f.invisibleAnnotations) &&
            empty(f.visibleTypeAnnotations) && empty(f.invisibleTypeAnnotations);
    }

    private static boolean empty(final Collection<?> values) { return values == null || values.isEmpty(); }
    private UnsupportedOperationException unsupported(final String feature) {
        return new UnsupportedOperationException("Modern engine: unsupported enum " + owner + ": " + feature);
    }

    private final class Cursor {
        private final List<AbstractInsnNode> code = new ArrayList<>();
        private final String method;
        private int index;
        Cursor(final MethodNode method) {
            this.method = method.name;
            for (final AbstractInsnNode instruction : method.instructions) {
                if (!empty(instruction.visibleTypeAnnotations) || !empty(instruction.invisibleTypeAnnotations))
                    throw unsupported("instruction annotations");
                if (instruction.getOpcode() >= 0) code.add(instruction);
            }
        }
        int peek() { return index < code.size() ? code.get(index).getOpcode() : -1; }
        AbstractInsnNode next() {
            if (index >= code.size()) throw unsupported("truncated " + method);
            return code.get(index++);
        }
        void require(final boolean condition) { if (!condition) throw unsupported("unexpected " + method + " instruction " + (index - 1)); }
        void op(final int opcode) { require(next().getOpcode() == opcode); }
        void end() { require(index == code.size()); }
        void var(final int opcode, final int slot) {
            final AbstractInsnNode i = next();
            require(i.getOpcode() == opcode && i instanceof VarInsnNode && ((VarInsnNode) i).var == slot);
        }
        void type(final int opcode, final String name) {
            final AbstractInsnNode i = next();
            require(i.getOpcode() == opcode && i instanceof TypeInsnNode && name.equals(((TypeInsnNode) i).desc));
        }
        void field(final int opcode, final String owner, final String name, final String desc) {
            final AbstractInsnNode i = next();
            require(i.getOpcode() == opcode && i instanceof FieldInsnNode && owner.equals(((FieldInsnNode) i).owner) &&
                name.equals(((FieldInsnNode) i).name) && desc.equals(((FieldInsnNode) i).desc));
        }
        void call(final int opcode, final String owner, final String name, final String desc) {
            final AbstractInsnNode i = next();
            require(i.getOpcode() == opcode && i instanceof MethodInsnNode && !((MethodInsnNode) i).itf &&
                owner.equals(((MethodInsnNode) i).owner) && name.equals(((MethodInsnNode) i).name) && desc.equals(((MethodInsnNode) i).desc));
        }
        Object constant() {
            final AbstractInsnNode i = next();
            require(i instanceof LdcInsnNode);
            return ((LdcInsnNode) i).cst;
        }
        String argument(final Type type, final JavaTypeNames names) {
            final AbstractInsnNode instruction = next();
            final int opcode = instruction.getOpcode();
            final Object value;
            if (opcode == ACONST_NULL && (type.getSort() == Type.OBJECT || type.getSort() == Type.ARRAY))
                return "(" + names.javaType(type) + ") null";
            if (opcode >= ICONST_M1 && opcode <= ICONST_5) value = opcode - ICONST_0;
            else if (opcode == BIPUSH || opcode == SIPUSH) value = ((IntInsnNode) instruction).operand;
            else if (opcode == LCONST_0 || opcode == LCONST_1) value = (long) (opcode - LCONST_0);
            else if (opcode >= FCONST_0 && opcode <= FCONST_2) value = (float) (opcode - FCONST_0);
            else if (opcode == DCONST_0 || opcode == DCONST_1) value = (double) (opcode - DCONST_0);
            else if (opcode == LDC) value = ((LdcInsnNode) instruction).cst;
            else throw unsupported("nonliteral constant constructor argument");
            final ILFunction.Expression literal = ILReader.literal(value);
            if (type.equals(literal.type())) return literal.render();
            if (value instanceof Integer && StackType.of(type) == StackType.I4) {
                if (type.equals(Type.BOOLEAN_TYPE)) return (((Integer) value & 1) != 0) ? "true" : "false";
                return "(" + names.javaType(type) + ") " + literal.render();
            }
            if (value instanceof String && type.equals(Type.getObjectType("java/lang/Object")))
                return "(java.lang.Object) " + literal.render();
            throw unsupported("constant constructor argument type");
        }
        void integer(final int value) {
            final AbstractInsnNode i = next();
            final int op = i.getOpcode();
            require((op >= ICONST_M1 && op <= ICONST_5 && op - ICONST_0 == value) ||
                ((op == BIPUSH || op == SIPUSH) && ((IntInsnNode) i).operand == value) ||
                (op == LDC && Integer.valueOf(value).equals(((LdcInsnNode) i).cst)));
        }
    }
}
