package com.strobel.reflection.emit;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.Types;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import org.junit.Ignore;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class EmitterValueCases {
    private EmitterValueCases() {}

    public static class BoxingConversionTests {
        private static final Type<?>[] PRIMITIVES = {
            PrimitiveTypes.Boolean, PrimitiveTypes.Byte, PrimitiveTypes.Short,
            PrimitiveTypes.Character, PrimitiveTypes.Integer, PrimitiveTypes.Long,
            PrimitiveTypes.Float, PrimitiveTypes.Double
        };

        private static final Type<?>[] WRAPPERS = {
            Types.Boolean, Types.Byte, Types.Short, Types.Character, Types.Integer,
            Types.Long, Types.Float, Types.Double
        };

        private static final Object[] VALUES = {
            true, (byte) -7, (short) 258, 'A', -257, 65539L, -13.75f, 258.75d
        };

        @Test
        public void boxesAndUnboxesEveryPrimitiveType() throws Exception {
            final TypeBuilder<?> builder = createBuilder("BoxingMatrix");
            for (int index = 0; index < PRIMITIVES.length; index++) {
                defineConversion(builder, "box" + index, PRIMITIVES[index], WRAPPERS[index]);
                defineConversion(builder, "unbox" + index, WRAPPERS[index], PRIMITIVES[index]);
                defineConversion(builder, "object" + index, PRIMITIVES[index], Types.Object);
                defineConversion(builder, "primitive" + index, Types.Object, PRIMITIVES[index]);
            }
            final Class<?> generated = builder.createType().getErasedClass();
            for (int index = 0; index < PRIMITIVES.length; index++) {
                assertConversion(generated, "box" + index, PRIMITIVES[index], VALUES[index], VALUES[index]);
                assertConversion(generated, "unbox" + index, WRAPPERS[index], VALUES[index], VALUES[index]);
                assertConversion(generated, "object" + index, PRIMITIVES[index], VALUES[index], VALUES[index]);
                assertConversion(generated, "primitive" + index, Types.Object, VALUES[index], VALUES[index]);
            }
        }

        @Test
        public void convertsBoxedNumericValuesAndPreservesNull() throws Exception {
            final TypeBuilder<?> builder = createBuilder("BoxedNumericMatrix");
            defineConversion(builder, "integerToLong", Types.Integer, Types.Long);
            defineConversion(builder, "longToByte", Types.Long, Types.Byte);
            defineConversion(builder, "characterToDouble", Types.Character, Types.Double);
            defineConversion(builder, "doubleToInteger", Types.Double, Types.Integer);
            final Class<?> generated = builder.createType().getErasedClass();
            assertConversion(generated, "integerToLong", Types.Integer, -257, -257L);
            assertConversion(generated, "longToByte", Types.Long, 258L, (byte) 2);
            assertConversion(generated, "characterToDouble", Types.Character, 'A', 65.0d);
            assertConversion(generated, "doubleToInteger", Types.Double, -13.75d, -13);
            final Method conversion = generated.getMethod("integerToLong", Integer.class);
            assertNull(conversion.invoke(null, new Object[]{null}));
        }

        @Test
        public void convertsBetweenPrimitiveAndBoxedNumericTypes() throws Exception {
            final TypeBuilder<?> builder = createBuilder("MixedNumericMatrix");
            defineConversion(builder, "integerToLong", PrimitiveTypes.Integer, Types.Long);
            defineConversion(builder, "doubleToByte", PrimitiveTypes.Double, Types.Byte);
            defineConversion(builder, "characterToDouble", Types.Character, PrimitiveTypes.Double);
            defineConversion(builder, "longToInteger", Types.Long, PrimitiveTypes.Integer);
            final Class<?> generated = builder.createType().getErasedClass();
            assertConversion(generated, "integerToLong", PrimitiveTypes.Integer, 257, 257L);
            assertConversion(generated, "doubleToByte", PrimitiveTypes.Double, 258.75d, (byte) 2);
            assertConversion(generated, "characterToDouble", Types.Character, 'A', 65.0d);
            assertConversion(generated, "longToInteger", Types.Long, 65539L, 65539);
        }

        private static TypeBuilder<?> createBuilder(final String name) {
            return new TypeBuilder<>(name, Modifier.PUBLIC | Modifier.FINAL, Types.Object,
                TypeList.empty(), MethodHandles.lookup());
        }

        private static void defineConversion(final TypeBuilder<?> builder, final String name,
                                             final Type<?> source, final Type<?> target) {
            final CodeGenerator code = builder.defineMethod(name, Modifier.PUBLIC | Modifier.STATIC,
                target, Type.list(source)).getCodeGenerator();
            code.emitLoadArgument(0);
            code.emitConversion(source, target);
            code.emitReturn(target);
        }

        private static void assertConversion(final Class<?> generated, final String name,
                                             final Type<?> source, final Object value,
                                             final Object expected) throws Exception {
            assertEquals(name, expected, generated.getMethod(name, source.getErasedClass()).invoke(null, value));
        }
    }

    /** A negative zero is a constant of its own: the instructions pushing zero only push the positive one. */
    public static class SignedZeroTests {
        @Test
        public void negativeZeroKeepsItsSign() throws ReflectiveOperationException {
            final TypeBuilder<?> builder = new TypeBuilder<>(
                "SignedZeros", Modifier.PUBLIC | Modifier.FINAL, Types.Object, TypeList.empty(), MethodHandles.lookup()
            );

            final CodeGenerator negativeDouble = constant(builder, "negativeDouble", PrimitiveTypes.Double);

            negativeDouble.emitDouble(-0.0d);
            negativeDouble.emitReturn(PrimitiveTypes.Double);

            final CodeGenerator positiveDouble = constant(builder, "positiveDouble", PrimitiveTypes.Double);

            positiveDouble.emitDouble(0.0d);
            positiveDouble.emitReturn(PrimitiveTypes.Double);

            final CodeGenerator negativeFloat = constant(builder, "negativeFloat", PrimitiveTypes.Float);

            negativeFloat.emitFloat(-0.0f);
            negativeFloat.emitReturn(PrimitiveTypes.Float);

            final CodeGenerator positiveFloat = constant(builder, "positiveFloat", PrimitiveTypes.Float);

            positiveFloat.emitFloat(0.0f);
            positiveFloat.emitReturn(PrimitiveTypes.Float);

            final Class<?> generated = builder.createType().getErasedClass();

            assertEquals(Double.doubleToLongBits(-0.0d), bits(generated, "negativeDouble"));
            assertEquals(Double.doubleToLongBits(0.0d), bits(generated, "positiveDouble"));
            assertEquals(Float.floatToIntBits(-0.0f), bits(generated, "negativeFloat"));
            assertEquals(Float.floatToIntBits(0.0f), bits(generated, "positiveFloat"));
        }

        private static CodeGenerator constant(final TypeBuilder<?> builder, final String name, final Type<?> type) {
            return builder.defineMethod(name, Modifier.PUBLIC | Modifier.STATIC, type, TypeList.empty())
                          .getCodeGenerator();
        }

        private static long bits(final Class<?> type, final String method) throws ReflectiveOperationException {
            final Object value = type.getMethod(method).invoke(null);

            return value instanceof Float ? Float.floatToIntBits((Float) value) : Double.doubleToLongBits((Double) value);
        }
    }

    public static class StringSwitchTests {
        private static final List<String> KEYS = Arrays.asList("", "a", "ab", "ac", "longer", "FB", "Ea");

        @Test
        public void emitsTrieSwitchWithEmptyAndSharedPrefixCases() throws Exception {
            assertSwitch(SwitchOptions.PreferTrie, "TrieStringSwitch");
        }

        @Test
        public void emitsHashSwitchWithCollidingKeys() throws Exception {
            assertEquals("FB".hashCode(), "Ea".hashCode());
            assertSwitch(SwitchOptions.PreferLookup, "HashStringSwitch");
        }

        private static void assertSwitch(final SwitchOptions option, final String name) throws Exception {
            final TypeBuilder<?> builder = new TypeBuilder<>(name, Modifier.PUBLIC | Modifier.FINAL,
                Types.Object, TypeList.empty(), MethodHandles.lookup());
            final CodeGenerator code = builder.defineMethod("select", Modifier.PUBLIC | Modifier.STATIC,
                PrimitiveTypes.Integer, Type.list(Types.String)).getCodeGenerator();
            code.emitLoadArgument(0);
            code.emitSwitch(KEYS.toArray(new String[0]), new StringCases(code), option);
            code.emitReturn(PrimitiveTypes.Integer);
            final Method method = builder.createType().getErasedClass().getMethod("select", String.class);
            for (final String key : KEYS) {
                assertEquals(key, Integer.valueOf(KEYS.indexOf(key)), method.invoke(null, key));
            }
            for (final String key : Arrays.asList("b", "aa", "ad", "abc", "longer!", "FC", "E")) {
                assertEquals(key, Integer.valueOf(-1), method.invoke(null, key));
            }
        }

        private static final class StringCases implements StringSwitchCallback {
            private final CodeGenerator code;

            private StringCases(final CodeGenerator code) {
                this.code = code;
            }

            @Override
            public void emitCase(final String key, final Label breakTarget) {
                code.emitInteger(KEYS.indexOf(key));
                code.emitGoto(breakTarget);
            }

            @Override
            public void emitDefault(final Label breakTarget) {
                code.emitInteger(-1);
            }
        }
    }

    /** Defects of the bytecode emitter which are not fixed yet. */
    public static class OpenEmitterDefectTests {
        @Test
        @Ignore("Class files are written as version 49, which may not call static methods of interfaces.")
        public void staticMethodsOfInterfacesCanBeCalled() throws ReflectiveOperationException {
            final TypeBuilder<?> builder = new TypeBuilder<>(
                "CallsInterface", Modifier.PUBLIC | Modifier.FINAL, Types.Object, TypeList.empty(), MethodHandles.lookup()
            );
            final Type<?> comparator = Type.of(Comparator.class);
            final CodeGenerator code = builder.defineMethod(
                "order", Modifier.PUBLIC | Modifier.STATIC, comparator, TypeList.empty()
            ).getCodeGenerator();

            code.call(comparator.getMethod("naturalOrder"));
            code.emitReturn(comparator);

            assertNotNull(builder.createType().getErasedClass().getMethod("order").invoke(null));
        }
    }

    public static class GenericTypeEmissionTests {
        @Test
        public void bindsAGeneratedGenericFunctionBeforeAndAfterCreation() {
            final TypeBuilder<Function<String, String>> builder = new TypeBuilder<>(
                "GeneratedGenericIdentity", Modifier.PUBLIC | Modifier.FINAL,
                Types.Object, TypeList.empty(), MethodHandles.lookup()
            );
            final GenericParameterBuilder<?> parameter = builder.defineGenericParameters("T")[0];
            final Type<?> function = Type.of(Function.class);
            builder.setInterfaces(Type.list(function.makeGenericType(parameter, parameter)));

            final MethodBuilder apply = builder.defineMethod("apply", Modifier.PUBLIC, parameter, Type.list(parameter));
            final CodeGenerator code = apply.getCodeGenerator();
            code.emitLoadArgument(0);
            code.emitReturn(parameter);

            final Type<?> stringFunction = builder.makeGenericType(Types.String);
            assertTrue(stringFunction.isGenericType());
            assertSame(builder, stringFunction.getGenericTypeDefinition());
            assertEquals(Type.list(Types.String), stringFunction.getTypeArguments());
            assertSame(Types.Object, stringFunction.getBaseType());
            assertEquals(function.makeGenericType(Types.String, Types.String), stringFunction.getExplicitInterfaces().get(0));
            assertTrue(stringFunction.isEquivalentTo(builder.makeGenericType(Types.String)));
            assertFalse(stringFunction.isEquivalentTo(builder.makeGenericType(Types.Integer)));

            final Type<Function<String, String>> generated = builder.createType();
            final Type<Function<String, String>> bound = generated.makeGenericType(Types.String);
            assertTrue(stringFunction.isEquivalentTo(bound));
            assertEquals(generated.getErasedClass(), stringFunction.getErasedClass());
            final Function<String, String> instance = bound.newInstance();
            assertEquals("identity", bound.getMethod("apply", Types.String).invoke(instance, "identity"));
            assertEquals("interface", instance.apply("interface"));
        }
    }
}
