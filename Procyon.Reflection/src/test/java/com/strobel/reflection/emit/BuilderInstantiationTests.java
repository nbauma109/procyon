package com.strobel.reflection.emit;

import com.strobel.reflection.Type;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Modifier;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Instantiating generic types which are still being built. */
public class BuilderInstantiationTests {
    private static final AtomicInteger COUNTER = new AtomicInteger();

    private static TypeBuilder<?> builder(final Type<?> baseType) {
        return new TypeBuilder<>(
            "com.strobel.reflection.emit.Instantiation" + COUNTER.incrementAndGet(),
            Modifier.PUBLIC,
            baseType,
            TypeList.empty(),
            MethodHandles.lookup()
        );
    }

    private static TypeBuilder<?> interfaceBuilder() {
        return new TypeBuilder<>(
            "com.strobel.reflection.emit.Layer" + COUNTER.incrementAndGet(),
            Modifier.PUBLIC | Modifier.INTERFACE | Modifier.ABSTRACT,
            null,
            TypeList.empty(),
            MethodHandles.lookup()
        );
    }

    @Test
    public void onlyAGenericDefinitionCanBeInstantiated() {
        final TypeBuilder<?> plain = builder(Types.Object);
        final TypeList arguments = Type.list(Types.String);

        assertThrows(RuntimeException.class, () -> TypeBuilderInstantiation.makeGenericType(plain, arguments));
    }

    @Test
    public void anInstantiationDescribesItsDefinition() {
        final TypeBuilder<?> box = builder(Types.Object);

        box.defineGenericParameters("T");

        final Type<?> ofString = box.makeGenericType(Types.String);

        assertTrue(ofString.isGenericType());
        assertSame(box, ofString.getGenericTypeDefinition());
        assertEquals(Types.String, ofString.getTypeArguments().get(0));
        assertEquals(box.getModifiers(), ofString.getModifiers());
        assertThrows(RuntimeException.class, ofString::getErasedClass);
        assertSame(box.getReflectedType(), ofString.getReflectedType());
        assertNull(ofString.getDeclaringMethod());
        assertSame(Types.Object, ofString.getBaseType());
        assertTrue(ofString.getExplicitInterfaces().isEmpty());
        assertTrue(ofString.accept(new com.strobel.reflection.TypeVisitor<Void, Boolean>() {
            @Override
            public Boolean visitClassType(final Type<?> type, final Void parameter) {
                return true;
            }
        }, null));
    }

    @Test
    public void membersOfAnUnfinishedInstantiationAreNotAvailable() {
        final TypeBuilder<?> box = builder(Types.Object);

        box.defineGenericParameters("T");

        final TypeBuilderInstantiation<?> ofString = (TypeBuilderInstantiation<?>) box.makeGenericType(Types.String);

        assertThrows(RuntimeException.class, ofString::getDeclaredFields);
        assertThrows(RuntimeException.class, ofString::getDeclaredMethods);
        assertThrows(RuntimeException.class, ofString::getDeclaredConstructors);
        assertThrows(RuntimeException.class, ofString::getDeclaredTypes);
    }

    @Test
    public void instantiationsAreEquivalentWhenTheirArgumentsAre() {
        final TypeBuilder<?> box = builder(Types.Object);
        final Type<?> variable = box.defineGenericParameters("T")[0];
        final Type<?> ofString = box.makeGenericType(Types.String);

        assertTrue(ofString.isEquivalentTo(ofString));
        assertTrue(ofString.isEquivalentTo(box.makeGenericType(Types.String)));
        assertFalse(ofString.isEquivalentTo(box.makeGenericType(Types.Integer)));
        assertFalse(ofString.isEquivalentTo(null));
        assertTrue(box.makeGenericType(variable).isEquivalentTo(box));
        assertFalse(ofString.isEquivalentTo(box));
        assertFalse(ofString.isEquivalentTo(Types.String));
    }

    @Test(timeout = 20000)
    public void assignabilityVisitsEachSharedAncestorOnce() {
        // Each layer extends both interfaces of the layer before it: 2^31 paths lead to the first one.
        TypeBuilder<?> left = interfaceBuilder();
        TypeBuilder<?> right = interfaceBuilder();

        for (int layer = 0; layer < 31; layer++) {
            final TypeBuilder<?> nextLeft = interfaceBuilder();
            final TypeBuilder<?> nextRight = interfaceBuilder();

            nextLeft.setInterfaces(Type.list(left, right));
            nextRight.setInterfaces(Type.list(left, right));
            left = nextLeft;
            right = nextRight;
        }

        assertTrue(Types.Object.isAssignableFrom(left));
        assertFalse(Types.String.isAssignableFrom(left));
    }

    @Test
    public void aSubclassOfAnInstantiationSubstitutesItsOwnArguments() {
        final TypeBuilder<?> parent = builder(Types.Object);
        final Type<?> parentVariable = parent.defineGenericParameters("T")[0];
        final TypeBuilder<?> child = builder(parent.makeGenericType(parentVariable));
        final Type<?> childVariable = child.defineGenericParameters("U")[0];

        child.setBaseType(parent.makeGenericType(childVariable));

        final Type<?> base = child.makeGenericType(Types.String).getBaseType();

        assertEquals(parent.makeGenericType(Types.String), base);

        final Type<?> nested = parent.makeGenericType(parent.makeGenericType(parentVariable));

        assertEquals(1, nested.getTypeArguments().size());
        assertTrue(nested.getTypeArguments().get(0).isGenericType());
    }
}
