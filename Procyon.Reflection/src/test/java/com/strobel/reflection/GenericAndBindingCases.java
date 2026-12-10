package com.strobel.reflection;

import com.strobel.reflection.emit.TypeBuilder;
import java.io.Serializable;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class GenericAndBindingCases {
    private GenericAndBindingCases() {}

    /**
     * Constructors declaring their own type variables, which the model replaces with their erasure.
     */
    public static class GenericConstructorTests {
        public static final class Fixture {
            private final Object[] _arguments;

            public <T> Fixture(final List<T> items) {
                _arguments = new Object[] { items };
            }

            public <N extends Number> Fixture(final N number, final N[] numbers) {
                _arguments = new Object[] { number, numbers };
            }

            public <C extends Comparable<C>> Fixture(final C first, final List<? extends C> rest, final int count) {
                _arguments = new Object[] { first, rest, count };
            }

            public int size() {
                return _arguments.length;
            }
        }

        @Test
        public void resolvesTheMembersOfAClassWithGenericConstructors() {
            final Type<Fixture> type = Type.of(Fixture.class);

            assertEquals(1, type.getMethods(BindingFlags.PublicInstanceDeclared).size());

            final ConstructorList constructors = type.getConstructors();

            assertEquals(3, constructors.size());

            for (final ConstructorInfo constructor : constructors) {
                final Class<?>[] expected = constructor.getRawConstructor().getParameterTypes();
                final ParameterList parameters = constructor.getParameters();

                assertEquals(expected.length, parameters.size());

                for (int i = 0; i < expected.length; i++) {
                    assertEquals(expected[i], parameters.get(i).getParameterType().getErasedClass());
                }
            }
        }
    }

    /** Generic types of members are reflected as the java.lang.reflect classes describe them. */
    public static class ReflectedGenericTypeTests {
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

    public static class BinderRawArgumentTests {
        public interface RawList extends List {
        }

        public static class Overloads {
            public static String pick(final Object value) {
                return "object " + value;
            }

            public static String pick(final List<String> value) {
                return "list " + value.size();
            }

            @SafeVarargs
            public static String many(final List<String>... values) {
                return "many" + values.length;
            }
        }

        private static final Type<Overloads> OVERLOADS = Type.of(Overloads.class);

        @Test
        public void aTypeWhichIsStillBeingBuiltFitsTheOverloadTakingObject() {
            final TypeBuilder<?> builder = new TypeBuilder<>(
                "com.strobel.reflection.BuiltRaw", Modifier.PUBLIC, Types.Object, TypeList.empty(), MethodHandles.lookup());

            builder.defineGenericParameters("T");

            final MethodInfo picked = OVERLOADS.getMethod("pick", BindingFlags.PublicStatic, builder);

            assertNotNull(picked);
            assertEquals(Types.Object, picked.getParameters().get(0).getParameterType());
        }

        @Test
        public void anArrayOfATypeWhichIsStillBeingBuiltFitsTheOverloadTakingObject() {
            final TypeBuilder<?> builder = new TypeBuilder<>(
                "com.strobel.reflection.BuiltRawArray", Modifier.PUBLIC, Types.Object, TypeList.empty(), MethodHandles.lookup());

            builder.defineGenericParameters("T");

            final MethodInfo picked = OVERLOADS.getMethod("pick", BindingFlags.PublicStatic, builder.makeArrayType());

            assertNotNull(picked);
            assertEquals(Types.Object, picked.getParameters().get(0).getParameterType());
        }

        @Test
        public void aConstructedTypeWhichIsStillBeingBuiltFitsTheOverloadTakingObject() {
            final TypeBuilder<?> builder = new TypeBuilder<>(
                "com.strobel.reflection.BuiltBox", Modifier.PUBLIC, Types.Object, TypeList.empty(), MethodHandles.lookup());

            builder.defineGenericParameters("T");

            final Type<?> constructed = builder.makeGenericType(Types.String);
            final MethodInfo picked = OVERLOADS.getMethod("pick", BindingFlags.PublicStatic, constructed.makeArrayType());

            assertNotNull(picked);
            assertEquals(Types.Object, picked.getParameters().get(0).getParameterType());
        }

        @Test
        public void aTypeVariableOfABuilderFitsTheOverloadTakingObject() {
            final TypeBuilder<?> builder = new TypeBuilder<>(
                "com.strobel.reflection.BuiltVariable", Modifier.PUBLIC, Types.Object, TypeList.empty(), MethodHandles.lookup());

            final MethodInfo picked = OVERLOADS.getMethod(
                "pick", BindingFlags.PublicStatic, builder.defineGenericParameters("T")[0]);

            assertNotNull(picked);
            assertEquals(Types.Object, picked.getParameters().get(0).getParameterType());
        }

        @Test
        public void aWildcardBoundedByATypeWhichIsStillBeingBuiltFitsTheOverloadTakingObject() {
            final TypeBuilder<?> builder = new TypeBuilder<>(
                "com.strobel.reflection.BuiltBound", Modifier.PUBLIC, Types.Object, TypeList.empty(), MethodHandles.lookup());

            final MethodInfo picked = OVERLOADS.getMethod("pick", BindingFlags.PublicStatic, Type.makeExtendsWildcard(builder));

            assertNotNull(picked);
            assertEquals(Types.Object, picked.getParameters().get(0).getParameterType());
        }

        @Test
        public void anIntersectionWithATypeWhichIsStillBeingBuiltFitsTheOverloadTakingObject() {
            final TypeBuilder<?> builder = new TypeBuilder<>(
                "com.strobel.reflection.BuiltIntersected", Modifier.PUBLIC, Types.Object, TypeList.empty(), MethodHandles.lookup());

            final MethodInfo picked = OVERLOADS.getMethod(
                "pick", BindingFlags.PublicStatic, Type.makeCompoundType(Type.list(builder, Type.of(Runnable.class))));

            assertNotNull(picked);
            assertEquals(Types.Object, picked.getParameters().get(0).getParameterType());
        }

        @Test
        public void rawElementsFitAVariableArityParameterOfParameterizedTypes() {
            final Type<?> raw = Type.of(List.class);

            assertNotNull(OVERLOADS.getMethod("many", BindingFlags.PublicStatic, raw));
            assertNotNull(OVERLOADS.getMethod("many", BindingFlags.PublicStatic, Type.of(RawList.class)));
            assertNotNull(OVERLOADS.getMethod("many", BindingFlags.PublicStatic, Type.of(RawList[].class)));
            assertNotNull(OVERLOADS.getMethod("many", BindingFlags.PublicStatic, raw, raw));
            assertNull(OVERLOADS.getMethod("many", BindingFlags.PublicStatic, Types.String));
        }
    }

    public static class SignatureComparisonTests {
        public static class Base {
            public String accept(final String value) {
                return value;
            }
        }

        public static class Derived extends Base {
            @Override
            public String accept(final String value) {
                return value.trim();
            }

            public String accept(final Integer value) {
                return String.valueOf(value);
            }
        }

        private static MethodBase accept(final Type<?> owner, final Type<?> parameter) {
            return owner.getMethod("accept", BindingFlags.PublicInstanceDeclared, parameter);
        }

        @Test
        public void comparesSignaturesByReturnAndParameterTypes() {
            final SignatureType signature = new SignatureType(Types.String, Type.list(Types.Integer));
            final SignatureType same = new SignatureType(Types.String, Type.list(Types.Integer));

            assertTrue(signature.isEquivalentTo(signature));
            assertEquals(signature, same);
            assertEquals(signature.hashCode(), same.hashCode());
            assertFalse(signature.isEquivalentTo(null));
            assertNotEquals(signature, new SignatureType(Types.Object, Type.list(Types.Integer)));
            assertNotEquals(signature, new SignatureType(Types.String, TypeList.empty()));
            assertNotEquals(signature, new SignatureType(Types.String, Type.list(Types.Long)));
            assertSame(Types.String, signature.getReturnType());
            assertEquals(1, signature.getParameterTypes().size());
            assertSame(signature, signature.getErasedSignature());
            assertFalse(signature.containsGenericParameters());
        }

        @Test
        public void erasesGenericSignatures() {
            final Type<?> variable = Type.of(List.class).getGenericTypeParameters().get(0);
            final SignatureType signature = new SignatureType(variable, Type.list(variable));

            assertTrue(signature.containsGenericParameters());
            assertTrue(signature.containsGenericParameter(variable));
            assertEquals(new SignatureType(Types.Object, Type.list(Types.Object)), signature.getErasedSignature());
        }

        @Test
        public void picksTheMethodDeclaredDeepestInTheHierarchy() {
            final MethodBase inherited = accept(Type.of(Base.class), Types.String);
            final MethodBase overriding = accept(Type.of(Derived.class), Types.String);
            final MethodBase overload = accept(Type.of(Derived.class), Types.Integer);

            assertTrue(Binder.compareMethodSignatureAndName(inherited, overriding));
            assertFalse(Binder.compareMethodSignatureAndName(overriding, overload));
            assertEquals(1, Binder.getHierarchyDepth(Types.Object));
            assertEquals(3, Binder.getHierarchyDepth(Type.of(Derived.class)));
            assertSame(overriding, Binder.findMostDerivedNewSlotMethod(new MethodBase[] { inherited, overriding }, 2));

            final MethodBase[] sameDepth = { overriding, overload };

            assertThrows(RuntimeException.class, () -> Binder.findMostDerivedNewSlotMethod(sameDepth, 2));
        }
    }
}
