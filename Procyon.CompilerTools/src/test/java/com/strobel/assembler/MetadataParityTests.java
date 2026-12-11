package com.strobel.assembler;

import com.strobel.assembler.metadata.*;
import org.junit.Test;

import java.io.Serializable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.Assert.*;

/** Type relations computed from class files have to agree with those of the virtual machine. */
public class MetadataParityTests {
    private static final Class<?>[] CLASSES = {
        Object.class, String.class, CharSequence.class, Comparable.class, Serializable.class, Cloneable.class,
        Number.class, Integer.class, Long.class, Double.class, BigDecimal.class, Boolean.class, Character.class,
        Iterable.class, Collection.class, List.class, Set.class, SortedSet.class, ArrayList.class,
        LinkedList.class, AbstractList.class, HashSet.class, TreeSet.class, Map.class, HashMap.class,
        LinkedHashMap.class, ConcurrentHashMap.class, Throwable.class, Exception.class, RuntimeException.class,
        Error.class, Enum.class, Thread.class, Runnable.class, Object[].class, String[].class, Number[].class,
        Integer[].class, int[].class, long[].class, String[][].class, Object[][].class, Serializable[].class
    };

    private static TypeReference typeOf(final Class<?> type) {
        final MetadataSystem metadata = MetadataSystem.instance();

        if (type.isArray()) {
            return typeOf(type.getComponentType()).makeArrayType();
        }

        if (type.isPrimitive()) {
            return primitive(type);
        }

        final TypeReference reference = metadata.lookupType(type.getName().replace('.', '/'));

        assertNotNull(type.getName(), reference);
        return reference.resolve();
    }

    private static TypeReference primitive(final Class<?> type) {
        final TypeReference[] primitives = {
            BuiltinTypes.Boolean, BuiltinTypes.Byte, BuiltinTypes.Short, BuiltinTypes.Character,
            BuiltinTypes.Integer, BuiltinTypes.Long, BuiltinTypes.Float, BuiltinTypes.Double
        };

        for (final TypeReference candidate : primitives) {
            if (candidate.getName().equals(type.getName())) {
                return candidate;
            }
        }

        throw new AssertionError(type.getName());
    }

    @Test
    public void assignabilityMatchesTheVirtualMachine() {
        for (final Class<?> target : CLASSES) {
            for (final Class<?> source : CLASSES) {
                final String pair = source.getSimpleName() + " to " + target.getSimpleName();
                final boolean expected = target.isAssignableFrom(source);

                assertEquals(pair, expected, MetadataHelper.isAssignableFrom(typeOf(target), typeOf(source)));
                assertEquals(pair, expected, MetadataHelper.isSubType(typeOf(source), typeOf(target)));
                assertEquals(pair, target == source, MetadataHelper.isSameType(typeOf(target), typeOf(source)));

                if (expected) {
                    assertTrue(pair, MetadataHelper.isConvertible(typeOf(source), typeOf(target)));
                    assertNotEquals(pair, ConversionType.NONE,
                                    MetadataHelper.getConversionType(typeOf(target), typeOf(source)));
                }
            }
        }
    }

    @Test
    public void commonSuperTypesTakeBothTypes() {
        for (final Class<?> first : CLASSES) {
            for (final Class<?> second : CLASSES) {
                final TypeReference common = MetadataHelper.findCommonSuperType(typeOf(first), typeOf(second));
                final String pair = first.getSimpleName() + " and " + second.getSimpleName();

                assertNotNull(pair, common);

                // The result may be a generic definition, which only raw types are assigned to.
                final TypeReference erased = MetadataHelper.erase(common);

                assertTrue(pair + " -> " + common, MetadataHelper.isAssignableFrom(erased, typeOf(first)));
                assertTrue(pair + " -> " + common, MetadataHelper.isAssignableFrom(erased, typeOf(second)));
            }
        }
    }

    @Test
    public void aCommonSuperClassIsPreferredToObject() {
        // Object would take any two classes: these have a closer class in common. Newer JDKs give Integer
        // and Long shared interfaces, so the classes here are ones of this test.
        assertEquals(Animal.class.getName().replace('.', '/'), MetadataHelper.findCommonSuperType(
            typeOf(Dog.class), typeOf(Cat.class)).getInternalName());
    }

    public static class Animal {
    }

    public static class Dog extends Animal {
    }

    public static class Cat extends Animal {
    }

    @Test
    public void primitiveConversionsFollowTheLanguage() {
        final Class<?>[] primitives = {
            boolean.class, byte.class, short.class, char.class, int.class, long.class, float.class, double.class
        };
        final Map<Class<?>, List<Class<?>>> widenings = new HashMap<>();

        widenings.put(byte.class, Arrays.<Class<?>>asList(short.class, int.class, long.class, float.class, double.class));
        widenings.put(short.class, Arrays.<Class<?>>asList(int.class, long.class, float.class, double.class));
        widenings.put(char.class, Arrays.<Class<?>>asList(int.class, long.class, float.class, double.class));
        widenings.put(int.class, Arrays.<Class<?>>asList(long.class, float.class, double.class));
        widenings.put(long.class, Arrays.<Class<?>>asList(float.class, double.class));
        widenings.put(float.class, Collections.<Class<?>>singletonList(double.class));

        for (final Class<?> source : primitives) {
            for (final Class<?> target : primitives) {
                final String pair = source + " to " + target;
                final boolean widening = widenings.containsKey(source) && widenings.get(source).contains(target);
                final ConversionType conversion = MetadataHelper.getNumericConversionType(typeOf(target), typeOf(source));

                if (source == target) {
                    assertEquals(pair, ConversionType.IDENTITY, conversion);
                }
                else if (widening) {
                    assertTrue(pair + " " + conversion,
                               conversion == ConversionType.IMPLICIT || conversion == ConversionType.IMPLICIT_LOSSY);
                    assertTrue(pair, MetadataHelper.hasImplicitNumericConversion(typeOf(target), typeOf(source)));
                }
                else {
                    assertFalse(pair, MetadataHelper.hasImplicitNumericConversion(typeOf(target), typeOf(source)));
                }
            }
        }
    }

    @Test
    public void boxingIsReversible() {
        for (final Class<?> box : new Class<?>[] {
            Boolean.class, Byte.class, Short.class, Character.class, Integer.class, Long.class, Float.class,
            Double.class
        }) {
            final TypeReference boxed = typeOf(box);
            final TypeReference primitive = MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(boxed);

            assertTrue(box.getName(), primitive.isPrimitive());
            assertTrue(box.getName(), MetadataHelper.isPrimitiveBoxType(boxed));
            assertTrue(box.getName(), MetadataHelper.isSameType(boxed, MetadataHelper.getBoxedTypeOrSelf(primitive)));
            assertTrue(box.getName(), MetadataHelper.isConvertible(primitive, boxed));
            assertTrue(box.getName(), MetadataHelper.isConvertible(boxed, primitive));
        }

        assertSame(typeOf(String.class), MetadataHelper.getBoxedTypeOrSelf(typeOf(String.class)));
    }

    @Test
    public void hierarchiesAndMethodsMatchTheVirtualMachine() {
        for (final Class<?> type : CLASSES) {
            if (type.isArray()) {
                assertEquals(type.getName().lastIndexOf('[') + 1, MetadataHelper.getArrayRank(typeOf(type)));
                continue;
            }

            final TypeReference reference = typeOf(type);

            assertEquals(type.getName(), type.isInterface(), MetadataHelper.isInterface(reference));
            assertEquals(type.getName(), type.getInterfaces().length, MetadataHelper.getInterfaces(reference).size());

            if (type.getSuperclass() != null) {
                assertEquals(type.getSuperclass().getName().replace('.', '/'),
                             MetadataHelper.getBaseType(reference).getInternalName());
            }

            final Set<String> names = new HashSet<>();

            for (final MethodReference method : MetadataHelper.findMethods(reference)) {
                names.add(method.getName());
            }

            for (final Method method : type.getMethods()) {
                if (!Modifier.isStatic(method.getModifiers()) && !method.isSynthetic()) {
                    assertTrue(type.getName() + '.' + method.getName(), names.contains(method.getName()));
                }
            }
        }
    }

    @Test
    public void parameterizationsSubstituteTheirArguments() {
        final TypeReference string = typeOf(String.class);
        final TypeReference list = typeOf(ArrayList.class).makeGenericType(string);
        final TypeReference iterable = MetadataHelper.asSuper(typeOf(Iterable.class), list);

        assertTrue(iterable.getSignature(), iterable.getSignature().contains("java/lang/String"));

        boolean found = false;

        for (final MethodReference method : MetadataHelper.findMethods(typeOf(ArrayList.class))) {
            if (method.getName().equals("get") && !method.resolve().isSynthetic() &&
                method.getDeclaringType().getName().equals("ArrayList")) {

                found = true;

                final MethodReference member = MetadataHelper.asMemberOf(method, list);

                assertTrue(MetadataHelper.isSameType(string, member.getReturnType()));
                assertTrue(MetadataHelper.isSameType(typeOf(Object.class),
                                                     MetadataHelper.erase(member).getReturnType()));
            }
        }

        assertTrue(MetadataHelper.isRawType(typeOf(ArrayList.class)) ||
                   MetadataHelper.getUnboundGenericParameterCount(typeOf(ArrayList.class)) == 1);
        assertTrue(MetadataHelper.isSameType(typeOf(ArrayList.class).makeGenericType(string), list));
        assertFalse(MetadataHelper.isSameType(typeOf(ArrayList.class).makeGenericType(typeOf(Integer.class)), list));
        assertTrue(MetadataHelper.isAssignableFrom(typeOf(List.class).makeGenericType(string), list));
        assertFalse(MetadataHelper.isAssignableFrom(
            typeOf(List.class).makeGenericType(typeOf(Integer.class)),
            list
        ));

        assertTrue("ArrayList.get was not found", found);
    }
}
