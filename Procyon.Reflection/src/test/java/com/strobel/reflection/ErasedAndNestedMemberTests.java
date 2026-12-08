package com.strobel.reflection;

import org.junit.Test;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Modifier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Members of raw generic types and classes nested in an instantiated one report what their
 * declarations do.
 */
public class ErasedAndNestedMemberTests {
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Marked {
    }

    public static class Holder<T extends Number> {
        @Marked
        public T value;

        @Marked
        public T replace(final T next) {
            final T previous = value;
            value = next;
            return previous;
        }

        @Marked
        public class Inner {
            public T current() {
                return value;
            }
        }
    }

    private static void assertDescribes(final MemberInfo member, final int modifiers) {
        assertEquals(modifiers, member.getModifiers());
        assertTrue(member.isAnnotationPresent(Marked.class));
        assertNotNull(member.getAnnotation(Marked.class));
        assertEquals(1, member.getAnnotations().length);
        assertEquals(1, member.getDeclaredAnnotations().length);
    }

    @Test
    public void membersOfARawTypeAreErased() {
        final Type<?> raw = Type.of(Holder.class).getErasedType();
        final FieldInfo field = raw.getField("value");
        final MethodInfo method = raw.getMethod("replace");

        assertDescribes(field, Modifier.PUBLIC);
        assertDescribes(method, Modifier.PUBLIC);
        assertEquals(Types.Number, field.getFieldType());
        assertEquals(Types.Number, method.getReturnType());
        assertEquals(Types.Number, method.getParameters().get(0).getParameterType());
        assertSame(raw, field.getDeclaringType());
        assertSame(raw, method.getDeclaringType());
        assertTrue(method.isEquivalentTo(method));
        assertTrue(field.getErasedSignature(), field.getErasedSignature().contains("Number"));
        assertTrue(method.getErasedSignature(), method.getErasedSignature().contains("Number"));
        assertTrue(field.getErasedDescription(), field.getErasedDescription().contains("value"));
        assertTrue(method.getErasedDescription(), method.getErasedDescription().contains("replace"));
        assertNotNull(field.getReflectedType());
        assertNotNull(method.getReflectedType());
    }

    @Test
    public void aClassNestedInAnInstantiationTakesItsTypeArguments() {
        final Type<?> definition = Type.of(Holder.class);
        final Type<?> instantiation = definition.makeGenericType(Types.Integer);
        final Type<?> inner = instantiation.getNestedType("Inner", BindingFlags.PublicInstanceDeclared);
        final Type<?> declared = Type.of(Holder.Inner.class);

        assertDescribes(inner, declared.getModifiers());
        assertEquals(Holder.Inner.class, inner.getErasedClass());
        assertEquals(MemberType.TypeInfo, inner.getMemberType());
        assertTrue(inner.isGenericType());
        assertTrue(inner.isEquivalentTo(inner));
        assertTrue(inner.isEquivalentTo(declared));
        assertSame(instantiation, inner.getReflectedType());
        assertEquals(Types.Integer, inner.getMethod("current").getReturnType());
        assertEquals(Types.Object, inner.getBaseType());
        assertTrue(inner.getExplicitInterfaces().isEmpty());
    }
}
