package com.strobel.expressions;

import org.junit.Test;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public final class ExpressionContextTests {
    @Test
    public void nestedContextsAreRestoredAndThenReleased() throws Exception {
        assertSame(ExpressionContext.defaultContext(), ExpressionContext.current());

        try (final ExpressionContext outer = ExpressionContext.push(MethodHandles.lookup())) {
            try (final ExpressionContext inner = ExpressionContext.push(MethodHandles.lookup())) {
                assertSame(inner, ExpressionContext.current());
            }

            assertSame(outer, ExpressionContext.current());
        }

        assertSame(ExpressionContext.defaultContext(), ExpressionContext.current());
        assertNull(threadContext().get());
    }

    @Test
    public void contextsMayBePoppedOutOfOrder() throws Exception {
        final ExpressionContext first = ExpressionContext.push(MethodHandles.lookup());
        final ExpressionContext second = ExpressionContext.push(MethodHandles.lookup());

        first.pop();
        assertSame(second, ExpressionContext.current());

        second.pop();
        assertSame(ExpressionContext.defaultContext(), ExpressionContext.current());
        assertNull(threadContext().get());
    }

    @Test
    public void poppingWithoutAPushedContextIsHarmless() throws Exception {
        ExpressionContext.defaultContext().pop();

        assertSame(ExpressionContext.defaultContext(), ExpressionContext.current());
        assertNull(threadContext().get());
    }

    private static ThreadLocal<?> threadContext() throws ReflectiveOperationException {
        final Field field = ExpressionContext.class.getDeclaredField("THREAD_CONTEXT");
        field.setAccessible(true);
        return (ThreadLocal<?>) field.get(null);
    }
}
