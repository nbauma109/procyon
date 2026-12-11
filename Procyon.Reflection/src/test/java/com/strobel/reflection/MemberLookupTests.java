package com.strobel.reflection;

import org.junit.Test;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.Assert.*;

/** Members are found by name, kind and binding flags as the language and java.lang.reflect see them. */
public class MemberLookupTests {
    @SuppressWarnings("unused")
    public static class Base {
        public int visible;
        protected int shielded;
        int packaged;
        private int hidden;
        public static int shared;

        public Base() {
            // Only the shape of the members matters here.
        }

        Base(final int number) {
            packaged = number;
        }

        private Base(final String text) {
            hidden = text.length();
        }

        public void greet() {
            // Only the shape of the members matters here.
        }

        void stage() {
            // Only the shape of the members matters here.
        }

        private void secret() {
            // Only the shape of the members matters here.
        }

        public static void helper() {
            // Only the shape of the members matters here.
        }

        public static class Nested {
            // Only the shape of the members matters here.
        }

        public class Inner {
            // Only the shape of the members matters here.
        }
    }

    @SuppressWarnings("unused")
    public static class Derived extends Base {
        public int own;

        public Derived() {
            own = 1;
        }

        @Override
        public void greet() {
            own = 2;
        }

        public void extra(final String text) {
            own = text.length();
        }
    }

    private final Type<?> derived = Type.of(Derived.class);
    private final Type<?> base = Type.of(Base.class);

    @Test
    public void findsFieldsByNameAndAccess() {
        assertEquals(Base.class, derived.getField("visible").getDeclaringType().getErasedClass());
        assertEquals(Derived.class, derived.getField("own").getDeclaringType().getErasedClass());
        assertTrue(Modifier.isStatic(derived.getField("shared").getModifiers()));
        assertNull(derived.getField("visible", BindingFlags.PublicInstanceDeclared));
        assertNull(derived.getField("shared", BindingFlags.PublicInstance));
        assertNotNull(derived.getField("shared", BindingFlags.PublicStatic));
        assertNull(derived.getField("hidden"));
        assertNull(derived.getField("shielded"));
        assertNotNull(derived.getField("shielded", BindingFlags.NonPublicInstance));
        assertNotNull(base.getField("hidden", BindingFlags.NonPublicInstance));
        assertNotNull(base.getField("packaged", BindingFlags.NonPublicInstanceDeclared));
        assertNull(base.getField("missing"));
        assertEquals(names(Derived.class.getFields()), memberNames(derived.getFields()));
        assertEquals(names(Base.class.getDeclaredFields()), memberNames(base.getFields(BindingFlags.AllDeclared)));
    }

    @Test
    public void findsMethodsByNameAndParameters() {
        assertEquals(Derived.class, derived.getMethod("greet").getDeclaringType().getErasedClass());
        // Static members of a base class are only inherited when the hierarchy is flattened.
        assertNull(derived.getMethod("helper"));
        assertEquals(Base.class, derived.getMethod("helper", EnumSet.of(
            BindingFlags.Public, BindingFlags.Static, BindingFlags.FlattenHierarchy)).getDeclaringType().getErasedClass());
        assertEquals("extra", derived.getMethod("extra", Types.String).getName());
        // Without parameter types, the only method of that name is the one found.
        assertEquals("extra", derived.getMethod("extra").getName());
        assertNull(derived.getMethod("extra", PrimitiveTypes.Integer));
        assertNull(derived.getMethod("secret"));
        assertNull(derived.getMethod("stage"));
        assertNotNull(derived.getMethod("stage", BindingFlags.NonPublicInstance));
        assertNotNull(base.getMethod("secret", BindingFlags.NonPublicInstanceDeclared));
        assertNull(derived.getMethod("greet", BindingFlags.PublicStatic));
        assertNull(derived.getMethod("helper", BindingFlags.PublicStatic));
        assertNull(base.getMethod("missing"));

        final Set<String> publicNames = new TreeSet<>();

        for (final java.lang.reflect.Method method : Derived.class.getMethods()) {
            publicNames.add(method.getName());
        }

        final Set<String> found = new TreeSet<>();

        final Set<BindingFlags> flattened = EnumSet.of(
            BindingFlags.Public, BindingFlags.Instance, BindingFlags.Static, BindingFlags.FlattenHierarchy);

        for (final MethodInfo method : derived.getMethods(flattened)) {
            found.add(method.getName());
        }

        assertEquals(publicNames, found);
    }

    @Test
    public void findsConstructorsByParameters() {
        assertEquals(0, derived.getConstructor().getParameters().size());
        assertNull(derived.getConstructor(Types.String));
        assertEquals(1, derived.getConstructors().size());
        assertNull(base.getConstructor(PrimitiveTypes.Integer));
        assertNotNull(base.getConstructor(BindingFlags.NonPublicInstance, PrimitiveTypes.Integer));
        assertNotNull(base.getConstructor(BindingFlags.NonPublicInstance, Types.String));
        assertNotNull(base.getConstructor(BindingFlags.PublicInstance));
        assertEquals(3, base.getConstructors(BindingFlags.AllInstance).size());
    }

    @Test
    public void findsNestedTypesAndMembersOfEveryKind() {
        assertEquals(Base.Nested.class, base.getNestedType("Nested").getErasedClass());
        assertNull(base.getNestedType("Missing"));
        assertNull(derived.getNestedType("Nested", BindingFlags.PublicAllDeclared));
        assertEquals(2, base.getNestedTypes().size());

        final List<String> nested = new ArrayList<>();

        for (final Type<?> type : base.getNestedTypes()) {
            nested.add(type.getErasedClass().getSimpleName());
        }

        Collections.sort(nested);
        assertEquals(java.util.Arrays.asList("Inner", "Nested"), nested);

        assertEquals(1, derived.getMember("extra").size());
        assertEquals(MemberType.Method, derived.getMember("extra").get(0).getMemberType());
        assertEquals(MemberType.Field, derived.getMember("own").get(0).getMemberType());
        assertEquals(1, derived.getMember("own", MemberType.Field).size());
        assertEquals(0, derived.getMember("own", MemberType.Method).size());
        assertEquals(0, derived.getMember("missing").size());

        final Set<BindingFlags> flags = BindingFlags.PublicInstanceDeclared;

        assertEquals(1, derived.getMembers(flags, MemberType.Field).size());
        assertTrue(derived.getMembers().size() > derived.getMembers(flags).size());
        assertTrue(derived.getMembers(MemberType.Method).size() >= 2);

        final MemberList<? extends MemberInfo> matches = derived.findMembers(
            EnumSet.of(MemberType.Method, MemberType.Field),
            BindingFlags.PublicInstance,
            (member, criteria) -> member.getName().startsWith((String) criteria),
            "gre"
        );

        assertEquals(1, matches.size());
        assertEquals("greet", matches.get(0).getName());
    }

    @Test
    public void createsInstancesAndLooksUpTypesByName() {
        assertTrue(derived.newInstance() instanceof Derived);
        assertEquals("abc", Type.of(StringBuilder.class).newInstance("abc").toString());

        final Type<StringBuilder> builder = Type.of(StringBuilder.class);
        final Object[] arguments = { new Object(), 1, 2 };

        assertThrows(RuntimeException.class, () -> builder.newInstance(arguments));
        assertSame(Types.String, Type.forName("java.lang.String"));
        assertNull(Type.forName("no.such.Type", false));
        assertThrows(Throwable.class, () -> Type.forName("no.such.Type"));
        assertEquals(List.class, Type.forName("Ljava/util/List<Ljava/lang/String;>;").getErasedClass());
    }

    @Test
    public void walksDownToTheElementsOfArraysAndWildcards() {
        final Type<?> matrix = PrimitiveTypes.Integer.makeArrayType().makeArrayType();

        assertSame(PrimitiveTypes.Integer.makeArrayType(), matrix.getElementType());
        assertSame(PrimitiveTypes.Integer, matrix.getElementType().getElementType());
        assertTrue(matrix.hasElementType());
        assertThrows(RuntimeException.class, Types.String::getElementType);
        assertFalse(Types.String.hasElementType());
        assertSame(Types.Number, Type.makeExtendsWildcard(Types.Number).getExtendsBound());
        assertTrue(Type.makeExtendsWildcard(Types.Number).isBoundedType());
        assertTrue(Type.makeSuperWildcard(Types.Integer).isBoundedType());
        assertTrue(Type.makeWildcard().isUnbounded());
        assertFalse(Type.makeWildcard().hasSuperBound());
        assertSame(Types.Integer, Type.makeSuperWildcard(Types.Integer).getSuperBound());
        assertSame(Type.of(List.class), Type.of(List.class).makeGenericType(Types.String).getGenericTypeDefinition());
        assertTrue(Type.of(java.util.concurrent.TimeUnit.class).implementsInterface(Type.of(java.io.Serializable.class)));
        assertFalse(Types.String.implementsInterface(Type.of(Runnable.class)));
    }

    private static Set<String> names(final java.lang.reflect.Field[] fields) {
        final Set<String> names = new TreeSet<>();

        for (final java.lang.reflect.Field field : fields) {
            names.add(field.getName());
        }

        return names;
    }

    private static Set<String> memberNames(final MemberList<? extends MemberInfo> members) {
        final Set<String> names = new TreeSet<>();

        for (final MemberInfo member : members) {
            names.add(member.getName());
        }

        return names;
    }
}
