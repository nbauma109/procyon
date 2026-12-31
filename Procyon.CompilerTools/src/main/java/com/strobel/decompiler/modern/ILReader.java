package com.strobel.decompiler.modern;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

import static org.objectweb.asm.Opcodes.*;

/** Imports a currently supported subset of JVM instructions into the new IR.
 *  Unsupported instructions are rejected, never sent to the classic optimizer.
 */
final class ILReader {
    private final Map<Integer, ILFunction.Expression> locals = new HashMap<>();
    private final Deque<ILFunction.Expression> stack = new ArrayDeque<>();
    private final MethodNode method;
    private final String owner;
    private final ILFunction function = new ILFunction();
    private int temporary;
    private ILFunction.Block block;

    ILReader(final String owner, final MethodNode method) {
        this.owner = owner;
        this.method = method;
        int slot = (method.access & ACC_STATIC) != 0 ? 0 : 1;
        if (slot != 0) locals.put(0, new ILFunction.Value(Type.getObjectType(owner), "this"));
        int argument = 0;
        for (final Type type : Type.getArgumentTypes(method.desc)) {
            locals.put(slot, new ILFunction.Value(type, "p" + argument++));
            slot += type.getSize();
        }
    }

    ILFunction read() {
        if (!method.tryCatchBlocks.isEmpty()) throw unsupported("exception handlers");
        final BlockBuilder graph = new BlockBuilder(method);
        if (graph.starts.isEmpty()) throw unsupported("empty method");
        function.constructor = "<init>".equals(method.name);
        if (function.constructor) verifyConstructor(graph);
        for (int i = 0; i < graph.starts.size(); i++) {
            block = new ILFunction.Block(i);
            function.blocks.add(block);
            final int start = function.constructor && i == 0 ? 2 : graph.starts.get(i);
            for (int index = start; index < graph.end(i); index++)
                importInstruction(graph, graph.code.get(index));
            requireEmptyStack();
            final int last = graph.code.get(graph.end(i) - 1).getOpcode();
            if (!(graph.code.get(graph.end(i) - 1) instanceof JumpInsnNode) && !BlockBuilder.terminal(last)) {
                if (i + 1 == graph.starts.size()) throw unsupported("fallthrough out of method");
                block.taken = i + 1;
            }
        }
        function.body = new ControlFlowStructurer(function.blocks).structure();
        return function;
    }

    private void importInstruction(final BlockBuilder graph, final AbstractInsnNode instruction) {
        final int op = instruction.getOpcode();
        switch (op) {
            case NOP: break;
            case ILOAD: case LLOAD: case FLOAD: case DLOAD: case ALOAD:
                load((VarInsnNode) instruction); break;
            case ISTORE: case LSTORE: case FSTORE: case DSTORE: case ASTORE:
                store((VarInsnNode) instruction); break;
            case IINC:
                increment((IincInsnNode) instruction); break;
            case ICONST_M1: case ICONST_0: case ICONST_1: case ICONST_2:
            case ICONST_3: case ICONST_4: case ICONST_5:
                constant(op - ICONST_0); break;
            case LCONST_0: case LCONST_1: constant((long) (op - LCONST_0)); break;
            case FCONST_0: case FCONST_1: case FCONST_2: constant((float) (op - FCONST_0)); break;
            case DCONST_0: case DCONST_1: constant((double) (op - DCONST_0)); break;
            case BIPUSH: case SIPUSH: constant(((IntInsnNode) instruction).operand); break;
            case LDC: constant(((LdcInsnNode) instruction).cst); break;
            case IADD: case LADD: case FADD: case DADD: binary(op - IADD, "+"); break;
            case ISUB: case LSUB: case FSUB: case DSUB: binary(op - ISUB, "-"); break;
            case IMUL: case LMUL: case FMUL: case DMUL: binary(op - IMUL, "*"); break;
            case IDIV: case LDIV: case FDIV: case DDIV: binary(op - IDIV, "/"); break;
            case IREM: case LREM: case FREM: case DREM: binary(op - IREM, "%"); break;
            case IAND: case LAND: binary(op - IAND, "&"); break;
            case IOR: case LOR: binary(op - IOR, "|"); break;
            case IXOR: case LXOR: binary(op - IXOR, "^"); break;
            case INEG: case LNEG: case FNEG: case DNEG:
                negate(op - INEG); break;
            case I2L: castNumeric(Type.INT_TYPE, Type.LONG_TYPE); break;
            case I2F: castNumeric(Type.INT_TYPE, Type.FLOAT_TYPE); break;
            case I2D: castNumeric(Type.INT_TYPE, Type.DOUBLE_TYPE); break;
            case L2I: castNumeric(Type.LONG_TYPE, Type.INT_TYPE); break;
            case L2F: castNumeric(Type.LONG_TYPE, Type.FLOAT_TYPE); break;
            case L2D: castNumeric(Type.LONG_TYPE, Type.DOUBLE_TYPE); break;
            case F2I: castNumeric(Type.FLOAT_TYPE, Type.INT_TYPE); break;
            case F2L: castNumeric(Type.FLOAT_TYPE, Type.LONG_TYPE); break;
            case F2D: castNumeric(Type.FLOAT_TYPE, Type.DOUBLE_TYPE); break;
            case D2I: castNumeric(Type.DOUBLE_TYPE, Type.INT_TYPE); break;
            case D2L: castNumeric(Type.DOUBLE_TYPE, Type.LONG_TYPE); break;
            case D2F: castNumeric(Type.DOUBLE_TYPE, Type.FLOAT_TYPE); break;
            case IFEQ: case IFNE: case IFLT: case IFGE: case IFGT: case IFLE:
            case IF_ICMPEQ: case IF_ICMPNE: case IF_ICMPLT: case IF_ICMPGE: case IF_ICMPGT: case IF_ICMPLE:
                conditional(graph, (JumpInsnNode) instruction); break;
            case GOTO:
                block.taken = graph.blockTarget((JumpInsnNode) instruction); break;
            case IRETURN: case LRETURN: case FRETURN: case DRETURN: case ARETURN:
                final Type result = Type.getReturnType(method.desc);
                final ILFunction.Expression value = pop();
                if (loadOpcode(result) + (IRETURN - ILOAD) != op)
                    throw unsupported("return opcode");
                block.statements.add(new ILFunction.Return(convert(value, result)));
                break;
            case RETURN:
                if (!Type.VOID_TYPE.equals(Type.getReturnType(method.desc))) throw unsupported("void return");
                block.statements.add(new ILFunction.Return(null)); break;
            case GETSTATIC: case GETFIELD: case PUTSTATIC: case PUTFIELD:
                field((FieldInsnNode) instruction); break;
            case INVOKESTATIC: case INVOKEVIRTUAL: case INVOKEINTERFACE:
                invoke((MethodInsnNode) instruction); break;
            case DUP:
                if (stack.isEmpty() || stack.peek().type().getSize() != 1) throw unsupported("dup category");
                spillStack();
                stack.push(stack.peek()); break;
            case POP:
                final ILFunction.Expression dropped = pop();
                if (dropped.type().getSize() != 1) throw unsupported("pop category");
                spillStack();
                temporary(dropped); break;
            default: throw unsupported("opcode " + op);
        }
    }

    private void verifyConstructor(final BlockBuilder graph) {
        if (graph.end(0) < 3 || graph.code.get(0).getOpcode() != ALOAD ||
            ((VarInsnNode) graph.code.get(0)).var != 0 || graph.code.get(1).getOpcode() != INVOKESPECIAL)
            throw unsupported("constructor delegation");
        final MethodInsnNode call = (MethodInsnNode) graph.code.get(1);
        if (!"java/lang/Object".equals(call.owner) || !"<init>".equals(call.name) || !"()V".equals(call.desc))
            throw unsupported("constructor delegation");
    }

    private void conditional(final BlockBuilder graph, final JumpInsnNode jump) {
        final int op = jump.getOpcode();
        final boolean pair = op >= IF_ICMPEQ;
        final ILFunction.Expression right = pair ? pop() : new ILFunction.Value(Type.INT_TYPE, "0");
        final ILFunction.Expression left = pop();
        if (!Type.INT_TYPE.equals(left.type()) || !Type.INT_TYPE.equals(right.type()))
            throw unsupported("conditional operand types");
        final String comparison = new String[] {"==", "!=", "<", ">=", ">", "<="}[op - (pair ? IF_ICMPEQ : IFEQ)];
        block.condition = new ILFunction.Binary(Type.BOOLEAN_TYPE, left, comparison, right);
        block.taken = graph.blockTarget(jump);
        block.notTaken = block.index + 1;
        if (block.notTaken >= graph.starts.size()) throw unsupported("conditional fallthrough");
    }

    private void load(final VarInsnNode instruction) {
        ILFunction.Expression local = locals.get(instruction.var);
        if (local == null && instruction.getOpcode() != ALOAD)
            local = local(instruction.var, opcodeType(instruction.getOpcode()));
        if (local == null || loadOpcode(local.type()) != instruction.getOpcode()) throw unsupported("local type");
        stack.push(local);
    }

    private void store(final VarInsnNode instruction) {
        final ILFunction.Expression value = pop();
        final int opcode = instruction.getOpcode() - (ISTORE - ILOAD);
        final Type type = opcode == ALOAD ? value.type() : opcodeType(opcode);
        final ILFunction.Expression local = local(instruction.var, type);
        if ("this".equals(local.render())) throw unsupported("assignment to this");
        spillStack();
        block.statements.add(new ILFunction.Assignment(local, convert(value, local.type())));
    }

    private void increment(final IincInsnNode instruction) {
        final ILFunction.Expression local = local(instruction.var, Type.INT_TYPE);
        spillStack();
        block.statements.add(new ILFunction.Assignment(local,
            new ILFunction.Binary(local, "+", new ILFunction.Value(Type.INT_TYPE, Integer.toString(instruction.incr)))));
    }

    private Type opcodeType(final int opcode) {
        switch (opcode) {
            case ILOAD: return Type.INT_TYPE;
            case LLOAD: return Type.LONG_TYPE;
            case FLOAD: return Type.FLOAT_TYPE;
            case DLOAD: return Type.DOUBLE_TYPE;
            default: throw unsupported("local opcode " + opcode);
        }
    }

    private ILFunction.Expression local(final int slot, final Type type) {
        final ILFunction.Expression existing = locals.get(slot);
        if (existing != null) {
            if (!existing.type().equals(type)) throw unsupported("local slot reused with different type");
            return existing;
        }
        for (final Map.Entry<Integer, ILFunction.Expression> entry : locals.entrySet()) {
            if (slot < entry.getKey() + entry.getValue().type().getSize() && entry.getKey() < slot + type.getSize())
                throw unsupported("overlapping JVM local slots");
        }
        final ILFunction.Expression variable = new ILFunction.Value(type, "v" + slot);
        locals.put(slot, variable);
        final String initial;
        switch (type.getSort()) {
            case Type.INT: initial = "0"; break;
            case Type.LONG: initial = "0L"; break;
            case Type.FLOAT: initial = "0f"; break;
            case Type.DOUBLE: initial = "0d"; break;
            case Type.ARRAY: case Type.OBJECT: initial = "null"; break;
            default: throw unsupported("local type " + type);
        }
        function.locals.add(new ILFunction.Declaration(variable, new ILFunction.Value(type, initial)));
        return variable;
    }

    private void requireEmptyStack() {
        if (!stack.isEmpty()) throw unsupported("nonempty stack at block boundary");
    }

    // Before statements with effects or local writes, evaluate older pending stack values
    // bottom-to-top. This preserves JVM evaluation order and snapshots mutable locals.
    private void spillStack() {
        final java.util.List<ILFunction.Expression> saved = new java.util.ArrayList<>();
        while (!stack.isEmpty()) saved.add(temporary(stack.removeLast()));
        for (final ILFunction.Expression expression : saved) stack.push(expression);
    }

    private ILFunction.Expression temporary(final ILFunction.Expression expression) {
        final ILFunction.Expression variable = new ILFunction.Value(expression.type(), "t" + temporary++);
        block.statements.add(new ILFunction.Declaration(variable, expression));
        return variable;
    }

    private void field(final FieldInsnNode instruction) {
        JavaSourceEmitter.identifier(instruction.name);
        final Type type = Type.getType(instruction.desc);
        final int opcode = instruction.getOpcode();
        final boolean write = opcode == PUTFIELD || opcode == PUTSTATIC;
        final ILFunction.Expression value = write ? convert(pop(), type) : null;
        final String target = opcode == GETSTATIC || opcode == PUTSTATIC ?
            JavaSourceEmitter.javaType(Type.getObjectType(instruction.owner)) : receiver(instruction.owner);
        final ILFunction.Field field = new ILFunction.Field(type, target, instruction.name);
        if (write) {
            spillStack();
            block.statements.add(new ILFunction.Assignment(field, value));
        }
        else stack.push(field);
    }

    private void invoke(final MethodInsnNode instruction) {
        JavaSourceEmitter.identifier(instruction.name);
        final Type[] parameters = Type.getArgumentTypes(instruction.desc);
        final ILFunction.Expression[] arguments = new ILFunction.Expression[parameters.length];
        for (int i = parameters.length - 1; i >= 0; i--) arguments[i] = convert(pop(), parameters[i]);
        final String target = instruction.getOpcode() == INVOKESTATIC ?
            JavaSourceEmitter.javaType(Type.getObjectType(instruction.owner)) : receiver(instruction.owner);
        final ILFunction.Call call = new ILFunction.Call(Type.getReturnType(instruction.desc), target, instruction.name,
                                                         java.util.Arrays.asList(arguments));
        if (Type.VOID_TYPE.equals(call.type())) {
            spillStack();
            block.statements.add(new ILFunction.ExpressionStatement(call));
        }
        else stack.push(call);
    }

    private String receiver(final String declaringType) {
        final ILFunction.Expression value = convert(pop(), Type.getObjectType(declaringType));
        return "(" + value.render() + ")";
    }

    private ILFunction.Expression convert(final ILFunction.Expression expression, final Type type) {
        if (type.equals(expression.type())) return expression;
        if (StackType.of(type) == StackType.OBJ && expression.stackType() == StackType.OBJ)
            return new ILFunction.Value(type, "((" + JavaSourceEmitter.javaType(type) + ") " + expression.render() + ")");
        throw unsupported("conversion " + expression.type() + " to " + type);
    }

    private void castNumeric(final Type from, final Type to) {
        final ILFunction.Expression value = pop();
        if (!from.equals(value.type())) throw unsupported("numeric conversion");
        stack.push(new ILFunction.Value(to, "((" + JavaSourceEmitter.javaType(to) + ") " + value.render() + ")"));
    }

    private void negate(final int kind) {
        final Type type = new Type[] {Type.INT_TYPE, Type.LONG_TYPE, Type.FLOAT_TYPE, Type.DOUBLE_TYPE}[kind];
        final ILFunction.Expression value = pop();
        if (!type.equals(value.type())) throw unsupported("negation type");
        stack.push(new ILFunction.Value(type, "(-(" + value.render() + "))"));
    }

    private int loadOpcode(final Type type) {
        if (Type.INT_TYPE.equals(type)) return ILOAD;
        if (Type.LONG_TYPE.equals(type)) return LLOAD;
        if (Type.FLOAT_TYPE.equals(type)) return FLOAD;
        if (Type.DOUBLE_TYPE.equals(type)) return DLOAD;
        if (type.getSort() == Type.OBJECT || type.getSort() == Type.ARRAY) return ALOAD;
        throw unsupported("type " + type);
    }

    private ILFunction.Expression pop() {
        if (stack.isEmpty()) throw unsupported("stack underflow");
        return stack.pop();
    }

    private void binary(final int kind, final String operator) {
        final Type type = new Type[] {Type.INT_TYPE, Type.LONG_TYPE, Type.FLOAT_TYPE, Type.DOUBLE_TYPE}[kind];
        final ILFunction.Expression right = pop(), left = pop();
        if (StackType.of(type) != left.stackType() || StackType.of(type) != right.stackType()) throw unsupported("operand types");
        // Parenthesization preserves JVM evaluation order and numeric promotion.
        stack.push(new ILFunction.Binary(left, operator, right));
    }

    private void constant(final Object value) {
        final Type type;
        final String source;
        if (value instanceof Integer) { type = Type.INT_TYPE; source = value.toString(); }
        else if (value instanceof Long) { type = Type.LONG_TYPE; source = value + "L"; }
        else if (value instanceof Float) {
            type = Type.FLOAT_TYPE;
            final float f = (Float) value;
            source = Float.isNaN(f) ? "java.lang.Float.NaN" :
                f == Float.POSITIVE_INFINITY ? "java.lang.Float.POSITIVE_INFINITY" :
                f == Float.NEGATIVE_INFINITY ? "java.lang.Float.NEGATIVE_INFINITY" : f + "f";
        }
        else if (value instanceof Double) {
            type = Type.DOUBLE_TYPE;
            final double d = (Double) value;
            source = Double.isNaN(d) ? "java.lang.Double.NaN" :
                d == Double.POSITIVE_INFINITY ? "java.lang.Double.POSITIVE_INFINITY" :
                d == Double.NEGATIVE_INFINITY ? "java.lang.Double.NEGATIVE_INFINITY" : d + "d";
        }
        else if (value instanceof String) {
            type = Type.getObjectType("java/lang/String");
            source = quote((String) value);
        }
        else throw unsupported("constant " + value);
        stack.push(new ILFunction.Value(type, source));
    }

    static String quote(final String text) {
        final StringBuilder result = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            if (c == '\\' || c == '"') result.append('\\').append(c);
            else if (c < 32 || c == 127) result.append(String.format("\\%03o", (int) c));
            else if (c > 126) result.append(String.format("\\u%04x", (int) c));
            else result.append(c);
        }
        return result.append('"').toString();
    }

    private UnsupportedOperationException unsupported(final String feature) {
        return new UnsupportedOperationException("Modern engine: " + method.name + method.desc + ": " + feature);
    }
}
