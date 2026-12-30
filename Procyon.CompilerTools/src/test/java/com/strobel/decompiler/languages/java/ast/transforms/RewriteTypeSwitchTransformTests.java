package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.*;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.*;

public class RewriteTypeSwitchTransformTests {
    private static final MetadataParser PARSER = new MetadataParser();
    private static final TypeReference STRING = PARSER.parseTypeDescriptor("java/lang/String");
    private static final TypeReference INTEGER = PARSER.parseTypeDescriptor("java/lang/Integer");

    private static RewriteTypeSwitchTransform transform() {
        final DecompilerContext context = new DecompilerContext();
        context.setCurrentType(STRING.resolve());
        context.getSettings().setForcedCompilerTarget(CompilerTarget.JDK21);
        context.setCurrentMethod(PARSER.parseMethod(STRING, "substring", "(I)Ljava/lang/String;").resolve());
        return new RewriteTypeSwitchTransform(context);
    }

    private static SimpleType type(final TypeReference reference) {
        final SimpleType type = new SimpleType(reference.getSimpleName());
        type.putUserData(Keys.TYPE_REFERENCE, reference);
        return type;
    }

    private static InvocationExpression bootstrap(final String owner, final String name, final Expression selector,
                                                  final Expression restart, final Object... labels) {
        final MethodReference bootstrap = PARSER.parseMethod(PARSER.parseTypeDescriptor(owner), name, "()V");
        final InvocationExpression call = new InvocationExpression(new IdentifierExpression(name), selector, restart);
        call.putUserData(Keys.DYNAMIC_CALL_SITE, new DynamicCallSite(0, new MethodHandle(bootstrap, MethodHandleType.InvokeStatic),
                         Arrays.asList(labels), "typeSwitch", PARSER.parseMethodSignature("(Ljava/lang/Object;I)I")));
        return call;
    }

    private static InvocationExpression call(final Object... labels) {
        return bootstrap("java/lang/runtime/SwitchBootstraps", "typeSwitch", new IdentifierExpression("value"), new PrimitiveExpression(0), labels);
    }

    private static VariableDeclarationStatement binding(final TypeReference reference, final Expression selector) {
        return new VariableDeclarationStatement(type(reference), "s", new CastExpression(type(reference), selector));
    }

    private static SwitchSection section(final Expression label, final Statement... body) {
        final SwitchSection section = new SwitchSection();
        section.getCaseLabels().add(label.isNull() ? new CaseLabel() : new CaseLabel(label));
        section.getStatements().addAll(Arrays.asList(body));
        return section;
    }

    private static BreakStatement plainBreak() {
        return new BreakStatement(Expression.MYSTERY_OFFSET);
    }

    @Test
    public void rewritesStatementWithUnmatchedFallthrough() {
        final SwitchStatement statement = new SwitchStatement(call(STRING));
        final SwitchSection arm = section(new PrimitiveExpression(0), binding(STRING, new IdentifierExpression("value")), plainBreak());
        statement.getSwitchSections().add(arm);
        final BlockStatement block = new BlockStatement(statement);
        transform().run(block);
        assertTrue(statement.getExpression() instanceof IdentifierExpression);
        assertEquals("s", arm.getCaseLabels().firstOrNullObject().getPattern().getName());
        assertEquals(2, statement.getSwitchSections().size());
        assertEquals(2, statement.getSwitchSections().lastOrNullObject().getCaseLabels().size());
        assertTrue(arm.getCaseLabels().firstOrNullObject().matches(arm.getCaseLabels().firstOrNullObject().clone()));
    }

    @Test
    public void leavesUnsupportedBootstrapsAlone() {
        final InvocationExpression[] selectors = {
            bootstrap("other/Bootstrap", "typeSwitch", new IdentifierExpression("value"), new PrimitiveExpression(0), STRING),
            bootstrap("java/lang/runtime/SwitchBootstraps", "other", new IdentifierExpression("value"), new PrimitiveExpression(0), STRING),
            bootstrap("java/lang/runtime/SwitchBootstraps", "typeSwitch", new IdentifierExpression("value"), new PrimitiveExpression(1), STRING),
            bootstrap("java/lang/runtime/SwitchBootstraps", "typeSwitch", new NullReferenceExpression(), new PrimitiveExpression(0), STRING),
            bootstrap("java/lang/runtime/SwitchBootstraps", "typeSwitch", new IdentifierExpression("value"), new IdentifierExpression("restart"), STRING),
            call(1), call(BuiltinTypes.Integer), call(BuiltinTypes.Object), call(STRING, STRING)
        };
        for (final InvocationExpression selector : selectors) {
            final SwitchStatement statement = new SwitchStatement(selector);
            statement.getSwitchSections().add(section(new PrimitiveExpression(0), binding(STRING, new IdentifierExpression("value")), plainBreak()));
            transform().run(new BlockStatement(statement));
            assertSame(selector, statement.getExpression());
        }
    }

    @Test
    public void leavesMalformedSwitchSectionsAlone() {
        final SwitchSection multiple = section(new PrimitiveExpression(0), binding(STRING, new IdentifierExpression("value")), plainBreak());
        multiple.getCaseLabels().add(new CaseLabel(new PrimitiveExpression(1)));
        final SwitchSection[] sections = {
            multiple,
            section(new PrimitiveExpression(0)),
            section(new PrimitiveExpression(0), binding(STRING, new IdentifierExpression("value")),
                    new WhileStatement(new PrimitiveExpression(true))),
            section(new PrimitiveExpression(0), binding(STRING, new IdentifierExpression("value")), new BreakStatement(0, "outer")),
            section(new PrimitiveExpression(1), binding(STRING, new IdentifierExpression("value")), plainBreak()),
            section(new PrimitiveExpression("constant"), binding(STRING, new IdentifierExpression("value")), plainBreak()),
            section(new PrimitiveExpression(0), plainBreak()),
            section(new PrimitiveExpression(0), binding(INTEGER, new IdentifierExpression("value")), plainBreak()),
            section(new PrimitiveExpression(0), binding(STRING, new IdentifierExpression("other")), plainBreak()),
            section(new PrimitiveExpression(0), new VariableDeclarationStatement(type(STRING), "s", new IdentifierExpression("value")), plainBreak())
        };
        for (final SwitchSection arm : sections) {
            final InvocationExpression selector = call(STRING);
            final SwitchStatement statement = new SwitchStatement(selector);
            statement.getSwitchSections().add(arm);
            transform().run(new BlockStatement(statement));
            assertSame(selector, statement.getExpression());
        }
    }

    @Test
    public void addsABreakToALastSectionWhichRunsOffItsEnd() {
        final Statement[] last = {
            null,
            new ExpressionStatement(new IdentifierExpression("work")),
            new IfElseStatement(0, new IdentifierExpression("x"), new BlockStatement())
        };
        for (final Statement statement : last) {
            final SwitchSection arm = section(new PrimitiveExpression(0), binding(STRING, new IdentifierExpression("value")));
            if (statement != null) {
                arm.getStatements().add(statement);
            }
            final SwitchStatement switchStatement = new SwitchStatement(call(STRING));
            switchStatement.getSwitchSections().add(arm);
            transform().run(new BlockStatement(switchStatement));
            assertTrue(switchStatement.getExpression() instanceof IdentifierExpression);
            assertTrue(arm.getStatements().lastOrNullObject() instanceof BreakStatement);
        }
    }

    @Test
    public void declinesAnEarlierSectionWhichRunsOffItsEnd() {
        final InvocationExpression selector = call(STRING, INTEGER);
        final SwitchStatement statement = new SwitchStatement(selector);
        statement.getSwitchSections().add(section(new PrimitiveExpression(0), binding(STRING, new IdentifierExpression("value"))));
        statement.getSwitchSections().add(section(new PrimitiveExpression(1), binding(INTEGER, new IdentifierExpression("value")), plainBreak()));
        transform().run(new BlockStatement(statement));
        assertSame(selector, statement.getExpression());
    }

    @Test
    public void turnsAssignedResultIntoSwitchExpression() {
        final SwitchStatement statement = new SwitchStatement(call(STRING));
        final VariableDeclarationStatement declaration = new VariableDeclarationStatement(type(STRING), "result", new NullReferenceExpression());
        final VariableDeclarationStatement binding = new VariableDeclarationStatement(type(STRING), "s",
            new CastExpression(type(STRING), new IdentifierExpression("value")));
        statement.getSwitchSections().add(section(new PrimitiveExpression(0), binding,
            new ExpressionStatement(new AssignmentExpression(new IdentifierExpression("result"), new IdentifierExpression("s"))), plainBreak()));
        statement.getSwitchSections().add(section(Expression.NULL,
            new ExpressionStatement(new AssignmentExpression(new IdentifierExpression("result"), new NullReferenceExpression())), plainBreak()));
        final ReturnStatement returned = new ReturnStatement(new IdentifierExpression("result"));
        final BlockStatement block = new BlockStatement(declaration, statement, returned);
        transform().run(block);
        assertTrue(returned.getExpression() instanceof SwitchExpression);
        final SwitchExpression expression = (SwitchExpression) returned.getExpression();
        assertTrue(expression.getArms().firstOrNullObject().matches(expression.getArms().firstOrNullObject().clone()));
        assertEquals(1, expression.getArms().lastOrNullObject().getValues().size());
    }

    @Test
    public void leavesIncompleteExpressionSwitchAlone() {
        final SwitchExpression expression = new SwitchExpression();
        final InvocationExpression selector = call(STRING, INTEGER);
        expression.setGoverningExpression(selector);
        final SwitchExpressionArm arm = new SwitchExpressionArm();
        arm.getValues().add(new PrimitiveExpression(0));
        arm.getStatements().add(binding(STRING, new IdentifierExpression("value")));
        expression.getArms().add(arm);
        transform().run(expression);
        assertSame(selector, expression.getGoverningExpression());
    }

    @Test
    public void preservesExplicitNullRejectionWhenReturningPatternBinding() {
        final SwitchStatement statement = new SwitchStatement(call(STRING));
        final VariableDeclarationStatement declaration = new VariableDeclarationStatement(type(STRING), "result", new NullReferenceExpression());
        final InvocationExpression check = new InvocationExpression(new IdentifierExpression("requireNonNull"), new IdentifierExpression("value"));
        check.putUserData(Keys.MEMBER_REFERENCE, PARSER.parseMethod(PARSER.parseTypeDescriptor("java/util/Objects"),
                          "requireNonNull", "(Ljava/lang/Object;)Ljava/lang/Object;"));
        final VariableDeclarationStatement binding = new VariableDeclarationStatement(type(STRING), "s",
            new AssignmentExpression(new IdentifierExpression("result"), new CastExpression(type(STRING), new IdentifierExpression("value"))));
        statement.getSwitchSections().add(section(new PrimitiveExpression(0), binding, plainBreak()));
        statement.getSwitchSections().add(section(Expression.NULL,
            new ExpressionStatement(new AssignmentExpression(new IdentifierExpression("result"), new NullReferenceExpression())), plainBreak()));
        final ReturnStatement returned = new ReturnStatement(new IdentifierExpression("result"));
        final BlockStatement block = new BlockStatement(new ExpressionStatement(check), declaration, statement, returned);
        transform().run(block);
        assertEquals(1, block.getStatements().size());
        assertTrue(returned.getExpression() instanceof SwitchExpression);
        assertTrue(((SwitchExpression) returned.getExpression()).getArms().lastOrNullObject().getValues().isEmpty());
    }

    @Test
    public void declinesArmsWhichReadTheAccumulatedResult() {
        final InvocationExpression selector = call(STRING);
        final SwitchStatement statement = new SwitchStatement(selector);
        final VariableDeclarationStatement declaration = new VariableDeclarationStatement(type(STRING), "result", new NullReferenceExpression());
        statement.getSwitchSections().add(section(new PrimitiveExpression(0), binding(STRING, new IdentifierExpression("value")),
            new ExpressionStatement(new AssignmentExpression(new IdentifierExpression("result"), new IdentifierExpression("result"))), plainBreak()));
        final ReturnStatement returned = new ReturnStatement(new IdentifierExpression("result"));
        transform().run(new BlockStatement(declaration, statement, returned));
        assertSame(selector, statement.getExpression());
    }

    @Test
    public void recoversAnExplicitNullCaseOnlyOnce() {
        final SwitchStatement statement = new SwitchStatement(call(STRING));
        statement.getSwitchSections().add(section(new PrimitiveExpression(-1), plainBreak()));
        statement.getSwitchSections().add(section(new PrimitiveExpression(0),
            binding(STRING, new IdentifierExpression("value")), plainBreak()));
        transform().run(new BlockStatement(statement));
        assertTrue(statement.getExpression() instanceof IdentifierExpression);
        // The added fallback must not repeat the null label.
        assertEquals(1, statement.getSwitchSections().lastOrNullObject().getCaseLabels().size());

        final InvocationExpression selector = call(STRING);
        final SwitchStatement repeated = new SwitchStatement(selector);
        repeated.getSwitchSections().add(section(new PrimitiveExpression(-1), plainBreak()));
        repeated.getSwitchSections().add(section(new PrimitiveExpression(-1), plainBreak()));
        transform().run(new BlockStatement(repeated));
        assertSame(selector, repeated.getExpression());
    }

    @Test
    public void declinesRepeatedDefaultsAndExpressionArmsWithoutOne() {
        final InvocationExpression selector = call(STRING);
        final SwitchStatement statement = new SwitchStatement(selector);
        statement.getSwitchSections().add(section(Expression.NULL, plainBreak()));
        statement.getSwitchSections().add(section(Expression.NULL, plainBreak()));
        transform().run(new BlockStatement(statement));
        assertSame(selector, statement.getExpression());

        for (final int defaults : new int[] { 0, 2 }) {
            final SwitchExpression expression = new SwitchExpression();
            final InvocationExpression governing = call(STRING);
            expression.setGoverningExpression(governing);
            final SwitchExpressionArm arm = new SwitchExpressionArm();
            arm.getValues().add(new PrimitiveExpression(0));
            arm.getStatements().add(binding(STRING, new IdentifierExpression("value")));
            expression.getArms().add(arm);
            for (int i = 0; i < defaults; ++i) {
                expression.getArms().add(new SwitchExpressionArm());
            }
            transform().run(expression);
            assertSame(governing, expression.getGoverningExpression());
        }
    }

    @Test
    public void comparesGuardsWhenMatchingLabels() {
        final CaseLabel label = new CaseLabel(new PrimitiveExpression(1));
        final CaseLabel guarded = (CaseLabel) label.clone();
        guarded.setGuard(new IdentifierExpression("ready"));
        assertTrue(label.matches(label.clone()));
        assertFalse(label.matches(guarded));
        assertFalse(label.matches(new CaseLabel(new PrimitiveExpression(2))));
    }

    @Test
    public void declinesNonSequentialExpressionArms() {
        for (final Expression label : new Expression[] { new PrimitiveExpression("constant"), new PrimitiveExpression(1) }) {
            final SwitchExpression expression = new SwitchExpression();
            final InvocationExpression selector = call(STRING);
            expression.setGoverningExpression(selector);
            final SwitchExpressionArm arm = new SwitchExpressionArm();
            arm.getValues().add(label);
            arm.getStatements().add(binding(STRING, new IdentifierExpression("value")));
            expression.getArms().add(arm);
            transform().run(expression);
            assertSame(selector, expression.getGoverningExpression());
        }
    }
}
