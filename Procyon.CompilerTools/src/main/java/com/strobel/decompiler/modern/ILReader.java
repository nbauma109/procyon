package com.strobel.decompiler.modern;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

import static org.objectweb.asm.Opcodes.*;

/** Imports a verified subset of JVM instructions into the new IR.
 *  Unsupported instructions are rejected, never sent to the classic optimizer.
 */
final class ILReader {
    private final Map<Integer, ILFunction.Expression> locals = new HashMap<>();
    private final Deque<ILFunction.Expression> stack = new ArrayDeque<>();
    private final MethodNode method;

    ILReader(final MethodNode method) {
        this.method = method;
        int slot = (method.access & ACC_STATIC) != 0 ? 0 : 1;
        int argument = 0;
        for (final Type type : Type.getArgumentTypes(method.desc)) {
            locals.put(slot, new ILFunction.Value(type, "p" + argument++));
            slot += type.getSize();
        }
    }

    ILFunction read() {
        final ILFunction function = new ILFunction();
        if (!method.tryCatchBlocks.isEmpty()) throw unsupported("exception handlers");
        if ("<init>".equals(method.name)) {
            verifyConstructor();
            function.constructor = true;
            return function;
        }
        final java.util.List<AbstractInsnNode> code = new java.util.ArrayList<>();
        for (final AbstractInsnNode instruction : method.instructions) code.add(instruction);
        readCode(code, function, true);
        return function;
    }

    private void readCode(final java.util.List<AbstractInsnNode> code, final ILFunction function,
                          final boolean allowBranch) {
        final Type result = Type.getReturnType(method.desc);
        boolean returned = false;
        for (int index = 0; index < code.size(); index++) {
            final AbstractInsnNode instruction = code.get(index);
            final int op = instruction.getOpcode();
            if (op < 0) continue;
            if (returned) throw unsupported("instructions after return");
            switch (op) {
                case NOP: break;
                case ILOAD: case LLOAD: case FLOAD: case DLOAD: case ALOAD:
                    final ILFunction.Expression local = locals.get(((VarInsnNode) instruction).var);
                    if (local == null || loadOpcode(local.type()) != op) throw unsupported("local variable");
                    stack.push(local);
                    break;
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
                case IFEQ: case IFNE: case IFLT: case IFGE: case IFGT: case IFLE:
                case IF_ICMPEQ: case IF_ICMPNE: case IF_ICMPLT: case IF_ICMPGE: case IF_ICMPGT: case IF_ICMPLE:
                    if (!allowBranch) throw unsupported("nested branch");
                    importConditional(code, index, function, (JumpInsnNode) instruction);
                    return;
                case IRETURN: case LRETURN: case FRETURN: case DRETURN: case ARETURN:
                    final ILFunction.Expression expression = pop();
                    if (!result.equals(expression.type()) || loadOpcode(result) + (IRETURN - ILOAD) != op)
                        throw unsupported("return type");
                    function.returns.add(expression);
                    returned = true;
                    break;
                case RETURN:
                    if (!Type.VOID_TYPE.equals(result)) throw unsupported("void return");
                    returned = true; break;
                default: throw unsupported("opcode " + op);
            }
        }
        if (!returned || !stack.isEmpty()) throw unsupported("invalid evaluation stack");
    }

    /** Import the two successor blocks of a forward, integer conditional with terminal returns.
     *  General block construction, stack joins and loops are the next migration stages.
     */
    private void importConditional(final java.util.List<AbstractInsnNode> code, final int index,
                                   final ILFunction function, final JumpInsnNode jump) {
        final int op = jump.getOpcode();
        final boolean pair = op >= IF_ICMPEQ;
        final ILFunction.Expression right = pair ? pop() : new ILFunction.Value(Type.INT_TYPE, "0");
        final ILFunction.Expression left = pop();
        if (!stack.isEmpty() || left.stackType() != StackType.I4 || right.stackType() != StackType.I4)
            throw unsupported("conditional stack");
        final int target = code.indexOf(jump.label);
        if (target <= index + 1) throw unsupported("backward or empty branch");
        final ILFunction notTaken = new ILFunction();
        final ILFunction taken = new ILFunction();
        readCode(code.subList(index + 1, target), notTaken, false);
        readCode(code.subList(target, code.size()), taken, false);
        if (taken.returns.size() != 1 || notTaken.returns.size() != 1)
            throw unsupported("conditional without value returns");
        final String comparison = new String[] {"==", "!=", "<", ">=", ">", "<="}[op - (pair ? IF_ICMPEQ : IFEQ)];
        function.returns.add(new ILFunction.Conditional(left, comparison, right, taken.returns.get(0),
                                                        notTaken.returns.get(0)));
    }

    private void verifyConstructor() {
        if (!"()V".equals(method.desc)) throw unsupported("nontrivial constructor");
        final java.util.List<AbstractInsnNode> code = new java.util.ArrayList<>();
        for (final AbstractInsnNode instruction : method.instructions)
            if (instruction.getOpcode() >= 0) code.add(instruction);
        if (code.size() != 3 || code.get(0).getOpcode() != ALOAD ||
            ((VarInsnNode) code.get(0)).var != 0 || code.get(1).getOpcode() != INVOKESPECIAL ||
            code.get(2).getOpcode() != RETURN) throw unsupported("nontrivial constructor");
        final MethodInsnNode call = (MethodInsnNode) code.get(1);
        if (!"java/lang/Object".equals(call.owner) || !"<init>".equals(call.name) || !"()V".equals(call.desc))
            throw unsupported("nontrivial constructor");
    }

    private int loadOpcode(final Type type) {
        if (Type.INT_TYPE.equals(type)) return ILOAD;
        if (Type.LONG_TYPE.equals(type)) return LLOAD;
        if (Type.FLOAT_TYPE.equals(type)) return FLOAD;
        if (Type.DOUBLE_TYPE.equals(type)) return DLOAD;
        if (type.getSort() == Type.OBJECT) return ALOAD;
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
        else throw unsupported("constant " + value);
        stack.push(new ILFunction.Value(type, source));
    }

    private UnsupportedOperationException unsupported(final String feature) {
        return new UnsupportedOperationException("Modern engine: " + method.name + method.desc + ": " + feature);
    }
}
