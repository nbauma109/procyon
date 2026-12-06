package com.strobel.reflection.emit;

import com.strobel.core.ReadOnlyList;
import com.strobel.reflection.MethodList;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import static org.junit.Assert.*;

public class AnnotationEmissionTests {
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
