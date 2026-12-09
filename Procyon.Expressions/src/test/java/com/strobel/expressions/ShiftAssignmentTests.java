package com.strobel.expressions;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import org.junit.Test;

import java.lang.invoke.MethodHandle;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class ShiftAssignmentTests {
    @Test
    public void shiftsIntsAndLongsInPlace() throws Throwable {
        final ParameterExpression integer = parameter(PrimitiveTypes.Integer, "integer");
        final ParameterExpression wide = parameter(PrimitiveTypes.Long, "wide");
        final ParameterExpression count = parameter(PrimitiveTypes.Integer, "count");
        final MethodHandle left = lambda(leftShiftAssign(integer, count), integer, count).compileHandle();
        final MethodHandle right = lambda(rightShiftAssign(wide, count), wide, count).compileHandle();

        assertEquals(-800, left.invokeWithArguments(-100, 3));
        assertEquals(-13L, right.invokeWithArguments(-100L, 3));
    }

    @Test
    public void rejectsValuesNarrowerThanAnIntWhichCannotBeStoredBack() {
        for (final Type<?> narrow : new Type<?>[] { PrimitiveTypes.Byte, PrimitiveTypes.Short, PrimitiveTypes.Character }) {
            final ParameterExpression value = parameter(narrow, "value");
            final ParameterExpression count = parameter(PrimitiveTypes.Integer, "count");

            assertThrows(narrow.getName(), RuntimeException.class, () -> leftShiftAssign(value, count));
            assertThrows(narrow.getName(), RuntimeException.class, () -> rightShiftAssign(value, count));
            assertThrows(narrow.getName(), RuntimeException.class, () -> unsignedRightShiftAssign(value, count));
        }
    }
}
