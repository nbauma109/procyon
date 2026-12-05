package com.strobel.assembler.replay;

import com.strobel.assembler.ir.Instruction;
import com.strobel.assembler.ir.OpCode;
import com.strobel.assembler.ir.OpCodeHelpers;
import com.strobel.assembler.ir.OperandType;
import com.strobel.assembler.metadata.ArrayTypeLoader;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodBody;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.ParameterDefinition;
import com.strobel.assembler.metadata.VariableReference;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.Types;
import com.strobel.reflection.emit.CodeGenerator;
import com.strobel.reflection.emit.Label;
import com.strobel.reflection.emit.LocalBuilder;
import com.strobel.reflection.emit.TypeBuilder;

import java.io.ByteArrayOutputStream;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

final class BytecodeReplay {
    private static final AtomicInteger NEXT_CLASS = new AtomicInteger();
    private static final Map<OpCode, com.strobel.reflection.emit.OpCode> OPCODES = new EnumMap<>(OpCode.class);

    static {
        for (final com.strobel.reflection.emit.OpCode opcode : com.strobel.reflection.emit.OpCode.values()) {
            final OpCode source = OpCode.get(opcode.getCode());
            if (source != null && source.name().equals(opcode.name())) {
                OPCODES.put(source, opcode);
            }
        }
    }

    private BytecodeReplay() {
    }

    static String unsupportedReason(final MethodDefinition method) {
        if (!method.isStatic() || method.isConstructor() || method.isTypeInitializer()) {
            return "not a static method";
        }
        if (!method.getReturnType().isPrimitive() || method.getReturnType().isVoid()) {
            return "non-primitive result";
        }
        for (final ParameterDefinition parameter : method.getParameters()) {
            if (!parameter.getParameterType().isPrimitive()) {
                return "non-primitive argument";
            }
        }
        final MethodBody body = method.getBody();
        if (body == null) {
            return "no bytecode";
        }
        if (!body.getExceptionHandlers().isEmpty()) {
            return "exception handlers";
        }
        for (final Instruction instruction : body.getInstructions()) {
            final String reason = unsupportedInstruction(instruction);
            if (reason != null) {
                return reason;
            }
        }
        if (localTypes(body, parameterSlots(method)) == null) {
            return "incompatible local slots";
        }
        return null;
    }

    private static String unsupportedInstruction(final Instruction instruction) {
        final OpCode opcode = instruction.getOpCode();
        if (!OPCODES.containsKey(opcode)) {
            return "unmapped opcode " + opcode;
        }
        if (opcode == OpCode.JSR || opcode == OpCode.JSR_W || opcode == OpCode.RET) {
            return "legacy subroutine";
        }
        switch (opcode.getOperandType()) {
            case None:
            case I1:
            case I2:
            case Local:
            case LocalI1:
            case BranchTarget:
            case BranchTargetWide:
                return null;

            case Constant:
            case WideConstant:
                if (instruction.getOperand(0) instanceof Number) {
                    return null;
                }
                return "non-numeric constant";

            default:
                return "operand " + opcode.getOperandType();
        }
    }

    static Method regenerate(final MethodDefinition source) throws NoSuchMethodException {
        final MethodType signature = MethodType.fromMethodDescriptorString(
            source.getErasedSignature(), BytecodeReplay.class.getClassLoader()
        );
        final Class<?>[] parameterClasses = signature.parameterArray();
        final Type<?>[] parameters = new Type<?>[parameterClasses.length];
        for (int i = 0; i < parameters.length; i++) {
            parameters[i] = Type.of(parameterClasses[i]);
        }
        final TypeBuilder<?> builder = new TypeBuilder<>(
            "ReplayedMethod" + NEXT_CLASS.getAndIncrement(), Modifier.PUBLIC | Modifier.FINAL,
            Types.Object, TypeList.empty(), MethodHandles.lookup()
        );
        final CodeGenerator code = builder.defineMethod(
            "replay", Modifier.PUBLIC | Modifier.STATIC, Type.of(signature.returnType()), Type.list(parameters)
        ).getCodeGenerator();

        final MethodBody original = source.getBody();
        replay(original, code, parameterSlots(source));

        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final Class<?> generated = builder.createType(bytes).getErasedClass();
        final MethodDefinition recreated = readGeneratedMethod(bytes.toByteArray());
        assertEquals(source.getFullName(), source.getErasedSignature(), recreated.getErasedSignature());
        final MethodBody regenerated = recreated.getBody();
        assertEquals(source.getFullName(), original.getExceptionHandlers(), regenerated.getExceptionHandlers());
        assertEquals(source.getFullName(), normalize(original), normalize(regenerated));
        return generated.getMethod("replay", parameterClasses);
    }

    private static MethodDefinition readGeneratedMethod(final byte[] bytes) {
        final ArrayTypeLoader loader = new ArrayTypeLoader(bytes);
        final MetadataSystem metadata = new MetadataSystem(loader);
        for (final MethodDefinition method : metadata.lookupType(loader.getClassNameFromArray()).resolve().getDeclaredMethods()) {
            if ("replay".equals(method.getName())) {
                assertNotNull(method.getBody());
                return method;
            }
        }
        throw new AssertionError("Generated class has no replay method");
    }

    private static void replay(final MethodBody body, final CodeGenerator code, final int parameterSlots) {
        final Map<Integer, LocalBuilder> locals = declareLocals(body, code, parameterSlots);
        final Map<Instruction, Label> labels = new IdentityHashMap<>();
        for (final Instruction instruction : body.getInstructions()) {
            if (isBranch(instruction)) {
                labels.computeIfAbsent(instruction.getOperand(0), target -> code.defineLabel());
            }
        }
        for (final Instruction instruction : body.getInstructions()) {
            final Label label = labels.get(instruction);
            if (label != null) {
                code.markLabel(label);
            }
            emit(instruction, code, labels, locals);
        }
    }

    private static int parameterSlots(final MethodDefinition method) {
        int slots = 0;
        for (final ParameterDefinition parameter : method.getParameters()) {
            slots += parameter.getSize();
        }
        return slots;
    }

    private static int localSlot(final Instruction instruction) {
        final OpCode opcode = instruction.getOpCode();
        final int macro = OpCodeHelpers.getLoadStoreMacroArgumentIndex(opcode);
        if (macro >= 0) {
            return macro;
        }
        if (opcode.getOperandType() == OperandType.Local || opcode.getOperandType() == OperandType.LocalI1) {
            return ((VariableReference) instruction.getOperand(0)).getSlot();
        }
        return -1;
    }

    private static Type<?> localType(final OpCode opcode) {
        switch (opcode.name().charAt(0)) {
            case 'I': return PrimitiveTypes.Integer;
            case 'L': return PrimitiveTypes.Long;
            case 'F': return PrimitiveTypes.Float;
            case 'D': return PrimitiveTypes.Double;
            case 'A': return Types.Object;
            default: throw new AssertionError(opcode);
        }
    }

    private static int size(final Type<?> type) {
        if (type == PrimitiveTypes.Long || type == PrimitiveTypes.Double) {
            return 2;
        }
        return 1;
    }

    private static Map<Integer, Type<?>> localTypes(final MethodBody body, final int parameterSlots) {
        final Map<Integer, Type<?>> types = new HashMap<>();
        for (final Instruction instruction : body.getInstructions()) {
            final int slot = localSlot(instruction);
            if (slot >= parameterSlots) {
                final Type<?> type = localType(instruction.getOpCode());
                final Type<?> existing = types.putIfAbsent(slot, type);
                if (existing != null && existing != type) {
                    return null;
                }
            }
        }
        int slot = parameterSlots;
        while (slot < body.getMaxLocals()) {
            final Type<?> type = types.get(slot);
            if (type == null || (size(type) == 2 && types.containsKey(slot + 1))) {
                return null;
            }
            slot += size(type);
        }
        return types;
    }

    private static Map<Integer, LocalBuilder> declareLocals(final MethodBody body, final CodeGenerator code,
                                                            final int parameterSlots) {
        final Map<Integer, Type<?>> types = localTypes(body, parameterSlots);
        assertNotNull(types);
        final Map<Integer, LocalBuilder> locals = new HashMap<>();
        int slot = parameterSlots;
        while (slot < body.getMaxLocals()) {
            final Type<?> type = types.get(slot);
            locals.put(slot, code.declareLocal(type));
            slot += size(type);
        }
        return locals;
    }

    private static void emitLocal(final Instruction instruction, final CodeGenerator code, final LocalBuilder local) {
        if (instruction.getOpCode() == OpCode.IINC) {
            code.increment(local, ((Number) instruction.getOperand(1)).intValue());
        }
        else if (OpCodeHelpers.isLocalLoad(instruction.getOpCode())) {
            code.emitLoad(local);
        }
        else {
            code.emitStore(local);
        }
    }

    private static boolean isBranch(final Instruction instruction) {
        switch (instruction.getOpCode().getOperandType()) {
            case BranchTarget:
            case BranchTargetWide:
                return true;
            default:
                return false;
        }
    }

    private static void emit(final Instruction instruction, final CodeGenerator code,
                             final Map<Instruction, Label> labels, final Map<Integer, LocalBuilder> locals) {
        final LocalBuilder local = locals.get(localSlot(instruction));
        if (local != null) {
            emitLocal(instruction, code, local);
            return;
        }
        final com.strobel.reflection.emit.OpCode opcode = OPCODES.get(instruction.getOpCode());
        switch (instruction.getOpCode().getOperandType()) {
            case None:
                code.emit(opcode);
                break;
            case I1:
                code.emit(opcode, ((Number) instruction.getOperand(0)).byteValue());
                break;
            case I2:
                code.emit(opcode, ((Number) instruction.getOperand(0)).shortValue());
                break;
            case Local:
                code.emit(opcode, (byte) ((VariableReference) instruction.getOperand(0)).getSlot());
                break;
            case LocalI1:
                final int slot = ((VariableReference) instruction.getOperand(0)).getSlot();
                final int delta = ((Number) instruction.getOperand(1)).intValue();
                code.emit(opcode, (short) ((slot << 8) | (delta & 0xff)));
                break;
            case BranchTarget:
            case BranchTargetWide:
                code.emit(opcode, labels.get(instruction.getOperand(0)));
                break;
            case Constant:
            case WideConstant:
                code.emitConstant(instruction.getOperand(0));
                break;
            default:
                throw new AssertionError("Unsupported instruction: " + instruction);
        }
    }

    private static List<List<?>> normalize(final MethodBody body) {
        final Map<Instruction, Integer> indexes = new IdentityHashMap<>();
        int index = 0;
        for (final Instruction instruction : body.getInstructions()) {
            indexes.put(instruction, index++);
        }

        final List<List<?>> normalized = new ArrayList<>();
        for (final Instruction instruction : body.getInstructions()) {
            normalized.add(normalizeInstruction(instruction, indexes));
        }
        return normalized;
    }

    private static List<?> normalizeInstruction(final Instruction instruction, final Map<Instruction, Integer> indexes) {
        final OpCode opcode = instruction.getOpCode();
        final Number constant = numericConstant(instruction);
        if (constant != null) {
            return Arrays.asList("constant", constant);
        }
        final int local = OpCodeHelpers.getLoadStoreMacroArgumentIndex(opcode);
        if (local >= 0) {
            return Arrays.asList(opcode.name().substring(0, opcode.name().length() - 2), local);
        }
        if (isBranch(instruction)) {
            final Integer target = indexes.get(instruction.getOperand(0));
            assertNotNull("Missing branch target for " + instruction, target);
            return Arrays.asList(opcode, target);
        }
        if (opcode.getOperandType() == OperandType.Local) {
            return Arrays.asList(opcode.name(), localSlot(instruction));
        }
        if (opcode.getOperandType() == OperandType.LocalI1) {
            return Arrays.asList(opcode.name(), localSlot(instruction), ((Number) instruction.getOperand(1)).intValue());
        }
        return Arrays.asList(opcode);
    }

    private static Number numericConstant(final Instruction instruction) {
        final OpCode opcode = instruction.getOpCode();
        switch (opcode) {
            case ICONST_M1:
                return -1;
            case ICONST_0: case ICONST_1: case ICONST_2:
            case ICONST_3: case ICONST_4: case ICONST_5:
                return opcode.getCode() - OpCode.ICONST_0.getCode();
            case LCONST_0: case LCONST_1:
                return (long) (opcode.getCode() - OpCode.LCONST_0.getCode());
            case FCONST_0: case FCONST_1: case FCONST_2:
                return (float) (opcode.getCode() - OpCode.FCONST_0.getCode());
            case DCONST_0: case DCONST_1:
                return (double) (opcode.getCode() - OpCode.DCONST_0.getCode());
            case BIPUSH: case SIPUSH:
                return ((Number) instruction.getOperand(0)).intValue();
            case LDC: case LDC_W: case LDC2_W:
                return instruction.getOperand(0);
            default:
                return null;
        }
    }
}
