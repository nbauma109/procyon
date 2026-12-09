package com.strobel.reflection.emit;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/** Methods written through the high level operations of the generator have to behave like their Java equivalents. */
public class GeneratedProgramTests {
    private static final AtomicInteger COUNTER = new AtomicInteger();

    private interface Body {
        void emit(CodeGenerator code) throws Exception;
    }

    @Test
    public void switchesOnIntegers() throws Exception {
        final int[][] keySets = {
            {},
            { 5 },
            { 1, 2, 3, 4 },
            { -3, -1, 0, 2 },
            { 10, 1000, 100000 },
            { Integer.MIN_VALUE, 0, Integer.MAX_VALUE },
            { Integer.MIN_VALUE, Integer.MAX_VALUE },
            { Integer.MAX_VALUE - 2, Integer.MAX_VALUE }
        };
        final SwitchOptions[] options = { null, SwitchOptions.Default, SwitchOptions.PreferTable, SwitchOptions.PreferLookup };

        for (final int[] keys : keySets) {
            for (final SwitchOptions option : options) {
                final Method method = define(PrimitiveTypes.Integer, Type.list(PrimitiveTypes.Integer), code -> {
                    code.emitLoadArgument(0);

                    final SwitchCallback callback = new SwitchCallback() {
                        @Override
                        public void emitCase(final int key, final Label breakTarget) {
                            code.emitInteger(key / 2 + 7);
                            code.emitReturn(PrimitiveTypes.Integer);
                        }

                        @Override
                        public void emitDefault(final Label breakTarget) {
                            code.emitInteger(-1);
                            code.emitReturn(PrimitiveTypes.Integer);
                        }
                    };

                    if (option == null) {
                        code.emitSwitch(keys, callback);
                    }
                    else {
                        code.emitSwitch(keys, callback, option);
                    }

                    code.emitInteger(-2);
                    code.emitReturn(PrimitiveTypes.Integer);
                });

                final String description = Arrays.toString(keys) + ' ' + option;

                for (final int key : keys) {
                    assertEquals(description + " at " + key, key / 2 + 7, method.invoke(null, key));
                }

                for (final int other : new int[] { -2, 1, 6, 11, 999, Integer.MIN_VALUE + 1 }) {
                    if (Arrays.binarySearch(keys, other) < 0) {
                        assertEquals(description + " at " + other, -1, method.invoke(null, other));
                    }
                }
            }
        }
    }

    @Test
    public void aLargeDenseSwitchKeepsItsCompactTable() throws Exception {
        // Dense keys beyond the size limit of a table: a lookup switch would need twice the space.
        final int[] keys = new int[0x2001];

        for (int i = 0; i < keys.length; i++) {
            keys[i] = i;
        }

        final Method method = define(PrimitiveTypes.Integer, Type.list(PrimitiveTypes.Integer), code -> {
            code.emitLoadArgument(0);
            code.emitSwitch(keys, new SwitchCallback() {
                @Override
                public void emitCase(final int key, final Label breakTarget) {
                    code.emitInteger(1);
                    code.emitReturn(PrimitiveTypes.Integer);
                }

                @Override
                public void emitDefault(final Label breakTarget) {
                    code.emitInteger(-1);
                    code.emitReturn(PrimitiveTypes.Integer);
                }
            }, SwitchOptions.PreferTable);
            code.emitInteger(-2);
            code.emitReturn(PrimitiveTypes.Integer);
        });

        assertEquals(1, method.invoke(null, 0));
        assertEquals(1, method.invoke(null, 0x2000));
        assertEquals(-1, method.invoke(null, 0x2001));
        assertEquals(-1, method.invoke(null, -1));
    }

    @Test
    public void aDenseSwitchGivenItsKeysInReverseKeepsItsCompactTable() throws Exception {
        final int[] keys = new int[0x2001];

        for (int i = 0; i < keys.length; i++) {
            keys[i] = keys.length - 1 - i;
        }

        // The default choice of a table must not depend on the order of the keys.
        final Method method = define(PrimitiveTypes.Integer, Type.list(PrimitiveTypes.Integer), code -> {
            code.emitLoadArgument(0);
            code.emitSwitch(keys, new SwitchCallback() {
                @Override
                public void emitCase(final int key, final Label breakTarget) {
                    code.emitInteger(1);
                    code.emitReturn(PrimitiveTypes.Integer);
                }

                @Override
                public void emitDefault(final Label breakTarget) {
                    code.emitInteger(-1);
                    code.emitReturn(PrimitiveTypes.Integer);
                }
            });
            code.emitInteger(-2);
            code.emitReturn(PrimitiveTypes.Integer);
        });

        assertEquals(1, method.invoke(null, 0));
        assertEquals(1, method.invoke(null, 0x2000));
        assertEquals(-1, method.invoke(null, 0x2001));
    }

    @Test
    public void aSwitchGivenAKeyTwiceHasOneCaseForIt() throws Exception {
        final int[] keys = {5, 0, 0, 8999};
        final Method method = define(PrimitiveTypes.Integer, Type.list(PrimitiveTypes.Integer), code -> {
            code.emitLoadArgument(0);
            code.emitSwitch(keys, new SwitchCallback() {
                @Override
                public void emitCase(final int key, final Label breakTarget) {
                    code.emitInteger(key);
                    code.emitReturn(PrimitiveTypes.Integer);
                }

                @Override
                public void emitDefault(final Label breakTarget) {
                    code.emitInteger(-1);
                    code.emitReturn(PrimitiveTypes.Integer);
                }
            }, SwitchOptions.PreferTable);
            code.emitInteger(-2);
            code.emitReturn(PrimitiveTypes.Integer);
        });

        assertEquals(0, method.invoke(null, 0));
        assertEquals(5, method.invoke(null, 5));
        assertEquals(8999, method.invoke(null, 8999));
        assertEquals(-1, method.invoke(null, 3));
    }

    @Test
    public void switchesOnEnumsAndLeavesThroughTheBreakLabel() throws Exception {
        final TimeUnit[] keys = { TimeUnit.MICROSECONDS, TimeUnit.SECONDS, TimeUnit.DAYS };
        final Method method = define(PrimitiveTypes.Integer, Type.list(PrimitiveTypes.Integer), code -> {
            final LocalBuilder result = code.declareLocal(PrimitiveTypes.Integer);

            code.emitLoadArgument(0);
            code.emitSwitch(keys, new EnumSwitchCallback<TimeUnit>() {
                @Override
                public void emitCase(final TimeUnit key, final Label breakTarget) {
                    code.emitInteger(key.name().length());
                    code.emitStore(result);
                    code.emitGoto(breakTarget);
                }

                @Override
                public void emitDefault(final Label breakTarget) {
                    code.emitInteger(0);
                    code.emitStore(result);
                }
            });
            code.emitLoad(result);
            code.emitReturn(PrimitiveTypes.Integer);
        });

        for (final TimeUnit unit : TimeUnit.values()) {
            final int expected = Arrays.asList(keys).contains(unit) ? unit.name().length() : 0;

            assertEquals(unit.name(), expected, method.invoke(null, unit.ordinal()));
        }
    }

    @Test
    public void switchesOnStrings() throws Exception {
        // "Aa" and "BB" share a hash code.
        final String[] keys = { "", "Aa", "BB", "a", "ab", "abc", "b", "longer key", "other key!" };

        for (final SwitchOptions option : new SwitchOptions[] {
            SwitchOptions.Default, SwitchOptions.PreferTrie, SwitchOptions.PreferTable, SwitchOptions.PreferLookup }) {

            final Method method = define(Types.String, Type.list(Types.String), code -> {
                code.emitLoadArgument(0);
                code.emitSwitch(keys, new StringSwitchCallback() {
                    @Override
                    public void emitCase(final String key, final Label breakTarget) {
                        code.emitString("found " + key);
                        code.emitReturn(Types.String);
                    }

                    @Override
                    public void emitDefault(final Label breakTarget) {
                        code.emitString("missing");
                        code.emitReturn(Types.String);
                    }
                }, option);
                code.emitNull();
                code.emitReturn(Types.String);
            });

            for (final String key : keys) {
                assertEquals(option.toString(), "found " + key, method.invoke(null, key));
            }

            for (final String other : new String[] { "A", "Ab", "abd", "c", "longer kez", "a much longer key" }) {
                assertEquals(option + " " + other, "missing", method.invoke(null, other));
            }
        }
    }

    @Test
    public void incrementsLocalsByAnyAmount() throws Exception {
        final int[] deltas = { 1, -1, 127, 128, -128, -129, 32767, 32768, -32768, -32769, 100000, Integer.MIN_VALUE };

        for (final int count : new int[] { 1, 300 }) {
            for (final int delta : deltas) {
                final Method method = define(PrimitiveTypes.Integer, Type.list(PrimitiveTypes.Integer), code -> {
                    LocalBuilder local = null;

                    for (int i = 0; i < count; i++) {
                        local = code.declareLocal(PrimitiveTypes.Integer);
                    }

                    code.emitLoadArgument(0);
                    code.emitStore(local);
                    code.increment(local, delta);
                    code.emitLoad(local);
                    code.emitReturn(PrimitiveTypes.Integer);
                });

                assertEquals(count + " locals, " + delta, 5 + delta, method.invoke(null, 5));
            }
        }
    }

    @Test
    public void keepsValuesInLocalsBeyondTheShortForms() throws Exception {
        final Type<?>[] types = {
            PrimitiveTypes.Integer, PrimitiveTypes.Long, PrimitiveTypes.Float, PrimitiveTypes.Double, Types.String
        };
        final Object[] values = { 1000000, 5000000000L, 1.5f, 2.25d, "text" };

        for (int type = 0; type < types.length; type++) {
            final Type<?> localType = types[type];
            final Object value = values[type];
            final Method method = define(localType, TypeList.empty(), code -> {
                final List<LocalBuilder> locals = new ArrayList<>();

                for (int i = 0; i < 270; i++) {
                    locals.add(code.declareLocal(localType));
                }

                code.emitConstant(value);
                code.emitStore(locals.get(0));

                for (final int i : new int[] { 1, 2, 3, 4, 130, 269 }) {
                    code.emitLoad(locals.get(i == 1 ? 0 : i == 2 ? 1 : i == 3 ? 2 : i == 4 ? 3 : i == 130 ? 4 : 130));
                    code.emitStore(locals.get(i));
                }

                code.emitLoad(locals.get(269));
                code.emitReturn(localType);
            });

            assertEquals(value, method.invoke(null));
        }
    }

    @Test
    public void catchesExceptionsByTheirType() throws Exception {
        final Method method = define(Types.String, Type.list(Types.String), code -> {
            final LocalBuilder result = code.declareLocal(Types.String);

            code.beginExceptionBlock();
            code.beginExceptionBlock();
            code.emitLoadArgument(0);
            code.call(Type.of(Integer.class).getMethod("parseInt", Types.String));
            code.pop(PrimitiveTypes.Integer);
            code.emitString("number");
            code.emitStore(result);
            code.beginCatchBlock(Type.of(NumberFormatException.class));
            code.pop();
            code.emitLoadArgument(0);
            code.call(Types.String.getMethod("length"));
            code.pop(PrimitiveTypes.Integer);
            code.emitString("word");
            code.emitStore(result);
            code.endExceptionBlock();
            code.beginCatchBlock(Type.of(NullPointerException.class));
            code.pop();
            code.emitString("nothing");
            code.emitStore(result);
            code.endExceptionBlock();
            code.emitLoad(result);
            code.emitReturn(Types.String);
        });

        assertEquals("number", method.invoke(null, "12"));
        assertEquals("word", method.invoke(null, "twelve"));
        assertEquals("nothing", method.invoke(null, new Object[] { null }));
    }

    @Test
    public void jumpsBetweenManyLabels() throws Exception {
        final Method method = define(PrimitiveTypes.Integer, TypeList.empty(), code -> {
            final LocalBuilder total = code.declareLocal(PrimitiveTypes.Integer);
            final Label[] labels = new Label[200];

            for (int i = 0; i < labels.length; i++) {
                labels[i] = code.defineLabel();
            }

            code.emitInteger(0);
            code.emitStore(total);

            for (int i = 0; i < labels.length; i++) {
                code.emitGoto(labels[i]);
                code.markLabel(labels[i]);
                code.increment(total, i);
            }

            code.emitLoad(total);
            code.emitReturn(PrimitiveTypes.Integer);
        });

        assertEquals(19900, method.invoke(null));
    }

    @Test
    public void duplicatesAndDiscardsStackValues() throws Exception {
        final Method method = define(PrimitiveTypes.Long, Type.list(PrimitiveTypes.Long), code -> {
            code.emitLoadArgument(0);
            code.dup(PrimitiveTypes.Long);
            code.emit(OpCode.LADD);
            code.emitInteger(1);
            code.dup(PrimitiveTypes.Integer);
            code.pop(PrimitiveTypes.Integer);
            code.pop(PrimitiveTypes.Integer);
            code.dup2();
            code.pop2();
            code.dup(PrimitiveTypes.Void);
            code.pop(PrimitiveTypes.Void);
            code.emitReturn(PrimitiveTypes.Long);
        });

        assertEquals(42L, method.invoke(null, 21L));
    }

    @Test
    public void loadsConstantsOfEveryKind() throws Exception {
        final Object[] constants = {
            true, (byte) -3, 'x', (short) 300, 40000, -1, 6, 1L << 40, 0L, 1L, 2.5f, 2f, 3.5d, 1d, "text", null
        };
        final Type<?>[] types = {
            PrimitiveTypes.Boolean, PrimitiveTypes.Byte, PrimitiveTypes.Character, PrimitiveTypes.Short,
            PrimitiveTypes.Integer, PrimitiveTypes.Integer, PrimitiveTypes.Integer, PrimitiveTypes.Long,
            PrimitiveTypes.Long, PrimitiveTypes.Long, PrimitiveTypes.Float, PrimitiveTypes.Float,
            PrimitiveTypes.Double, PrimitiveTypes.Double, Types.String, Types.String
        };

        for (int i = 0; i < constants.length; i++) {
            final Object constant = constants[i];
            final Type<?> type = types[i];
            final Method method = define(type, TypeList.empty(), code -> {
                code.emitConstant(constant, type);
                code.emitReturn(type);
            });

            assertTrue(String.valueOf(constant), CodeGenerator.canEmitConstant(constant, type));
            assertEquals(constant, method.invoke(null));
        }

        final Method classConstant = define(Types.Object, TypeList.empty(), code -> {
            code.emitConstant(Types.String);
            code.emitReturn(Types.Object);
        });

        assertEquals(String.class, classConstant.invoke(null));
    }

    private static Method define(final Type<?> returnType, final TypeList parameters, final Body body) throws Exception {
        final TypeBuilder<?> builder = new TypeBuilder<>(
            "com.strobel.reflection.emit.Program" + COUNTER.incrementAndGet(),
            Modifier.PUBLIC | Modifier.FINAL,
            Types.Object,
            TypeList.empty(),
            MethodHandles.lookup()
        );
        final MethodBuilder method = builder.defineMethod(
            "run", Modifier.PUBLIC | Modifier.STATIC, returnType, parameters);

        body.emit(method.getCodeGenerator());

        final Class<?> generated = builder.createType().getErasedClass();

        for (final Method candidate : generated.getDeclaredMethods()) {
            if ("run".equals(candidate.getName())) {
                return candidate;
            }
        }

        throw new InvocationTargetException(null, "The method was not generated.");
    }
}
