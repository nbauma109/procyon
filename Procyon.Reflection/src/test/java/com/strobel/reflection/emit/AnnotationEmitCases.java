package com.strobel.reflection.emit;

import com.strobel.core.ReadOnlyList;
import com.strobel.reflection.BindingFlags;
import com.strobel.reflection.FieldInfo;
import com.strobel.reflection.MethodInfo;
import com.strobel.reflection.MethodList;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.Types;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.annotation.Annotation;
import java.lang.annotation.IncompleteAnnotationException;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

import static org.junit.Assert.*;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class AnnotationEmitCases {
    private AnnotationEmitCases() {}

    public static class AnnotationEmissionTests {
        public enum Choice {
            FIRST {
                @Override
                public String toString() {
                    return "first display";
                }
            },
            SECOND;

            @Override
            public String toString() {
                return "display";
            }
        }

        @Retention(RetentionPolicy.RUNTIME)
        public @interface ChoiceMarker {
            Choice value();
        }

        @Retention(RetentionPolicy.RUNTIME)
        public @interface Values {
            boolean enabled();
            byte small();
            short medium();
            int number();
            long large();
            char letter();
            float fraction();
            double decimal();
            String text();
            int[] numbers();
            Class<?> type();
        }

        @Retention(RetentionPolicy.RUNTIME)
        public @interface RuntimeMarker {
            String value();
        }

        @Retention(RetentionPolicy.CLASS)
        public @interface ClassMarker {
        }

        @Retention(RetentionPolicy.SOURCE)
        public @interface SourceMarker {
        }

        @Retention(RetentionPolicy.RUNTIME)
        public @interface Pair {
            String first();
            String second();
        }

        @Test
        public void rejectsMismatchedAnnotationAttributeCounts() {
            final Type<Pair> type = Type.of(Pair.class);
            final MethodList attributes = new MethodList(type.getMethod("first"), type.getMethod("second"));
            final ReadOnlyList<Object> tooFew = new ReadOnlyList<>((Object) "one");
            final ReadOnlyList<Object> tooMany = new ReadOnlyList<>("one", "two", "three");
            assertThrows(IllegalArgumentException.class, () -> AnnotationBuilder.create(type, attributes, tooFew));
            assertThrows(IllegalArgumentException.class, () -> AnnotationBuilder.create(type, attributes, tooMany));

            final AnnotationBuilder<Pair> valid = AnnotationBuilder.create(
                type, attributes, new ReadOnlyList<>("one", "two"));
            assertEquals("one", valid.getAnnotation().first());
            assertEquals("two", valid.getAnnotation().second());
        }

        @Test
        public void rejectsNullAnnotationValuesBeforeBuilding() {
            final Type<Pair> type = Type.of(Pair.class);
            final MethodList attributes = new MethodList(type.getMethod("first"), type.getMethod("second"));
            final ReadOnlyList<Object> values = new ReadOnlyList<>("one", null);
            assertThrows(IllegalArgumentException.class, () -> AnnotationBuilder.create(type, attributes, values));
        }

        @Test
        public void writesDeclaredEnumNamesRatherThanDisplayStrings() {
            final TypeBuilder<?> builder = builder("EnumAnnotationEmission");
            builder.addCustomAnnotation(AnnotationBuilder.create(Type.of(ChoiceMarker.class), Choice.FIRST));
            final FieldBuilder field = builder.defineField("field", Types.String, Modifier.PUBLIC);
            field.addCustomAnnotation(AnnotationBuilder.create(Type.of(ChoiceMarker.class), Choice.SECOND));

            final Class<?> generated = builder.createType().getErasedClass();
            assertSame(Choice.FIRST, generated.getAnnotation(ChoiceMarker.class).value());
            final ChoiceMarker fieldMarker = Type.of(generated).getField("field").getAnnotation(ChoiceMarker.class);
            assertSame(Choice.SECOND, fieldMarker.value());
        }

        @Test
        public void emitsEnumConstantsWithCustomDisplayNames() throws Exception {
            final TypeBuilder<?> builder = builder("EnumConstantEmission");
            final Type<Choice> type = Type.of(Choice.class);
            final CodeGenerator first = builder.defineMethod("first", Modifier.PUBLIC | Modifier.STATIC, type)
                .getCodeGenerator();
            first.emitConstant(Choice.FIRST, type);
            first.emitReturn(type);

            final CodeGenerator second = builder.defineMethod("second", Modifier.PUBLIC | Modifier.STATIC, type)
                .getCodeGenerator();
            second.emitConstant(Choice.SECOND);
            second.emitReturn(type);

            final Class<?> generated = builder.createType().getErasedClass();
            assertSame(Choice.FIRST, generated.getMethod("first").invoke(null));
            assertSame(Choice.SECOND, generated.getMethod("second").invoke(null));
        }

        @Test
        public void writesPrimitiveStringArrayAndClassAnnotationValues() {
            final Type<Values> type = Type.of(Values.class);
            final MethodList attributes = new MethodList(
                type.getMethod("enabled"), type.getMethod("small"), type.getMethod("medium"),
                type.getMethod("number"), type.getMethod("large"), type.getMethod("letter"),
                type.getMethod("fraction"), type.getMethod("decimal"), type.getMethod("text"),
                type.getMethod("numbers"), type.getMethod("type"));
            final ReadOnlyList<Object> values = new ReadOnlyList<>(
                true, (byte) -7, (short) 258, 42, 65539L, 'A', 1.25f, -2.5d, "text",
                new int[]{1, 2, 3}, String.class);
            final TypeBuilder<?> builder = builder("PrimitiveAnnotationEmission");
            builder.addCustomAnnotation(AnnotationBuilder.create(type, attributes, values));
            final Values annotation = builder.createType().getErasedClass().getAnnotation(Values.class);

            assertNotNull(annotation);
            assertEquals(true, annotation.enabled());
            assertEquals(-7, annotation.small());
            assertEquals(258, annotation.medium());
            assertEquals(42, annotation.number());
            assertEquals(65539L, annotation.large());
            assertEquals('A', annotation.letter());
            assertEquals(1.25f, annotation.fraction(), 0.0f);
            assertEquals(-2.5d, annotation.decimal(), 0.0d);
            assertEquals("text", annotation.text());
            assertArrayEquals(new int[]{1, 2, 3}, annotation.numbers());
            assertSame(String.class, annotation.type());
        }

        @Test
        public void writesMethodAndParameterAnnotationsWithDifferentRetentionPolicies() throws Exception {
            final TypeBuilder<?> builder = builder("ParameterAnnotationEmission");
            final MethodBuilder method = builder.defineMethod(
                "identity", Modifier.PUBLIC | Modifier.STATIC, Types.String, Type.list(Types.String));
            method.addCustomAnnotation(AnnotationBuilder.create(Type.of(RuntimeMarker.class), "method"));
            method.addCustomAnnotation(AnnotationBuilder.create(Type.of(ClassMarker.class)));
            method.addCustomAnnotation(AnnotationBuilder.create(Type.of(SourceMarker.class)));
            final ParameterBuilder parameter = method.defineParameter(0, "value");
            parameter.addCustomAnnotation(AnnotationBuilder.create(Type.of(RuntimeMarker.class), "parameter"));
            parameter.addCustomAnnotation(AnnotationBuilder.create(Type.of(ClassMarker.class)));
            parameter.addCustomAnnotation(AnnotationBuilder.create(Type.of(SourceMarker.class)));

            final CodeGenerator code = method.getCodeGenerator();
            code.emitLoadArgument(0);
            code.emitReturn(Types.String);
            final Method generated = builder.createType().getErasedClass().getMethod("identity", String.class);
            assertEquals("method", generated.getAnnotation(RuntimeMarker.class).value());
            assertNull(generated.getAnnotation(ClassMarker.class));
            assertNull(generated.getAnnotation(SourceMarker.class));
            assertEquals(1, generated.getParameterAnnotations()[0].length);
            assertEquals("parameter", ((RuntimeMarker) generated.getParameterAnnotations()[0][0]).value());
            assertEquals("value", generated.invoke(null, "value"));
        }

        @Test
        public void writesPrimitiveConstantFields() throws Exception {
            final TypeBuilder<?> builder = builder("ConstantFieldEmission");
            final int modifiers = Modifier.PUBLIC | Modifier.STATIC | Modifier.FINAL;
            final Type<?>[] types = {
                PrimitiveTypes.Boolean, PrimitiveTypes.Byte, PrimitiveTypes.Short,
                PrimitiveTypes.Integer, PrimitiveTypes.Long, PrimitiveTypes.Character,
                PrimitiveTypes.Float, PrimitiveTypes.Double
            };
            final Object[] values = {true, (byte) -7, (short) 258, 42, 65539L, 'A', 1.25f, -2.5d};
            for (int index = 0; index < types.length; index++) {
                builder.defineConstant("constant" + index, types[index], modifiers, values[index]);
            }
            final Class<?> generated = builder.createType().getErasedClass();
            for (int index = 0; index < types.length; index++) {
                assertEquals(values[index], generated.getField("constant" + index).get(null));
            }
        }

        private static TypeBuilder<?> builder(final String name) {
            return new TypeBuilder<>(name, Modifier.PUBLIC | Modifier.FINAL, Types.Object,
                TypeList.empty(), MethodHandles.lookup());
        }
    }

    public static class AnnotationSupportTests {
        @Retention(RetentionPolicy.RUNTIME)
        @Inherited
        public @interface Values {
            byte[] bytes() default {1};
            char[] characters() default {'a'};
            double[] doubles() default {1.5};
            float[] floats() default {2.5f};
            int[] integers() default {3};
            long[] longs() default {4L};
            short[] shorts() default {5};
            boolean[] booleans() default {true};
            String[] strings() default {"value"};
            String name() default "sample";
        }

        @Values
        public static class Annotated {
        }

        @Test
        public void discoversAnnotationMetadataAndPrimitiveReturnTypes() {
            final AnnotationType type = AnnotationType.getInstance(Values.class);
            assertSame(type, AnnotationType.getInstance(Values.class));
            assertEquals(RetentionPolicy.RUNTIME, type.retention());
            assertTrue(type.isInherited());
            assertEquals(10, type.members().size());
            assertEquals(10, type.memberDefaults().size());
            assertEquals(String[].class, type.memberTypes().get("strings"));
            assertEquals("sample", type.memberDefaults().get("name"));
            assertTrue(type.toString().contains("sample"));
            final Class<?>[] primitives = {byte.class, char.class, double.class, float.class,
                int.class, long.class, short.class, boolean.class};
            final Class<?>[] wrappers = {Byte.class, Character.class, Double.class, Float.class,
                Integer.class, Long.class, Short.class, Boolean.class};
            for (int index = 0; index < primitives.length; index++) {
                assertEquals(wrappers[index], AnnotationType.invocationHandlerReturnType(primitives[index]));
            }
            assertEquals(String.class, AnnotationType.invocationHandlerReturnType(String.class));
            assertEquals(RetentionPolicy.RUNTIME, AnnotationType.getInstance(Retention.class).retention());
        }

        @Test
        public void matchesRealAnnotationEqualityHashingAndArrayCopies() throws Exception {
            final Values real = Annotated.class.getAnnotation(Values.class);
            final Values first = proxy();
            final Values second = proxy();
            assertEquals(Values.class, first.annotationType());
            assertEquals(real, first);
            assertEquals(first, real);
            assertEquals(first, second);
            assertEquals(real.hashCode(), first.hashCode());
            assertNotEquals(first, "sample");
            assertEquals("sample", first.name());
            assertTrue(first.toString().contains("name=sample"));

            for (final Method method : Values.class.getDeclaredMethods()) {
                if (method.getReturnType().isArray()) {
                    final Object initial = method.invoke(first);
                    final Object copy = method.invoke(first);
                    assertNotSame(initial, copy);
                    assertEquals(Array.get(initial, 0), Array.get(copy, 0));
                    assertTrue(first.toString().contains(method.getName() + "="));
                }
            }
            first.integers()[0] = -1;
            assertArrayEquals(new int[]{3}, first.integers());

            final Map<String, Object> different = defaults();
            different.put("name", "different");
            assertNotEquals(first, AnnotationSupport.annotationForMap(Values.class, different));
        }

        @Test
        public void preservesAnnotationValuesAfterSerialization() throws Exception {
            final Values original = proxy();
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
                output.writeObject(original);
            }
            try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                final Values restored = (Values) input.readObject();
                assertEquals(original, restored);
                assertEquals(original.hashCode(), restored.hashCode());
                assertArrayEquals(original.strings(), restored.strings());
            }
        }

        @Test
        public void reportsMissingAnnotationMembers() {
            final Values incomplete = AnnotationSupport.annotationForMap(Values.class, Collections.emptyMap());
            assertThrows(IncompleteAnnotationException.class, incomplete::name);
        }

        private static Values proxy() {
            return AnnotationSupport.annotationForMap(Values.class, defaults());
        }

        private static Map<String, Object> defaults() {
            return new HashMap<>(AnnotationType.getInstance(Values.class).memberDefaults());
        }
    }

    /** A type being built has to report the annotations that the generated class will have. */
    public static class BuilderAnnotationTests {
        private static final AtomicInteger COUNTER = new AtomicInteger();

        @Inherited
        @Retention(RetentionPolicy.RUNTIME)
        public @interface Passed {
            String value();
        }

        @Retention(RetentionPolicy.RUNTIME)
        public @interface Own {
            int value();
        }

        @Retention(RetentionPolicy.RUNTIME)
        public @interface Marker {
        }

        @Passed("base")
        @Own(1)
        public static class Base {
        }

        @Test
        public void reportsInheritedAndOwnAnnotationsBeforeAndAfterCreation() {
            final TypeBuilder<?> builder = builder(Type.of(Base.class));

            builder.addCustomAnnotation(AnnotationBuilder.create(Type.of(Marker.class)));

            final List<String> before = describe(builder.getAnnotations());

            assertEquals("base", builder.getAnnotation(Passed.class).value());
            assertNull(builder.getAnnotation(Own.class));
            assertNotNull(builder.getAnnotation(Marker.class));

            final Type<?> created = builder.createType();

            assertEquals(describe(created.getErasedClass().getAnnotations()), before);
            assertEquals(before, describe(builder.getAnnotations()));
            assertEquals("base", builder.getAnnotation(Passed.class).value());
            assertTrue(builder.isAnnotationPresent(Marker.class));
            assertEquals(1, builder.getDeclaredAnnotations().length);
        }

        @Test
        public void reportsNothingForATypeWithoutAnnotations() {
            final TypeBuilder<?> builder = builder(Types.Object);

            assertNull(builder.getAnnotation(Own.class));
            assertEquals(0, builder.getAnnotations().length);
            assertEquals(0, builder.getCustomAnnotations().size());
        }

        @Test
        public void prefersItsOwnValueOfAnInheritedAnnotation() {
            final TypeBuilder<?> builder = builder(Type.of(Base.class));

            builder.addCustomAnnotation(AnnotationBuilder.create(Type.of(Passed.class), "derived"));

            assertEquals("derived", builder.getAnnotation(Passed.class).value());
            assertEquals(1, builder.getAnnotations().length);

            final AnnotationBuilder<Passed> again = AnnotationBuilder.create(Type.of(Passed.class), "again");

            assertThrows(IllegalArgumentException.class, () -> builder.addCustomAnnotation(again));

            final Type<?> created = builder.createType();

            assertEquals("derived", created.getErasedClass().getAnnotation(Passed.class).value());
        }

        @Test
        public void emitsTheAnnotationsOfMembers() throws ReflectiveOperationException {
            final TypeBuilder<?> builder = builder(Types.Object);
            final FieldBuilder field = builder.defineField("field", PrimitiveTypes.Integer, Modifier.PUBLIC);
            final MethodBuilder method = builder.defineMethod(
                "method", Modifier.PUBLIC, PrimitiveTypes.Void, Type.list(PrimitiveTypes.Integer));
            final ConstructorBuilder constructor = builder.defineConstructor(Modifier.PUBLIC, TypeList.empty());

            field.addCustomAnnotation(AnnotationBuilder.create(Type.of(Own.class), 2));
            method.addCustomAnnotation(AnnotationBuilder.create(Type.of(Own.class), 3));
            method.defineParameter(0, "value").addCustomAnnotation(AnnotationBuilder.create(Type.of(Own.class), 4));
            constructor.addCustomAnnotation(AnnotationBuilder.create(Type.of(Marker.class)));

            method.getCodeGenerator().emitReturn();

            final CodeGenerator code = constructor.getCodeGenerator();

            code.emitThis();
            code.call(Types.Object.getConstructor());
            code.emitReturn();

            assertEquals(1, method.getCustomAnnotations().size());

            final Type<?> created = builder.createType();
            final Class<?> generated = created.getErasedClass();

            assertEquals(2, generated.getField("field").getAnnotation(Own.class).value());
            assertEquals(2, field.getAnnotation(Own.class).value());
            assertEquals(1, field.getAnnotations().length);
            assertEquals(3, generated.getMethod("method", int.class).getAnnotation(Own.class).value());
            assertEquals(3, method.getAnnotation(Own.class).value());
            assertEquals(1, method.getAnnotations().length);
            assertEquals(1, method.getDeclaredAnnotations().length);
            assertTrue(method.isAnnotationPresent(Own.class));
            assertEquals(4, ((Own) generated.getMethod("method", int.class).getParameterAnnotations()[0][0]).value());
            assertNotNull(generated.getConstructor().getAnnotation(Marker.class));
            assertNotNull(constructor.getAnnotation(Marker.class));
            assertEquals(1, constructor.getAnnotations().length);

            final FieldInfo createdField = created.getField("field");
            final MethodInfo createdMethod = created.getMethod("method", BindingFlags.PublicInstance, PrimitiveTypes.Integer);

            assertEquals(2, createdField.getAnnotation(Own.class).value());
            assertEquals(1, createdField.getDeclaredAnnotations().length);
            assertTrue(createdField.isAnnotationPresent(Own.class));
            assertEquals(3, createdMethod.getAnnotation(Own.class).value());
            assertEquals(1, createdMethod.getAnnotations().length);
            assertEquals(1, createdMethod.getDeclaredAnnotations().length);
            assertTrue(createdMethod.isAnnotationPresent(Own.class));
            assertNotNull(created.getConstructor().getAnnotation(Marker.class));
            assertEquals(1, created.getConstructor().getAnnotations().length);
        }

        private static TypeBuilder<?> builder(final Type<?> baseType) {
            return new TypeBuilder<>(
                "com.strobel.reflection.emit.Annotated" + COUNTER.incrementAndGet(),
                Modifier.PUBLIC,
                baseType,
                TypeList.empty()
            );
        }

        private static List<String> describe(final Annotation[] annotations) {
            final List<String> descriptions = new ArrayList<>();

            for (final Annotation annotation : annotations) {
                String description = annotation.annotationType().getSimpleName();

                if (annotation instanceof Passed) {
                    description += ' ' + ((Passed) annotation).value();
                }

                descriptions.add(description);
            }

            final String[] sorted = descriptions.toArray(new String[0]);

            Arrays.sort(sorted);
            return Arrays.asList(sorted);
        }
    }
}
