package com.strobel.assembler.metadata;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class TypeClassificationTests {
    @Test
    public void classifiesPrimitiveAndBoxedClasses() {
        final Class<?>[] primitives = {boolean.class, byte.class, char.class, short.class,
            int.class, long.class, float.class, double.class, void.class};
        final Class<?>[] wrappers = {Boolean.class, Byte.class, Character.class, Short.class,
            Integer.class, Long.class, Float.class, Double.class, Void.class};
        final JvmType[] expected = {JvmType.Boolean, JvmType.Byte, JvmType.Character,
            JvmType.Short, JvmType.Integer, JvmType.Long, JvmType.Float, JvmType.Double, JvmType.Void};
        final String[] descriptors = {"Z", "B", "C", "S", "I", "J", "F", "D", "V"};
        for (int index = 0; index < expected.length; index++) {
            assertSame(expected[index], JvmType.forClass(primitives[index]));
            assertSame(expected[index], JvmType.forClass(wrappers[index]));
            assertEquals(descriptors[index], expected[index].getDescriptorPrefix());
            assertEquals(primitives[index].getName(), expected[index].getPrimitiveName());
        }
    }

    @Test
    public void classifiesStackWidths() {
        for (final JvmType type : JvmType.values()) {
            assertEquals(type.stackSlots() == 1, type.isSingleWord());
            assertEquals(type.stackSlots() == 2, type.isDoubleWord());
            assertEquals(type != JvmType.Void, type.stackSlots() > 0);
        }
        assertEquals(64, JvmType.Long.bitWidth());
        assertEquals(64, JvmType.Double.bitWidth());
        assertEquals(16, JvmType.Character.bitWidth());
        assertEquals(0, JvmType.Object.bitWidth());
    }

    @Test
    public void classifiesNumericRepresentations() {
        assertTrue(JvmType.Byte.isSigned());
        assertTrue(JvmType.Character.isUnsigned());
        assertTrue(JvmType.Integer.isIntegral());
        assertTrue(JvmType.Short.isSubWordOrInt32());
        assertTrue(JvmType.Float.isFloating());
        assertTrue(JvmType.Double.isNumeric());
        assertFalse(JvmType.Double.isIntegral());
        assertFalse(JvmType.Long.isSubWordOrInt32());
        assertFalse(JvmType.Object.isNumeric());
        assertTrue(JvmType.Array.isOther());
        assertFalse(JvmType.Void.isPrimitive());
        assertTrue(JvmType.Void.isPrimitiveOrVoid());
    }

    @Test
    public void classifiesValuesWithOptionalUnboxing() {
        final Object[] values = {true, (byte) 1, 'a', (short) 2, 3, 4L, 5.0f, 6.0d};
        final JvmType[] expected = {JvmType.Boolean, JvmType.Byte, JvmType.Character,
            JvmType.Short, JvmType.Integer, JvmType.Long, JvmType.Float, JvmType.Double};
        for (int index = 0; index < values.length; index++) {
            assertSame(expected[index], JvmType.forValue(values[index], true));
            assertSame(JvmType.Object, JvmType.forValue(values[index], false));
        }
        assertSame(JvmType.Object, JvmType.forValue(null, true));
        assertSame(JvmType.Object, JvmType.forValue("text", true));
        assertSame(JvmType.Object, JvmType.forClass(String.class));
    }

    @Test
    public void preservesParameterizedArgumentsAfterCallerMutation() {
        final TypeReference definition = MetadataSystem.instance().lookupType("java/util/List");
        final TypeReference argument = MetadataSystem.instance().lookupType("java/lang/String");
        final List<TypeReference> arguments = new ArrayList<>();
        arguments.add(argument);
        final ParameterizedType type = new ParameterizedType(definition, arguments);
        arguments.clear();
        assertEquals(Collections.singletonList(argument), type.getTypeArguments());
        assertEquals("Ljava/util/List<Ljava/lang/String;>;", type.getSignature());
        final List<TypeReference> stored = type.getTypeArguments();
        assertThrows(UnsupportedOperationException.class, stored::clear);
    }
}
