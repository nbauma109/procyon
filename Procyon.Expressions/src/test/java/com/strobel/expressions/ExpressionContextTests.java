package com.strobel.expressions;

import org.junit.Test;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public final class ExpressionContextTests {
    @Test
    public void nestedContextsAreRestoredAndThenReleased() throws Exception {
        onNewThread(() -> {
            assertSame(ExpressionContext.defaultContext(), ExpressionContext.current());

            try (final ExpressionContext outer = ExpressionContext.push(MethodHandles.lookup())) {
                try (final ExpressionContext inner = ExpressionContext.push(MethodHandles.lookup())) {
                    assertSame(inner, ExpressionContext.current());
                }

                assertSame(outer, ExpressionContext.current());
            }

            assertSame(ExpressionContext.defaultContext(), ExpressionContext.current());
            assertNull(threadContext().get());
            return null;
        });
    }

    @Test
    public void contextsMayBePoppedOutOfOrder() throws Exception {
        onNewThread(() -> {
            final ExpressionContext first = ExpressionContext.push(MethodHandles.lookup());
            final ExpressionContext second = ExpressionContext.push(MethodHandles.lookup());

            first.pop();
            assertSame(second, ExpressionContext.current());

            second.pop();
            assertSame(ExpressionContext.defaultContext(), ExpressionContext.current());
            assertNull(threadContext().get());
            return null;
        });
    }

    @Test
    public void poppingWithoutAPushedContextIsHarmless() throws Exception {
        onNewThread(() -> {
            ExpressionContext.defaultContext().pop();

            assertSame(ExpressionContext.defaultContext(), ExpressionContext.current());
            assertNull(threadContext().get());
            return null;
        });
    }

    // Contexts are per thread, so each test starts on a thread which no other test has used.
    private static void onNewThread(final Callable<Void> test) throws Exception {
        final FutureTask<Void> task = new FutureTask<>(test);
        new Thread(task).start();
        task.get();
    }

    private static ThreadLocal<?> threadContext() throws ReflectiveOperationException {
        final Field field = ExpressionContext.class.getDeclaredField("THREAD_CONTEXT");
        field.setAccessible(true);
        return (ThreadLocal<?>) field.get(null);
    }
}
