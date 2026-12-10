package com.strobel.assembler.metadata;

import java.io.File;
import java.io.IOException;
import java.io.Serializable;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

import static com.strobel.assembler.metadata.BuiltinTypes.*;
import static com.strobel.assembler.metadata.ConversionType.*;
import static org.junit.Assert.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class MetadataMiscCases {
    private MetadataMiscCases() {}

    public static class MetadataConversionTests {
        private static final TypeReference[] NUMERIC_TYPES = {Byte, Short, Character, Integer, Long, Float, Double};

        @Test
        public void classifiesPrimitiveNumericConversions() {
            final ConversionType[][] expected = {
                {IDENTITY, EXPLICIT, EXPLICIT, EXPLICIT, EXPLICIT, EXPLICIT, EXPLICIT},
                {IMPLICIT, IDENTITY, EXPLICIT, EXPLICIT, EXPLICIT, EXPLICIT, EXPLICIT},
                {EXPLICIT, EXPLICIT, IDENTITY, EXPLICIT, EXPLICIT, EXPLICIT, EXPLICIT},
                {IMPLICIT, IMPLICIT, IMPLICIT, IDENTITY, EXPLICIT, EXPLICIT, EXPLICIT},
                {IMPLICIT, IMPLICIT, IMPLICIT, IMPLICIT, IDENTITY, EXPLICIT, EXPLICIT},
                {IMPLICIT, IMPLICIT, IMPLICIT, IMPLICIT_LOSSY, IMPLICIT_LOSSY, IDENTITY, EXPLICIT},
                {IMPLICIT, IMPLICIT, IMPLICIT, IMPLICIT, IMPLICIT_LOSSY, IMPLICIT, IDENTITY}
            };
            for (int target = 0; target < NUMERIC_TYPES.length; target++) {
                for (int source = 0; source < NUMERIC_TYPES.length; source++) {
                    final TypeReference targetType = NUMERIC_TYPES[target];
                    final TypeReference sourceType = NUMERIC_TYPES[source];
                    assertEquals(sourceType + " -> " + targetType, expected[target][source],
                        MetadataHelper.getNumericConversionType(targetType, sourceType));
                }
            }
        }

        @Test
        public void classifiesBoxingAndUnboxingConversions() {
            final TypeReference integer = type("java/lang/Integer");
            final TypeReference longType = type("java/lang/Long");
            final TypeReference string = type("java/lang/String");
            assertEquals(IMPLICIT, MetadataHelper.getNumericConversionType(integer, Integer));
            assertEquals(IMPLICIT, MetadataHelper.getNumericConversionType(Integer, integer));
            assertEquals(IMPLICIT, MetadataHelper.getNumericConversionType(Long, integer));
            assertEquals(EXPLICIT_TO_UNBOXED, MetadataHelper.getNumericConversionType(longType, Integer));
            assertEquals(NONE, MetadataHelper.getNumericConversionType(Integer, longType));
            assertEquals(NONE, MetadataHelper.getNumericConversionType(integer, Long));
            assertEquals(NONE, MetadataHelper.getNumericConversionType(Integer, string));
            assertEquals(NONE, MetadataHelper.getNumericConversionType(string, Integer));
            assertEquals(NONE, MetadataHelper.getNumericConversionType(Integer, Boolean));
            assertTrue(MetadataHelper.hasImplicitNumericConversion(Integer, Byte));
            assertTrue(MetadataHelper.hasImplicitNumericConversion(Double, Float));
            assertTrue(MetadataHelper.hasImplicitNumericConversion(Long, Long));
            assertFalse(MetadataHelper.hasImplicitNumericConversion(Byte, Integer));
            assertFalse(MetadataHelper.hasImplicitNumericConversion(Integer, integer));
            assertFalse(MetadataHelper.hasImplicitNumericConversion(Integer, Boolean));
            assertFalse(MetadataHelper.hasImplicitNumericConversion(Character, Integer));
        }

        @Test
        public void classifiesReferenceAndArrayConversions() {
            final TypeReference string = type("java/lang/String");
            final TypeReference number = type("java/lang/Number");
            final TypeReference integer = type("java/lang/Integer");
            assertEquals(IDENTITY, MetadataHelper.getConversionType(string, string));
            assertEquals(IMPLICIT, MetadataHelper.getConversionType(number, integer));
            assertEquals(EXPLICIT, MetadataHelper.getConversionType(integer, number));
            assertEquals(IMPLICIT, MetadataHelper.getConversionType(Object, string));
            assertEquals(IMPLICIT, MetadataHelper.getConversionType(Object.makeArrayType(), string.makeArrayType()));
            assertEquals(NONE, MetadataHelper.getConversionType(string.makeArrayType(), Integer));
            assertEquals(0, MetadataHelper.getArrayRank(string));
            assertEquals(1, MetadataHelper.getArrayRank(string.makeArrayType()));
            assertEquals(2, MetadataHelper.getArrayRank(string.makeArrayType().makeArrayType()));
            assertTrue(MetadataHelper.isBytecodeCastAssignable(number, integer));
            assertFalse(MetadataHelper.isBytecodeCastAssignable(number, string));
            assertTrue(MetadataHelper.isConvertible(Null, string));
            assertFalse(MetadataHelper.isConvertible(Null, Integer));
        }

        private static TypeReference type(final String internalName) {
            return MetadataSystem.instance().lookupType(internalName);
        }
    }

    public static class MetadataDescriptionTests {
        public static class Fixture<T extends Number> implements Serializable, Cloneable {
            private static final long serialVersionUID = 1L;
            public T value;
            public int count;
            public String label;
            private static final List<String> names = new ArrayList<>();
            protected Map<String, Integer> mapping;

            public void accept(final String name, final int count) {
                names.add(name + count);
            }

            public static int twice(final int value) {
                return value * 2;
            }
        }

        @Test
        public void describesTypeDefinitionsAndTheirSupertypes() {
            final TypeDefinition type = resolve(Fixture.class);
            final String description = type.getDescription();
            assertTrue(description, description.contains("class "));
            assertTrue(description, description.contains("Fixture"));
            assertTrue(description, description.contains("extends java.lang.Object"));
            assertTrue(description, description.contains("java.io.Serializable"));
            assertTrue(description, description.contains("java.lang.Cloneable"));
            assertTrue(type.appendGenericSignature(new StringBuilder()).toString().contains("Ljava/io/Serializable;"));
            assertTrue(resolve(Serializable.class).getDescription().contains("interface "));
            assertTrue(resolve(Deprecated.class).getDescription().contains("@"));
            assertTrue(resolve(Thread.State.class).getDescription().contains("enum "));
        }

        @Test
        public void describesGenericAndParameterizedFields() {
            final FieldDefinition generic = field("value");
            assertEquals("public T value", generic.getDescription());
            assertEquals("public T value", generic.getBriefDescription());
            assertEquals("public T value", generic.getSimpleDescription());
            assertTrue(generic.getErasedDescription().contains("Number value"));

            final FieldDefinition names = field("names");
            assertEquals("private static final List<String> names", names.getSimpleDescription());
            assertEquals(names.getDescription(), names.getBriefDescription());
            assertEquals(names.getSimpleDescription(), names.toString());
            assertTrue(names.getErasedDescription().contains("java.util.List names"));
            assertEquals("public int count", field("count").getErasedDescription());
            assertEquals("public java.lang.String label", field("label").getErasedDescription());
            final FieldDefinition mapping = field("mapping");
            assertTrue(mapping.getDescription().contains("java.util.Map<java.lang.String, java.lang.Integer>"));
            assertEquals("protected Map<String, Integer> mapping", mapping.getSimpleDescription());
            assertTrue(mapping.getFieldType().getDescription().contains("Map<java.lang.String, java.lang.Integer>"));
        }

        @Test
        public void looksUpParametersByBodyIndex() {
            final MethodDefinition instance = method("accept");
            final MethodBody instanceBody = instance.getBody();
            assertSame(instanceBody.getThisParameter(), instanceBody.getParameter(0));
            assertSame(instance.getParameters().get(0), instanceBody.getParameter(1));
            assertSame(instance.getParameters().get(1), instanceBody.getParameter(2));
            assertNull(instanceBody.getParameter(-1));
            assertNull(instanceBody.getParameter(3));

            final MethodDefinition staticMethod = method("twice");
            final MethodBody staticBody = staticMethod.getBody();
            assertSame(staticMethod.getParameters().get(0), staticBody.getParameter(0));
            assertNull(staticBody.getParameter(1));
        }

        private static TypeDefinition resolve(final Class<?> type) {
            final TypeDefinition definition = MetadataSystem.instance().lookupType(type.getName().replace('.', '/')).resolve();
            assertNotNull(definition);
            return definition;
        }

        private static FieldDefinition field(final String name) {
            for (final FieldDefinition field : resolve(Fixture.class).getDeclaredFields()) {
                if (name.equals(field.getName())) {
                    return field;
                }
            }
            throw new AssertionError("Missing field: " + name);
        }

        private static MethodDefinition method(final String name) {
            for (final MethodDefinition method : resolve(Fixture.class).getDeclaredMethods()) {
                if (name.equals(method.getName())) {
                    return method;
                }
            }
            throw new AssertionError("Missing method: " + name);
        }
    }

    public static class MetadataHierarchyTests {
        private static TypeReference type(final Class<?> value) {
            return MetadataSystem.instance().lookupType(value.getName().replace('.', '/'));
        }

        @Test
        public void resolvesArrayCovarianceAndPrimitiveArrays() {
            final TypeReference object = type(Object.class);
            final TypeReference string = type(String.class);
            final TypeReference strings = string.makeArrayType();
            final TypeReference objects = object.makeArrayType();
            final TypeReference integers = BuiltinTypes.Integer.makeArrayType();
            assertEquals(0, MetadataHelper.getArrayRank(string));
            assertEquals(1, MetadataHelper.getArrayRank(strings));
            assertEquals(3, MetadataHelper.getArrayRank(strings.makeArrayType().makeArrayType()));
            assertTrue(MetadataHelper.isAssignableFrom(objects, strings));
            assertFalse(MetadataHelper.isAssignableFrom(strings, objects));
            assertFalse(MetadataHelper.isAssignableFrom(objects, integers));
            assertTrue(MetadataHelper.isAssignableFrom(object, integers));
            assertTrue(MetadataHelper.isSameType(string, MetadataHelper.getElementType(strings)));
            assertTrue(MetadataHelper.isSameType(BuiltinTypes.Integer, MetadataHelper.getElementType(integers)));
        }

        @Test
        public void resolvesBoxedPrimitiveTypes() {
            final TypeReference[] primitives = {
                BuiltinTypes.Boolean, BuiltinTypes.Byte, BuiltinTypes.Short, BuiltinTypes.Character,
                BuiltinTypes.Integer, BuiltinTypes.Long, BuiltinTypes.Float, BuiltinTypes.Double
            };
            final Class<?>[] wrappers = {
                Boolean.class, Byte.class, Short.class, Character.class,
                Integer.class, Long.class, Float.class, Double.class
            };
            for (int index = 0; index < primitives.length; index++) {
                final TypeReference primitive = primitives[index];
                final TypeReference wrapper = type(wrappers[index]);
                assertTrue(MetadataHelper.isPrimitiveBoxType(wrapper));
                assertTrue(MetadataHelper.isSameType(wrapper, MetadataHelper.getBoxedTypeOrSelf(primitive)));
                assertTrue(MetadataHelper.isSameType(primitive, MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(wrapper)));
            }
            final TypeReference string = type(String.class);
            assertFalse(MetadataHelper.isPrimitiveBoxType(string));
            assertSame(string, MetadataHelper.getBoxedTypeOrSelf(string));
            assertSame(string, MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(string));
        }

        @Test
        public void substitutesGenericTypesThroughHierarchy() {
            final TypeReference string = type(String.class);
            final TypeReference list = type(List.class);
            final TypeReference collection = type(Collection.class);
            final TypeReference arrayList = type(ArrayList.class).makeGenericType(string);
            final TypeReference expectedList = list.makeGenericType(string);
            final TypeReference expectedCollection = collection.makeGenericType(string);
            assertTrue(MetadataHelper.isSameType(expectedList, MetadataHelper.asSuper(list, arrayList)));
            assertTrue(MetadataHelper.isSameType(expectedCollection, MetadataHelper.asSuper(collection, arrayList)));
            assertTrue(MetadataHelper.isAssignableFrom(expectedList, arrayList));
            assertFalse(MetadataHelper.isAssignableFrom(list.makeGenericType(type(Integer.class)), arrayList));
            assertTrue(MetadataHelper.isAssignableFrom(list.makeGenericType(WildcardType.unbounded()), arrayList));
            assertTrue(MetadataHelper.isInterface(list));
            assertFalse(MetadataHelper.isInterface(arrayList));
        }

        @Test
        public void resolvesInheritedGenericMethodReturnType() {
            final TypeReference string = type(String.class);
            final TypeReference list = type(List.class).makeGenericType(string);
            final List<MethodReference> methods = MetadataHelper.findMethods(list, method -> "get".equals(method.getName()));
            assertFalse(methods.isEmpty());
            for (final MethodReference method : methods) {
                final MethodReference bound = MetadataHelper.asMemberOf(method, list);
                assertTrue(MetadataHelper.isSameType(string, bound.getReturnType()));
                assertEquals(1, bound.getParameters().size());
                assertTrue(MetadataHelper.isSameType(BuiltinTypes.Integer, bound.getParameters().get(0).getParameterType()));
            }
        }
    }

    public static class ParameterDefinitionCollectionTests {
        private int invalidations;

        private final IMethodSignature signature = (IMethodSignature) Proxy.newProxyInstance(
            IMethodSignature.class.getClassLoader(),
            new Class<?>[] { IMethodSignature.class },
            (proxy, method, arguments) -> {
                if ("invalidateSignature".equals(method.getName())) {
                    ++invalidations;
                }
                return null;
            });

        private final ParameterDefinitionCollection parameters = new ParameterDefinitionCollection(signature);

        private static ParameterDefinition parameter(final String name) {
            return new ParameterDefinition(0, name, BuiltinTypes.Integer);
        }

        private void assertAttached(final ParameterDefinition... expected) {
            assertEquals(expected.length, parameters.size());

            for (int i = 0; i < expected.length; i++) {
                assertSame(expected[i], parameters.get(i));
                assertSame(signature, expected[i].getMethod());
                assertEquals(expected[i].getName(), i, expected[i].getPosition());
                assertSame(BuiltinTypes.Object, expected[i].getDeclaringType());
            }
        }

        private static void assertDetached(final ParameterDefinition p) {
            assertNull(p.getMethod());
            assertNull(p.getDeclaringType());
            assertEquals(-1, p.getPosition());
        }

        @Test
        public void keepsThePositionsOfParametersThroughEveryChange() {
            final ParameterDefinition a = parameter("a");
            final ParameterDefinition b = parameter("b");
            final ParameterDefinition c = parameter("c");
            final ParameterDefinition d = parameter("d");

            parameters.add(b);
            parameters.add(c);
            parameters.setDeclaringType(BuiltinTypes.Object);
            parameters.add(0, a);

            assertAttached(a, b, c);
            assertSame(BuiltinTypes.Object, parameters.getDeclaringType());

            parameters.set(1, d);

            assertAttached(a, d, c);
            assertDetached(b);

            parameters.remove(0);

            assertAttached(d, c);
            assertDetached(a);

            parameters.clear();

            assertDetached(c);
            assertDetached(d);
            assertEquals(6, invalidations);
        }
    }

    /** A class which cannot be loaded is still described by what its descriptor says. */
    public static class UnresolvedTypeTests {
        private final MetadataParser parser = new MetadataParser(MetadataSystem.instance());

        @Test
        public void describesAMissingTopLevelClass() {
            final TypeReference type = parser.parseTypeDescriptor("no/such/Type");

            assertEquals("Type", type.getName());
            assertEquals("Type", type.getSimpleName());
            assertEquals("no.such", type.getPackageName());
            assertEquals("no.such.Type", type.getFullName());
            assertEquals("no/such/Type", type.getInternalName());
            assertEquals("Lno/such/Type;", type.getSignature());
            assertEquals("Lno/such/Type;", type.getErasedSignature());
            assertFalse(type.isGenericDefinition());
            assertFalse(type.isGenericType());
            assertFalse(type.isPrimitive());
            assertTrue(type.getGenericParameters().isEmpty());
            assertNull(type.resolve());
            assertNull(type.getDeclaringType());
        }

        @Test
        public void describesAMissingClassInTheDefaultPackage() {
            final TypeReference type = parser.parseTypeDescriptor("missing");

            assertEquals("missing", type.getFullName());
            assertEquals("", type.getPackageName());
            assertEquals("Lmissing;", type.getSignature());
            assertNull(type.resolve());
        }

        @Test
        public void describesAMissingNestedClassThroughItsOwner() {
            final TypeReference type = parser.parseTypeDescriptor("no/such/Outer$Inner");

            assertEquals("no/such/Outer$Inner", type.getInternalName());
            assertEquals("no.such", type.getPackageName());
            assertTrue(type.getFullName(), type.getFullName().endsWith("Inner"));
            assertTrue(type.getSimpleName(), type.getSimpleName().endsWith("Inner"));
        }

        @Test
        public void instantiatesAMissingGenericClass() {
            final TypeReference raw = parser.parseTypeDescriptor("no/such/Box");
            final TypeReference string = parser.parseTypeDescriptor("java/lang/String");
            final TypeReference box = parser.parseTypeSignature("Lno/such/Box<Ljava/lang/String;>;");

            assertEquals("no.such.Box", raw.getFullName());
            assertEquals(raw.getInternalName(), box.getInternalName());
            assertTrue(box.isGenericType());
            assertFalse(box.isGenericDefinition());
            assertEquals("Lno/such/Box<Ljava/lang/String;>;", box.getSignature());
            assertEquals("Lno/such/Box;", box.getErasedSignature());
            assertEquals(string.getInternalName(), ((IGenericInstance) box).getTypeArguments().get(0).getInternalName());

            final TypeReference made = raw.makeGenericType(string);

            assertTrue(made.isGenericType());
            assertEquals("Lno/such/Box<Ljava/lang/String;>;", made.getSignature());
            assertThrows(IllegalArgumentException.class, raw::makeGenericType);
        }
    }

    /** Either of the classes which create the primitive types may be the first one used. */
    public static class InitializationOrderTests {
        /** Each order has to be tried in a fresh JVM, as a class is initialized only once. */
        public static final class FirstUse {
            public static void main(final String[] args) {
                final boolean builtinFirst = "builtin".equals(args[0]);

                if (builtinFirst) {
                    // Initialize BuiltinTypes before anything touches MetadataSystem.
                    if (BuiltinTypes.Object == null) {
                        System.exit(4);
                    }
                }
                else {
                    MetadataSystem.instance();
                }

                final MetadataSystem system = MetadataSystem.instance();

                if (BuiltinTypes.Integer == null || system.lookupType("I") != BuiltinTypes.Integer) {
                    System.exit(2);
                }

                if (system.lookupType("J") != BuiltinTypes.Long || system.lookupType("double") != BuiltinTypes.Double) {
                    System.exit(3);
                }
            }
        }

        @Test
        public void primitivesAreFoundWhenTheBuiltinTypesComeFirst() throws Exception {
            assertEquals(0, run("builtin"));
        }

        @Test
        public void primitivesAreFoundWhenTheMetadataSystemComesFirst() throws Exception {
            assertEquals(0, run("system"));
        }

        private static int run(final String order) throws IOException, InterruptedException {
            final String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
            final Process process = new ProcessBuilder(
                java, "-cp", System.getProperty("java.class.path"), FirstUse.class.getName(), order)
                .inheritIO()
                .start();

            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                fail("The program did not finish.");
            }

            return process.exitValue();
        }
    }
}
