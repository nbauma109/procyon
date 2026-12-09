package com.strobel.assembler.metadata;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * How generic types, bounded type variables, wildcards and unions describe and sign themselves.
 */
public class GenericDescriptionTests {
    private static TypeReference type(final String internalName) {
        return MetadataSystem.instance().lookupType(internalName);
    }

    private static MethodDefinition collectionsMax() {
        final TypeDefinition collections = type("java/util/Collections").resolve();

        for (final MethodDefinition method : collections.getDeclaredMethods()) {
            if ("max".equals(method.getName()) && method.getParameters().size() == 1) {
                return method;
            }
        }

        throw new AssertionError("Collections.max(Collection) was not found");
    }

    @Test
    public void aTypeVariableDescribesItsBounds() {
        final GenericParameter variable = collectionsMax().getGenericParameters().get(0);

        assertEquals("T extends java.lang.Object & java.lang.Comparable", variable.getDescription());
        assertEquals("T extends java.lang.Object & java.lang.Comparable", variable.getBriefDescription());
        assertEquals("java.lang.Object & java.lang.Comparable", variable.getErasedDescription());
        assertEquals("TT;", variable.getSignature());
        assertEquals("Ljava/lang/Object;", variable.getErasedSignature());
        assertEquals("java.lang.Object & java.lang.Comparable<? super T>", variable.getExtendsBound().toString());
        assertTrue(variable.hasExtendsBound());
    }

    public static class Box<T extends Number> {
        public T[] values;
    }

    @Test
    public void aFieldOfAGenericArrayTypeIsErasedToTheBoundOfItsComponent() {
        final TypeDefinition box = type(Box.class.getName().replace('.', '/')).resolve();
        final FieldDefinition values = box.getDeclaredFields().get(0);

        assertEquals("public java.lang.Number[] values", values.getErasedDescription());
    }

    @Test
    public void aGenericMethodSignsAndDescribesItsTypeVariables() {
        final MethodDefinition max = collectionsMax();

        assertEquals("(Ljava/util/Collection<+TT;>;)TT;", max.getSignature());
        assertEquals("public static <T extends Object & Comparable<? super T>> T max(Collection<? extends T> " + max.getParameters().get(0).getName() + ")",
                     max.getDescription());
        assertNotNull(max.getErasedSignature());
    }

    @Test
    public void wildcardsAreWrittenAsBoundedArguments() {
        final TypeReference list = type("java/util/List");
        final TypeReference number = type("java/lang/Number");
        final TypeReference extending = list.makeGenericType(WildcardType.makeExtends(number));
        final TypeReference supering = list.makeGenericType(WildcardType.makeSuper(number));
        final TypeReference unbounded = list.makeGenericType(WildcardType.unbounded());

        assertEquals("Ljava/util/List<+Ljava/lang/Number;>;", extending.getSignature());
        assertEquals("Ljava/util/List<-Ljava/lang/Number;>;", supering.getSignature());
        assertEquals("Ljava/util/List<*>;", unbounded.getSignature());
        assertEquals("List<? extends java.lang.Number>", extending.getDescription());
        assertEquals("List<? super java.lang.Number>", supering.getDescription());
        assertEquals("java.util.List<?>", unbounded.getBriefDescription());
        assertEquals("Ljava/util/List;", extending.getErasedSignature());
    }

    @Test
    public void aUnionListsItsAlternatives() {
        final TypeReference state = type("java/lang/IllegalStateException");
        final TypeReference argument = type("java/lang/IllegalArgumentException");
        final TypeReference union = UnionType.of(state, argument);

        assertTrue(union.isUnionType());
        assertEquals("IllegalStateException | IllegalArgumentException", union.getDescription());
        assertEquals("java.lang.IllegalStateException | java.lang.IllegalArgumentException", union.toString());
        assertEquals(state, UnionType.of(state, state));
    }
}
