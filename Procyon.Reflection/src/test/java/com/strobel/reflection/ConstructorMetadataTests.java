package com.strobel.reflection;

import org.junit.Test;

import java.io.IOException;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

import static org.junit.Assert.*;

public class ConstructorMetadataTests {
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Marker {
        String value();
    }

    public static class Fixture {
        private final String label;
        private final int number;

        public Fixture() {
            label = "";
            number = 0;
        }

        @Marker("constructor")
        public Fixture(final String label, final int number) throws IOException {
            if (number < 0) {
                throw new IOException("Negative value.");
            }
            this.label = label;
            this.number = number;
        }

        public String getLabel() {
            return label;
        }

        public int getNumber() {
            return number;
        }

        public static int identity(final int value) {
            return value;
        }

        public static final int LIMIT = 7;

        public class Inner {
        }
    }

    public static class GenericFailure<E extends Exception> {
        public GenericFailure(final E failure) throws E {
            if (failure != null) {
                throw failure;
            }
        }
    }

    public static class MultipleFailures {
        public MultipleFailures(final int code) throws IOException, ReflectiveOperationException {
            if (code < 0) {
                throw new IOException("Negative value.");
            }
            if (code > 0) {
                throw new ReflectiveOperationException("Positive value.");
            }
        }
    }

    @Test
    public void preservesMultipleDeclaredExceptionsInCachedConstructors() {
        final Type<?> type = Type.of(MultipleFailures.class);
        final ConstructorInfo constructor = type.getConstructor(PrimitiveTypes.Integer);
        final TypeList expected = Type.list(constructor.getRawConstructor().getExceptionTypes());
        assertEquals(2, expected.size());
        assertEquals(expected, constructor.getThrownTypes());
        assertEquals(expected, type.getConstructors().get(0).getThrownTypes());
        assertEquals(TypeList.empty(), Type.of(Fixture.class).getConstructor().getThrownTypes());
    }

    @Test
    public void preservesSpecializedGenericConstructorExceptions() {
        final Type<?> definition = Type.of(GenericFailure.class);
        final Type<?> parameter = definition.getGenericTypeParameters().get(0);
        final ConstructorInfo unbound = definition.getConstructor(parameter);
        assertEquals(Type.list(parameter), unbound.getThrownTypes());
        final Type<?> exception = Type.of(IOException.class);
        final Type<?> specialized = definition.makeGenericType(exception);
        final ConstructorInfo constructor = specialized.getConstructor(exception);
        assertNotNull(constructor);
        assertEquals(Type.list(exception), constructor.getParameters().getParameterTypes());
        assertEquals(Type.list(exception), constructor.getThrownTypes());
    }

    @Test
    public void readsConstructorSignaturesAndParameters() throws Exception {
        final ConstructorInfo constructor = constructor();
        assertEquals("<init>", constructor.getName());
        assertEquals(MemberType.Constructor, constructor.getMemberType());
        assertSame(Type.of(Fixture.class), constructor.getDeclaringType());
        assertEquals("(Ljava/lang/String;I)V", constructor.getSignature());
        assertEquals(constructor.getSignature(), constructor.getErasedSignature());
        assertEquals(Type.list(Types.String, PrimitiveTypes.Integer),
            constructor.getParameters().getParameterTypes());
        assertEquals(Type.list(Type.of(IOException.class)), constructor.getThrownTypes());
        assertEquals(Fixture.class.getConstructor(String.class, int.class), constructor.getRawConstructor());
        assertTrue(constructor.isPublic());
    }

    @Test
    public void describesConstructorsAndDeclaredExceptions() {
        final ConstructorInfo constructor = constructor();
        assertTrue(constructor.getDescription().contains("throws java.io.IOException"));
        assertTrue(constructor.getSimpleDescription().contains("throws IOException"));
        assertTrue(constructor.getBriefDescription().contains("<init>"));
        assertTrue(constructor.getBriefDescription().contains("String"));
        assertTrue(constructor.getErasedDescription().contains("int"));
        assertTrue(constructor.getErasedDescription().contains("String"));
    }

    @Test
    public void readsRuntimeConstructorAnnotations() {
        final ConstructorInfo constructor = constructor();
        assertTrue(constructor.isAnnotationPresent(Marker.class));
        assertEquals("constructor", constructor.getAnnotation(Marker.class).value());
        assertEquals(1, constructor.getAnnotations().length);
        assertEquals(1, constructor.getDeclaredAnnotations().length);
        assertFalse(Type.of(Fixture.class).getConstructor().isAnnotationPresent(Marker.class));
    }

    @Test
    public void invokesConstructorsWithArguments() {
        final Fixture result = (Fixture) constructor().invoke("label", 42);
        assertEquals("label", result.getLabel());
        assertEquals(42, result.getNumber());
        final Fixture empty = Type.of(Fixture.class).newInstance();
        assertEquals("", empty.getLabel());
        assertEquals(0, empty.getNumber());
    }

    @Test
    public void preservesConstructorInvocationFailures() {
        final ConstructorInfo constructor = constructor();
        final RuntimeException failure = assertThrows(RuntimeException.class,
            () -> constructor.invoke("label", -1));
        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        assertEquals(IOException.class, cause.getClass());
        assertEquals("Negative value.", cause.getMessage());
    }

    @Test
    public void preservesStaticMemberIdentity() {
        final Type<?> type = Type.of(Fixture.class);
        final MethodInfo method = type.getMethod("identity", PrimitiveTypes.Integer);
        final FieldInfo field = type.getField("LIMIT");
        assertSame(method, Helper.asMemberOf(type, method));
        assertSame(field, Helper.asMemberOf(type, field));
    }

    @Test
    public void searchesEnclosingTypesAndTerminatesOnMissingSupertypes() {
        final Type<?> outer = Type.of(Fixture.class);
        final Type<?> inner = Type.of(Fixture.Inner.class);
        assertSame(outer, Helper.asOuterSuper(inner, outer));
        assertSame(Types.Object, Helper.asOuterSuper(inner, Types.Object));
        assertNull(Helper.asOuterSuper(Types.String, Types.Number));
        assertNull(Helper.asOuterSuper(inner, Types.Number));
        assertNull(Helper.asOuterSuper(PrimitiveTypes.Integer, Types.Number));
    }

    private static ConstructorInfo constructor() {
        final ConstructorInfo constructor = Type.of(Fixture.class).getConstructor(Types.String, PrimitiveTypes.Integer);
        assertNotNull(constructor);
        return constructor;
    }
}
