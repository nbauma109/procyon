package com.strobel.reflection;

import java.io.Serializable;
import java.lang.reflect.GenericArrayType;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class TypeQueryCases {
    private TypeQueryCases() {}

    public static class TypeBindingsTests {
        public static class Pair<F, S> {
        }

        public static class Other<T> {
        }

        private static TypeList pairParameters() {
            return Type.of(Pair.class).getGenericTypeParameters();
        }

        @Test
        public void describesUnboundParameters() {
            final TypeList parameters = pairParameters();
            final TypeBindings bindings = TypeBindings.createUnbound(parameters);
            assertEquals(2, bindings.size());
            assertFalse(bindings.isEmpty());
            assertEquals(parameters, bindings.getGenericParameters());
            assertEquals(parameters, bindings.getBoundTypes());
            assertTrue(bindings.hasUnboundParameters());
            assertFalse(bindings.hasBoundParameters());
            assertFalse(bindings.hasConcreteParameters());
            assertTrue(bindings.containsGenericParameter(parameters.get(0)));
            assertFalse(bindings.containsGenericParameter(null));
            assertFalse(bindings.containsBoundType(null));
        }

        @Test
        public void describesConcreteAndPartiallyBoundParameters() {
            final TypeList parameters = pairParameters();
            final Type<?> first = parameters.get(0);
            final Type<?> second = parameters.get(1);
            final TypeBindings bindings = TypeBindings.createUnbound(parameters)
                .withAdditionalBinding(first, Types.String);
            assertSame(first, bindings.getGenericParameter(0));
            assertSame(Types.String, bindings.getBoundType(first));
            assertSame(second, bindings.getBoundType(second));
            assertTrue(bindings.hasConcreteParameter(first));
            assertFalse(bindings.hasConcreteParameter(second));
            assertTrue(bindings.hasBoundParameter(first));
            assertFalse(bindings.hasBoundParameter(second));
            assertTrue(bindings.hasBoundParameters());
            assertTrue(bindings.hasConcreteParameters());
            assertTrue(bindings.hasUnboundParameters());
        }

        @Test
        public void projectsBindingsInRequestedOrder() {
            final TypeList parameters = pairParameters();
            final Type<?> first = parameters.get(0);
            final Type<?> second = parameters.get(1);
            final Type<?> other = Type.of(Other.class).getGenericTypeParameters().get(0);
            final TypeBindings bindings = TypeBindings.create(parameters, Types.String, Types.Integer);
            final TypeBindings projected = bindings.bindingsFor(Type.list(second, other, first));
            assertEquals(Type.list(second, other, first), projected.getGenericParameters());
            assertEquals(Type.list(Types.Integer, other, Types.String), projected.getBoundTypes());
            assertSame(TypeBindings.empty(), bindings.bindingsFor(TypeList.empty()));
            assertSame(second, bindings.findGenericParameter(second.getFullName()));
            assertSame(Types.Integer, bindings.findBoundType(second.getFullName()));
            assertNull(bindings.findGenericParameter("absent"));
            assertNull(bindings.findBoundType("absent"));
        }

        @Test
        public void extendsBindingsWithoutMutatingTheOriginal() {
            final TypeList parameters = pairParameters();
            final Type<?> first = parameters.get(0);
            final Type<?> second = parameters.get(1);
            final TypeBindings initial = TypeBindings.empty().withAdditionalParameter(first);
            assertSame(initial, initial.withAdditionalParameter(first));
            final TypeBindings extra = TypeBindings.empty().withAdditionalBinding(second, Types.Integer);
            final TypeBindings combined = initial.withAdditionalBindings(extra);
            assertEquals(1, initial.size());
            assertFalse(initial.containsGenericParameter(second));
            assertEquals(2, combined.size());
            assertSame(first, combined.getBoundType(first));
            assertSame(Types.Integer, combined.getBoundType(second));
            assertTrue(combined.containsBoundType(Types.Integer));
            assertFalse(combined.containsBoundType(Types.String));
        }

        @Test
        public void propagatesBindingsThroughParameterAliases() {
            final TypeList parameters = pairParameters();
            final Type<?> first = parameters.get(0);
            final Type<?> second = parameters.get(1);
            final TypeBindings aliases = TypeBindings.create(parameters, second, second);
            final TypeBindings resolved = aliases.withAdditionalBinding(second, Types.String);
            assertSame(second, aliases.getBoundType(first));
            assertSame(Types.String, resolved.getBoundType(first));
            assertSame(Types.String, resolved.getBoundType(second));
            assertFalse(resolved.hasUnboundParameters());
            assertTrue(resolved.hasConcreteParameters());
        }

        @Test
        public void comparesBindingsByParametersAndArguments() {
            final TypeList parameters = pairParameters();
            final TypeBindings first = TypeBindings.create(parameters, Types.String, Types.Integer);
            final TypeBindings equal = TypeBindings.create(parameters, Type.list(Types.String, Types.Integer));
            final TypeBindings different = TypeBindings.create(parameters, Types.Integer, Types.String);
            final TypeBindings reverse = TypeBindings.create(
                Type.list(parameters.get(1), parameters.get(0)), Types.String, Types.Integer);
            assertEquals(first, equal);
            assertEquals(first.hashCode(), equal.hashCode());
            assertNotEquals(first, different);
            assertNotEquals(first, reverse);
            assertNotEquals(first, TypeBindings.empty());
            assertEquals("", TypeBindings.empty().toString());
            assertTrue(first.toString().contains("String"));
            assertTrue(first.toString().contains("Integer"));
        }

        @Test
        public void rejectsInvalidBindings() {
            final TypeList parameters = pairParameters();
            final TypeList concrete = Type.list(Types.String);
            assertThrows(UnsupportedOperationException.class, () -> TypeBindings.create(parameters, concrete));
            assertThrows(IllegalArgumentException.class, () -> TypeBindings.createUnbound(concrete));
            final TypeBindings bindings = TypeBindings.createUnbound(parameters);
            assertThrows(UnsupportedOperationException.class, () -> bindings.getBoundType(Types.String));
        }
    }

    public static class TypeRelationshipTests {
        public static class Parent {
            public Number value() {
                return 1;
            }

            protected int protectedValue() {
                return 2;
            }

            int packageValue() {
                return privateValue() - 1;
            }

            private int privateValue() {
                return 4;
            }
        }

        public static class Child extends Parent {
            @Override
            public Integer value() {
                return 5;
            }

            public int different() {
                return 6;
            }
        }

        @Test
        public void comparesTypeListsAndWildcardBounds() {
            final Type<?> extendsNumber = Type.makeExtendsWildcard(Types.Number);
            final Type<?> extendsInteger = Type.makeExtendsWildcard(Types.Integer);
            final Type<?> superNumber = Type.makeSuperWildcard(Types.Number);
            final Type<?> superInteger = Type.makeSuperWildcard(Types.Integer);
            final Type<?> unbounded = Type.makeWildcard();

            assertTrue(Helper.areSameTypes(TypeList.empty(), TypeList.empty()));
            assertTrue(Helper.areSameTypes(Type.list(Types.String, Types.Number), Type.list(Types.String, Types.Number)));
            assertFalse(Helper.areSameTypes(Type.list(Types.String), Type.list(Types.String, Types.Number)));
            assertFalse(Helper.areSameTypes(Type.list(Types.String), Type.list(Types.Number)));
            assertTrue(Helper.isSameWildcard(unbounded, Type.makeWildcard()));
            assertTrue(Helper.isSameWildcard(extendsNumber, Type.makeExtendsWildcard(Types.Number)));
            assertFalse(Helper.isSameWildcard(extendsNumber, extendsInteger));
            assertFalse(Helper.isSameWildcard(extendsNumber, superNumber));
            assertTrue(Helper.isSameWildcard(superNumber, Type.makeSuperWildcard(Types.Number)));
            assertFalse(Helper.isSameWildcard(superNumber, superInteger));
            assertFalse(Helper.isSameWildcard(Types.Number, extendsNumber));
            assertFalse(Helper.isSameWildcard(unbounded, extendsNumber));
        }

        @Test
        public void comparesArgumentsAndComputesBounds() {
            assertTrue(Helper.hasSameArgs(TypeList.empty(), TypeList.empty()));
            assertTrue(Helper.hasSameArgs(Type.list(Types.String, Types.Integer), Type.list(Types.String, Types.Integer)));
            assertFalse(Helper.hasSameArgs(Type.list(Types.String), Type.list(Types.Integer)));
            assertFalse(Helper.hasSameArgs(Type.list(Types.String), TypeList.empty()));
            assertTrue(Helper.containsType(TypeList.empty(), TypeList.empty()));
            assertTrue(Helper.containsType(Type.list(Types.String), Type.list(Types.String)));
            assertFalse(Helper.containsType(Type.list(Types.String), Type.list(Types.Integer)));
            assertFalse(Helper.containsType(Type.list(Types.String), TypeList.empty()));

            assertSame(Types.String, Helper.glb(Types.String, null));
            assertNull(Helper.glb(PrimitiveTypes.Integer, Types.Number));
            assertSame(Types.String, Helper.glb(Types.String, Types.Object));
            assertSame(Types.String, Helper.glb(Types.Object, Types.String));
            assertSame(Types.String, Helper.elementType(Types.String.makeArrayType()));
            assertSame(Types.String, Helper.elementType(Type.makeExtendsWildcard(Types.String.makeArrayType())));
            assertNull(Helper.elementType(Types.String));
            assertSame(Types.Number, Helper.upperBound(Type.makeExtendsWildcard(Types.Number)));
            assertSame(Types.Integer, Helper.lowerBound(Type.makeSuperWildcard(Types.Integer)));
        }

        @Test
        public void resolvesInheritanceAndCovariantReturns() {
            final Type<?> parent = Type.of(Parent.class);
            final Type<?> child = Type.of(Child.class);
            final MethodInfo ancestor = parent.getMethod("value");
            final MethodInfo override = child.getMethod("value");
            assertTrue(Helper.overrides(override, ancestor));
            assertFalse(Helper.overrides(ancestor, override));
            assertTrue(Helper.overrides(override, ancestor, true));
            assertTrue(Helper.overrides(override, ancestor, false));
            assertFalse(Helper.overrides(child.getMethod("different"), ancestor));
            assertTrue(Helper.covariantReturnType(Types.Integer, Types.Number));
            assertFalse(Helper.covariantReturnType(Types.Number, Types.Integer));
            assertFalse(Helper.covariantReturnType(PrimitiveTypes.Integer, PrimitiveTypes.Long));

            final MethodInfo privateMethod = parent.getMethod("privateValue", BindingFlags.AllDeclared);
            final MethodInfo protectedMethod = parent.getMethod("protectedValue", BindingFlags.AllDeclared);
            final MethodInfo packageMethod = parent.getMethod("packageValue", BindingFlags.AllDeclared);
            assertTrue(Helper.isInheritedIn(child, ancestor));
            assertFalse(Helper.isInheritedIn(null, ancestor));
            assertFalse(Helper.isInheritedIn(child, privateMethod));
            assertTrue(Helper.isInheritedIn(parent, privateMethod));
            assertTrue(Helper.isInheritedIn(child, protectedMethod));
            assertFalse(Helper.isInheritedIn(Type.of(Runnable.class), protectedMethod));
            assertTrue(Helper.isInheritedIn(child, packageMethod));
            assertTrue(Helper.inSamePackage(parent, child));
            assertFalse(Helper.inSamePackage(parent, Types.String));
            assertFalse(Helper.isInheritedIn(Types.String, packageMethod));
        }

        @Test
        public void comparesCompoundAndErasedTypes() {
            final Type<?> compound = Type.makeCompoundType(Types.Object,
                Type.list(Type.of(Serializable.class), Type.of(CharSequence.class)));
            assertTrue(Helper.isSubtype(Types.String, compound));
            assertFalse(Helper.isSubtype(Types.Integer, compound));
            assertTrue(Helper.isSuperType(Types.Number, Types.Integer));
            assertFalse(Helper.isSuperType(Types.Integer, Types.Number));

            final Type<?> list = Type.of(List.class).makeGenericType(Types.String);
            assertEquals(List.class, Helper.erasure(list).getErasedClass());
            assertEquals(List[].class, Helper.erasureRecursive(list.makeArrayType()).getErasedClass());
            assertTrue(Helper.areSameTypes(TypeList.empty(), Helper.erasure(TypeList.empty())));
            assertEquals(List.class, Helper.erasure(Type.list(list)).get(0).getErasedClass());
            assertTrue(Helper.rank(Type.of(Child.class)) > Helper.rank(Type.of(Parent.class)));
            assertTrue(Helper.precedes(Type.of(Child.class), Type.of(Parent.class)));
            assertFalse(Helper.precedes(Type.of(Parent.class), Type.of(Child.class)));
        }
    }

    /**
     * Looking members and nested types up by name and binding flags, and the questions a type answers about itself.
     */
    public static class TypeLookupTests {
        public enum Color { RED, GREEN, BLUE }

        public static class Base {
            public static int shared = 1;
            public int inherited = 2;
        }

        public static class Fixture extends Base implements Serializable {
            public int Count = 3;
            public static String label = "label";
            public List<String>[] lists;

            public static class Inner {
            }

            public class Another {
            }
        }

        public static class Holder {
            public List<String> items;
            public List<? extends Number> anything;
            public List<? super Integer> consumer;
        }

        private static final Type<Fixture> FIXTURE = Type.of(Fixture.class);

        @Test
        public void enumTypesListTheirConstants() {
            final Type<Color> color = Type.of(Color.class);

            assertEquals(3, color.getEnumConstants().length);
            assertSame(Color.GREEN, color.getEnumConstants()[1]);
            assertEquals("[RED, GREEN, BLUE]", java.util.Arrays.toString(color.getEnumNames()));
            assertThrows(RuntimeException.class, FIXTURE::getEnumConstants);
            assertThrows(RuntimeException.class, FIXTURE::getEnumNames);
        }

        @Test
        public void aTypeKnowsItsInstancesAndAncestors() {
            assertTrue(FIXTURE.isInstance(new Fixture()));
            assertFalse(FIXTURE.isInstance("text"));
            assertFalse(FIXTURE.isInstance(null));
            assertTrue(FIXTURE.isSubTypeOf(Type.of(Base.class)));
            assertTrue(FIXTURE.isSubTypeOf(Types.Object));
            assertFalse(Type.of(Base.class).isSubTypeOf(FIXTURE));
            assertTrue(FIXTURE.implementsInterface(Type.of(Serializable.class)));
            assertFalse(Type.of(Base.class).implementsInterface(Type.of(Serializable.class)));
            assertEquals(PrimitiveTypes.Integer, Type.of(int[][].class).getRootElementType());
            assertSame(FIXTURE, FIXTURE.getRootElementType());
        }

        @Test
        public void fieldLookupHonoursNamesCasesAndInheritance() {
            assertEquals("Count", FIXTURE.getField("Count").getName());
            assertNull(FIXTURE.getField("count", BindingFlags.PublicInstance));
            assertEquals("Count", FIXTURE.getField("count", java.util.EnumSet.of(
                BindingFlags.Public, BindingFlags.Instance, BindingFlags.IgnoreCase)).getName());
            assertEquals("inherited", FIXTURE.getField("inherited").getName());
            assertNull(FIXTURE.getField("inherited", BindingFlags.PublicInstanceDeclared));
            assertEquals("shared", FIXTURE.getField("shared", java.util.EnumSet.of(
                BindingFlags.Public, BindingFlags.Static, BindingFlags.FlattenHierarchy)).getName());
            assertEquals("label", FIXTURE.getField("label", BindingFlags.PublicStaticDeclared).getName());
            assertNull(FIXTURE.getField("label", BindingFlags.PublicInstance));
        }

        public static class GenericFieldsBase {
            public int inherited;
        }

        public static class GenericFields<T> extends GenericFieldsBase {
            public T value;
            public static int count;
        }

        @Test
        public void aConstructedGenericTypeKeepsItsOwnDeclaredFields() {
            final Type<?> ofString = Type.of(GenericFields.class).makeGenericType(Types.String);
            final java.util.Set<BindingFlags> declared = BindingFlags.AllDeclared;

            assertEquals("value", ofString.getField("value", declared).getName());
            assertTrue(ofString.getFields(declared).stream().anyMatch(f -> "value".equals(f.getName())));
            assertTrue(ofString.getFields(declared).stream().anyMatch(f -> "count".equals(f.getName())));
            // A field of the superclass is inherited, whatever the type arguments are.
            assertNull(ofString.getField("inherited", declared));
            assertEquals("inherited", ofString.getField("inherited", BindingFlags.PublicInstance).getName());
            assertEquals(Types.String, ofString.getField("value", declared).getFieldType());
        }

        @Test
        public void nestedTypesAreFoundByShortAndLongName() {
            assertEquals(Fixture.Inner.class, FIXTURE.getNestedType("Inner").getErasedClass());
            assertEquals(Fixture.Inner.class, FIXTURE.getNestedType(Fixture.Inner.class.getCanonicalName(),
                                                                     BindingFlags.PublicAll).getErasedClass());
            assertNull(FIXTURE.getNestedType("Missing"));
            assertEquals(2, FIXTURE.getNestedTypes().size());
        }

        @Test
        public void parameterizedAndWildcardTypesAreResolvedFromReflectionTypes() throws NoSuchFieldException {
            final java.lang.reflect.Type list = Holder.class.getField("items").getGenericType();
            final java.lang.reflect.Type wildcard = ((java.lang.reflect.ParameterizedType) Holder.class
                .getField("anything").getGenericType()).getActualTypeArguments()[0];
            final java.lang.reflect.Type lower = ((java.lang.reflect.ParameterizedType) Holder.class
                .getField("consumer").getGenericType()).getActualTypeArguments()[0];

            assertEquals(Type.of(List.class).makeGenericType(Types.String), Type.of(list));
            assertEquals(Types.Number, Type.of(wildcard).getExtendsBound());
            assertEquals(Types.Integer, Type.of(lower).getSuperBound());
        }

        @Test
        public void genericArrayTypesAreResolvedFromTheirComponents() throws NoSuchFieldException {
            final java.lang.reflect.Type declared = Fixture.class.getField("lists").getGenericType();

            assertTrue(declared instanceof GenericArrayType);

            final Type<?> resolved = Type.of(declared);

            assertTrue(resolved.isArray());
            assertEquals(Type.of(List.class).makeGenericType(Types.String), resolved.getElementType());
        }

        @Test
        public void compoundTypesAcceptOneClassAndInterfaces() {
            final Type<?> serializable = Type.of(Serializable.class);
            final Type<?> comparable = Type.of(Comparable.class);
            final Type<?> interfacesOnly = Type.makeCompoundType(Type.list(serializable, comparable));

            assertSame(Types.Object, interfacesOnly.getBaseType());
            assertEquals(2, interfacesOnly.getExplicitInterfaces().size());
            assertSame(Types.Number, Type.makeCompoundType(Types.Number, Type.list(serializable)).getBaseType());

            final TypeList onlyString = Type.list(Types.String);
            final TypeList onlySerializable = Type.list(serializable);
            final Type<?> variable = Type.of(List.class).getGenericTypeParameters().get(0);

            assertThrows(RuntimeException.class, () -> Type.makeCompoundType(Types.Number, onlyString));
            assertThrows(RuntimeException.class, () -> Type.makeCompoundType(variable, onlySerializable));
        }

        @Test
        public void typesRefuseQuestionsTheyCannotAnswer() {
            assertThrows(RuntimeException.class, FIXTURE::getGenericTypeDefinition);
            assertThrows(RuntimeException.class, FIXTURE::getGenericParameterPosition);
            assertThrows(RuntimeException.class, FIXTURE::getSuperBound);
            assertThrows(RuntimeException.class, () -> FIXTURE.containsGenericParameter(Types.String));
            assertFalse(FIXTURE.containsGenericParameters());
        }
    }
}
