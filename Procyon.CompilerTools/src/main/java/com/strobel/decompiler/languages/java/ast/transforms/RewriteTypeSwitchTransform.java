package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.*;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;

import java.util.ArrayList;
import java.util.List;

import static com.strobel.core.CollectionUtilities.toList;

/** Recover Java 21 pattern switches before the generic invokedynamic fallback runs. */
public final class RewriteTypeSwitchTransform extends ContextTrackingVisitor<Void> {
    public RewriteTypeSwitchTransform(final DecompilerContext context) {
        super(context);
    }

    private boolean supported() {
        final CompilerTarget forced = context.getSettings().getForcedCompilerTarget();
        return context.getCurrentType() != null &&
               (forced != null ? forced : context.getCurrentType().getCompilerTarget()).compareTo(CompilerTarget.JDK21) >= 0;
    }

    private TypeSwitchLabels typeSwitch(final Expression expression) {
        final TypeSwitchLabels labels = TypeSwitchLabels.of(context, expression);
        if (labels == null) {
            return null;
        }
        final Object restart = labels.restart() instanceof PrimitiveExpression ? ((PrimitiveExpression) labels.restart()).getValue() : null;
        return (Integer.valueOf(0).equals(restart) || Boolean.FALSE.equals(restart)) && isOrderedLabelList(labels) ? labels : null;
    }

    // Only complete, ordered runs of constants and distinct type labels, not guarded patterns.
    private static boolean isOrderedLabelList(final TypeSwitchLabels labels) {
        for (int i = 0; i < labels.size(); ++i) {
            final TypeReference type = labels.type(i);
            if (type != null ? isDominated(labels, i, type) : labels.constant(i) == null) {
                return false;
            }
        }
        return true;
    }

    private static boolean isDominated(final TypeSwitchLabels labels, final int index, final TypeReference type) {
        for (int j = 0; j < index; ++j) {
            final TypeReference previous = labels.type(j);
            if (previous != null && MetadataHelper.isAssignableFrom(previous, type)) {
                return true;
            }
        }
        return false;
    }

    private static Integer index(final Expression value) {
        return value instanceof PrimitiveExpression && ((PrimitiveExpression) value).getValue() instanceof Integer ?
               (Integer) ((PrimitiveExpression) value).getValue() : null;
    }

    private static List<Statement> statements(final Iterable<Statement> source) {
        final List<Statement> list = toList(source);
        return list.size() == 1 && list.get(0) instanceof BlockStatement ? toList(((BlockStatement) list.get(0)).getStatements()) : list;
    }

    @Override
    public Void visitWhileStatement(final WhileStatement node, final Void data) {
        super.visitWhileStatement(node, data);
        if (supported()) {
            // Guards re-run the bootstrap from a later label, which javac expresses as a loop around the switch.
            new GuardedTypeSwitchRewriter(context, node).rewrite();
        }
        return null;
    }

    @Override
    public Void visitSwitchExpression(final SwitchExpression node, final Void data) {
        if (!supported()) {
            return super.visitSwitchExpression(node, data);
        }
        final TypeSwitchLabels labels = typeSwitch(node.getGoverningExpression());
        if (labels == null) {
            return super.visitSwitchExpression(node, data);
        }
        final SwitchCases cases = expressionCases(node, labels);
        if (cases != null) {
            final Expression selector = labels.call().getArguments().firstOrNullObject();
            selector.remove();
            node.setGoverningExpression(selector);
            int i = 0;
            SwitchExpressionArm fallback = null;
            for (final SwitchExpressionArm arm : toList(node.getArms())) {
                if (cases.isDefault(i)) {
                    fallback = arm;
                }
                rewriteArm(arm, cases, i++);
            }
            // A default label would dominate any pattern label which follows it.
            if (fallback != null) {
                fallback.remove();
                node.getArms().add(fallback);
            }
        }
        return super.visitSwitchExpression(node, data);
    }

    private static final class SwitchCases {
        final List<ParameterDeclaration> patterns = new ArrayList<>();
        final List<Expression> constants = new ArrayList<>();
        /** The statement declaring each arm's binding, or {@code null} if the arm has none. */
        final List<Statement> declarations = new ArrayList<>();
        final List<List<Statement>> bodies = new ArrayList<>();
        final List<Expression> results = new ArrayList<>();
        boolean hasDefault;
        boolean hasNull;
        int expectedIndex;

        boolean complete(final TypeSwitchLabels labels) {
            if (expectedIndex == labels.size()) {
                return true;
            }
            // javac gives a final unconditional pattern no index of its own: it is the default target.
            if (!hasDefault || expectedIndex != labels.size() - 1) {
                return false;
            }
            for (int i = 0; i < patterns.size(); ++i) {
                if (isDefault(i)) {
                    return labels.isTotal(expectedIndex, bodies.get(i));
                }
            }
            return false;
        }

        boolean isDefault(final int i) {
            return patterns.get(i) == null && constants.get(i) == null;
        }

        /** Adds the arm for the given bootstrap index; {@code -1} stands for {@code case null}. */
        boolean addLabelled(final TypeSwitchLabels labels, final Integer index, final AstNode arm, final List<Statement> body) {
            if (index == null) {
                return false;
            }
            if (index == -1) {
                if (hasNull) {
                    return false;
                }
                hasNull = true;
                add(null, new NullReferenceExpression(), null, body);
                return true;
            }
            if (index != expectedIndex || index >= labels.size()) {
                return false;
            }
            ++expectedIndex;
            final Expression constant = labels.constant(index);
            ParameterDeclaration pattern = constant == null ? binding(labels.call(), labels.type(index), body) : null;
            final Statement declaration = pattern != null ? body.get(0) : null;
            if (constant == null && pattern == null) {
                pattern = labels.unusedBinding(index, arm);
                if (pattern == null) {
                    return false;
                }
            }
            add(pattern, constant, declaration, body);
            return true;
        }

        boolean addDefault(final List<Statement> body) {
            if (hasDefault) {
                return false;
            }
            add(null, null, null, body);
            return true;
        }

        private static ParameterDeclaration binding(final InvocationExpression call, final TypeReference expected,
                                                    final List<Statement> body) {
            if (expected == null || body.isEmpty() || !(body.get(0) instanceof VariableDeclarationStatement)) {
                return null;
            }
            final VariableDeclarationStatement declaration = (VariableDeclarationStatement) body.get(0);
            final TypeReference declared = declaration.getType().toTypeReference();
            if (declaration.getVariables().size() != 1 || !TypeSwitchLabels.sameClass(expected, declared) || expected.isPrimitive()) {
                return null;
            }
            final VariableInitializer variable = declaration.getVariables().firstOrNullObject();
            if (variable == null) {
                return null;
            }
            Expression initializer = variable.getInitializer();
            if (initializer instanceof AssignmentExpression) {
                initializer = ((AssignmentExpression) initializer).getRight();
            }
            if (!(initializer instanceof CastExpression) ||
                !TypeSwitchLabels.sameClass(expected, ((CastExpression) initializer).getType().toTypeReference()) ||
                !call.getArguments().firstOrNullObject().matches(((CastExpression) initializer).getExpression())) {
                return null;
            }
            return new ParameterDeclaration(variable.getName(), declaration.getType().clone());
        }

        private void add(final ParameterDeclaration pattern, final Expression constant, final Statement declaration,
                         final List<Statement> body) {
            patterns.add(pattern);
            constants.add(constant);
            declarations.add(declaration);
            bodies.add(body);
            hasDefault |= pattern == null && constant == null;
        }
    }

    private static SwitchCases expressionCases(final SwitchExpression node, final TypeSwitchLabels labels) {
        final SwitchCases cases = new SwitchCases();
        for (final SwitchExpressionArm arm : node.getArms()) {
            final List<Statement> body = statements(arm.getStatements());
            if (arm.getValues().isEmpty()) {
                if (!cases.addDefault(body)) {
                    return null;
                }
                continue;
            }
            if (arm.getValues().size() != 1 || !cases.addLabelled(labels, index(arm.getValues().firstOrNullObject()), arm, body)) {
                return null;
            }
            if (cases.declarations.get(cases.declarations.size() - 1) != null && bindingInitializer(body) instanceof AssignmentExpression) {
                return null;
            }
        }
        return cases.hasDefault && cases.complete(labels) ? cases : null;
    }

    private static Expression bindingInitializer(final List<Statement> body) {
        return ((VariableDeclarationStatement) body.get(0)).getVariables().firstOrNullObject().getInitializer();
    }

    private static void rewriteArm(final SwitchExpressionArm arm, final SwitchCases cases, final int i) {
        final ParameterDeclaration pattern = cases.patterns.get(i);
        final List<Statement> body = cases.bodies.get(i);
        if (cases.isDefault(i)) {
            // typeSwitch returns -1 for null; without an explicit case it takes the default target.
            if (!cases.hasNull) {
                arm.getValues().add(new NullReferenceExpression());
                arm.setDefaultCase(true);
            }
            return;
        }
        arm.getValues().clear();
        if (pattern != null) {
            arm.setPattern(pattern);
            if (cases.declarations.get(i) != null) {
                body.remove(0).remove();
            }
        }
        else {
            arm.getValues().add(cases.constants.get(i));
        }
        if (body.size() == 1 && body.get(0) instanceof BreakStatement && !((BreakStatement) body.get(0)).getValue().isNull()) {
            final Expression result = ((BreakStatement) body.get(0)).getValue();
            result.remove();
            arm.getStatements().clear();
            arm.getStatements().add(new ExpressionStatement(result));
        }
    }

    @Override
    public Void visitSwitchStatement(final SwitchStatement node, final Void data) {
        if (!supported()) {
            return super.visitSwitchStatement(node, data);
        }
        final TypeSwitchLabels labels = typeSwitch(node.getExpression());
        if (labels == null || !(node.getParent() instanceof BlockStatement)) {
            return super.visitSwitchStatement(node, data);
        }
        final VariableDeclarationStatement resultDeclaration = returnDeclaration(node);
        final VariableInitializer result = resultDeclaration != null ? resultDeclaration.getVariables().firstOrNullObject() : null;
        final SwitchCases cases = statementCases(node, labels, result);
        if (cases == null) {
            return super.visitSwitchStatement(node, data);
        }
        if (resultDeclaration != null && cases.hasDefault) {
            rewriteReturn(node, labels.call(), resultDeclaration, cases);
            return null;
        }
        if (resultDeclaration == null) {
            rewriteStatement(node, labels.call(), cases);
        }
        return super.visitSwitchStatement(node, data);
    }

    private VariableDeclarationStatement returnDeclaration(final SwitchStatement node) {
        final Statement next = node.getNextSibling(BlockStatement.STATEMENT_ROLE);
        final Statement previous = node.getPreviousSibling(BlockStatement.STATEMENT_ROLE);
        if (!(previous instanceof VariableDeclarationStatement) || !(next instanceof ReturnStatement) || context.getCurrentMethod() == null) {
            return null;
        }
        final VariableDeclarationStatement declaration = (VariableDeclarationStatement) previous;
        if (declaration.getVariables().size() != 1 || declaration.getType().toTypeReference() == null ||
            !declaration.getType().toTypeReference().isEquivalentTo(context.getCurrentMethod().getReturnType())) {
            return null;
        }
        final VariableInitializer result = declaration.getVariables().firstOrNullObject();
        final Expression returned = ((ReturnStatement) next).getExpression();
        return result.getInitializer() instanceof NullReferenceExpression && returned instanceof IdentifierExpression &&
               result.getName().equals(((IdentifierExpression) returned).getIdentifier()) ? declaration : null;
    }

    private static SwitchCases statementCases(final SwitchStatement node, final TypeSwitchLabels labels,
                                             final VariableInitializer result) {
        final SwitchCases cases = new SwitchCases();
        for (final SwitchSection section : node.getSwitchSections()) {
            if (!addStatementCase(cases, section, labels, result)) {
                return null;
            }
        }
        return cases.complete(labels) ? cases : null;
    }

    private static boolean addStatementCase(final SwitchCases cases, final SwitchSection section,
                                            final TypeSwitchLabels labels, final VariableInitializer result) {
        if (section.getCaseLabels().size() != 1) {
            return false;
        }
        final Expression label = section.getCaseLabels().firstOrNullObject().getExpression();
        final List<Statement> body = statements(section.getStatements());
        // Without a result to collect, an arm may also leave by returning or throwing, and the last one by running off.
        if (result == null ? !endsAbruptly(body) && !runsOffEnd(section, body) : !endsWithPlainBreak(body)) {
            return false;
        }
        if (label.isNull() ? !cases.addDefault(body) : !cases.addLabelled(labels, index(label), section, body)) {
            return false;
        }
        final int last = cases.patterns.size() - 1;
        return addCaseResult(cases, body, cases.declarations.get(last) != null ? cases.patterns.get(last) : null, result);
    }

    private static boolean endsAbruptly(final List<Statement> body) {
        if (body.isEmpty()) {
            return false;
        }
        final Statement last = body.get(body.size() - 1);
        return last instanceof ReturnStatement || last instanceof ThrowStatement || endsWithPlainBreak(body);
    }

    /** Whether this is the last section, and it certainly completes, so that a {@code break} can be added to it. */
    private static boolean runsOffEnd(final SwitchSection section, final List<Statement> body) {
        if (section.getNextSibling() != null) {
            return false;
        }
        if (body.isEmpty()) {
            return true;
        }
        final Statement last = body.get(body.size() - 1);
        return last instanceof ExpressionStatement || last instanceof VariableDeclarationStatement ||
               last instanceof IfElseStatement && ((IfElseStatement) last).getFalseStatement().isNull();
    }

    private static boolean endsWithPlainBreak(final List<Statement> body) {
        if (body.isEmpty() || !(body.get(body.size() - 1) instanceof BreakStatement)) {
            return false;
        }
        final BreakStatement last = (BreakStatement) body.get(body.size() - 1);
        return com.strobel.core.StringUtilities.isNullOrEmpty(last.getLabel()) && last.getValue().isNull();
    }

    private static boolean addCaseResult(final SwitchCases cases, final List<Statement> body,
                                         final ParameterDeclaration pattern, final VariableInitializer result) {
        if (result == null) {
            return pattern == null || !(bindingInitializer(body) instanceof AssignmentExpression);
        }
        final Expression value = caseResult(body, pattern, result);
        if (value == null) {
            return false;
        }
        cases.results.add(value);
        return true;
    }

    private static Expression caseResult(final List<Statement> body, final ParameterDeclaration pattern,
                                         final VariableInitializer result) {
        if (pattern != null && body.size() == 2) {
            final Expression initializer = bindingInitializer(body);
            return initializer instanceof AssignmentExpression && assigns((AssignmentExpression) initializer, result) ?
                   new IdentifierExpression(pattern.getName()) : null;
        }
        if (body.size() != (pattern == null ? 2 : 3) || !(body.get(body.size() - 2) instanceof ExpressionStatement)) {
            return null;
        }
        final Expression assignment = ((ExpressionStatement) body.get(body.size() - 2)).getExpression();
        if (!(assignment instanceof AssignmentExpression) || !assigns((AssignmentExpression) assignment, result)) {
            return null;
        }
        final Expression value = ((AssignmentExpression) assignment).getRight().clone();
        for (final AstNode part : value.getDescendantsAndSelf()) {
            if (part instanceof IdentifierExpression && result.getName().equals(((IdentifierExpression) part).getIdentifier())) {
                return null;
            }
        }
        return value;
    }

    private static void rewriteReturn(final SwitchStatement node, final InvocationExpression call,
                                      final VariableDeclarationStatement resultDeclaration, final SwitchCases cases) {
        final ReturnStatement next = (ReturnStatement) node.getNextSibling(BlockStatement.STATEMENT_ROLE);
        final Expression selector = call.getArguments().firstOrNullObject();
        final SwitchExpression expression = new SwitchExpression(node.getOffset());
        expression.setGoverningExpression(selector.clone());
        // Preserve a preceding explicit null check. Otherwise represent the bootstrap's null-to-default behavior.
        final Statement check = resultDeclaration.getPreviousSibling(BlockStatement.STATEMENT_ROLE);
        final boolean rejectsNull = isNullCheck(check, selector);
        SwitchExpressionArm fallback = null;
        for (int i = 0; i < cases.patterns.size(); ++i) {
            final SwitchExpressionArm arm = new SwitchExpressionArm();
            arm.getStatements().add(new ExpressionStatement(cases.results.get(i)));
            if (cases.isDefault(i)) {
                arm.setDefaultCase(true);
                if (!rejectsNull && !cases.hasNull) arm.getValues().add(new NullReferenceExpression());
                fallback = arm;
                continue;
            }
            if (cases.patterns.get(i) != null) {
                arm.setPattern(cases.patterns.get(i));
            } else {
                arm.getValues().add(cases.constants.get(i));
            }
            expression.getArms().add(arm);
        }
        if (fallback != null) {
            expression.getArms().add(fallback);
        }
        if (rejectsNull) check.remove();
        resultDeclaration.remove();
        node.remove();
        next.setExpression(expression);
    }

    private static void rewriteStatement(final SwitchStatement node, final InvocationExpression call, final SwitchCases cases) {
        // Sections are about to follow the last one, which must not fall into them.
        final SwitchSection last = node.getSwitchSections().lastOrNullObject();
        if (!last.isNull() && !endsAbruptly(statements(last.getStatements()))) {
            final Statement first = last.getStatements().firstOrNullObject();
            (last.getStatements().hasSingleElement() && first instanceof BlockStatement ? ((BlockStatement) first).getStatements()
                                                                                        : last.getStatements())
                .add(new BreakStatement(Expression.MYSTERY_OFFSET));
        }

        final Expression selector = call.getArguments().firstOrNullObject();
        selector.remove();
        node.setExpression(selector);
        final boolean rejectsNull = rejectsNull(node, selector);
        final SwitchSection defaultSection = relabel(node, cases);
        if (defaultSection != null) {
            // A default label would dominate any pattern label which follows it.
            defaultSection.remove();
            node.getSwitchSections().add(defaultSection);
            if (!cases.hasNull && !rejectsNull) {
                acceptNull(defaultSection);
            }
            return;
        }
        // A non-exhaustive integer switch falls through on unmatched input (including null).
        final SwitchSection fallback = new SwitchSection();
        if (!cases.hasNull) {
            fallback.getCaseLabels().add(new CaseLabel(new NullReferenceExpression()));
        }
        fallback.getCaseLabels().add(new CaseLabel());
        fallback.getStatements().add(new BreakStatement(Expression.MYSTERY_OFFSET));
        node.getSwitchSections().add(fallback);
    }

    /** Writes the pattern and constant labels in place of their indexes, and returns the default section, if any. */
    private static SwitchSection relabel(final SwitchStatement node, final SwitchCases cases) {
        SwitchSection defaultSection = null;
        int i = 0;
        for (final SwitchSection section : node.getSwitchSections()) {
            if (cases.isDefault(i)) {
                defaultSection = section;
            }
            else {
                relabel(section.getCaseLabels().firstOrNullObject(), cases, i);
            }
            ++i;
        }
        return defaultSection;
    }

    private static void relabel(final CaseLabel label, final SwitchCases cases, final int i) {
        label.getExpression().remove();
        if (cases.patterns.get(i) == null) {
            label.setExpression(cases.constants.get(i));
            return;
        }
        label.setPattern(cases.patterns.get(i));
        if (cases.declarations.get(i) != null) {
            cases.declarations.get(i).remove();
        }
    }

    /** Whether a null check of the selector runs before {@code statement}, with at most declarations in between. */
    static boolean rejectsNull(final Statement statement, final Expression selector) {
        AstNode previous = statement.getPreviousSibling();
        while (previous instanceof VariableDeclarationStatement) {
            previous = previous.getPreviousSibling();
        }
        return previous instanceof Statement && isNullCheck((Statement) previous, selector);
    }

    /** Labels a default section {@code case null} as well: typeSwitch sends null there when nothing else claims it. */
    static void acceptNull(final SwitchSection fallback) {
        fallback.getCaseLabels().insertBefore(fallback.getCaseLabels().firstOrNullObject(), new CaseLabel(new NullReferenceExpression()));
    }

    private static boolean assigns(final AssignmentExpression assignment, final VariableInitializer result) {
        return assignment.getOperator() == AssignmentOperatorType.ASSIGN && assignment.getLeft() instanceof IdentifierExpression &&
               result.getName().equals(((IdentifierExpression) assignment.getLeft()).getIdentifier());
    }

    private static boolean isNullCheck(final Statement statement, final Expression selector) {
        if (!(statement instanceof ExpressionStatement) || !(((ExpressionStatement) statement).getExpression() instanceof InvocationExpression)) return false;
        final InvocationExpression call = (InvocationExpression) ((ExpressionStatement) statement).getExpression();
        final Object member = call.getUserData(Keys.MEMBER_REFERENCE);
        return member instanceof MethodReference && "java/util/Objects".equals(((MethodReference) member).getDeclaringType().getInternalName()) &&
               "requireNonNull".equals(((MethodReference) member).getName()) && call.getArguments().size() == 1 && selector.matches(call.getArguments().firstOrNullObject());
    }
}
