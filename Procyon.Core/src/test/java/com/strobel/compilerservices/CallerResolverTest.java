package com.strobel.compilerservices;

import org.junit.Assert;
import org.junit.Test;

public class CallerResolverTest {

    @Test
    public void testCallerClassOffsets() {
        Assert.assertSame(IntermediateCaller.class, IntermediateCaller.resolve(0));
        Assert.assertSame(CallerResolverTest.class, IntermediateCaller.resolve(1));
    }

    private static final class IntermediateCaller {
        static Class<?> resolve(final int offset) {
            return DirectCaller.resolve(offset);
        }
    }

    private static final class DirectCaller {
        static Class<?> resolve(final int offset) {
            return CallerResolver.getCallerClass(offset);
        }
    }
}
