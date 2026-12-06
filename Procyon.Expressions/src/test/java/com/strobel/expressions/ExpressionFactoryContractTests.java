package com.strobel.expressions;

import com.strobel.reflection.FieldInfo;
import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import com.strobel.reflection.Types;
import org.junit.Test;

import static com.strobel.expressions.Expression.*;
import static org.junit.Assert.*;

public class ExpressionFactoryContractTests {
    public static final class Fields {
        public static int shared;
        public int value;
    }

    @Test
    public void rejectsInvalidConstantAndParameterTypes() {
        assertThrows(IllegalStateException.class, () -> constant(null, PrimitiveTypes.Integer));
        assertThrows(IllegalStateException.class, () -> constant("text", PrimitiveTypes.Integer));
        assertThrows(IllegalStateException.class, () -> parameter(PrimitiveTypes.Void));
    }

    @Test
    public void rejectsInvalidArrayConstructionAndIndexing() {
        final Expression integer = constant(1);
        final Expression text = constant("text");
        final Expression array = constant(new int[]{1, 2});
        final Expression floating = constant(1.5);
        assertThrows(IllegalStateException.class, () -> newArrayInit(PrimitiveTypes.Void, integer));
        assertThrows(IllegalArgumentException.class, () -> newArrayInit(PrimitiveTypes.Integer, text));
        assertThrows(IllegalStateException.class, () -> newArrayBounds(PrimitiveTypes.Void, integer));
        assertThrows(IllegalStateException.class, () -> newArrayBounds(PrimitiveTypes.Integer, floating));
        assertThrows(IllegalStateException.class, () -> arrayIndex(array, text));
        assertThrows(IllegalStateException.class, () -> arrayIndex(integer, integer));
    }

    @Test
    public void rejectsIncompatibleConditionalBranches() {
        final Expression integer = constant(1);
        final Expression truth = constant(true);
        final Expression text = constant("text");
        assertThrows(IllegalStateException.class, () -> condition(integer, integer, integer));
        assertThrows(IllegalStateException.class, () -> condition(truth, integer, text));
        assertThrows(IllegalStateException.class, () -> condition(integer, text, text, Types.String));
        assertThrows(IllegalStateException.class, () -> condition(truth, integer, text, Types.String));
    }

    @Test
    public void rejectsIncompatibleCatchVariablesAndFilters() {
        final ParameterExpression variable = parameter(Types.String);
        final Type<?> exceptionType = Type.of(Exception.class);
        final Expression body = constant(1);
        final Expression invalidFilter = constant("text");
        assertThrows(IllegalStateException.class, () -> makeCatch(exceptionType, variable, body));
        assertThrows(IllegalStateException.class, () -> makeCatch(exceptionType, body, invalidFilter));
    }

    @Test
    public void rejectsNonVoidContinueTarget() {
        final LabelTarget target = label(PrimitiveTypes.Integer);
        final Expression body = empty();
        assertThrows(IllegalArgumentException.class, () -> loop(body, null, target));
    }

    @Test
    public void rejectsMissingOrExtraneousFieldTargets() {
        final Type<Fields> type = Type.of(Fields.class);
        final ParameterExpression target = parameter(type);
        final FieldInfo instance = type.getField("value");
        final FieldInfo shared = type.getField("shared");
        assertThrows(IllegalStateException.class, () -> field(instance));
        assertThrows(IllegalStateException.class, () -> field(target, shared));
        assertSame(instance, field(target, instance).getMember());
        assertSame(shared, field(shared).getMember());
    }

    @Test
    public void rejectsUnsupportedOperatorKinds() {
        final Expression value = constant(1);
        assertThrows(IllegalStateException.class, () -> makeUnary(ExpressionType.Add, value, PrimitiveTypes.Integer));
        assertThrows(IllegalStateException.class, () -> makeBinary(ExpressionType.Negate, value, value));
    }

    @Test
    public void rejectsInvalidAssignmentsAndUnboxing() {
        final ParameterExpression variable = parameter(PrimitiveTypes.Integer);
        final Expression integer = constant(1);
        final Expression text = constant("text");
        assertThrows(IllegalStateException.class, () -> assign(integer, integer));
        assertThrows(IllegalStateException.class, () -> assign(variable, text));
        assertThrows(IllegalStateException.class, () -> unbox(integer, PrimitiveTypes.Integer));
    }
}
