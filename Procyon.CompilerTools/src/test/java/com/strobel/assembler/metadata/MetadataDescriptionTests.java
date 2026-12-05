package com.strobel.assembler.metadata;

import org.junit.Test;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class MetadataDescriptionTests {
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
