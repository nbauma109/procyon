package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.decompiler.DecompilerContext;
import com.strobel.assembler.metadata.LanguageFeature;
import com.strobel.decompiler.languages.java.ast.*;

import java.util.ArrayList;
import java.util.List;

import static com.strobel.core.CollectionUtilities.*;

/**
 * Rebuilds the {@code try}-with-resources statements which the Eclipse compiler generates.  It keeps
 * the exception of the statement and of the resources in variables which a handler around them sets,
 * and which decompiles to the following {@code finally} block, where {@code s} is never assigned:
 *
 * <pre>
 * finally {
 *     if (primary == null) { Throwable s; primary = s; }
 *     else { Throwable s; if (primary != s) { primary.addSuppressed(s); } }
 * }
 * </pre>
 */
public class EclipseTryWithResourcesTransform extends ContextTrackingVisitor<Void> {
    private final List<VariableDeclarationStatement> _primaryDeclarations = new ArrayList<>();

    public EclipseTryWithResourcesTransform(final DecompilerContext context) {
        super(context);
    }

    @Override
    public void run(final AstNode compilationUnit) {
        if (!context.isSupported(LanguageFeature.TRY_WITH_RESOURCES)) {
            return;
        }

        super.run(compilationUnit);

        for (final VariableDeclarationStatement declaration : _primaryDeclarations) {
            removeIfUnused(declaration);
        }
    }

    @Override
    public Void visitTryCatchStatement(final TryCatchStatement node, final Void data) {
        final String primary = primaryVariable(node);

        if (primary != null && node.getParent() instanceof BlockStatement) {
            final Statement replacement = rewrite(node, primary);

            if (replacement != null) {
                return replacement.acceptVisitor(this, data);
            }
        }

        if (primary == null && isNestedInResources(node)) {
            final Statement replacement = rewriteNested(node);

            if (replacement != null) {
                return replacement.acceptVisitor(this, data);
            }
        }

        return super.visitTryCatchStatement(node, data);
    }

    private static boolean isNestedInResources(final TryCatchStatement node) {
        return any(
            node.getAncestors(TryCatchStatement.class),
            ancestor -> !ancestor.getDeclaredResources().isEmpty()
        );
    }

    /**
     * A statement nested in another one which shares its handler loses its own {@code finally} block,
     * which is left empty.
     */
    private Statement rewriteNested(final TryCatchStatement node) {
        if (!(node.getParent() instanceof BlockStatement) ||
            !node.getCatchClauses().isEmpty() ||
            !node.getDeclaredResources().isEmpty() ||
            !node.getFinallyBlock().getStatements().isEmpty()) {

            return null;
        }

        final Level level = matchLevel(toList(node.getTryBlock().getStatements()));

        return level != null ? replace(node, level) : null;
    }

    private Statement rewrite(final TryCatchStatement node, final String primary) {
        final VariableDeclarationStatement declaration = findDeclaration(node, primary);

        if (!node.getDeclaredResources().isEmpty()) {
            node.getFinallyBlock().remove();
            addPrimaryDeclaration(declaration);
            return node;
        }

        final List<Statement> statements = toList(node.getTryBlock().getStatements());

        if (statements.size() == 1 && isTryWithResources(statements.get(0))) {
            // an empty body, which is already a statement of its own
            final Statement statement = statements.get(0);

            statement.remove();
            node.replaceWith(statement);
            addPrimaryDeclaration(declaration);

            return statement;
        }

        final Level level = matchLevel(statements);

        if (level == null) {
            return null;
        }

        final Statement result = replace(node, level);

        addPrimaryDeclaration(declaration);

        return result;
    }

    private static Statement replace(final TryCatchStatement node, final Level level) {
        for (final AstNode resource : level.resources) {
            stripCloseBeforeExit(level.body, resourceName(resource));
        }

        final Statement result = createTryWithResources(level);
        final BlockStatement parent = (BlockStatement) node.getParent();

        parent.insertChildBefore(node, result, BlockStatement.STATEMENT_ROLE);

        for (final Statement statement : level.rest) {
            statement.remove();
            parent.insertChildBefore(node, statement, BlockStatement.STATEMENT_ROLE);
        }

        node.remove();

        return result;
    }

    private static boolean isTryWithResources(final Statement statement) {
        if (!(statement instanceof TryCatchStatement)) {
            return false;
        }

        final TryCatchStatement tryStatement = (TryCatchStatement) statement;

        return !tryStatement.getDeclaredResources().isEmpty() || !tryStatement.getExternalResources().isEmpty();
    }

    private static final class Level {
        /** Declarations of resources, or the names of existing variables. */
        final List<AstNode> resources = new ArrayList<>();
        final List<Statement> rest = new ArrayList<>();
        BlockStatement body;
    }

    /**
     * Matches one resource, and those nested in it.  A resource is either declared before the statement
     * which closes it, or, in {@code try (variable)}, an existing variable which only that statement closes.
     */
    private Level matchLevel(final List<Statement> statements) {
        final boolean declared = statements.size() >= 2 && statements.get(0) instanceof VariableDeclarationStatement;
        final int position = declared ? 1 : 0;

        if (statements.size() <= position || !isPlainTry(statements.get(position))) {
            return null;
        }

        final TryCatchStatement inner = (TryCatchStatement) statements.get(position);

        final List<Statement> cleanup = cleanupOf(inner);
        final AstNode resource = declared ? statements.get(0) : existingResource(cleanup);
        final String name = resource != null ? resourceName(resource) : null;

        if (name == null) {
            return null;
        }

        final Level level = matchContent(inner, cleanup, name);

        if (level == null) {
            return null;
        }

        level.resources.add(0, declared ? resource : resource.clone());
        level.rest.addAll(statements.subList(position + 1, statements.size()));

        return level;
    }

    private static boolean isPlainTry(final Statement statement) {
        if (!(statement instanceof TryCatchStatement) || isTryWithResources(statement)) {
            return false;
        }

        return ((TryCatchStatement) statement).getCatchClauses().isEmpty();
    }

    /**
     * Matches what a statement which closes a resource contains: the body, or the nested resources.
     */
    private Level matchContent(final TryCatchStatement statement, final List<Statement> cleanup, final String name) {
        if (cleanup.size() == 1 && isClose(cleanup.get(0), name)) {
            final Level level = new Level();

            level.body = statement.getTryBlock();
            return level;
        }

        // The handler of a resource in the middle can look like a copy of the one around it, and is
        // then removed, leaving its finally block empty.
        final boolean nests = cleanup.size() == 2 && isBookkeeping(cleanup.get(0)) != null && isClose(cleanup.get(1), name) ||
                              cleanup.isEmpty() && closesAfterNested(statement, name);

        if (!nests) {
            return null;
        }

        final Level level = matchLevel(toList(statement.getTryBlock().getStatements()));

        return level != null && removeTrailingClose(level.rest, name) ? level : null;
    }

    /**
     * The statements of a {@code finally} block, without the declarations of exceptions which are only
     * used there.
     */
    private static List<Statement> cleanupOf(final TryCatchStatement node) {
        final List<Statement> statements = new ArrayList<>(toList(node.getFinallyBlock().getStatements()));

        while (!statements.isEmpty() && isNullDeclaration(statements.get(0))) {
            statements.remove(0);
        }

        return statements;
    }

    private static boolean isNullDeclaration(final Statement statement) {
        return statement instanceof VariableDeclarationStatement &&
               ((VariableDeclarationStatement) statement).getVariables().firstOrNullObject().getInitializer() instanceof NullReferenceExpression;
    }

    private IdentifierExpression existingResource(final List<Statement> cleanup) {
        if (!context.isSupported(LanguageFeature.TRY_EXPRESSION_RESOURCE)) {
            return null;
        }

        final Statement close = lastOrDefault(cleanup);

        if (!(close instanceof IfElseStatement) ||
            !(((IfElseStatement) close).getCondition() instanceof BinaryOperatorExpression)) {

            return null;
        }

        final Expression tested = ((BinaryOperatorExpression) ((IfElseStatement) close).getCondition()).getLeft();

        return tested instanceof IdentifierExpression ? (IdentifierExpression) tested : null;
    }

    private static boolean closesAfterNested(final TryCatchStatement statement, final String name) {
        return any(
            statement.getTryBlock().getStatements(),
            s -> s instanceof IfElseStatement && isNotNullTest(((IfElseStatement) s).getCondition(), name)
        );
    }

    /**
     * Removes the {@code close} of a resource which follows the statements nested in it.  The Eclipse
     * compiler may copy what follows it, such as a {@code return}, into the {@code if} statement.
     */
    private static boolean removeTrailingClose(final List<Statement> rest, final String name) {
        final Statement first = firstOrDefault(rest);

        if (!(first instanceof IfElseStatement) || !isNotNullTest(((IfElseStatement) first).getCondition(), name)) {
            return true;
        }

        final IfElseStatement ifElse = (IfElseStatement) first;

        if (!(ifElse.getTrueStatement() instanceof BlockStatement) || !isEmpty(ifElse.getFalseStatement())) {
            return false;
        }

        final List<Statement> copied = toList(((BlockStatement) ifElse.getTrueStatement()).getStatements());

        if (copied.isEmpty() || !isCloseCall(copied.get(0), name)) {
            return true;
        }

        for (int i = 1; i < copied.size(); i++) {
            if (i >= rest.size() || !copied.get(i).matches(rest.get(i))) {
                return false;
            }
        }

        rest.remove(0);
        return true;
    }

    /**
     * Removes what closes a resource before a jump out of the body, which the statement does itself.
     */
    private static void stripCloseBeforeExit(final BlockStatement body, final String name) {
        final List<Statement> redundant = new ArrayList<>();

        for (final AstNode node : body.getDescendantsAndSelf()) {
            if (node instanceof Statement && isClose((Statement) node, name)) {
                if (isJump(nextAfterConditionals(node))) {
                    redundant.add((Statement) node);
                }
            }
            else if (node instanceof IfElseStatement && isNullJump((IfElseStatement) node, name)) {
                addInvertedClose((IfElseStatement) node, name, redundant);
            }
        }

        for (final Statement statement : redundant) {
            statement.remove();
        }
    }

    private static AstNode nextAfterConditionals(final AstNode node) {
        AstNode next = node.getNextSibling();

        while (next instanceof IfElseStatement) {
            next = next.getNextSibling();
        }

        return next;
    }

    /**
     * Handles the inverted form, where a null resource jumps out first and the close is followed by the same jump.
     */
    private static void addInvertedClose(final IfElseStatement nullJump, final String name, final List<Statement> redundant) {
        final AstNode close = nullJump.getNextSibling();

        if (close instanceof Statement &&
            isCloseCall((Statement) close, name) &&
            close.getNextSibling() instanceof Statement &&
            close.getNextSibling().matches(onlyStatement(nullJump.getTrueStatement()))) {

            redundant.add(nullJump);
            redundant.add((Statement) close);
        }
    }

    private static boolean isJump(final AstNode node) {
        return node instanceof ReturnStatement ||
               node instanceof BreakStatement ||
               node instanceof ContinueStatement;
    }

    private static boolean isNullJump(final IfElseStatement ifElse, final String name) {
        if (!(ifElse.getCondition() instanceof BinaryOperatorExpression) || !isEmpty(ifElse.getFalseStatement())) {
            return false;
        }

        final BinaryOperatorExpression test = (BinaryOperatorExpression) ifElse.getCondition();

        return test.getOperator() == BinaryOperatorType.EQUALITY &&
               isIdentifier(test.getLeft(), name) &&
               test.getRight() instanceof NullReferenceExpression &&
               isJump(onlyStatement(ifElse.getTrueStatement()));
    }

    private static Statement createTryWithResources(final Level level) {
        BlockStatement body = level.body;
        TryCatchStatement result = null;

        for (int i = level.resources.size() - 1; i >= 0; i--) {
            final AstNode resource = level.resources.get(i);

            if (result != null) {
                body = new BlockStatement(result);
            }

            result = new TryCatchStatement(Expression.MYSTERY_OFFSET);
            resource.remove();
            body.remove();

            if (resource instanceof VariableDeclarationStatement) {
                result.getDeclaredResources().add((VariableDeclarationStatement) resource);
            }
            else {
                result.getExternalResources().add((IdentifierExpression) resource);
            }

            result.setTryBlock(body);
        }

        return result;
    }

    private static String resourceName(final AstNode resource) {
        return resource instanceof VariableDeclarationStatement
               ? resourceName((VariableDeclarationStatement) resource)
               : ((IdentifierExpression) resource).getIdentifier();
    }

    private static String resourceName(final VariableDeclarationStatement declaration) {
        if (declaration.getVariables().size() != 1) {
            return null;
        }

        final VariableInitializer variable = declaration.getVariables().firstOrNullObject();

        return variable.getInitializer().isNull() ? null : variable.getName();
    }

    private static boolean isIdentifier(final AstNode node, final String name) {
        return node instanceof IdentifierExpression && ((IdentifierExpression) node).getIdentifier().equals(name);
    }

    private static boolean isEmpty(final Statement statement) {
        return statement.isNull() ||
               statement instanceof BlockStatement && ((BlockStatement) statement).getStatements().isEmpty();
    }

    private static boolean isNotNullTest(final Expression condition, final String name) {
        if (!(condition instanceof BinaryOperatorExpression)) {
            return false;
        }

        final BinaryOperatorExpression test = (BinaryOperatorExpression) condition;

        return test.getOperator() == BinaryOperatorType.INEQUALITY &&
               isIdentifier(test.getLeft(), name) &&
               test.getRight() instanceof NullReferenceExpression;
    }

    private static Expression expressionOf(final Statement statement) {
        return statement instanceof ExpressionStatement ? ((ExpressionStatement) statement).getExpression()
                                                        : Expression.NULL;
    }

    private static boolean isCall(final Statement statement, final String target, final String method, final int arguments) {
        final Expression expression = expressionOf(statement);

        if (!(expression instanceof InvocationExpression)) {
            return false;
        }

        final InvocationExpression invocation = (InvocationExpression) expression;

        if (!(invocation.getTarget() instanceof MemberReferenceExpression) ||
            invocation.getArguments().size() != arguments) {

            return false;
        }

        final MemberReferenceExpression member = (MemberReferenceExpression) invocation.getTarget();

        return member.getMemberName().equals(method) && isIdentifier(member.getTarget(), target);
    }

    private static boolean isCloseCall(final Statement statement, final String name) {
        return isCall(statement, name, "close", 0);
    }

    private static Statement onlyStatement(final Statement block) {
        if (!(block instanceof BlockStatement)) {
            return block;
        }

        final List<Statement> statements = toList(((BlockStatement) block).getStatements());

        return statements.size() == 1 ? statements.get(0) : Statement.NULL;
    }

    private static boolean isClose(final Statement statement, final String name) {
        if (!(statement instanceof IfElseStatement)) {
            return false;
        }

        final IfElseStatement ifElse = (IfElseStatement) statement;

        return isNotNullTest(ifElse.getCondition(), name) &&
               isEmpty(ifElse.getFalseStatement()) &&
               isCloseCall(onlyStatement(ifElse.getTrueStatement()), name);
    }

    private static String primaryVariable(final TryCatchStatement node) {
        if (!node.getCatchClauses().isEmpty()) {
            return null;
        }

        final List<Statement> statements = cleanupOf(node);

        return statements.size() == 1 ? isBookkeeping(statements.get(0)) : null;
    }

    /**
     * The statement which follows the declaration of the caught exception in a branch of the test.
     */
    private static Statement afterDeclaration(final Statement branch) {
        if (!(branch instanceof BlockStatement)) {
            return Statement.NULL;
        }

        final List<Statement> statements = toList(((BlockStatement) branch).getStatements());

        if (statements.size() == 2 && statements.get(0) instanceof VariableDeclarationStatement) {
            return statements.get(1);
        }

        return statements.size() == 1 ? statements.get(0) : Statement.NULL;
    }

    /**
     * Returns the name of the primary exception if a statement keeps it and suppresses the others.
     */
    private static String isBookkeeping(final Statement statement) {
        if (!(statement instanceof IfElseStatement)) {
            return null;
        }

        final IfElseStatement ifElse = (IfElseStatement) statement;

        if (!(ifElse.getCondition() instanceof BinaryOperatorExpression)) {
            return null;
        }

        final BinaryOperatorExpression test = (BinaryOperatorExpression) ifElse.getCondition();

        if (test.getOperator() != BinaryOperatorType.EQUALITY ||
            !(test.getLeft() instanceof IdentifierExpression) ||
            !(test.getRight() instanceof NullReferenceExpression)) {

            return null;
        }

        final String primary = ((IdentifierExpression) test.getLeft()).getIdentifier();
        final Expression assignment = expressionOf(afterDeclaration(ifElse.getTrueStatement()));
        final Statement suppress = afterDeclaration(ifElse.getFalseStatement());

        if (!(assignment instanceof AssignmentExpression) ||
            !isIdentifier(((AssignmentExpression) assignment).getLeft(), primary) ||
            !(suppress instanceof IfElseStatement) ||
            !isCall(onlyStatement(((IfElseStatement) suppress).getTrueStatement()), primary, "addSuppressed", 1)) {

            return null;
        }

        return primary;
    }

    private static VariableDeclarationStatement findDeclaration(final AstNode node, final String name) {
        for (AstNode n = node; n != null; n = n.getParent()) {
            for (AstNode sibling = n.getPreviousSibling(); sibling != null; sibling = sibling.getPreviousSibling()) {
                if (sibling instanceof VariableDeclarationStatement &&
                    name.equals(((VariableDeclarationStatement) sibling).getVariables().firstOrNullObject().getName())) {

                    return (VariableDeclarationStatement) sibling;
                }
            }
        }
        return null;
    }

    private void addPrimaryDeclaration(final VariableDeclarationStatement declaration) {
        if (declaration != null && !_primaryDeclarations.contains(declaration)) {
            _primaryDeclarations.add(declaration);
        }
    }

    private static void removeIfUnused(final VariableDeclarationStatement declaration) {
        final AstNode scope = declaration.getParent();
        final String name = declaration.getVariables().firstOrNullObject().getName();

        if (scope == null) {
            return;
        }

        for (final AstNode node : scope.getDescendantsAndSelf()) {
            if (isIdentifier(node, name)) {
                return;
            }
        }

        declaration.remove();
    }
}
