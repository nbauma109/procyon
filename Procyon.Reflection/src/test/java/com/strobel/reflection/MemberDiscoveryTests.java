package com.strobel.reflection;

import org.junit.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

public class MemberDiscoveryTests {
    public static class Fixture {
        public int number;
        String hidden;

        public Fixture() {
            this(0);
        }

        public Fixture(final int number) {
            this.number = number;
        }

        public int calculate(final int value) {
            return number + value;
        }

        public static String calculateText(final String text) {
            return text;
        }

        @Deprecated
        public <T extends Number> T identity(final T value) throws IOException {
            if (value == null) {
                throw new IOException("Missing value.");
            }
            return value;
        }

        public static class Nested {
        }
    }

    @Test
    public void findsMembersByNameAndKind() {
        final Type<Fixture> type = Type.of(Fixture.class);
        assertEquals(1, type.getMember("number", MemberType.Field).size());
        assertEquals(1, type.getMember("calculate", MemberType.Method).size());
        assertEquals(1, type.getMember("number").size());
        assertEquals(0, type.getMember("absent").size());
        assertEquals(0, type.getMember("absent", MemberType.Field).size());
        assertEquals(0, type.getMember("absent", MemberType.Method).size());
        assertEquals(0, type.getMember("absent", MemberType.Constructor).size());
        assertEquals(0, type.getMember("absent", MemberType.NestedType).size());
        assertEquals(0, type.getMember("number", BindingFlags.All, EnumSet.noneOf(MemberType.class)).size());
        assertEquals("number", type.getMember("NUMBER",
            EnumSet.of(BindingFlags.Public, BindingFlags.Instance, BindingFlags.IgnoreCase),
            EnumSet.of(MemberType.Field)).get(0).getName());
        assertEquals(2, type.getMember("calculate*", BindingFlags.PublicAll,
            EnumSet.of(MemberType.Method)).size());
    }

    @Test
    public void enumeratesAndFiltersDeclaredMembers() {
        final Type<Fixture> type = Type.of(Fixture.class);
        final Set<String> fieldNames = new HashSet<>();
        for (final MemberInfo member : type.getMembers(BindingFlags.AllDeclared, MemberType.Field)) {
            final FieldInfo field = (FieldInfo) member;
            if (!field.getRawField().isSynthetic()) {
                assertEquals(Fixture.class, field.getRawField().getDeclaringClass());
                assertTrue(fieldNames.add(field.getName()));
            }
        }
        assertEquals(new HashSet<>(Arrays.asList("number", "hidden")), fieldNames);
        assertEquals(2, type.getMembers(BindingFlags.AllDeclared, MemberType.Constructor).size());
        final Set<String> methodNames = new HashSet<>();
        for (final MemberInfo member : type.getMembers(BindingFlags.AllDeclared, MemberType.Method)) {
            final MethodInfo method = (MethodInfo) member;
            if (!method.getRawMethod().isSynthetic()) {
                assertEquals(Fixture.class, method.getRawMethod().getDeclaringClass());
                assertTrue(methodNames.add(method.getName()));
            }
        }
        assertEquals(new HashSet<>(Arrays.asList("calculate", "calculateText", "identity")), methodNames);
        assertEquals(0, type.getMembers(BindingFlags.AllDeclared, EnumSet.noneOf(MemberType.class)).size());
        final MemberList<?> members = type.getMembers(BindingFlags.AllDeclared);
        assertTrue(members.size() >= 7);
        final MemberList<?> methods = type.findMembers(EnumSet.of(MemberType.Method), BindingFlags.AllDeclared,
            (member, criteria) -> member.getName().startsWith((String) criteria), "calculate");
        assertEquals(2, methods.size());
        final MemberList<?> fields = type.findMembers(EnumSet.of(MemberType.Field), BindingFlags.AllDeclared,
            (member, criteria) -> member.getName().equals(criteria), "hidden");
        assertEquals(1, fields.size());
        assertEquals("hidden", fields.get(0).getName());
        assertEquals(2, type.findMembers(EnumSet.of(MemberType.Constructor), BindingFlags.AllDeclared, null, null).size());
        assertEquals(Fixture.Nested.class, type.getNestedType("Nested").getErasedClass());
    }

    @Test
    public void describesGenericMethodsAndDeclaredExceptions() {
        final Type<Fixture> type = Type.of(Fixture.class);
        final MethodInfo method = type.getMethod("identity", Types.Number);
        assertNotNull(method);
        assertTrue(method.isGenericMethodDefinition());
        assertTrue(method.containsGenericParameters());
        assertTrue(method.isAnnotationPresent(Deprecated.class));
        assertNotNull(method.getAnnotation(Deprecated.class));
        assertEquals(1, method.getDeclaredAnnotations().length);
        assertEquals(1, method.getAnnotations().length);
        assertTrue(method.getDescription().contains("identity("));
        assertTrue(method.getDescription().contains("IOException"));
        assertTrue(method.getSimpleDescription().contains("identity("));
        assertTrue(method.getBriefDescription().contains("identity("));
        assertTrue(method.getErasedDescription().contains("identity("));
        final MethodInfo closed = method.makeGenericMethod(Types.Integer);
        assertFalse(closed.containsGenericParameters());
        assertEquals(Integer.class, closed.getReturnType().getErasedClass());
    }
}
