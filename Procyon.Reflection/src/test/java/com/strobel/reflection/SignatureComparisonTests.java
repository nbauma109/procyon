package com.strobel.reflection;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class SignatureComparisonTests {
    public static class Base {
        public String accept(final String value) {
            return value;
        }
    }

    public static class Derived extends Base {
        @Override
        public String accept(final String value) {
            return value.trim();
        }

        public String accept(final Integer value) {
            return String.valueOf(value);
        }
    }

    private static MethodBase accept(final Type<?> owner, final Type<?> parameter) {
        return owner.getMethod("accept", BindingFlags.PublicInstanceDeclared, parameter);
    }

    @Test
    public void comparesSignaturesByReturnAndParameterTypes() {
        final SignatureType signature = new SignatureType(Types.String, Type.list(Types.Integer));
        final SignatureType same = new SignatureType(Types.String, Type.list(Types.Integer));

        assertTrue(signature.isEquivalentTo(signature));
        assertEquals(signature, same);
        assertEquals(signature.hashCode(), same.hashCode());
        assertFalse(signature.isEquivalentTo(null));
        assertNotEquals(signature, new SignatureType(Types.Object, Type.list(Types.Integer)));
        assertNotEquals(signature, new SignatureType(Types.String, TypeList.empty()));
        assertNotEquals(signature, new SignatureType(Types.String, Type.list(Types.Long)));
        assertSame(Types.String, signature.getReturnType());
        assertEquals(1, signature.getParameterTypes().size());
        assertSame(signature, signature.getErasedSignature());
        assertFalse(signature.containsGenericParameters());
    }

    @Test
    public void erasesGenericSignatures() {
        final Type<?> variable = Type.of(List.class).getGenericTypeParameters().get(0);
        final SignatureType signature = new SignatureType(variable, Type.list(variable));

        assertTrue(signature.containsGenericParameters());
        assertTrue(signature.containsGenericParameter(variable));
        assertEquals(new SignatureType(Types.Object, Type.list(Types.Object)), signature.getErasedSignature());
    }

    @Test
    public void picksTheMethodDeclaredDeepestInTheHierarchy() {
        final MethodBase inherited = accept(Type.of(Base.class), Types.String);
        final MethodBase overriding = accept(Type.of(Derived.class), Types.String);
        final MethodBase overload = accept(Type.of(Derived.class), Types.Integer);

        assertTrue(Binder.compareMethodSignatureAndName(inherited, overriding));
        assertFalse(Binder.compareMethodSignatureAndName(overriding, overload));
        assertEquals(1, Binder.getHierarchyDepth(Types.Object));
        assertEquals(3, Binder.getHierarchyDepth(Type.of(Derived.class)));
        assertSame(overriding, Binder.findMostDerivedNewSlotMethod(new MethodBase[] { inherited, overriding }, 2));

        final MethodBase[] sameDepth = { overriding, overload };

        assertThrows(RuntimeException.class, () -> Binder.findMostDerivedNewSlotMethod(sameDepth, 2));
    }
}
