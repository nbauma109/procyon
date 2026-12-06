package com.strobel.reflection;

import org.junit.Test;

import java.util.stream.Collectors;

import static org.junit.Assert.*;

/**
 * The body of a lambda becomes a method of the enclosing class, whose signature may mention a local
 * class.  Resolving the members of such a class must not start over.
 */
public class LocalClassSignatureTests {
    @Test
    public void membersOfTheCollectorsCanBeListed() {
        assertTrue(Type.of(Collectors.class).getMethods(BindingFlags.PublicAllDeclared).size() > 30);
    }

    @Test
    public void localClassesOfLambdaSignaturesKnowTheirDeclaringMethod() {
        int found = 0;

        for (final MethodInfo method : Type.of(Holder.class).getMethods(BindingFlags.AllDeclared)) {
            for (final ParameterInfo parameter : method.getParameters()) {
                final Type<?> type = parameter.getParameterType();

                if (type.getErasedClass().isLocalClass()) {
                    assertNotNull(type.getDeclaringMethod());
                    assertEquals("counted", type.getDeclaringMethod().getName());
                    found++;
                }
            }
        }

        assertTrue(found > 0);
    }

    public static final class Holder {
        static int counted() {
            class Box {
                int value = 3;
            }

            final java.util.function.ToIntFunction<Box> read = box -> box.value;

            return read.applyAsInt(new Box());
        }
    }
}
