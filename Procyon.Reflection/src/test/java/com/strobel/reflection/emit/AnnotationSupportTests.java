package com.strobel.reflection.emit;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.annotation.IncompleteAnnotationException;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class AnnotationSupportTests {
    @Retention(RetentionPolicy.RUNTIME)
    @Inherited
    public @interface Values {
        byte[] bytes() default {1};
        char[] characters() default {'a'};
        double[] doubles() default {1.5};
        float[] floats() default {2.5f};
        int[] integers() default {3};
        long[] longs() default {4L};
        short[] shorts() default {5};
        boolean[] booleans() default {true};
        String[] strings() default {"value"};
        String name() default "sample";
    }

    @Values
    public static class Annotated {
    }

    @Test
    public void discoversAnnotationMetadataAndPrimitiveReturnTypes() {
        final AnnotationType type = AnnotationType.getInstance(Values.class);
        assertSame(type, AnnotationType.getInstance(Values.class));
        assertEquals(RetentionPolicy.RUNTIME, type.retention());
        assertTrue(type.isInherited());
        assertEquals(10, type.members().size());
        assertEquals(10, type.memberDefaults().size());
        assertEquals(String[].class, type.memberTypes().get("strings"));
        assertEquals("sample", type.memberDefaults().get("name"));
        assertTrue(type.toString().contains("sample"));
        final Class<?>[] primitives = {byte.class, char.class, double.class, float.class,
            int.class, long.class, short.class, boolean.class};
        final Class<?>[] wrappers = {Byte.class, Character.class, Double.class, Float.class,
            Integer.class, Long.class, Short.class, Boolean.class};
        for (int index = 0; index < primitives.length; index++) {
            assertEquals(wrappers[index], AnnotationType.invocationHandlerReturnType(primitives[index]));
        }
        assertEquals(String.class, AnnotationType.invocationHandlerReturnType(String.class));
        assertEquals(RetentionPolicy.RUNTIME, AnnotationType.getInstance(Retention.class).retention());
    }

    @Test
    public void matchesRealAnnotationEqualityHashingAndArrayCopies() throws Exception {
        final Values real = Annotated.class.getAnnotation(Values.class);
        final Values first = proxy();
        final Values second = proxy();
        assertEquals(Values.class, first.annotationType());
        assertEquals(real, first);
        assertEquals(first, real);
        assertEquals(first, second);
        assertEquals(real.hashCode(), first.hashCode());
        assertNotEquals(first, "sample");
        assertEquals("sample", first.name());
        assertTrue(first.toString().contains("name=sample"));

        for (final Method method : Values.class.getDeclaredMethods()) {
            if (method.getReturnType().isArray()) {
                final Object initial = method.invoke(first);
                final Object copy = method.invoke(first);
                assertNotSame(initial, copy);
                assertEquals(Array.get(initial, 0), Array.get(copy, 0));
                assertTrue(first.toString().contains(method.getName() + "="));
            }
        }
        first.integers()[0] = -1;
        assertArrayEquals(new int[]{3}, first.integers());

        final Map<String, Object> different = defaults();
        different.put("name", "different");
        assertNotEquals(first, AnnotationSupport.annotationForMap(Values.class, different));
    }

    @Test
    public void preservesAnnotationValuesAfterSerialization() throws Exception {
        final Values original = proxy();
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
            output.writeObject(original);
        }
        try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            final Values restored = (Values) input.readObject();
            assertEquals(original, restored);
            assertEquals(original.hashCode(), restored.hashCode());
            assertArrayEquals(original.strings(), restored.strings());
        }
    }

    @Test
    public void reportsMissingAnnotationMembers() {
        final Values incomplete = AnnotationSupport.annotationForMap(Values.class, Collections.emptyMap());
        assertThrows(IncompleteAnnotationException.class, incomplete::name);
    }

    private static Values proxy() {
        return AnnotationSupport.annotationForMap(Values.class, defaults());
    }

    private static Map<String, Object> defaults() {
        return new HashMap<>(AnnotationType.getInstance(Values.class).memberDefaults());
    }
}
