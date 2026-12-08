package com.strobel.assembler.metadata;

import org.junit.Test;

import java.lang.reflect.Proxy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class ParameterDefinitionCollectionTests {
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
