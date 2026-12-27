package com.strobel.decompiler.ast;

import com.strobel.assembler.metadata.FieldDefinition;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.core.StrongBox;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.strobel.decompiler.ast.PatternMatching.*;
import static org.junit.Assert.*;

public class PatternMatchingTests {
    public static class Fixture {
        public int value;
        public int other;
    }

    @Test
    public void preservesFieldIdentityInConditionalAssignments() {
        final FieldDefinition field = field("value");
        final Variable receiver = new Variable();
        final Expression target = new Expression(AstCode.Load, receiver, 0);
        final Expression assigned = constant(7);
        final Expression assignment = new Expression(AstCode.PutField, field, 1, target, assigned);
        final Expression condition = new Expression(AstCode.CmpEq, null, 2,
            new Expression(AstCode.GetField, field, 2, target.clone()), assigned.clone());
        final Label whenTrue = new Label("whenTrue");
        final Label whenFalse = new Label("whenFalse");
        final BasicBlock block = new BasicBlock();
        Collections.addAll(block.getBody(), new Label("entry"), assignment,
            new Expression(AstCode.IfTrue, whenTrue, 3, condition),
            new Expression(AstCode.Goto, whenFalse, 4));

        final StrongBox<Expression> value = new StrongBox<>();
        final StrongBox<Expression> test = new StrongBox<>();
        final StrongBox<Expression> load = new StrongBox<>();
        final StrongBox<Label> trueLabel = new StrongBox<>();
        final StrongBox<Label> falseLabel = new StrongBox<>();

        assertTrue(matchAssignmentAndConditionalBreak(block, value, test, trueLabel, falseLabel, load));
        assertSame(assigned, value.get());
        assertSame(condition, test.get());
        assertSame(whenTrue, trueLabel.get());
        assertSame(whenFalse, falseLabel.get());
        assertEquals(AstCode.GetField, load.get().getCode());
        assertSame(field, load.get().getOperand());
        assertNotSame(target, load.get().getArguments().get(0));
        assertTrue(load.get().isEquivalentTo(condition.getArguments().get(0)));

        final Expression differentField = new Expression(AstCode.GetField, field("other"), 2, target.clone());
        assertFalse(load.get().isEquivalentTo(differentField));
    }

    @Test
    public void extractsOperandsAndClearsFailedMatches() {
        final StrongBox<Integer> operand = new StrongBox<>();
        assertTrue(matchGetOperand(constant(42), AstCode.LdC, Integer.class, operand));
        assertEquals(Integer.valueOf(42), operand.get());
        assertFalse(matchGetOperand(constant("text"), AstCode.LdC, Integer.class, operand));
        assertNull(operand.get());
        final StrongBox<Expression> argument = new StrongBox<>();
        final Expression value = constant(3);
        final Expression negation = new Expression(AstCode.Neg, null, 0, value);
        assertTrue(matchGetArgument(negation, AstCode.Neg, argument));
        assertSame(value, argument.get());
        assertFalse(matchGetArgument(value, AstCode.Neg, argument));
        assertNull(argument.get());
    }

    @Test
    public void extractsBinaryArgumentsAndRejectsOtherCodes() {
        final Expression first = constant(1);
        final Expression second = constant(2);
        final Expression comparison = new Expression(AstCode.CmpLt, null, 0, first, second);
        final List<Expression> arguments = new ArrayList<>();
        assertTrue(matchGetArguments(comparison, AstCode.CmpLt, arguments));
        assertEquals(Arrays.asList(first, second), arguments);
        final StrongBox<Expression> left = new StrongBox<>();
        final StrongBox<Expression> right = new StrongBox<>();
        assertTrue(matchComparison(comparison, left, right));
        assertSame(first, left.get());
        assertSame(second, right.get());
        assertFalse(matchComparison(first, left, right));
        assertNull(left.get());
        assertNull(right.get());
        assertFalse(matchGetArguments(comparison, AstCode.CmpEq, arguments));
        assertTrue(arguments.isEmpty());
    }

    @Test
    public void matchesBlockAndBranchShapes() {
        final Label target = new Label("target");
        final Expression branch = new Expression(AstCode.Goto, target, 1);
        final BasicBlock block = new BasicBlock();
        Collections.addAll(block.getBody(), new Label("entry"), branch);
        final StrongBox<Label> label = new StrongBox<>();
        assertTrue(matchSimpleBreak(block, label));
        assertSame(target, label.get());
        assertTrue(matchSimpleBreak(block, target));
        assertFalse(matchSimpleBreak(block, new Label("target")));
        assertTrue(matchLast(block, AstCode.Goto));
        assertTrue(matchLast(block, AstCode.Goto, label));
        assertTrue(matchSingle(new Block(branch), AstCode.Goto, label));
        assertFalse(matchSingle(new Block(), AstCode.Goto, label));
        assertNull(label.get());
        assertFalse(matchLast(new Block(), AstCode.Goto));
    }

    @Test
    public void distinguishesEmptyReturnsAndLeaves() {
        final Expression returned = new Expression(AstCode.Return, null, 0);
        final Expression leave = new Expression(AstCode.Leave, null, 0);
        assertTrue(matchEmptyReturn(returned));
        assertTrue(matchEmptyReturn(new Block(returned)));
        assertFalse(matchEmptyReturn(new Block(returned, leave)));
        assertFalse(matchEmptyReturn(new Expression(AstCode.Return, null, 0, constant(1))));
        assertTrue(matchEmptyBlockOrLeave(leave));
        assertTrue(matchEmptyBlockOrLeave(new Block(leave)));
        assertTrue(matchEmptyBlockOrLeave(new Block()));
        assertFalse(matchEmptyBlockOrLeave(new Block(returned, leave)));
        assertTrue(matchNullOrEmpty(null));
        assertTrue(matchNullOrEmpty(new Block()));
        assertFalse(matchNullOrEmpty(new Block(leave)));
        assertTrue(matchLeaveHandler(new Expression(AstCode.EndFinally, null, 0)));
        assertTrue(matchReturnOrThrow(returned));
        assertFalse(matchReturnOrThrow(leave));
    }

    @Test
    public void recognizesIntegralBooleanAndCharacterConstants() {
        final StrongBox<Long> integral = new StrongBox<>();
        final StrongBox<Number> numeric = new StrongBox<>();
        assertTrue(matchIntegralConstant(constant(12), integral));
        assertEquals(Long.valueOf(12), integral.get());
        assertFalse(matchIntegralConstant(constant(1.5d), integral));
        assertTrue(matchNumericConstant(constant(1.5d), numeric));
        assertEquals(Double.valueOf(1.5d), numeric.get());
        assertFalse(matchNumericConstant(constant("text"), numeric));
        assertEquals(Boolean.TRUE, matchBooleanConstant(constant(1)));
        assertEquals(Boolean.FALSE, matchBooleanConstant(constant(0)));
        // A long is never a boolean in bytecode.
        assertNull(matchBooleanConstant(constant(0L)));
        assertNull(matchBooleanConstant(constant(2)));
        assertNull(matchBooleanConstant(constant(1.0d)));
        assertEquals(Character.valueOf('A'), matchCharacterConstant(constant(65)));
        assertEquals(Character.valueOf('B'), matchCharacterConstant(constant('B')));
        assertNull(matchCharacterConstant(constant(-1)));
        assertNull(matchCharacterConstant(constant(65536)));
    }

    @Test
    public void matchesLoadsStoresAndAssignments() {
        final Variable source = new Variable();
        final Variable destination = new Variable();
        final Expression load = new Expression(AstCode.Load, source, 0);
        final Expression store = new Expression(AstCode.Store, destination, 1, load);
        final StrongBox<Variable> variable = new StrongBox<>();
        final StrongBox<Expression> assigned = new StrongBox<>();
        final StrongBox<Expression> equivalent = new StrongBox<>();
        assertTrue(matchStore(store, variable, assigned));
        assertSame(destination, variable.get());
        assertSame(load, assigned.get());
        assertTrue(matchLoadStore(store, source, variable));
        assertSame(destination, variable.get());
        assertFalse(matchLoadStore(store, destination, variable));
        assertNull(variable.get());
        assertTrue(matchAssignment(store, assigned, equivalent));
        assertSame(load, assigned.get());
        assertTrue(matchLoad(equivalent.get(), destination));
        assertTrue(matchAssignment(store, assigned));
        assertFalse(matchAssignment(load, assigned));
        assertNull(assigned.get());
    }

    private static Expression constant(final Object value) {
        return new Expression(AstCode.LdC, value, 0);
    }

    private static FieldDefinition field(final String name) {
        final TypeDefinition definition = MetadataSystem.instance()
            .lookupType(Fixture.class.getName().replace('.', '/')).resolve();
        assertNotNull(definition);
        for (final FieldDefinition field : definition.getDeclaredFields()) {
            if (name.equals(field.getName())) {
                return field;
            }
        }
        throw new AssertionError("Missing field " + name);
    }
}
