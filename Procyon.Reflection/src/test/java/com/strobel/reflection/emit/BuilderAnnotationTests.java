package com.strobel.reflection.emit;

import com.strobel.reflection.BindingFlags;
import com.strobel.reflection.FieldInfo;
import com.strobel.reflection.MethodInfo;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.annotation.Annotation;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/** A type being built has to report the annotations that the generated class will have. */
public class BuilderAnnotationTests {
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
