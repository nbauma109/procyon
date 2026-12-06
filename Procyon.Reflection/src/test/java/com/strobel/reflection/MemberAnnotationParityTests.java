package com.strobel.reflection;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.lang.annotation.Annotation;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.AnnotatedElement;
import java.util.*;

import static org.junit.Assert.*;

/** Types and members have to report the annotations and describe themselves as Java reports them. */
@RunWith(Parameterized.class)
public class MemberAnnotationParityTests {
    @Parameterized.Parameters(name = "{0}")
    public static List<Class<?>> classes() {
        return Arrays.asList(
            Base.class, Derived.class, Shape.class, Mode.class, Marker.class, Generic.class,
            java.lang.Deprecated.class, java.util.function.Function.class, java.util.EnumMap.class,
            java.lang.Thread.class, java.util.concurrent.ConcurrentHashMap.class
        );
    }

    private final Class<?> javaClass;
    private final Type<?> type;

    public MemberAnnotationParityTests(final Class<?> javaClass) {
        this.javaClass = javaClass;
        this.type = Type.of(javaClass);
    }

    @Test
    public void typesReportTheirAnnotations() {
        assertEquals(names(javaClass.getAnnotations()), names(type.getAnnotations()));
        assertEquals(names(javaClass.getDeclaredAnnotations()), names(type.getDeclaredAnnotations()));

        for (final Class<? extends Annotation> annotation : Arrays.asList(Marker.class, Deprecated.class)) {
            assertEquals(javaClass.isAnnotationPresent(annotation), type.isAnnotationPresent(annotation));
            assertEquals(javaClass.getAnnotation(annotation), type.getAnnotation(annotation));
        }
    }

    @Test
    public void membersReportTheirAnnotations() {
        for (final FieldInfo field : type.getFields(BindingFlags.AllDeclared)) {
            assertAnnotationsMatch(field.getRawField(), field);
        }

        for (final MethodInfo method : type.getMethods(BindingFlags.AllDeclared)) {
            assertAnnotationsMatch(method.getRawMethod(), method);
        }

        for (final ConstructorInfo constructor : type.getConstructors(BindingFlags.AllDeclared)) {
            assertAnnotationsMatch(constructor.getRawConstructor(), constructor);
        }
    }

    @Test
    public void everyDescriptionNamesTheMember() {
        final List<MemberInfo> members = new ArrayList<>();

        for (final FieldInfo field : type.getFields(BindingFlags.AllDeclared)) {
            members.add(field);
        }

        for (final MethodInfo method : type.getMethods(BindingFlags.AllDeclared)) {
            members.add(method);
        }

        for (final MemberInfo member : members) {
            final String name = member.getName();

            assertTrue(member.getSimpleDescription(), member.getSimpleDescription().contains(name));
            assertTrue(member.getBriefDescription(), member.getBriefDescription().contains(name));
            assertTrue(member.getDescription(), member.getDescription().contains(name));
            assertTrue(member.getErasedDescription(), member.getErasedDescription().contains(name));
            assertFalse(member.toString().isEmpty());
        }

        assertTrue(type.getSimpleDescription().contains(javaClass.getSimpleName()));
        assertTrue(type.getErasedDescription().contains(javaClass.getSimpleName()));
    }

    private static void assertAnnotationsMatch(final AnnotatedElement raw, final MemberInfo member) {
        assertEquals(raw.toString(), names(raw.getAnnotations()), names(member.getAnnotations()));

        for (final Annotation annotation : raw.getAnnotations()) {
            assertTrue(raw.toString(), member.isAnnotationPresent(annotation.annotationType()));
            assertEquals(annotation, member.getAnnotation(annotation.annotationType()));
        }

        assertEquals(raw.isAnnotationPresent(Marker.class), member.isAnnotationPresent(Marker.class));
    }

    private static List<String> names(final Annotation[] annotations) {
        final List<String> names = new ArrayList<>();

        for (final Annotation annotation : annotations) {
            names.add(annotation.annotationType().getName());
        }

        Collections.sort(names);
        return names;
    }

    @Inherited
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Marker {
        String value() default "marked";
    }

    @Marker
    public static class Base {
        @Marker
        public int number;

        @Marker("constructor")
        public Base() {
            // Only the annotations of the members matter.
        }

        @Marker
        @Deprecated
        public void run() {
            // Only the annotations of the members matter.
        }
    }

    public static class Derived extends Base {
        @Deprecated
        protected String[] names;
    }

    @Deprecated
    public interface Shape {
        @Marker
        double area();
    }

    public enum Mode {
        @Marker FIRST,
        @Deprecated SECOND
    }

    public static class Generic<T extends Number & Comparable<T>> {
        @Marker
        public List<? extends T> values;
        public Map<String, T[]> arrays;

        public <E extends Exception> T first(final List<? super T> sink, final E failure) throws E {
            if (sink.isEmpty()) {
                throw failure;
            }

            return null;
        }
    }
}
