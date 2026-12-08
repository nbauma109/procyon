package com.strobel.assembler;

import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.assembler.metadata.MethodReference;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.expressions.Expression;
import com.strobel.expressions.ExpressionType;
import com.strobel.expressions.ParameterExpression;
import com.strobel.reflection.ConstructorInfo;
import com.strobel.reflection.FieldInfo;
import com.strobel.reflection.MemberInfo;
import com.strobel.reflection.MethodBase;
import com.strobel.reflection.MethodInfo;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.Types;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Every diagnostic of the libraries must be able to describe itself: building it must not fail, and its message
 * must neither be blank nor still hold a placeholder.
 */
@RunWith(Parameterized.class)
public class DiagnosticFactoryTests {
    private static final Object UNAVAILABLE = new Object();

    private final String className;

    public DiagnosticFactoryTests(final String className) {
        this.className = className;
    }

    @Parameters(name = "{0}")
    public static Collection<Object[]> diagnosticClasses() {
        return Arrays.asList(
            new Object[][]{
                {"com.strobel.expressions.Error"},
                {"com.strobel.reflection.Error"},
                {"com.strobel.reflection.emit.Error"},
                {"com.strobel.core.Error"},
                {"com.strobel.assembler.metadata.Error"},
                {"com.strobel.assembler.ir.Error"}
            }
        );
    }

    private static Object sample(final Class<?> type) throws Exception {
        if (type == String.class || type == Object.class || type == CharSequence.class) {
            return "sample";
        }
        if (type == Class.class) {
            return String.class;
        }
        if (type == int.class || type == Integer.class) {
            return 1;
        }
        if (type == long.class) {
            return 1L;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == char.class) {
            return 'c';
        }
        if (type.isEnum()) {
            return type.getEnumConstants()[0];
        }
        if (type.isArray()) {
            return java.lang.reflect.Array.newInstance(type.getComponentType(), 0);
        }
        if (Throwable.class.isAssignableFrom(type)) {
            return new IllegalStateException("cause");
        }
        if (type == TypeList.class) {
            return Type.list(Types.String);
        }
        if (type.isAssignableFrom(PrimitiveTypes.Integer.getClass()) || type == Type.class) {
            return Types.String;
        }
        if (type == MethodInfo.class || type == MethodBase.class || type == MemberInfo.class) {
            return Types.String.getMethod("length");
        }
        if (type == FieldInfo.class) {
            return Type.of(System.class).getField("out");
        }
        if (type == ConstructorInfo.class) {
            return Types.String.getConstructor();
        }
        if (type == ExpressionType.class) {
            return ExpressionType.Add;
        }
        if (type == ParameterExpression.class) {
            return Expression.parameter(Types.String);
        }
        if (type == Expression.class) {
            return Expression.constant("sample");
        }
        if (type == TypeReference.class) {
            return BuiltinTypes.Object;
        }
        if (type == MethodReference.class) {
            return BuiltinTypes.Object.resolve().getDeclaredMethods().get(0);
        }
        return UNAVAILABLE;
    }

    private static Object[] samples(final Class<?>[] types) throws Exception {
        final Object[] arguments = new Object[types.length];

        for (int i = 0; i < types.length; i++) {
            arguments[i] = sample(types[i]);

            if (arguments[i] == UNAVAILABLE) {
                return null;
            }
        }

        return arguments;
    }

    private static String describe(final Method factory, final Object[] arguments) throws IllegalAccessException {
        try {
            return ((Throwable) factory.invoke(null, arguments)).getMessage();
        }
        catch (final InvocationTargetException e) {
            // A few factories throw their diagnostic themselves.
            if (e.getCause() instanceof UnsupportedOperationException || e.getCause() instanceof IllegalStateException) {
                return e.getCause().getMessage();
            }

            throw new AssertionError(factory + " failed: " + e.getCause(), e);
        }
    }

    @Test
    public void describesEveryDiagnostic() throws Exception {
        final List<String> problems = new ArrayList<>();
        int built = 0;

        for (final Method factory : Class.forName(className).getDeclaredMethods()) {
            if (!Modifier.isStatic(factory.getModifiers()) || !Throwable.class.isAssignableFrom(factory.getReturnType())) {
                continue;
            }

            final Object[] arguments = samples(factory.getParameterTypes());

            // Some diagnostics describe builders which cannot be made up here.
            if (arguments == null) {
                continue;
            }

            factory.setAccessible(true);
            built++;

            final String message = describe(factory, arguments);

            if (message != null && (message.trim().isEmpty() || message.contains("%s") || message.contains("{0}"))) {
                problems.add(factory.getName() + ": " + message);
            }
        }

        assertTrue("No diagnostic was built for " + className, built > 0);
        assertEquals(new ArrayList<String>(), problems);
    }
}
