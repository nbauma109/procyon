package com.strobel.reflection.emit;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import com.strobel.reflection.TypeList;
import org.junit.Test;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Array;
import java.lang.reflect.Modifier;

import static org.junit.Assert.assertEquals;

public class CodeGeneratorCoverageTests {
    private static final Type<?>[] NUMERIC_TYPES = {
        PrimitiveTypes.Byte, PrimitiveTypes.Short, PrimitiveTypes.Character,
        PrimitiveTypes.Integer, PrimitiveTypes.Long, PrimitiveTypes.Float, PrimitiveTypes.Double
    };

    private static final Object[] NUMERIC_VALUES = {
        (byte) -17, (short) 258, 'A', -257, 65539L, -13.75f, 258.75d
    };

    private static final Type<?>[] VALUE_TYPES = {
        PrimitiveTypes.Boolean, PrimitiveTypes.Byte, PrimitiveTypes.Short,
        PrimitiveTypes.Character, PrimitiveTypes.Integer, PrimitiveTypes.Long,
        PrimitiveTypes.Float, PrimitiveTypes.Double, Types.String
    };

    private static final Object[] VALUES = {
        true, (byte) -17, (short) 258, 'A', -257, 65539L, -13.75f, 258.75d, "value"
    };

    private static final Object[] DEFAULT_VALUES = {
        false, (byte) 0, (short) 0, '\0', 0, 0L, 0.0f, 0.0d, null
    };

    @Test
    public void convertsBetweenEveryPrimitiveNumericType() throws Exception {
        final TypeBuilder<?> builder = createBuilder("NumericConversionMatrix");
        for (int source = 0; source < NUMERIC_TYPES.length; source++) {
            for (int target = 0; target < NUMERIC_TYPES.length; target++) {
                final Type<?> sourceType = NUMERIC_TYPES[source];
                final Type<?> targetType = NUMERIC_TYPES[target];
                final CodeGenerator code = builder.defineMethod(
                    methodName(source, target), Modifier.PUBLIC | Modifier.STATIC,
                    targetType, Type.list(sourceType)
                ).getCodeGenerator();
                code.emitLoadArgument(0);
                code.emitConversion(sourceType, targetType);
                code.emitReturn(targetType);
            }
        }

        final Class<?> generated = builder.createType().getErasedClass();
        for (int source = 0; source < NUMERIC_TYPES.length; source++) {
            for (int target = 0; target < NUMERIC_TYPES.length; target++) {
                final Object actual = generated.getMethod(
                    methodName(source, target), NUMERIC_TYPES[source].getErasedClass()
                ).invoke(null, NUMERIC_VALUES[source]);
                assertEquals(methodName(source, target), expectedConversion(NUMERIC_VALUES[source], target), actual);
            }
        }
    }

    @Test
    public void emitsDefaultValuesForEveryValueType() throws Exception {
        final TypeBuilder<?> builder = createBuilder("DefaultValueMatrix");
        for (int index = 0; index < VALUE_TYPES.length; index++) {
            final Type<?> type = VALUE_TYPES[index];
            final CodeGenerator code = builder.defineMethod(
                "value" + index, Modifier.PUBLIC | Modifier.STATIC, type
            ).getCodeGenerator();
            code.emitDefaultValue(type);
            code.emitReturn(type);
        }

        final Class<?> generated = builder.createType().getErasedClass();
        for (int index = 0; index < VALUE_TYPES.length; index++) {
            assertEquals("value" + index, DEFAULT_VALUES[index],
                         generated.getMethod("value" + index).invoke(null));
        }
    }

    @Test
    public void createsStoresAndLoadsEveryArrayElementType() throws Exception {
        final TypeBuilder<?> builder = createBuilder("ArrayElementMatrix");
        for (int index = 0; index < VALUE_TYPES.length; index++) {
            final Type<?> type = VALUE_TYPES[index];
            final CodeGenerator code = builder.defineMethod(
                "element" + index, Modifier.PUBLIC | Modifier.STATIC, type, Type.list(type)
            ).getCodeGenerator();
            code.emitInteger(1);
            code.emitNewArray(type.makeArrayType());
            code.dup();
            code.emitInteger(0);
            code.emitLoadArgument(0);
            code.emitStoreElement(type);
            code.emitInteger(0);
            code.emitLoadElement(type);
            code.emitReturn(type);
        }

        final Class<?> generated = builder.createType().getErasedClass();
        for (int index = 0; index < VALUE_TYPES.length; index++) {
            assertEquals("element" + index, VALUES[index], generated.getMethod(
                "element" + index, VALUE_TYPES[index].getErasedClass()
            ).invoke(null, VALUES[index]));
        }
    }

    @Test
    public void createsMultidimensionalArrays() throws Exception {
        final TypeBuilder<?> builder = createBuilder("MultidimensionalArrayMatrix");
        final Type<?> matrixType = PrimitiveTypes.Integer.makeArrayType().makeArrayType();
        final CodeGenerator code = builder.defineMethod(
            "matrix", Modifier.PUBLIC | Modifier.STATIC, matrixType
        ).getCodeGenerator();
        code.emitInteger(2);
        code.emitInteger(3);
        code.emitNewArray(matrixType);
        code.emitReturn(matrixType);

        final Object matrix = builder.createType().getErasedClass().getMethod("matrix").invoke(null);
        assertEquals(2, Array.getLength(matrix));
        assertEquals(3, Array.getLength(Array.get(matrix, 0)));
        assertEquals(0, Array.getInt(Array.get(matrix, 1), 2));
    }

    @Test
    public void replacesArgumentsWithNewValues() throws Exception {
        final TypeBuilder<?> builder = createBuilder("ArgumentStoreMatrix");
        for (int index = 0; index < VALUE_TYPES.length; index++) {
            final Type<?> type = VALUE_TYPES[index];
            final CodeGenerator code = builder.defineMethod(
                "replace" + index, Modifier.PUBLIC | Modifier.STATIC, type, Type.list(type, type)
            ).getCodeGenerator();
            code.emitLoadArgument(1);
            code.emitStoreArgument(0);
            code.emitLoadArgument(0);
            code.emitReturn(type);
        }

        final Class<?> generated = builder.createType().getErasedClass();
        for (int index = 0; index < VALUE_TYPES.length; index++) {
            final Class<?> type = VALUE_TYPES[index].getErasedClass();
            assertEquals("replace" + index, VALUES[index], generated.getMethod(
                "replace" + index, type, type
            ).invoke(null, DEFAULT_VALUES[index], VALUES[index]));
        }
    }

    private static TypeBuilder<?> createBuilder(final String name) {
        return new TypeBuilder<>(name, Modifier.PUBLIC | Modifier.FINAL, Types.Object,
                                 TypeList.empty(), MethodHandles.lookup());
    }

    private static String methodName(final int source, final int target) {
        return "convert" + source + "To" + target;
    }

    private static Object expectedConversion(final Object value, final int target) {
        final Number number;
        if (value instanceof Character) {
            number = (int) ((Character) value).charValue();
        }
        else {
            number = (Number) value;
        }
        switch (target) {
            case 0: return number.byteValue();
            case 1: return number.shortValue();
            case 2: return (char) number.intValue();
            case 3: return number.intValue();
            case 4: return number.longValue();
            case 5: return number.floatValue();
            case 6: return number.doubleValue();
            default: throw new IllegalArgumentException("Unknown target index: " + target);
        }
    }
}
