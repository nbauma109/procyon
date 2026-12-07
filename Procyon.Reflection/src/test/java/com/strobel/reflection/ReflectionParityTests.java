package com.strobel.reflection;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.junit.Assert.*;

/** The reflection model has to describe classes the way {@code java.lang.reflect} does. */
@RunWith(Parameterized.class)
public class ReflectionParityTests {
    @Parameterized.Parameters(name = "{0}")
    public static List<Class<?>> classes() {
        return Arrays.asList(
            Object.class, String.class, Integer.class, Number.class, Math.class, Class.class, Thread.class,
            Comparable.class, Runnable.class, Iterable.class, List.class, Map.class, Map.Entry.class,
            ArrayList.class, LinkedList.class, HashMap.class, LinkedHashMap.class, TreeMap.class, EnumMap.class,
            ConcurrentHashMap.class, Collections.class, Arrays.class, Optional.class, Function.class,
            Stream.class, TimeUnit.class, BigDecimal.class, ByteBuffer.class, Path.class, StringBuilder.class,
            Throwable.class, Deprecated.class, Fixtures.class, Fixtures.Inner.class, Fixtures.Shape.class,
            Fixtures.Color.class
        );
    }

    private final Class<?> javaClass;
    private final Type<?> type;

    public ReflectionParityTests(final Class<?> javaClass) {
        this.javaClass = javaClass;
        this.type = Type.of(javaClass);
    }

    @Test
    public void describesTheClassItself() {
        assertSame(javaClass, type.getErasedClass());
        assertEquals(javaClass.getSimpleName(), type.getName().substring(type.getName().lastIndexOf('$') + 1)
                                                    .substring(type.getName().lastIndexOf('.') + 1));
        assertEquals(javaClass.isInterface(), type.isInterface());
        assertEquals(javaClass.isEnum(), type.isEnum());
        assertEquals(javaClass.getTypeParameters().length > 0, type.isGenericType());
        assertEquals(Modifier.isAbstract(javaClass.getModifiers()), Modifier.isAbstract(type.getModifiers()));
        assertEquals(javaClass.getInterfaces().length, type.getExplicitInterfaces().size());

        for (int i = 0; i < javaClass.getInterfaces().length; i++) {
            assertSame(javaClass.getInterfaces()[i], type.getExplicitInterfaces().get(i).getErasedClass());
        }

        if (javaClass.getSuperclass() != null) {
            assertSame(javaClass.getSuperclass(), type.getBaseType().getErasedClass());
        }

        assertEquals('L' + javaClass.getName().replace('.', '/') + ';', type.getErasedSignature());
        assertFalse(type.getFullName().isEmpty());
        assertFalse(type.getSignature().isEmpty());
        assertTrue(type.getBriefDescription().contains(javaClass.getSimpleName()));
        assertTrue(type.getDescription().contains(javaClass.getSimpleName()));
        assertTrue(type.toString().contains(javaClass.getSimpleName()));
    }

    @Test
    public void listsTheDeclaredMethods() {
        final Set<String> expected = new TreeSet<>();
        final Set<String> actual = new TreeSet<>();

        for (final Method method : javaClass.getDeclaredMethods()) {
            if (!method.isSynthetic()) {
                expected.add(method.getName() + descriptor(method.getParameterTypes(), method.getReturnType()));
            }
        }

        for (final MethodInfo method : type.getMethods(BindingFlags.AllDeclared)) {
            final Method raw = method.getRawMethod();

            if (raw.isSynthetic()) {
                continue;
            }

            actual.add(method.getName() + method.getErasedSignature());
            assertEquals(raw.getName(), method.getName());
            assertEquals(raw.getParameterTypes().length, method.getParameters().size());
            assertEquals(Modifier.isStatic(raw.getModifiers()), method.isStatic());
            assertEquals(Modifier.isPublic(raw.getModifiers()), method.isPublic());
            assertEquals(raw.getTypeParameters().length > 0, method.isGenericMethod());
            assertFalse(method.getSignature().isEmpty());
            assertTrue(method.getBriefDescription().contains(raw.getName()));
            assertTrue(method.getDescription().contains(raw.getName()));
            assertTrue(method.toString().contains(raw.getName()));

            for (int i = 0; i < raw.getParameterTypes().length; i++) {
                assertSame(raw.getParameterTypes()[i],
                           method.getParameters().get(i).getParameterType().getErasedClass());
            }
        }

        assertEquals(expected, actual);
    }

    @Test
    public void listsTheDeclaredFieldsAndConstructors() {
        final Set<String> expected = new TreeSet<>();
        final Set<String> actual = new TreeSet<>();

        for (final Field field : javaClass.getDeclaredFields()) {
            if (!field.isSynthetic()) {
                expected.add(field.getName() + ':' + descriptor(field.getType()));
            }
        }

        for (final FieldInfo field : type.getFields(BindingFlags.AllDeclared)) {
            if (!field.getRawField().isSynthetic()) {
                actual.add(field.getName() + ':' + field.getFieldType().getErasedSignature());
                assertEquals(Modifier.isStatic(field.getRawField().getModifiers()), field.isStatic());
                assertTrue(field.getDescription().contains(field.getName()));
                assertTrue(field.getBriefDescription().contains(field.getName()));
                assertFalse(field.getSignature().isEmpty());
            }
        }

        assertEquals(expected, actual);

        final Set<String> expectedConstructors = new TreeSet<>();
        final Set<String> actualConstructors = new TreeSet<>();

        for (final Constructor<?> constructor : javaClass.getDeclaredConstructors()) {
            if (!constructor.isSynthetic()) {
                expectedConstructors.add(descriptor(constructor.getParameterTypes(), void.class));
            }
        }

        for (final ConstructorInfo constructor : type.getConstructors(BindingFlags.AllDeclared)) {
            if (!constructor.getRawConstructor().isSynthetic()) {
                actualConstructors.add(constructor.getErasedSignature());
                assertFalse(constructor.getSignature().isEmpty());
                assertFalse(constructor.getDescription().isEmpty());
                assertFalse(constructor.getBriefDescription().isEmpty());
            }
        }

        assertEquals(expectedConstructors, actualConstructors);
    }

    @Test
    public void findsPublicMethodsByTheirParameterTypes() {
        for (final Method method : javaClass.getDeclaredMethods()) {
            if (method.isSynthetic() || method.isBridge() || !Modifier.isPublic(method.getModifiers()) ||
                method.getTypeParameters().length > 0) {

                continue;
            }

            final Type<?>[] parameters = new Type<?>[method.getParameterTypes().length];

            for (int i = 0; i < parameters.length; i++) {
                parameters[i] = Type.of(method.getParameterTypes()[i]);
            }

            final MethodInfo found;

            try {
                found = type.getMethod(method.getName(), BindingFlags.AllDeclared, parameters);
            }
            catch (final RuntimeException e) {
                throw new AssertionError(method.toString(), e);
            }

            assertNotNull(method.toString(), found);
            assertArrayEquals(method.toString(), method.getParameterTypes(), found.getRawMethod().getParameterTypes());
        }
    }

    @Test
    public void agreesOnAssignability() {
        for (final Class<?> other : classes()) {
            assertEquals(
                other.getName() + " to " + javaClass.getName(),
                javaClass.isAssignableFrom(other),
                type.isAssignableFrom(Type.of(other))
            );
        }
    }

    private static String descriptor(final Class<?>[] parameters, final Class<?> result) {
        final StringBuilder signature = new StringBuilder("(");

        for (final Class<?> parameter : parameters) {
            signature.append(descriptor(parameter));
        }

        return signature.append(')').append(descriptor(result)).toString();
    }

    private static String descriptor(final Class<?> type) {
        final String array = java.lang.reflect.Array.newInstance(type == void.class ? Object.class : type, 0)
                                                    .getClass()
                                                    .getName();

        return type == void.class ? "V" : array.substring(1).replace('.', '/');
    }

    @SuppressWarnings("unused")
    public static class Fixtures<T extends Number & Comparable<T>> {
        public static final int CONSTANT = 3;
        protected T value;
        T[] values;
        List<? extends T> upper;
        List<? super T> lower;
        Map<String, List<T[]>> nested;
        volatile long[][] grid;
        transient Fixtures<T>.Inner inner;

        public Fixtures() {
        }

        protected Fixtures(final T value, final T... values) {
            this.value = value;
            this.values = values;
        }

        public <R extends T> R pick(final List<R> candidates, final Comparable<? super R> key) {
            return candidates.get(key.compareTo(candidates.get(0)) > 0 ? candidates.size() - 1 : 0);
        }

        public synchronized List<? extends T> upper(final int[] indexes) throws IllegalStateException {
            return upper.subList(0, indexes.length);
        }

        static <E extends Enum<E>> E first(final Class<E> type) {
            return type.getEnumConstants()[0];
        }

        public class Inner {
            public T outerValue() {
                return value;
            }
        }

        public interface Shape extends Comparable<Shape> {
            double area();
        }

        public enum Color {
            RED, GREEN
        }
    }
}
