package com.strobel.expressions;

import com.strobel.reflection.MethodInfo;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import com.strobel.reflection.emit.TypeBuilder;
import java.lang.reflect.Modifier;
import java.util.function.Supplier;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * Calls of static interface methods, and types of the default package.
 */
public class StaticInterfaceCallTest {
    public interface Joiner {
        static <T> String join(final T first, final long second) {
            return "" + first + second;
        }

        static String fixed() {
            return "fixed";
        }
    }

    @Test
    public void callsAGenericStaticInterfaceMethod() throws Throwable {
        final MethodInfo join = Type.of(Joiner.class).getMethod("join").makeGenericMethod(Types.String);

        final Object result = Expression.lambda(
            Type.of(Supplier.class).makeGenericType(Types.String),
            Expression.add(
                Expression.call(join, Expression.constant("a"), Expression.constant(2L, PrimitiveTypes.Long)),
                Expression.call(join, Expression.constant("b"), Expression.constant(3L, PrimitiveTypes.Long)),
                Type.of(StaticInterfaceCallTest.class).getMethod("concatenate")
            )
        ).compileHandle().invoke();

        assertEquals("a2b3", result);
    }

    @Test
    public void callsAStaticInterfaceMethodWithoutArguments() throws Throwable {
        final Object result = Expression.lambda(
            Type.of(Supplier.class).makeGenericType(Types.String),
            Expression.call(Type.of(Joiner.class).getMethod("fixed"))
        ).compileHandle().invoke();

        assertEquals("fixed", result);
    }

    public static String concatenate(final String left, final String right) {
        return left + right;
    }

    @Test
    public void namesATypeOfTheDefaultPackage() {
        final TypeBuilder<Object> builder = new TypeBuilder<>(
            ".DefaultPackageSample",
            Modifier.PUBLIC,
            TypeBuilder.defaultPackageAccess()
        );

        assertEquals("DefaultPackageSample", builder.createType().getErasedClass().getSimpleName());
    }
}
