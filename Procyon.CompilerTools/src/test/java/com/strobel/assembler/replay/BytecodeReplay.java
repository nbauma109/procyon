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
import com.strobel.assembler.metadata.FieldReference;
import com.strobel.assembler.metadata.MemberReference;
import com.strobel.assembler.metadata.MethodReference;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.reflection.BindingFlags;
import com.strobel.reflection.ConstructorInfo;
import com.strobel.reflection.FieldInfo;
import com.strobel.reflection.MethodBase;
import com.strobel.reflection.MethodInfo;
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
        if (method.isConstructor() || method.isTypeInitializer()) {
            return "constructor or type initializer";
        }
        if (signature(method) == null) {
            return "inaccessible signature";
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
        if (opcode == OpCode.JSR || opcode == OpCode.JSR_W || opcode == OpCode.RET ||
            opcode == OpCode.RET_W) {
            return "legacy subroutine";
        }
        switch (opcode.getOperandType()) {
            case None:
            case I1:
            case I2:
            case Local:
            case LocalI1:
            case LocalI2:
            case BranchTarget:
            case BranchTargetWide:
            case PrimitiveTypeCode:
                return null;

            case Constant:
            case WideConstant:
                final Object constant = instruction.getOperand(0);
                if (constant instanceof Number || constant instanceof String ||
                    constant instanceof TypeReference && accessibleClass((TypeReference) constant) != null) {

                    return null;
                }
                return "unsupported constant";

            case TypeReference:
                return accessibleClass(instruction.getOperand(0)) != null ? null : "inaccessible type";

            case TypeReferenceU1:
                if (((Number) instruction.getOperand(1)).intValue() < 2) {
                    return "single dimension multianewarray";
                }
                return accessibleClass(instruction.getOperand(0)) != null ? null : "inaccessible type";

            case FieldReference:
                return field(instruction.getOperand(0)) != null ? null : "inaccessible or inherited field";

            case MethodReference:
                if (opcode == OpCode.INVOKESPECIAL &&
                    !((MethodReference) instruction.getOperand(0)).isConstructor()) {

                    return "non-virtual call";
                }
                final MethodBase target = invoked(instruction.getOperand(0));
                if (target == null) {
                    return "inaccessible or inherited method";
                }
                // The emitter writes class files older than those allowing such calls.
                return opcode == OpCode.INVOKESTATIC && target.getDeclaringType().isInterface()
                       ? "static interface method"
                       : null;

            default:
                return "operand " + opcode.getOperandType();
        }
    }

    /** Returns the signature of the static method replaying another, which takes its receiver first. */
    private static MethodType signature(final MethodDefinition method) {
        final MethodType declared = methodType(method.getErasedSignature());
        if (declared == null || !isAccessible(declared.returnType())) {
            return null;
        }
        for (final Class<?> parameter : declared.parameterArray()) {
            if (!isAccessible(parameter)) {
                return null;
            }
        }
        if (method.isStatic()) {
            return declared;
        }
        final Class<?> receiver = accessibleClass(method.getDeclaringType());
        return receiver != null ? declared.insertParameterTypes(0, receiver) : null;
    }

    private static MethodType methodType(final String descriptor) {
        try {
            return MethodType.fromMethodDescriptorString(descriptor, BytecodeReplay.class.getClassLoader());
        }
        catch (final TypeNotPresentException | IllegalArgumentException | LinkageError e) {
            return null;
        }
    }

    private static Class<?> accessibleClass(final TypeReference type) {
        final MethodType holder = methodType("()" + type.getErasedSignature());
        return holder != null && isAccessible(holder.returnType()) ? holder.returnType() : null;
    }

    private static boolean isAccessible(final Class<?> type) {
        Class<?> element = type;
        while (element.isArray()) {
            element = element.getComponentType();
        }
        if (element.isPrimitive()) {
            return true;
        }
        try {
            final Class<?> enclosing = element.getEnclosingClass();
            return Modifier.isPublic(element.getModifiers()) && (enclosing == null || isAccessible(enclosing));
        }
        catch (final LinkageError | SecurityException e) {
            return false;
        }
    }

    /** Returns the public field which a reference names in its declaring class. */
    private static FieldInfo field(final FieldReference reference) {
        final Class<?> owner = accessibleClass(reference.getDeclaringType());
        final Class<?> fieldType = accessibleClass(reference.getFieldType());
        if (owner == null || fieldType == null || owner.isArray()) {
            return null;
        }
        for (final FieldInfo candidate : Type.of(owner).getFields(BindingFlags.PublicAllDeclared)) {
            if (candidate.getName().equals(reference.getName()) && candidate.getRawField().getType() == fieldType) {
                return candidate;
            }
        }
        return null;
    }

    /** Returns the public method or constructor which a reference names in its declaring class. */
    private static MethodBase invoked(final MethodReference reference) {
        final Class<?> owner = accessibleClass(reference.getDeclaringType());
        final MethodType type = methodType(reference.getErasedSignature());
        if (owner == null || type == null || owner.isArray()) {
            return null;
        }
        if (reference.isConstructor()) {
            for (final ConstructorInfo candidate : Type.of(owner).getConstructors(BindingFlags.PublicAllDeclared)) {
                if (Arrays.equals(candidate.getRawConstructor().getParameterTypes(), type.parameterArray())) {
                    return candidate;
                }
            }
            return null;
        }
        for (final MethodInfo candidate : Type.of(owner).getMethods(BindingFlags.PublicAllDeclared)) {
            final Method raw = candidate.getRawMethod();
            if (candidate.getName().equals(reference.getName()) && raw.getReturnType() == type.returnType() &&
                Arrays.equals(raw.getParameterTypes(), type.parameterArray())) {

                return candidate;
            }
        }
        return null;
    }

    static Method regenerate(final MethodDefinition source) throws NoSuchMethodException {
        final MethodType signature = signature(source);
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
        assertEquals(source.getFullName(), signature.toMethodDescriptorString(), recreated.getErasedSignature());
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
        int slots = method.isStatic() ? 0 : 1;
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
        if (opcode.getOperandType() == OperandType.Local || opcode.getOperandType() == OperandType.LocalI1 ||
            opcode.getOperandType() == OperandType.LocalI2) {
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
        if (instruction.getOpCode() == OpCode.IINC || instruction.getOpCode() == OpCode.IINC_W) {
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
                final int parameterSlot = ((VariableReference) instruction.getOperand(0)).getSlot();

                // The wide form takes a slot of two bytes.
                if (instruction.getOpCode().name().endsWith("_W")) {
                    code.emit(opcode, (short) parameterSlot);
                }
                else {
                    code.emit(opcode, (byte) parameterSlot);
                }
                break;
            case LocalI1:
                final int slot = ((VariableReference) instruction.getOperand(0)).getSlot();
                final int delta = ((Number) instruction.getOperand(1)).intValue();
                code.emit(opcode, (short) ((slot << 8) | (delta & 0xff)));
                break;
            case LocalI2:
                // The wide increment takes a slot and an amount of two bytes each.
                final int wideSlot = ((VariableReference) instruction.getOperand(0)).getSlot();
                final int wideDelta = ((Number) instruction.getOperand(1)).intValue();
                code.emit(opcode, (wideSlot << 16) | (wideDelta & 0xffff));
                break;
            case BranchTarget:
            case BranchTargetWide:
                code.emit(opcode, labels.get(instruction.getOperand(0)));
                break;
            case Constant:
            case WideConstant:
                final Object constant = instruction.getOperand(0);
                if (constant instanceof TypeReference) {
                    code.emitType(Type.of(accessibleClass((TypeReference) constant)));
                }
                else {
                    code.emitConstant(constant);
                }
                break;
            case PrimitiveTypeCode:
                code.emitNewArray(Type.of(accessibleClass(instruction.getOperand(0))).makeArrayType(), 1);
                break;
            case TypeReference:
                code.emit(opcode, Type.of(accessibleClass(instruction.getOperand(0))));
                break;
            case TypeReferenceU1:
                code.emitNewArray(
                    Type.of(accessibleClass(instruction.getOperand(0))),
                    ((Number) instruction.getOperand(1)).intValue()
                );
                break;
            case FieldReference:
                code.emit(opcode, field(instruction.getOperand(0)));
                break;
            case MethodReference:
                final MethodBase method = invoked(instruction.getOperand(0));
                if (method instanceof ConstructorInfo) {
                    code.emit(opcode, (ConstructorInfo) method);
                }
                else {
                    code.emit(opcode, (MethodInfo) method);
                }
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
        final Object constant = numericConstant(instruction);
        if (constant != null) {
            return Arrays.asList("constant", exact(constant));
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
            return Arrays.asList(narrowName(opcode), localSlot(instruction));
        }
        if (opcode.getOperandType() == OperandType.LocalI1 || opcode.getOperandType() == OperandType.LocalI2) {
            return Arrays.asList(narrowName(opcode), localSlot(instruction), ((Number) instruction.getOperand(1)).intValue());
        }
        final List<Object> normalized = new ArrayList<>();
        normalized.add(opcode);
        for (int i = 0; i < instruction.getOperandCount(); i++) {
            normalized.add(describe(instruction.getOperand(i)));
        }
        return normalized;
    }

    /** The name of the instruction, without the suffix of its wide form, which only changes how it is encoded. */
    private static String narrowName(final OpCode opcode) {
        final String name = opcode.name();
        return name.endsWith("_W") ? name.substring(0, name.length() - 2) : name;
    }

    /** Describes an operand so that references read from different class files can be compared. */
    private static Object describe(final Object operand) {
        if (operand instanceof MemberReference && !(operand instanceof TypeReference)) {
            final MemberReference member = (MemberReference) operand;
            return member.getDeclaringType().getErasedSignature() + member.getName() + ':' + member.getErasedSignature();
        }
        if (operand instanceof TypeReference) {
            return ((TypeReference) operand).getErasedSignature();
        }
        return operand;
    }

    /** Floating point constants are compared bit by bit: equality would take any NaN for another. */
    private static Object exact(final Object constant) {
        if (constant instanceof Float) {
            return Arrays.asList("float", Float.floatToRawIntBits((Float) constant));
        }
        if (constant instanceof Double) {
            return Arrays.asList("double", Double.doubleToRawLongBits((Double) constant));
        }
        return constant;
    }

    private static Object numericConstant(final Instruction instruction) {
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
                // A class constant must not pass for the string with the same text.
                return instruction.getOperand(0) instanceof TypeReference
                       ? Arrays.asList("class", describe(instruction.getOperand(0)))
                       : describe(instruction.getOperand(0));
            default:
                return null;
        }
    }
}
