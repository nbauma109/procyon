package com.strobel.reflection.emit;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class BoxingConversionTests {
    private static final Type<?>[] PRIMITIVES = {
        PrimitiveTypes.Boolean, PrimitiveTypes.Byte, PrimitiveTypes.Short,
        PrimitiveTypes.Character, PrimitiveTypes.Integer, PrimitiveTypes.Long,
        PrimitiveTypes.Float, PrimitiveTypes.Double
    };

    private static final Type<?>[] WRAPPERS = {
        Types.Boolean, Types.Byte, Types.Short, Types.Character, Types.Integer,
        Types.Long, Types.Float, Types.Double
    };

    private static final Object[] VALUES = {
        true, (byte) -7, (short) 258, 'A', -257, 65539L, -13.75f, 258.75d
    };

    @Test
    public void boxesAndUnboxesEveryPrimitiveType() throws Exception {
        final TypeBuilder<?> builder = createBuilder("BoxingMatrix");
        for (int index = 0; index < PRIMITIVES.length; index++) {
            defineConversion(builder, "box" + index, PRIMITIVES[index], WRAPPERS[index]);
            defineConversion(builder, "unbox" + index, WRAPPERS[index], PRIMITIVES[index]);
            defineConversion(builder, "object" + index, PRIMITIVES[index], Types.Object);
            defineConversion(builder, "primitive" + index, Types.Object, PRIMITIVES[index]);
        }
        final Class<?> generated = builder.createType().getErasedClass();
        for (int index = 0; index < PRIMITIVES.length; index++) {
            assertConversion(generated, "box" + index, PRIMITIVES[index], VALUES[index], VALUES[index]);
            assertConversion(generated, "unbox" + index, WRAPPERS[index], VALUES[index], VALUES[index]);
            assertConversion(generated, "object" + index, PRIMITIVES[index], VALUES[index], VALUES[index]);
            assertConversion(generated, "primitive" + index, Types.Object, VALUES[index], VALUES[index]);
        }
    }

    @Test
    public void convertsBoxedNumericValuesAndPreservesNull() throws Exception {
        final TypeBuilder<?> builder = createBuilder("BoxedNumericMatrix");
        defineConversion(builder, "integerToLong", Types.Integer, Types.Long);
        defineConversion(builder, "longToByte", Types.Long, Types.Byte);
        defineConversion(builder, "characterToDouble", Types.Character, Types.Double);
        defineConversion(builder, "doubleToInteger", Types.Double, Types.Integer);
        final Class<?> generated = builder.createType().getErasedClass();
        assertConversion(generated, "integerToLong", Types.Integer, -257, -257L);
        assertConversion(generated, "longToByte", Types.Long, 258L, (byte) 2);
        assertConversion(generated, "characterToDouble", Types.Character, 'A', 65.0d);
        assertConversion(generated, "doubleToInteger", Types.Double, -13.75d, -13);
        final Method conversion = generated.getMethod("integerToLong", Integer.class);
        assertNull(conversion.invoke(null, new Object[]{null}));
    }

    @Test
    public void convertsBetweenPrimitiveAndBoxedNumericTypes() throws Exception {
        final TypeBuilder<?> builder = createBuilder("MixedNumericMatrix");
        defineConversion(builder, "integerToLong", PrimitiveTypes.Integer, Types.Long);
        defineConversion(builder, "doubleToByte", PrimitiveTypes.Double, Types.Byte);
        defineConversion(builder, "characterToDouble", Types.Character, PrimitiveTypes.Double);
        defineConversion(builder, "longToInteger", Types.Long, PrimitiveTypes.Integer);
        final Class<?> generated = builder.createType().getErasedClass();
        assertConversion(generated, "integerToLong", PrimitiveTypes.Integer, 257, 257L);
        assertConversion(generated, "doubleToByte", PrimitiveTypes.Double, 258.75d, (byte) 2);
        assertConversion(generated, "characterToDouble", Types.Character, 'A', 65.0d);
        assertConversion(generated, "longToInteger", Types.Long, 65539L, 65539);
    }

    private static TypeBuilder<?> createBuilder(final String name) {
        return new TypeBuilder<>(name, Modifier.PUBLIC | Modifier.FINAL, Types.Object,
            TypeList.empty(), MethodHandles.lookup());
    }

    private static void defineConversion(final TypeBuilder<?> builder, final String name,
                                         final Type<?> source, final Type<?> target) {
        final CodeGenerator code = builder.defineMethod(name, Modifier.PUBLIC | Modifier.STATIC,
            target, Type.list(source)).getCodeGenerator();
        code.emitLoadArgument(0);
        code.emitConversion(source, target);
        code.emitReturn(target);
    }

    private static void assertConversion(final Class<?> generated, final String name,
                                         final Type<?> source, final Object value,
                                         final Object expected) throws Exception {
        assertEquals(name, expected, generated.getMethod(name, source.getErasedClass()).invoke(null, value));
    }
}
