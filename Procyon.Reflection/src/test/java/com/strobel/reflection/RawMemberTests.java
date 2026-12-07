package com.strobel.reflection;

import org.junit.Test;

import java.io.IOException;
import java.io.Serializable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/** The members of a raw type are those of the class, with the type arguments erased. */
public class RawMemberTests {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Mark {
    }

    public static class Holder<T extends Number> {
        @Mark
        public T value;

        public static final int COUNTER = 0;

        public Holder() {
            // A raw type needs nothing beyond an instance to invoke its members on.
        }

        @Mark
        public T swap(final T next) throws IOException {
            if (next == null) {
                throw new IOException("nothing to swap in");
            }
            final T previous = value;
            value = next;
            return previous;
        }

        public List<T> all() {
            final List<T> all = new ArrayList<>();
            all.add(value);
            return all;
        }
    }

    @Test
    public void erasesTheTypesOfFields() throws ReflectiveOperationException {
        final Type<?> raw = Type.of(Holder.class).getErasedType();
        final FieldInfo value = raw.getField("value");

        assertSame(Number.class, value.getFieldType().getErasedClass());
        assertFalse(value.getFieldType().isGenericParameter());
        assertEquals("value", value.getName());
        assertEquals(Holder.class.getField("value").getModifiers(), value.getModifiers());
        assertEquals(Holder.class.getField("value"), value.getRawField());
        assertNotNull(value.getAnnotation(Mark.class));
        assertEquals(1, value.getAnnotations().length);
        assertEquals(1, value.getDeclaredAnnotations().length);
        assertTrue(value.isAnnotationPresent(Mark.class));
        assertSame(raw, value.getDeclaringType());
        assertSame(raw, value.getReflectedType());
        assertTrue(value.isEquivalentTo(value));
        assertFalse(value.isEquivalentTo(raw.getField("COUNTER")));
        assertEquals("Ljava/lang/Number;", value.getErasedSignature());
        assertTrue(value.getDescription(), value.getDescription().contains("value"));

    }

    @Test
    public void describesTheErasedMethodsOfARawType() throws ReflectiveOperationException {
        final Type<?> raw = Type.of(Holder.class).getErasedType();
        final MethodInfo swap = raw.getMethod("swap");

        assertEquals("swap", swap.getName());
        assertSame(Number.class, swap.getReturnType().getErasedClass());
        assertSame(Number.class, swap.getParameters().get(0).getParameterType().getErasedClass());
        assertSame(IOException.class, swap.getThrownTypes().get(0).getErasedClass());
        assertEquals(Holder.class.getMethod("swap", Number.class).getModifiers(), swap.getModifiers());
        assertEquals(Holder.class.getMethod("swap", Number.class), swap.getRawMethod());
        assertSame(raw, swap.getDeclaringType());
        assertSame(raw, swap.getReflectedType());
    }

    @Test
    public void reportsTheAnnotationsAndSignaturesOfErasedMethods() {
        final Type<?> raw = Type.of(Holder.class).getErasedType();
        final MethodInfo swap = raw.getMethod("swap");
        final MethodInfo all = raw.getMethod("all");

        assertNotNull(swap.getAnnotation(Mark.class));
        assertEquals(1, swap.getAnnotations().length);
        assertEquals(1, swap.getDeclaredAnnotations().length);
        assertTrue(swap.isAnnotationPresent(Mark.class));
        assertTrue(swap.isEquivalentTo(swap));
        assertFalse(swap.isEquivalentTo(all));
        assertEquals("(Ljava/lang/Number;)Ljava/lang/Number;", swap.getErasedSignature());
        assertEquals(1, swap.getSignatureType().getParameterTypes().size());
        assertTrue(swap.getDescription(), swap.getDescription().contains("swap"));
        assertSame(List.class, all.getReturnType().getErasedClass());
        assertFalse(all.getReturnType().isGenericType() && !all.getReturnType().getTypeArguments().isEmpty()
                    && all.getReturnType().getTypeArguments().get(0).isGenericParameter());

    }

    @Test
    public void invokesErasedMethodsOnInstances() throws ReflectiveOperationException {
        final Type<?> raw = Type.of(Holder.class).getErasedType();
        final FieldInfo value = raw.getField("value");
        final MethodInfo swap = raw.getMethod("swap");
        final Holder<Integer> holder = new Holder<>();

        holder.value = 1;

        assertEquals(1, swap.invoke(holder, 2));
        assertEquals((Object) 2, value.getRawField().get(holder));
    }

    @Test
    public void findsTheMethodsWhichAreOverridden() {
        final MethodInfo arrayListGet = Type.of(ArrayList.class).getMethod("get", PrimitiveTypes.Integer);
        final MethodInfo overridden = arrayListGet.findOverriddenMethod();

        assertNotNull(overridden);
        assertSame(AbstractList.class, overridden.getDeclaringType().getErasedClass());
        assertEquals("get", overridden.getName());
        assertEquals("get", arrayListGet.findBaseMethod(Type.of(List.class)).getName());
        assertNull(Types.Object.getMethod("toString").findOverriddenMethod());
        assertNull(Types.Integer.getMethod("valueOf", PrimitiveTypes.Integer).findBaseMethod(Types.Number));

        final Type<?> unrelated = Types.String;

        assertThrows(RuntimeException.class, () -> arrayListGet.findBaseMethod(unrelated));
    }

    @Test
    public void describesIntersectionsInTheNotationOfTheLanguageAndOfClassFiles() {
        final Type<?> bounded = Type.makeCompoundType(
            Types.Number, Type.list(Type.of(Runnable.class), Type.of(Serializable.class)));
        final Type<?> interfaces = Type.makeCompoundType(
            Types.Object, Type.list(Type.of(Runnable.class), Type.of(Serializable.class)));

        assertEquals("Ljava/lang/Number;:Ljava/lang/Runnable;:Ljava/io/Serializable;", bounded.getSignature());
        assertEquals(":Ljava/lang/Runnable;:Ljava/io/Serializable;", interfaces.getSignature());
        assertTrue(bounded.getBriefDescription(), bounded.getBriefDescription().contains(" & "));
        assertEquals("Number & Runnable & Serializable",
                     bounded.getSimpleDescription().replace("java.lang.", "").replace("java.io.", ""));
        assertFalse(interfaces.getSimpleDescription(), interfaces.getSimpleDescription().contains("Object"));
        assertTrue(interfaces.getBriefDescription(), interfaces.getBriefDescription().contains("Serializable"));
        assertTrue(bounded.getErasedDescription(), bounded.getErasedDescription().contains("Serializable"));
        assertTrue(bounded.isCompoundType());
        assertTrue(bounded.isSynthetic());
        assertNull(bounded.getDeclaringType());
        assertSame(Number.class, bounded.getErasedClass());
        assertEquals(2, bounded.getInterfaces().size());
        assertSame(Types.Number, bounded.getExtendsBound());
    }
}
