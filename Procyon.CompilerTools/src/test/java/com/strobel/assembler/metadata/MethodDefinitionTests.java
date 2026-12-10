package com.strobel.assembler.metadata;

import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.util.List;

import static org.junit.Assert.*;

public class MethodDefinitionTests {
    public abstract static class Fixture {
        private static int counter = 1;

        public Fixture() {
            counter++;
        }

        @Deprecated
        public static final <T extends Number> T choose(final T first, final T second)
                throws IOException, ReflectiveOperationException {
            if (first == null && second == null) {
                throw new IOException("No value available.");
            }
            if (first != null && second != null && !first.getClass().equals(second.getClass())) {
                throw new ReflectiveOperationException("Values have different runtime types.");
            }
            return first != null ? first : second;
        }

        protected abstract void consume(String value);

        private int hidden() {
            return counter;
        }

        int packageValue() {
            return hidden();
        }

        public static int count(final String... values) {
            return values.length;
        }
    }

    @Test
    public void describesGenericMethodsAndDeclaredExceptions() {
        final MethodDefinition method = method("choose");
        assertTrue(method.isDefinition());
        assertTrue(method.isGenericMethod());
        assertTrue(method.isGenericDefinition());
        assertTrue(method.containsGenericParameters());
        assertTrue(method.hasParameters());
        assertEquals(2, method.getParameters().size());
        assertEquals(1, method.getGenericParameters().size());
        assertEquals(2, method.getThrownTypes().size());
        assertEquals("java/io/IOException", method.getThrownTypes().get(0).getInternalName());
        assertEquals("java/lang/ReflectiveOperationException", method.getThrownTypes().get(1).getInternalName());
        assertSame(method.getGenericParameters().get(0), method.findTypeVariable("T"));
        assertNull(method.findTypeVariable("Missing"));
        assertEquals("(TT;TT;)TT;", method.getSignature());
        assertEquals("(Ljava/lang/Number;Ljava/lang/Number;)Ljava/lang/Number;", method.getErasedSignature());
    }

    @Test
    public void describesGenericAndErasedMethods() {
        final MethodDefinition method = method("choose");
        assertEquals("T choose(T, T)", method.getBriefDescription());
        assertTrue(method.getDescription().contains("T choose(T "));
        assertTrue(method.getDescription().contains("IOException"));
        assertTrue(method.getDescription().contains("ReflectiveOperationException"));
        assertTrue(method.getSimpleDescription().contains("<T> T choose(T, T)"));
        assertTrue(method.getErasedDescription().contains("Number choose("));
        assertFalse(method.getErasedDescription().contains(" throws "));
        assertEquals(method.getSimpleDescription(), method.toString());
    }

    @Test
    public void reportsMethodModifiersAndLoadsBody() {
        final MethodDefinition method = method("choose");
        assertTrue(method.isPublic());
        assertTrue(method.isStatic());
        assertTrue(method.isFinal());
        assertTrue(method.isDeprecated());
        assertFalse(method.hasThis());
        assertFalse(method.isAbstract());
        assertEquals(Modifier.PUBLIC | Modifier.STATIC | Modifier.FINAL,
                     method.getModifiers() & (Modifier.PUBLIC | Modifier.STATIC | Modifier.FINAL));
        // The body is cached softly: holding it keeps the second look from reading it again.
        final MethodBody body = method.getBody();
        assertNotNull(body);
        assertTrue(method.hasBody());
        assertSame(body, method.getBody());
    }

    @Test
    public void distinguishesConstructorsAndTypeInitializers() {
        final MethodDefinition constructor = method("<init>");
        assertTrue(constructor.isConstructor());
        assertTrue(constructor.isSpecialName());
        assertFalse(constructor.isTypeInitializer());
        assertTrue(constructor.hasThis());
        assertNotNull(constructor.getBody());

        final MethodDefinition initializer = method("<clinit>");
        assertTrue(initializer.isTypeInitializer());
        assertTrue(initializer.isSpecialName());
        assertFalse(initializer.isConstructor());
        assertFalse(initializer.hasThis());
    }

    @Test
    public void distinguishesMethodAccessAndAbstractMethods() {
        final MethodDefinition consume = method("consume");
        assertTrue(consume.isAbstract());
        assertTrue(consume.isProtected());
        assertTrue(consume.isNonPublic());
        assertFalse(consume.isPublic());
        assertFalse(consume.isPrivate());
        assertFalse(consume.isPackagePrivate());
        assertNull(consume.getBody());
        assertFalse(consume.hasBody());

        final MethodDefinition hidden = method("hidden");
        assertTrue(hidden.isPrivate());
        assertFalse(hidden.isProtected());
        assertFalse(hidden.isSpecialName());
        assertTrue(method("packageValue").isPackagePrivate());
    }

    @Test
    public void identifiesVariableArgumentMethods() {
        final MethodDefinition count = method("count");
        assertTrue(count.isVarArgs());
        assertFalse(count.isBridgeMethod());
        assertFalse(count.isSynthetic());
        assertFalse(count.isDeprecated());
        assertFalse(count.isAnonymousClassConstructor());
    }

    @Test
    public void comparesMethodDefinitions() {
        final MethodDefinition first = method("choose");
        MethodDefinition equivalent = null;

        // Another metadata system gives another instance of the same method.
        for (final MethodDefinition candidate : new MetadataSystem()
            .lookupType(Fixture.class.getName().replace('.', '/')).resolve().getDeclaredMethods()) {

            if ("choose".equals(candidate.getName())) {
                equivalent = candidate;
            }
        }

        assertNotSame(first, equivalent);
        final MethodDefinition different = method("count");
        assertEquals(first, equivalent);
        assertEquals(first.hashCode(), equivalent.hashCode());
        assertTrue(first.isEquivalentTo(equivalent));
        assertNotEquals(first, different);
        assertFalse(first.isEquivalentTo(different));
        assertNotEquals(first, null);
        assertTrue(first.getFullName().endsWith(".choose"));
    }

    @Test
    public void protectsMetadataViews() {
        final MethodDefinition first = method("choose");
        final List<?> parameters = first.getParameters();
        final List<?> genericParameters = first.getGenericParameters();
        final List<?> thrownTypes = first.getThrownTypes();
        final List<?> sourceAttributes = first.getSourceAttributes();
        assertThrows(UnsupportedOperationException.class, parameters::clear);
        assertThrows(UnsupportedOperationException.class, genericParameters::clear);
        assertThrows(UnsupportedOperationException.class, thrownTypes::clear);
        assertThrows(UnsupportedOperationException.class, sourceAttributes::clear);
    }

    private static MethodDefinition method(final String name) {
        final TypeDefinition type = MetadataSystem.instance()
            .lookupType(Fixture.class.getName().replace('.', '/')).resolve();
        assertNotNull(type);
        for (final MethodDefinition candidate : type.getDeclaredMethods()) {
            if (name.equals(candidate.getName())) {
                return candidate;
            }
        }
        throw new AssertionError("Missing method: " + name);
    }
}
