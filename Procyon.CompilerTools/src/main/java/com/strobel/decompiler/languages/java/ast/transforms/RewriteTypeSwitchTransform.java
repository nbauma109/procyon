package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.*;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;

import java.util.ArrayList;
import java.util.List;

import static com.strobel.core.CollectionUtilities.toList;

/** Recover unguarded Java 21 type switches before the generic invokedynamic fallback runs. */
public final class RewriteTypeSwitchTransform extends ContextTrackingVisitor<Void> {
    public RewriteTypeSwitchTransform(final DecompilerContext context) {
        super(context);
    }

    private boolean supported() {
        final CompilerTarget forced = context.getSettings().getForcedCompilerTarget();
        return context.getCurrentType() != null &&
               (forced != null ? forced : context.getCurrentType().getCompilerTarget()).compareTo(CompilerTarget.JDK21) >= 0;
    }

    private static InvocationExpression typeSwitch(final Expression expression) {
        if (!(expression instanceof InvocationExpression)) {
            return null;
        }
        final InvocationExpression call = (InvocationExpression) expression;
        final DynamicCallSite site = call.getUserData(Keys.DYNAMIC_CALL_SITE);
        if (site == null || !"typeSwitch".equals(site.getBootstrapMethod().getName()) ||
            !"java/lang/runtime/SwitchBootstraps".equals(site.getBootstrapMethod().getDeclaringType().getInternalName()) ||
            call.getArguments().size() != 2 || !(call.getArguments().firstOrNullObject() instanceof IdentifierExpression) ||
            !(call.getArguments().lastOrNullObject() instanceof PrimitiveExpression)) {
            return null;
        }
        final Object restart = ((PrimitiveExpression) call.getArguments().lastOrNullObject()).getValue();
        return isOrderedTypeList(site.getBootstrapArguments()) &&
               (Integer.valueOf(0).equals(restart) || Boolean.FALSE.equals(restart)) ? call : null;
    }

    // Only complete, ordered runs of distinct type labels, not guarded or constant patterns.
    private static boolean isOrderedTypeList(final List<Object> labels) {
        for (int i = 0; i < labels.size(); ++i) {
            if (!(labels.get(i) instanceof TypeReference)) {
                return false;
            }
            final TypeReference type = (TypeReference) labels.get(i);
            if (type.isPrimitive() || "java/lang/Object".equals(type.getInternalName()) || isDominated(labels, i, type)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isDominated(final List<Object> labels, final int index, final TypeReference type) {
        for (int j = 0; j < index; ++j) {
            if (MetadataHelper.isAssignableFrom((TypeReference) labels.get(j), type)) {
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

    private static ParameterDeclaration binding(final InvocationExpression call, final int index, final List<Statement> body) {
        final DynamicCallSite site = call.getUserData(Keys.DYNAMIC_CALL_SITE);
        if (site == null) {
            return null;
        }
        final List<Object> labels = site.getBootstrapArguments();
        if (index < 0 || index >= labels.size() || !(labels.get(index) instanceof TypeReference) ||
            body.isEmpty() || !(body.get(0) instanceof VariableDeclarationStatement)) {
            return null;
        }
        final TypeReference expected = (TypeReference) labels.get(index);
        final VariableDeclarationStatement declaration = (VariableDeclarationStatement) body.get(0);
        final TypeReference declared = declaration.getType().toTypeReference();
        if (declaration.getVariables().size() != 1 || declared == null || !expected.isEquivalentTo(declared) || expected.isPrimitive()) {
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
        if (!(initializer instanceof CastExpression) || ((CastExpression) initializer).getType().toTypeReference() == null ||
            !expected.isEquivalentTo(((CastExpression) initializer).getType().toTypeReference()) ||
            !call.getArguments().firstOrNullObject().matches(((CastExpression) initializer).getExpression())) {
            return null;
        }
        return new ParameterDeclaration(variable.getName(), declaration.getType().clone());
    }

    @Override
    public Void visitSwitchExpression(final SwitchExpression node, final Void data) {
        if (!supported()) {
            return super.visitSwitchExpression(node, data);
        }
        final InvocationExpression call = typeSwitch(node.getGoverningExpression());
        if (call == null) {
            return super.visitSwitchExpression(node, data);
        }
        final SwitchCases cases = expressionCases(node, call);
        if (cases != null) {
            final Expression selector = call.getArguments().firstOrNullObject();
            selector.remove();
            node.setGoverningExpression(selector);
            int i = 0;
            for (final SwitchExpressionArm arm : node.getArms()) {
                rewriteArm(arm, cases.patterns.get(i), cases.bodies.get(i));
                ++i;
            }
        }
        return super.visitSwitchExpression(node, data);
    }

    private static final class SwitchCases {
        final List<ParameterDeclaration> patterns = new ArrayList<>();
        final List<List<Statement>> bodies = new ArrayList<>();
        final List<Expression> results = new ArrayList<>();
        boolean hasDefault;
        int expectedIndex;

        boolean complete(final InvocationExpression call) {
            final DynamicCallSite site = call.getUserData(Keys.DYNAMIC_CALL_SITE);
            return site != null && expectedIndex == site.getBootstrapArguments().size();
        }

        boolean acceptsIndex(final Integer index) {
            return !hasDefault && Integer.valueOf(expectedIndex++).equals(index);
        }

        void add(final ParameterDeclaration pattern, final List<Statement> body) {
            patterns.add(pattern);
            bodies.add(body);
            hasDefault |= pattern == null;
        }
    }

    private static SwitchCases expressionCases(final SwitchExpression node, final InvocationExpression call) {
        final SwitchCases cases = new SwitchCases();
        for (final SwitchExpressionArm arm : node.getArms()) {
            final List<Statement> body = statements(arm.getStatements());
            if (arm.getValues().isEmpty()) {
                cases.add(null, body);
                continue;
            }
            final Integer labelIndex = index(arm.getValues().firstOrNullObject());
            if (labelIndex == null || !cases.acceptsIndex(labelIndex) || arm.getValues().size() != 1) {
                return null;
            }
            final ParameterDeclaration pattern = binding(call, labelIndex, body);
            if (pattern == null || bindingInitializer(body) instanceof AssignmentExpression) {
                return null;
            }
            cases.add(pattern, body);
        }
        return cases.hasDefault && cases.complete(call) ? cases : null;
    }

    private static Expression bindingInitializer(final List<Statement> body) {
        return ((VariableDeclarationStatement) body.get(0)).getVariables().firstOrNullObject().getInitializer();
    }

    private static void rewriteArm(final SwitchExpressionArm arm, final ParameterDeclaration pattern, final List<Statement> body) {
        if (pattern == null) {
            // typeSwitch returns -1 for null; without an explicit case it takes the default target.
            arm.getValues().add(new NullReferenceExpression());
            arm.setDefaultCase(true);
            return;
        }
        arm.getValues().clear();
        arm.setPattern(pattern);
        body.get(0).remove();
        if (body.size() == 2 && body.get(1) instanceof BreakStatement && !((BreakStatement) body.get(1)).getValue().isNull()) {
            final Expression result = ((BreakStatement) body.get(1)).getValue();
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
        final InvocationExpression call = typeSwitch(node.getExpression());
        if (call == null || !(node.getParent() instanceof BlockStatement)) {
            return super.visitSwitchStatement(node, data);
        }
        final VariableDeclarationStatement resultDeclaration = returnDeclaration(node);
        final VariableInitializer result = resultDeclaration != null ? resultDeclaration.getVariables().firstOrNullObject() : null;
        final SwitchCases cases = statementCases(node, call, result);
        if (cases == null) {
            return super.visitSwitchStatement(node, data);
        }
        if (resultDeclaration != null && cases.hasDefault) {
            rewriteReturn(node, call, resultDeclaration, cases);
            return null;
        }
        if (resultDeclaration == null && !cases.hasDefault) {
            rewriteStatement(node, call, cases);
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

    private static SwitchCases statementCases(final SwitchStatement node, final InvocationExpression call,
                                             final VariableInitializer result) {
        final SwitchCases cases = new SwitchCases();
        for (final SwitchSection section : node.getSwitchSections()) {
            if (!addStatementCase(cases, section, call, result)) {
                return null;
            }
        }
        return cases.complete(call) ? cases : null;
    }

    private static boolean addStatementCase(final SwitchCases cases, final SwitchSection section,
                                            final InvocationExpression call, final VariableInitializer result) {
        if (section.getCaseLabels().size() != 1) {
            return false;
        }
        final Expression label = section.getCaseLabels().firstOrNullObject().getExpression();
        final List<Statement> body = statements(section.getStatements());
        if (!endsWithPlainBreak(body)) {
            return false;
        }
        final ParameterDeclaration pattern;
        if (label.isNull()) {
            pattern = null;
        } else {
            final Integer labelIndex = index(label);
            if (labelIndex == null || !cases.acceptsIndex(labelIndex)) {
                return false;
            }
            pattern = binding(call, labelIndex, body);
            if (pattern == null) {
                return false;
            }
        }
        if (!addCaseResult(cases, body, pattern, result)) {
            return false;
        }
        cases.add(pattern, body);
        return true;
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
        for (int i = 0; i < cases.patterns.size(); ++i) {
            final SwitchExpressionArm arm = new SwitchExpressionArm();
            if (cases.patterns.get(i) != null) {
                arm.setPattern(cases.patterns.get(i));
            } else {
                arm.setDefaultCase(true);
                if (!rejectsNull) arm.getValues().add(new NullReferenceExpression());
            }
            arm.getStatements().add(new ExpressionStatement(cases.results.get(i)));
            expression.getArms().add(arm);
        }
        if (rejectsNull) check.remove();
        resultDeclaration.remove();
        node.remove();
        next.setExpression(expression);
    }

    private static void rewriteStatement(final SwitchStatement node, final InvocationExpression call, final SwitchCases cases) {
        final Expression selector = call.getArguments().firstOrNullObject();
        selector.remove();
        node.setExpression(selector);
        int i = 0;
        for (final SwitchSection section : node.getSwitchSections()) {
            final CaseLabel label = section.getCaseLabels().firstOrNullObject();
            label.getExpression().remove();
            label.setPattern(cases.patterns.get(i));
            cases.bodies.get(i++).get(0).remove();
        }
        // A non-exhaustive integer switch falls through on unmatched input (including null).
        final SwitchSection fallback = new SwitchSection();
        fallback.getCaseLabels().add(new CaseLabel(new NullReferenceExpression()));
        fallback.getCaseLabels().add(new CaseLabel());
        fallback.getStatements().add(new BreakStatement(Expression.MYSTERY_OFFSET));
        node.getSwitchSections().add(fallback);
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
