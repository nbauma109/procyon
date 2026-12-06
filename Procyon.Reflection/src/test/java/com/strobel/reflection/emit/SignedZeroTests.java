package com.strobel.reflection.emit;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Modifier;

import static org.junit.Assert.*;

/** A negative zero is a constant of its own: the instructions pushing zero only push the positive one. */
public class SignedZeroTests {
    @Test
    public void negativeZeroKeepsItsSign() throws ReflectiveOperationException {
        final TypeBuilder<?> builder = new TypeBuilder<>(
            "SignedZeros", Modifier.PUBLIC | Modifier.FINAL, Types.Object, TypeList.empty(), MethodHandles.lookup()
        );

        final CodeGenerator negativeDouble = constant(builder, "negativeDouble", PrimitiveTypes.Double);

        negativeDouble.emitDouble(-0.0d);
        negativeDouble.emitReturn(PrimitiveTypes.Double);

        final CodeGenerator positiveDouble = constant(builder, "positiveDouble", PrimitiveTypes.Double);

        positiveDouble.emitDouble(0.0d);
        positiveDouble.emitReturn(PrimitiveTypes.Double);

        final CodeGenerator negativeFloat = constant(builder, "negativeFloat", PrimitiveTypes.Float);

        negativeFloat.emitFloat(-0.0f);
        negativeFloat.emitReturn(PrimitiveTypes.Float);

        final CodeGenerator positiveFloat = constant(builder, "positiveFloat", PrimitiveTypes.Float);

        positiveFloat.emitFloat(0.0f);
        positiveFloat.emitReturn(PrimitiveTypes.Float);

        final Class<?> generated = builder.createType().getErasedClass();

        assertEquals(Double.doubleToLongBits(-0.0d), bits(generated, "negativeDouble"));
        assertEquals(Double.doubleToLongBits(0.0d), bits(generated, "positiveDouble"));
        assertEquals(Float.floatToIntBits(-0.0f), bits(generated, "negativeFloat"));
        assertEquals(Float.floatToIntBits(0.0f), bits(generated, "positiveFloat"));
    }

    private static CodeGenerator constant(final TypeBuilder<?> builder, final String name, final Type<?> type) {
        return builder.defineMethod(name, Modifier.PUBLIC | Modifier.STATIC, type, TypeList.empty())
                      .getCodeGenerator();
    }

    private static long bits(final Class<?> type, final String method) throws ReflectiveOperationException {
        final Object value = type.getMethod(method).invoke(null);

        return value instanceof Float ? Float.floatToIntBits((Float) value) : Double.doubleToLongBits((Double) value);
    }
}
