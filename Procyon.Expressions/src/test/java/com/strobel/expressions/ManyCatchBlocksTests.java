package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import org.junit.Test;

import java.lang.invoke.MethodHandle;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.assertEquals;

public class ManyCatchBlocksTests extends AbstractExpressionTest {
    private static final Type<?>[] EXCEPTIONS = {
        Type.of(ArithmeticException.class),
        Type.of(ArrayStoreException.class),
        Type.of(IllegalStateException.class),
        Type.of(UnsupportedOperationException.class),
        Type.of(ClassCastException.class),
        Type.of(NegativeArraySizeException.class)
    };

    private static Expression thrown(final Type<?> type) {
        return makeThrow(makeNew(type.getConstructor()));
    }

    @Test
    public void aTryStatementMayCatchMoreThanFourExceptionTypes() throws Throwable {
        final ParameterExpression which = parameter(PrimitiveTypes.Integer, "which");
        final SwitchCase[] raises = new SwitchCase[EXCEPTIONS.length];
        final CatchBlock[] handlers = new CatchBlock[EXCEPTIONS.length];

        for (int i = 0; i < EXCEPTIONS.length; i++) {
            raises[i] = switchCase(thrown(EXCEPTIONS[i]), constant(i));
            handlers[i] = makeCatch(EXCEPTIONS[i], constant(10 + i));
        }

        final Expression body = makeTry(
            PrimitiveTypes.Integer,
            block(makeSwitch(which, empty(), raises), constant(-1)),
            handlers);
        final MethodHandle handle = lambda(body, which).compileHandle();

        for (int i = 0; i < EXCEPTIONS.length; i++) {
            assertEquals(10 + i, handle.invokeWithArguments(i));
        }
        assertEquals(-1, handle.invokeWithArguments(EXCEPTIONS.length));
    }
}
