package com.strobel.reflection.emit;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class StringSwitchTests {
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
