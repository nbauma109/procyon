package com.strobel.reflection;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * Constructors declaring their own type variables, which the model replaces with their erasure.
 */
public class GenericConstructorTests {
    public static final class Fixture {
        private final Object[] _arguments;

        public <T> Fixture(final List<T> items) {
            _arguments = new Object[] { items };
        }

        public <N extends Number> Fixture(final N number, final N[] numbers) {
            _arguments = new Object[] { number, numbers };
        }

        public <C extends Comparable<C>> Fixture(final C first, final List<? extends C> rest, final int count) {
            _arguments = new Object[] { first, rest, count };
        }

        public int size() {
            return _arguments.length;
        }
    }

    @Test
    public void resolvesTheMembersOfAClassWithGenericConstructors() {
        final Type<Fixture> type = Type.of(Fixture.class);

        assertEquals(1, type.getMethods(BindingFlags.PublicInstanceDeclared).size());

        final ConstructorList constructors = type.getConstructors();

        assertEquals(3, constructors.size());

        for (final ConstructorInfo constructor : constructors) {
            final Class<?>[] expected = constructor.getRawConstructor().getParameterTypes();
            final ParameterList parameters = constructor.getParameters();

            assertEquals(expected.length, parameters.size());

            for (int i = 0; i < expected.length; i++) {
                assertEquals(expected[i], parameters.get(i).getParameterType().getErasedClass());
            }
        }
    }
}
