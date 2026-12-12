package com.strobel.reflection.emit;

import com.strobel.reflection.BindingFlags;
import com.strobel.reflection.CallingConvention;
import com.strobel.reflection.MemberType;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.Types;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.EnumSet;
import java.util.concurrent.atomic.AtomicInteger;
import javax.lang.model.type.TypeKind;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class BuilderCases {
    private BuilderCases() {}

    /** Instantiating generic types which are still being built. */
    public static class BuilderInstantiationTests {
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

    /** What can be asked of a type, a method or a type variable while it is being built. */
    public static class BuilderStructureTests {
        private static final AtomicInteger COUNTER = new AtomicInteger();

        @Test
        public void describesTheTypeVariablesOfATypeUnderConstruction() {
            final TypeBuilder<?> builder = builder(Types.Object);
            final GenericParameterBuilder<?>[] variables = builder.defineGenericParameters("T", "U");
            final GenericParameterBuilder<?> t = variables[0];
            final GenericParameterBuilder<?> u = variables[1];

            t.setBaseTypeConstraint(Types.Number);
            u.setInterfaceConstraints(Type.list(Type.of(Comparable.class)));

            assertTrue(t.isGenericParameter());
            assertEquals(0, t.getGenericParameterPosition());
            assertEquals(1, u.getGenericParameterPosition());
            assertEquals(TypeKind.TYPEVAR, t.getKind());
            assertSame(builder, t.getDeclaringType());
            assertEquals("T", t.getShortName());
            assertEquals("T", t.getFullName().replaceAll(" .*", ""));
            assertSame(Types.Number, t.getBaseType());
            assertEquals(1, u.getInterfaces().size());
            assertFalse(t.isPrimitive());
            assertFalse(t.isCompoundType());
            assertFalse(t.isInstance("text"));
            assertTrue(t.appendBriefDescription(new StringBuilder()).toString().startsWith("T"));
            assertTrue(t.appendDescription(new StringBuilder()).toString().startsWith("T"));
            assertTrue(t.appendSimpleDescription(new StringBuilder()).toString().startsWith("T"));
            assertNotNull(t.appendSignature(new StringBuilder()).toString());
            assertNotNull(t.appendErasedSignature(new StringBuilder()).toString());
            assertNotNull(t.appendErasedDescription(new StringBuilder()).toString());
            assertNotNull(t.getInternalName());
            assertEquals(t.hashCode(), t.hashCode());
            assertTrue(t.isEquivalentTo(t));
            assertFalse(t.isEquivalentTo(u));
            assertTrue(builder.isGenericTypeDefinition());
        }

        @Test
        public void describesAMethodBeforeAndAfterItsTypeIsCreated() throws Exception {
            final TypeBuilder<?> builder = builder(Types.Object);
            final MethodBuilder method = builder.defineMethod(
                "twice", Modifier.PUBLIC | Modifier.STATIC, PrimitiveTypes.Integer, Type.list(PrimitiveTypes.Integer));
            final CodeGenerator code = method.getCodeGenerator(64);

            assertSame(builder, method.getReflectedType());
            assertSame(builder, method.getDeclaringType());
            assertEquals("twice", method.getName());
            assertSame(PrimitiveTypes.Integer, method.getReturnType());
            assertEquals(1, method.getParameterTypes().size());
            assertEquals(1, method.getSignatureType().getParameterTypes().size());
            assertFalse(method.isTypeCreated());
            assertFalse(method.isGenericMethod());
            assertFalse(method.isFinished());
            assertSame(code, method.getCodeGenerator());

            code.emitLoadArgument(0);
            code.emitInteger(2);
            code.emit(OpCode.IMUL);
            code.emitReturn(PrimitiveTypes.Integer);

            final Type<?> created = builder.createType();
            final Method raw = created.getErasedClass().getMethod("twice", int.class);

            assertTrue(method.isTypeCreated());
            assertEquals(raw, method.getRawMethod());
            assertEquals(14, raw.invoke(null, 7));
            assertEquals(14, method.getReturnType() == PrimitiveTypes.Integer ? raw.invoke(null, 7) : null);
        }

        @Test
        public void describesAnAnnotationTypeAndItsDefaultValue() throws Exception {
            final TypeBuilder<?> builder = new TypeBuilder<>(
                "com.strobel.reflection.emit.Defaults" + COUNTER.incrementAndGet(),
                Modifier.PUBLIC | Modifier.INTERFACE | Modifier.ABSTRACT | 0x2000,
                null,
                Type.list(Types.Annotation),
                MethodHandles.lookup()
            );
            final MethodBuilder value = builder.defineMethod(
                "value", Modifier.PUBLIC | Modifier.ABSTRACT, PrimitiveTypes.Integer, TypeList.empty());

            value.setDefaultValue(5);

            assertEquals(5, value.getDefaultValue());
            assertEquals(5, ((Number) value.getDefaultValue()).intValue());

            final Class<?> generated = builder.createType().getErasedClass();

            assertTrue(generated.isAnnotation());
            assertEquals(5, generated.getMethod("value").getDefaultValue());
        }

        @Test
        public void rejectsADefaultValueForAnOrdinaryMethod() {
            final TypeBuilder<?> builder = builder(Types.Object);
            final MethodBuilder method = builder.defineMethod(
                "plain", Modifier.PUBLIC, PrimitiveTypes.Integer, TypeList.empty());

            assertThrows(IllegalStateException.class, () -> method.setDefaultValue(5));
        }

        private static TypeBuilder<?> builder(final Type<?> baseType) {
            return new TypeBuilder<>(
                "com.strobel.reflection.emit.Structure" + COUNTER.incrementAndGet(),
                Modifier.PUBLIC,
                baseType,
                TypeList.empty(),
                MethodHandles.lookup()
            );
        }
    }

    /** A type variable of a type being built answers questions about its bounds, but has no members of its own. */
    public static class GenericParameterBuilderTests {
        private static final AtomicInteger COUNTER = new AtomicInteger();

        private static GenericParameterBuilder<?> variable(final Type<?> bound) {
            final TypeBuilder<?> owner = new TypeBuilder<>(
                "com.strobel.reflection.emit.Variable" + COUNTER.incrementAndGet(),
                Modifier.PUBLIC,
                Types.Object,
                TypeList.empty(),
                MethodHandles.lookup()
            );
            final GenericParameterBuilder<?> variable = owner.defineGenericParameters("T")[0];

            variable.setBaseTypeConstraint(bound);

            return variable;
        }

        @Test
        public void aTypeVariableHasNoMembers() {
            final GenericParameterBuilder<?> variable = variable(Types.Number);
            final java.util.Set<BindingFlags> flags = BindingFlags.PublicAll;
            final java.util.Set<MemberType> memberTypes = EnumSet.of(MemberType.Method);

            assertThrows(UnsupportedOperationException.class, () -> variable.getConstructors(flags));
            assertThrows(UnsupportedOperationException.class,
                         () -> variable.getConstructor(flags, CallingConvention.Standard));
            assertThrows(UnsupportedOperationException.class, () -> variable.getFields(flags));
            assertThrows(UnsupportedOperationException.class, () -> variable.getField("value", flags));
            assertThrows(UnsupportedOperationException.class, () -> variable.getMembers(flags, memberTypes));
            assertThrows(UnsupportedOperationException.class, () -> variable.getMember("value", flags, memberTypes));
            assertThrows(UnsupportedOperationException.class,
                         () -> variable.getMethod("toString", flags, CallingConvention.Standard));
            assertThrows(UnsupportedOperationException.class,
                         () -> variable.getMethods(flags, CallingConvention.Standard));
            assertThrows(UnsupportedOperationException.class, () -> variable.getNestedType("Inner", flags));
            assertThrows(UnsupportedOperationException.class, () -> variable.getNestedTypes(flags));
            assertThrows(UnsupportedOperationException.class, variable::getPackage);
        }

        @Test
        public void aTypeVariableSpeaksForItsBounds() {
            final GenericParameterBuilder<?> variable = variable(Types.Number);

            assertTrue(variable.isGenericParameter());
            assertFalse(variable.isGenericType());
            assertFalse(variable.isGenericTypeDefinition());
            assertFalse(variable.isCompoundType());
            assertEquals(0, variable.getGenericParameterPosition());
            assertSame(Types.Number, variable.getBaseType());
            assertTrue(variable.isSubTypeOf(Types.Number));
            assertTrue(variable.isSubTypeOf(Types.Object));
            assertFalse(variable.isSubTypeOf(Types.String));
            assertFalse(variable.implementsInterface(Type.of(Comparable.class)));
            assertTrue(variable.isAssignableFrom(variable));
            assertTrue(variable.isEquivalentTo(variable));
            assertFalse(variable.isEquivalentTo(Types.Number));
            assertEquals(variable.getFullName(), variable.getFullName());
            assertEquals("T", variable.getName());
            assertTrue(variable.appendGenericSignature(new StringBuilder()).toString().startsWith("T"));
            assertTrue(variable.getTypeArguments().isEmpty());
        }
    }
}
