package com.strobel.decompiler.modern;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.util.*;

import static org.objectweb.asm.Opcodes.*;

/** Recognizes compiler-generated members of enums without constant-specific subclasses. */
final class EnumLowering {
    private final Set<FieldNode> fields = new HashSet<>();
    private final Set<MethodNode> methods = new HashSet<>();
    final List<String> constants = new ArrayList<>();
    final String backingField;
    private final String owner, descriptor, array;

    EnumLowering(final ClassNode type) {
        owner = type.name;
        descriptor = "L" + owner + ";";
        array = "[" + descriptor;
        if (!"java/lang/Enum".equals(type.superName) ||
            (type.access & (ACC_ENUM | ACC_FINAL | ACC_ABSTRACT | ACC_INTERFACE)) != (ACC_ENUM | ACC_FINAL))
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

        final MethodNode ctor = find(type, "<init>", "(Ljava/lang/String;I)V");
        if (ctor.access != ACC_PRIVATE || (ctor.signature != null && !"()V".equals(ctor.signature)))
            throw unsupported("constructor flags");
        Cursor c = cursor(ctor);
        c.var(ALOAD, 0); c.var(ALOAD, 1); c.var(ILOAD, 2);
        c.call(INVOKESPECIAL, "java/lang/Enum", "<init>", "(Ljava/lang/String;I)V");
        c.op(RETURN); c.end();
        methods.add(ctor);
        if (type.methods.stream().filter(m -> "<init>".equals(m.name)).count() != 1)
            throw unsupported("additional constructors");

        final MethodNode initializer = find(type, "<clinit>", "()V");
        if (initializer.access != ACC_STATIC || initializer.signature != null)
            throw unsupported("initializer flags");
        c = cursor(initializer);
        for (int ordinal = 0; ordinal < enumFields.size(); ordinal++) {
            c.type(NEW, owner); c.op(DUP);
            final Object name = c.constant();
            if (!(name instanceof String) || !enumFields.containsKey(name) || constants.contains(name))
                throw unsupported("constant name");
            constants.add((String) name);
            c.integer(ordinal);
            c.call(INVOKESPECIAL, owner, "<init>", "(Ljava/lang/String;I)V");
            c.field(PUTSTATIC, owner, (String) name, descriptor);
        }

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
            if (type == declaration && methods.contains(method)) continue;
            for (final AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof FieldInsnNode) {
                    final FieldInsnNode field = (FieldInsnNode) instruction;
                    if (owner.equals(field.owner) && backingField.equals(field.name)) throw unsupported("explicit values field reference");
                }
                if (instruction instanceof MethodInsnNode) {
                    final MethodInsnNode call = (MethodInsnNode) instruction;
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
        void integer(final int value) {
            final AbstractInsnNode i = next();
            final int op = i.getOpcode();
            require((op >= ICONST_M1 && op <= ICONST_5 && op - ICONST_0 == value) ||
                ((op == BIPUSH || op == SIPUSH) && ((IntInsnNode) i).operand == value) ||
                (op == LDC && Integer.valueOf(value).equals(((LdcInsnNode) i).cst)));
        }
    }
}
