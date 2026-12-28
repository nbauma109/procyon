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
        // This transform only handles complete, ordered runs of distinct type labels, not guarded or constant patterns.
        final List<Object> labels = site.getBootstrapArguments();
        for (int i = 0; i < labels.size(); ++i) {
            if (!(labels.get(i) instanceof TypeReference)) return null;
            final TypeReference type = (TypeReference) labels.get(i);
            if (type.isPrimitive() || "java/lang/Object".equals(type.getInternalName())) return null;
            for (int j = 0; j < i; ++j) {
                if (MetadataHelper.isAssignableFrom((TypeReference) labels.get(j), type)) return null;
            }
        }
        final Object restart = ((PrimitiveExpression) call.getArguments().lastOrNullObject()).getValue();
        return Integer.valueOf(0).equals(restart) || Boolean.FALSE.equals(restart) ? call : null;
    }

    private static Integer index(final Expression value) {
        return value instanceof PrimitiveExpression && ((PrimitiveExpression) value).getValue() instanceof Integer ?
               (Integer) ((PrimitiveExpression) value).getValue() : null;
    }

    private static List<Statement> statements(final Iterable<Statement> source) {
        final List<Statement> list = toList(source);
        return list.size() == 1 && list.get(0) instanceof BlockStatement ? toList(((BlockStatement) list.get(0)).getStatements()) : list;
    }

    private static ParameterDeclaration binding(final InvocationExpression call, final Integer index, final List<Statement> body) {
        final List<Object> labels = call.getUserData(Keys.DYNAMIC_CALL_SITE).getBootstrapArguments();
        if (index == null || index < 0 || index >= labels.size() || !(labels.get(index) instanceof TypeReference) ||
            body.isEmpty() || !(body.get(0) instanceof VariableDeclarationStatement)) {
            return null;
        }
        final TypeReference expected = (TypeReference) labels.get(index);
        final VariableDeclarationStatement declaration = (VariableDeclarationStatement) body.get(0);
        final VariableInitializer variable = declaration.getVariables().firstOrNullObject();
        final TypeReference declared = declaration.getType().toTypeReference();
        if (declaration.getVariables().size() != 1 || declared == null || !expected.isEquivalentTo(declared) || expected.isPrimitive()) {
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
        final List<ParameterDeclaration> patterns = new ArrayList<>();
        final List<List<Statement>> bodies = new ArrayList<>();
        boolean hasDefault = false;
        int expectedIndex = 0;
        for (final SwitchExpressionArm arm : node.getArms()) {
            final List<Statement> body = statements(arm.getStatements());
            bodies.add(body);
            if (arm.getValues().isEmpty()) {
                hasDefault = true;
                patterns.add(null);
                continue;
            }
            final Integer labelIndex = index(arm.getValues().firstOrNullObject());
            if (hasDefault || !Integer.valueOf(expectedIndex++).equals(labelIndex)) return super.visitSwitchExpression(node, data);
            final ParameterDeclaration pattern = arm.getValues().size() == 1 ? binding(call, labelIndex, body) : null;
            if (pattern == null || ((VariableDeclarationStatement) body.get(0)).getVariables().firstOrNullObject().getInitializer() instanceof AssignmentExpression) {
                return super.visitSwitchExpression(node, data);
            }
            patterns.add(pattern);
        }
        if (!hasDefault || expectedIndex != call.getUserData(Keys.DYNAMIC_CALL_SITE).getBootstrapArguments().size()) {
            return super.visitSwitchExpression(node, data);
        }
        final Expression selector = call.getArguments().firstOrNullObject();
        selector.remove();
        node.setGoverningExpression(selector);
        int i = 0;
        for (final SwitchExpressionArm arm : node.getArms()) {
            final ParameterDeclaration pattern = patterns.get(i);
            final List<Statement> body = bodies.get(i++);
            if (pattern == null) {
                // typeSwitch returns -1 for null; without an explicit case it takes the default target.
                arm.getValues().add(new NullReferenceExpression());
                arm.setDefaultCase(true);
            } else {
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
        }
        return super.visitSwitchExpression(node, data);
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
        final Statement next = node.getNextSibling(BlockStatement.STATEMENT_ROLE);
        final Statement previous = node.getPreviousSibling(BlockStatement.STATEMENT_ROLE);
        final VariableDeclarationStatement resultDeclaration = previous instanceof VariableDeclarationStatement ? (VariableDeclarationStatement) previous : null;
        final VariableInitializer result = resultDeclaration != null && resultDeclaration.getVariables().size() == 1 ? resultDeclaration.getVariables().firstOrNullObject() : null;
        final boolean returns = result != null && result.getInitializer() instanceof NullReferenceExpression && next instanceof ReturnStatement &&
                                context.getCurrentMethod() != null && resultDeclaration.getType().toTypeReference() != null &&
                                resultDeclaration.getType().toTypeReference().isEquivalentTo(context.getCurrentMethod().getReturnType()) &&
                                ((ReturnStatement) next).getExpression() instanceof IdentifierExpression &&
                                result.getName().equals(((IdentifierExpression) ((ReturnStatement) next).getExpression()).getIdentifier());
        final List<ParameterDeclaration> patterns = new ArrayList<>();
        final List<List<Statement>> bodies = new ArrayList<>();
        final List<Expression> results = new ArrayList<>();
        boolean hasDefault = false;
        int expectedIndex = 0;
        for (final SwitchSection section : node.getSwitchSections()) {
            if (section.getCaseLabels().size() != 1) {
                return super.visitSwitchStatement(node, data);
            }
            final Expression label = section.getCaseLabels().firstOrNullObject().getExpression();
            final List<Statement> body = statements(section.getStatements());
            bodies.add(body);
            final Integer labelIndex = index(label);
            if (!label.isNull() && (hasDefault || !Integer.valueOf(expectedIndex++).equals(labelIndex))) return super.visitSwitchStatement(node, data);
            final ParameterDeclaration pattern = label.isNull() ? null : binding(call, labelIndex, body);
            if (label.isNull()) {
                hasDefault = true;
            } else if (pattern == null) {
                return super.visitSwitchStatement(node, data);
            }
            patterns.add(pattern);
            if (body.isEmpty() || !(body.get(body.size()-1) instanceof BreakStatement) ||
                !com.strobel.core.StringUtilities.isNullOrEmpty(((BreakStatement) body.get(body.size()-1)).getLabel()) ||
                !((BreakStatement) body.get(body.size()-1)).getValue().isNull()) {
                return super.visitSwitchStatement(node, data);
            }
            if (returns) {
                final Expression value;
                if (pattern != null && body.size() == 2) {
                    final Expression initializer = ((VariableDeclarationStatement) body.get(0)).getVariables().firstOrNullObject().getInitializer();
                    if (!(initializer instanceof AssignmentExpression) || !assigns((AssignmentExpression) initializer, result)) {
                        return super.visitSwitchStatement(node, data);
                    }
                    value = new IdentifierExpression(pattern.getName());
                } else if (body.size() == (pattern == null ? 2 : 3) && body.get(body.size()-2) instanceof ExpressionStatement) {
                    final Expression assignment = ((ExpressionStatement) body.get(body.size()-2)).getExpression();
                    if (!(assignment instanceof AssignmentExpression) || !assigns((AssignmentExpression) assignment, result)) {
                        return super.visitSwitchStatement(node, data);
                    }
                    value = ((AssignmentExpression) assignment).getRight().clone();
                    for (final AstNode part : value.getDescendantsAndSelf()) {
                        if (part instanceof IdentifierExpression && result.getName().equals(((IdentifierExpression) part).getIdentifier())) {
                            return super.visitSwitchStatement(node, data);
                        }
                    }
                } else {
                    return super.visitSwitchStatement(node, data);
                }
                results.add(value);
            } else if (pattern != null && ((VariableDeclarationStatement) body.get(0)).getVariables().firstOrNullObject().getInitializer() instanceof AssignmentExpression) {
                return super.visitSwitchStatement(node, data);
            }
        }
        if (expectedIndex != call.getUserData(Keys.DYNAMIC_CALL_SITE).getBootstrapArguments().size()) return super.visitSwitchStatement(node, data);
        final Expression selector = call.getArguments().firstOrNullObject();
        if (returns && hasDefault) {
            final SwitchExpression expression = new SwitchExpression(node.getOffset());
            expression.setGoverningExpression(selector.clone());
            // Preserve a preceding explicit null check. Otherwise represent the bootstrap's null-to-default behavior.
            final Statement check = resultDeclaration.getPreviousSibling(BlockStatement.STATEMENT_ROLE);
            final boolean rejectsNull = isNullCheck(check, selector);
            for (int i = 0; i < patterns.size(); ++i) {
                final SwitchExpressionArm arm = new SwitchExpressionArm();
                if (patterns.get(i) != null) {
                    arm.setPattern(patterns.get(i));
                } else {
                    arm.setDefaultCase(true);
                    if (!rejectsNull) arm.getValues().add(new NullReferenceExpression());
                }
                arm.getStatements().add(new ExpressionStatement(results.get(i)));
                expression.getArms().add(arm);
            }
            if (rejectsNull) check.remove();
            resultDeclaration.remove();
            node.remove();
            ((ReturnStatement) next).setExpression(expression);
            return null;
        }
        if (returns || hasDefault) {
            return super.visitSwitchStatement(node, data);
        }
        selector.remove();
        node.setExpression(selector);
        int i = 0;
        for (final SwitchSection section : node.getSwitchSections()) {
            final ParameterDeclaration pattern = patterns.get(i);
            final CaseLabel label = section.getCaseLabels().firstOrNullObject();
            label.getExpression().remove();
            label.setPattern(pattern);
            bodies.get(i++).get(0).remove();
        }
        // A non-exhaustive integer switch falls through on unmatched input (including null).
        final SwitchSection fallback = new SwitchSection();
        fallback.getCaseLabels().add(new CaseLabel(new NullReferenceExpression()));
        fallback.getCaseLabels().add(new CaseLabel());
        fallback.getStatements().add(new BreakStatement(Expression.MYSTERY_OFFSET));
        node.getSwitchSections().add(fallback);
        return super.visitSwitchStatement(node, data);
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
