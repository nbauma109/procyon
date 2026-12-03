package com.strobel.reflection;

import org.junit.Test;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Field;

import static org.junit.Assert.*;

public class FieldMetadataTests {
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Marker {
        String value();
    }

    public enum Choice {
        FIRST, SECOND;

        public static final Choice ALIAS = FIRST;
        public static final int LIMIT = 7;
    }

    public static class GenericFields<T> {
        @Marker("field")
        public T value;
        public int number;
    }

    @Test
    public void distinguishesEnumConstantsFromOrdinaryStaticFields() {
        final Type<?> type = Type.of(Choice.class);
        for (final Field field : Choice.class.getFields()) {
            final FieldInfo cached = type.getField(field.getName());
            assertNotNull(field.getName(), cached);
            assertEquals(field.getName(), field.isEnumConstant(), cached.isEnumConstant());
        }
        assertTrue(type.getField("FIRST").isEnumConstant());
        assertFalse(type.getField("ALIAS").isEnumConstant());
        assertSame(Choice.FIRST, type.getField("FIRST").getValue(null));
    }

    @Test
    public void preservesEnumIdentityInErasedFieldWrappers() {
        final Type<?> type = Type.of(Choice.class);
        final FieldInfo constant = type.getField("SECOND");
        final FieldInfo ordinary = type.getField("ALIAS");
        final FieldInfo erasedConstant = new ErasedField(constant, type, type);
        final FieldInfo erasedOrdinary = new ErasedField(ordinary, type, type);
        assertTrue(erasedConstant.isEnumConstant());
        assertFalse(erasedOrdinary.isEnumConstant());
        assertEquals(constant.getRawField(), erasedConstant.getRawField());
        assertEquals(constant.getModifiers(), erasedConstant.getModifiers());
        assertSame(Choice.SECOND, erasedConstant.getValue(null));
    }

    @Test
    public void specializesGenericFieldTypesAndPreservesAnnotations() {
        final Type<?> definition = Type.of(GenericFields.class);
        final Type<?> specialized = definition.makeGenericType(Types.String);
        final FieldInfo generic = definition.getField("value");
        final FieldInfo field = specialized.getField("value");
        assertTrue(generic.getFieldType().isGenericParameter());
        assertSame(Types.String, field.getFieldType());
        assertEquals(generic.getRawField(), field.getRawField());
        assertTrue(field.isAnnotationPresent(Marker.class));
        assertEquals("field", field.getAnnotation(Marker.class).value());
        assertEquals(1, field.getDeclaredAnnotations().length);
        assertTrue(field.getDescription().contains("java.lang.String"));
    }

    @Test
    public void readsAndWritesSpecializedInstanceFields() {
        final GenericFields<String> instance = new GenericFields<>();
        final Type<?> specialized = Type.of(GenericFields.class).makeGenericType(Types.String);
        final FieldInfo value = specialized.getField("value");
        final FieldInfo number = specialized.getField("number");
        assertNull(value.getValue(instance));
        value.setValue(instance, "text");
        assertEquals("text", instance.value);
        assertEquals("text", value.getValue(instance));
        number.setValue(instance, 42);
        assertEquals(42, instance.number);
        assertEquals(42, number.getValue(instance));
    }
}
