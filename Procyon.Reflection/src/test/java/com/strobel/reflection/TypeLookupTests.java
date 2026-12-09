package com.strobel.reflection;

import org.junit.Test;

import java.io.Serializable;
import java.lang.reflect.GenericArrayType;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Looking members and nested types up by name and binding flags, and the questions a type answers about itself.
 */
public class TypeLookupTests {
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
