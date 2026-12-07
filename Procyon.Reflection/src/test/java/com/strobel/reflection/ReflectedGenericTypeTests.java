package com.strobel.reflection;

import org.junit.Test;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.Assert.*;

/** Generic types of members are reflected as the java.lang.reflect classes describe them. */
public class ReflectedGenericTypeTests {
    @SuppressWarnings("unused")
    public static class Shapes<T extends Number & Comparable<T>> {
        public List<? extends Number> upper;
        public List<? super Integer> lower;
        public List<?> any;
        public Map<String, ? extends List<? super Integer>> nested;
        public List<String>[] arrayOfLists;
        public T[] variables;
        public List<T>[] listsOfVariables;
        public Comparable<? super T> comparator;
        public Map.Entry<String, List<? extends T>> entry;
        public Set<? extends Serializable>[][] matrix;

        public <U extends Number & Comparable<U>> Map<U, ? super T> convert(final List<? extends U> values) {
            if (values == null) {
                throw new IllegalArgumentException("values");
            }

            return null;
        }
    }

    @Test
    public void describesTheTypesOfFieldsAsJavaDoes() {
        final Type<?> shapes = Type.of(Shapes.class);
        final Set<String> differences = new TreeSet<>();

        for (final java.lang.reflect.Field field : Shapes.class.getFields()) {
            final String expected = field.getGenericType().getTypeName();
            final String actual = describe(shapes.getField(field.getName()).getFieldType());

            if (!expected.equals(actual)) {
                differences.add(field.getName() + ": expected " + expected + " but was " + actual);
            }
        }

        assertTrue(differences.toString(), differences.isEmpty());
    }

    @Test
    public void describesTheSignatureOfAGenericMethodAsJavaDoes() throws ReflectiveOperationException {
        final java.lang.reflect.Method expected = Shapes.class.getMethod("convert", List.class);
        final MethodInfo actual = Type.of(Shapes.class).getMethod("convert", Type.of(List.class));

        assertEquals(expected.getGenericReturnType().getTypeName(), describe(actual.getReturnType()));
        assertEquals(expected.getGenericParameterTypes()[0].getTypeName(),
                     describe(actual.getParameters().get(0).getParameterType()));
        assertEquals(1, actual.getGenericMethodParameters().size());
        assertEquals("U", actual.getGenericMethodParameters().get(0).getFullName().replaceAll(" .*", ""));
        assertTrue(actual.isGenericMethodDefinition());
    }

    @Test
    public void reflectsTheBoundsOfClassTypeVariables() {
        final TypeList variables = Type.of(Shapes.class).getGenericTypeParameters();

        assertEquals(1, variables.size());
        assertEquals("T", variables.get(0).getFullName().replaceAll(" .*", ""));
        assertTrue(variables.get(0).isGenericParameter());
        assertTrue(Types.Number.isAssignableFrom(variables.get(0).getExtendsBound().isCompoundType()
                                                 ? variables.get(0).getExtendsBound().getBaseType()
                                                 : variables.get(0).getExtendsBound()));
    }

    /** Writes a type as {@link java.lang.reflect.Type#getTypeName()} writes the type it was reflected from. */
    private static String describe(final Type<?> type) {
        if (type.isArray()) {
            return describe(type.getElementType()) + "[]";
        }

        if (type.isWildcardType()) {
            if (type.hasSuperBound()) {
                return "? super " + describe(type.getSuperBound());
            }
            if (type.hasExtendsBound() && type.getExtendsBound() != Types.Object) {
                return "? extends " + describe(type.getExtendsBound());
            }
            return "?";
        }

        if (type.isGenericParameter()) {
            return type.getFullName().replaceAll(" .*", "");
        }

        final StringBuilder name = new StringBuilder(type.getErasedClass().getTypeName());

        if (type.isGenericType() && !type.isGenericTypeDefinition()) {
            final List<String> arguments = new ArrayList<>();

            for (final Type<?> argument : type.getTypeArguments()) {
                arguments.add(describe(argument));
            }

            name.append('<').append(String.join(", ", arguments)).append('>');
        }

        return name.toString();
    }
}
