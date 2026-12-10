package com.strobel.assembler.metadata;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class GenericMetadataCases {
    private GenericMetadataCases() {}

    public static class ArrayCommonSuperTypeTests {
        @Test
        public void arraysOfDifferentPrimitivesOnlyShareObject() {
            final TypeReference ints = BuiltinTypes.Integer.makeArrayType();
            final TypeReference longs = BuiltinTypes.Long.makeArrayType();

            assertEquals(BuiltinTypes.Object, MetadataHelper.findCommonSuperType(ints, longs));
            assertEquals(ints, MetadataHelper.findCommonSuperType(ints, BuiltinTypes.Integer.makeArrayType()));
        }

        @Test
        public void arraysOfArraysOfDifferentPrimitivesShareAnArrayOfObject() {
            final TypeReference ints = BuiltinTypes.Integer.makeArrayType().makeArrayType();
            final TypeReference longs = BuiltinTypes.Long.makeArrayType().makeArrayType();
            final TypeReference common = MetadataHelper.findCommonSuperType(ints, longs);

            // Each of them is an array of arrays, which are objects: the result must be an array to index it.
            assertTrue(common.toString(), common.isArray());
            assertEquals(BuiltinTypes.Object, common.getElementType());
            assertTrue(MetadataHelper.isAssignableFrom(common, ints));
            assertTrue(MetadataHelper.isAssignableFrom(common, longs));
        }
    }

    /**
     * How generic types, bounded type variables, wildcards and unions describe and sign themselves.
     */
    public static class GenericDescriptionTests {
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

    public static class GenericMetadataTests {
        public static class Parent<T extends Number> {
            public T value;

            public T read() {
                return value;
            }

            public T convert(final T input) {
                return input;
            }

            public T convert(final T input, final int offset) {
                if (offset == 0) {
                    return value;
                }
                return input;
            }

            public T convert(final T input, final long offset) {
                if (offset == 0L) {
                    return value;
                }
                return input;
            }

            public class Inner {
            }
        }

        public static class Child extends Parent<Integer> {
        }

        @Test
        public void resolvesNestedTypesAndGenericScopes() {
            final TypeDefinition parent = definition(Parent.class);
            final TypeDefinition child = definition(Child.class);
            final TypeDefinition inner = definition(Parent.Inner.class);
            assertTrue(MetadataHelper.areGenericsSupported(parent));
            assertFalse(MetadataHelper.areGenericsSupported(null));
            assertEquals(definition(GenericMetadataCases.class).getInternalName(),
                MetadataHelper.getOutermostEnclosingType(inner).getInternalName());
            assertTrue(MetadataHelper.isEnclosedBy(inner, parent));
            assertFalse(MetadataHelper.isEnclosedBy(parent, inner));
            assertFalse(MetadataHelper.isEnclosedBy(inner, null));
            assertTrue(MetadataHelper.canReferenceTypeVariablesOf(parent, inner));
            assertTrue(MetadataHelper.canReferenceTypeVariablesOf(parent, parent));
            assertFalse(MetadataHelper.canReferenceTypeVariablesOf(child, child));
            assertFalse(MetadataHelper.canReferenceTypeVariablesOf(null, inner));
        }

        @Test
        public void substitutesInheritedGenericMembers() {
            final TypeDefinition parent = definition(Parent.class);
            final TypeDefinition child = definition(Child.class);
            final TypeReference closed = MetadataHelper.asSuper(parent, child);
            assertNotNull(closed);
            assertEquals("L" + parent.getInternalName() + "<Ljava/lang/Integer;>;", closed.getSignature());
            assertEquals(1, MetadataHelper.getUnboundGenericParameterCount(parent));
            assertEquals(0, MetadataHelper.getUnboundGenericParameterCount(closed));
            assertEquals(0, MetadataHelper.getUnboundGenericParameterCount(null));

            final List<MethodReference> readers = MetadataHelper.findMethods(child, method -> method.getName().equals("read"));
            assertEquals(1, readers.size());
            assertEquals("java/lang/Integer", readers.get(0).getReturnType().getInternalName());
            final FieldDefinition field = parent.getDeclaredFields().get(0);
            assertEquals("value", field.getName());
            assertEquals("java/lang/Integer", MetadataHelper.asMemberOf(field, closed).getFieldType().getInternalName());
        }

        @Test
        public void findsOverloadsAndErasesGenericSignatures() {
            final TypeDefinition parent = definition(Parent.class);
            final TypeDefinition child = definition(Child.class);
            final List<MethodReference> methods = MetadataHelper.findMethods(child, method -> method.getName().equals("convert"));
            assertEquals(3, methods.size());
            for (final MethodReference method : methods) {
                assertEquals("java/lang/Integer", method.getReturnType().getInternalName());
                assertEquals("java/lang/Integer", method.getParameters().get(0).getParameterType().getInternalName());
                assertEquals(method.getParameters().size() == 2, MetadataHelper.isOverloadCheckingRequired(method));
            }
            assertTrue(MetadataHelper.findMethods(child, method -> method.getName().equals("absent")).isEmpty());
            final TypeReference closed = MetadataHelper.asSuper(parent, child);
            final TypeReference array = closed.makeArrayType();
            assertEquals("[L" + parent.getInternalName() + ";", MetadataHelper.eraseRecursive(array).getSignature());
            final List<TypeReference> types = Arrays.asList(BuiltinTypes.Integer, array, BuiltinTypes.Long);
            final List<TypeReference> erased = MetadataHelper.eraseRecursive(types);
            assertSame(BuiltinTypes.Integer, erased.get(0));
            assertEquals("[L" + parent.getInternalName() + ";", erased.get(1).getSignature());
            assertSame(BuiltinTypes.Long, erased.get(2));
        }

        private static TypeDefinition definition(final Class<?> type) {
            final TypeDefinition definition = MetadataSystem.instance()
                .lookupType(type.getName().replace('.', '/')).resolve();
            assertNotNull(definition);
            return definition;
        }
    }

    public static class CompoundAndUnionMetadataTests {
        @Test
        public void formatsIntersectionWithClassBound() {
            final TypeReference number = type(Number.class);
            final TypeReference serializable = type(Serializable.class);
            final CompoundTypeReference intersection =
                new CompoundTypeReference(number, Collections.singletonList(serializable));
            assertTrue(intersection.isCompoundType());
            assertSame(number, intersection.getUnderlyingType());
            assertEquals("Ljava/lang/Number;:Ljava/io/Serializable;", intersection.getSignature());
            assertEquals("Ljava/lang/Number;", intersection.getErasedSignature());
            assertFalse(intersection.containsGenericParameters());
        }

        @Test
        public void resolvesIntersectionWithoutClassBound() {
            final TypeReference runnable = type(Runnable.class);
            final TypeReference serializable = type(Serializable.class);
            final CompoundTypeReference intersection =
                new CompoundTypeReference(null, Arrays.asList(runnable, serializable));
            assertEquals(":Ljava/lang/Runnable;:Ljava/io/Serializable;", intersection.getSignature());
            final TypeDefinition resolved = intersection.resolve();
            assertTrue(resolved.isCompoundType());
            assertEquals(intersection.getSignature(), resolved.getSignature());
            assertEquals(runnable.getInternalName(), resolved.getUnderlyingType().getInternalName());
        }

        @Test
        public void preservesIntersectionWhenCallerChangesInterfaceList() {
            final TypeReference runnable = type(Runnable.class);
            final List<TypeReference> interfaces = new ArrayList<>();
            interfaces.add(runnable);
            final CompoundTypeReference intersection = new CompoundTypeReference(null, interfaces);
            interfaces.clear();
            assertEquals(Collections.singletonList(runnable), intersection.getInterfaces());
            assertEquals(runnable.getInternalName(), intersection.getInternalName());
            final List<TypeReference> bounds = intersection.getInterfaces();
            assertThrows(UnsupportedOperationException.class, bounds::clear);
        }

        @Test
        public void preservesResolvedIntersectionWhenCallerChangesInterfaceList() {
            final TypeReference runnable = type(Runnable.class);
            final List<TypeReference> interfaces = new ArrayList<>();
            interfaces.add(runnable);
            final CompoundTypeDefinition intersection =
                new CompoundTypeDefinition(null, interfaces, MetadataSystem.instance());
            interfaces.clear();
            assertEquals(Collections.singletonList(runnable), intersection.getInterfaces());
            final List<TypeReference> bounds = intersection.getInterfaces();
            assertThrows(UnsupportedOperationException.class, bounds::clear);
        }

        @Test
        public void flattensUnionsAndPreservesFirstOccurrenceOrder() {
            final TypeReference first = type(IllegalArgumentException.class);
            final TypeReference second = type(IllegalStateException.class);
            final TypeReference third = type(UnsupportedOperationException.class);
            final TypeReference union = UnionType.of(first, UnionType.of(second, third), first);
            assertTrue(union.isUnionType());
            assertEquals(Arrays.asList(first, second, third), ((UnionType) union).getAlternatives());
            assertEquals("IllegalArgumentException | IllegalStateException | UnsupportedOperationException",
                         union.getSimpleName());
            assertSame(first, UnionType.of(first, first));
            assertSame(first, UnionType.of(first));
        }

        private static TypeReference type(final Class<?> type) {
            return MetadataSystem.instance().lookupType(type.getName().replace('.', '/'));
        }
    }
}
