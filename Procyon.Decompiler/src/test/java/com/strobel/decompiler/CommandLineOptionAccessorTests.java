package com.strobel.decompiler;

import com.strobel.assembler.metadata.CompilerTarget;
import org.junit.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/** What a program sets on the options is what the decompiler reads from them afterwards. */
public class CommandLineOptionAccessorTests {
    @Test
    public void everyOptionReadsBackWhatWasSet() throws ReflectiveOperationException {
        final List<String> failures = new ArrayList<>();
        int checked = 0;

        for (final Method setter : CommandLineOptions.class.getDeclaredMethods()) {
            final Class<?>[] parameters = setter.getParameterTypes();

            if (!Modifier.isPublic(setter.getModifiers()) || !setter.getName().startsWith("set") ||
                parameters.length != 1 || parameters[0] == String.class && setter.getName().equals("setCompilerTargetOverride")) {
                continue;
            }

            final Method getter = getterFor(setter);

            if (getter == null) {
                failures.add(setter.getName() + " has no getter");
                continue;
            }

            for (final Object value : valuesOf(parameters[0])) {
                final CommandLineOptions options = new CommandLineOptions();

                setter.invoke(options, value);

                if (!value.equals(getter.invoke(options))) {
                    failures.add(setter.getName() + '(' + value + ')');
                }

                checked++;
            }
        }

        assertTrue(String.valueOf(checked), checked > 40);
        assertTrue(failures.toString(), failures.isEmpty());
    }

    @Test
    public void readsTheCompilerTargetByNameOrValue() {
        final CommandLineOptions options = new CommandLineOptions();

        assertNull(options.getCompilerTargetOverride());

        options.setCompilerTargetOverride("1.8");
        assertSame(CompilerTarget.JDK1_8, options.getCompilerTargetOverride());

        options.setCompilerTargetOverride(CompilerTarget.JDK11);
        assertSame(CompilerTarget.JDK11, options.getCompilerTargetOverride());

        options.setCompilerTargetOverride("not a target");
        assertNull(options.getCompilerTargetOverride());

        options.setCompilerTargetOverride((CompilerTarget) null);
        assertNull(options.getCompilerTargetOverride());
    }

    private static Method getterFor(final Method setter) {
        final String property = setter.getName().substring(3);

        for (final String prefix : new String[] { "get", "is" }) {
            try {
                return CommandLineOptions.class.getMethod(prefix + property);
            }
            catch (final NoSuchMethodException ignored) {
                // The property uses the other prefix.
            }
        }

        return null;
    }

    private static Object[] valuesOf(final Class<?> type) {
        if (type == boolean.class) {
            return new Object[] { true, false };
        }
        if (type == int.class) {
            return new Object[] { 3, 0 };
        }
        if (type == String.class) {
            return new Object[] { "value" };
        }
        if (type == CompilerTarget.class) {
            return new Object[] { CompilerTarget.JDK1_7 };
        }

        throw new AssertionError(type);
    }
}
