/*
 * NewTryWithResourcesTransform.java
 *
 * Copyright (c) 2013 Mike Strobel
 *
 * This source code is based on Mono.Cecil from Jb Evain, Copyright (c) Jb Evain;
 * and ILSpy/ICSharpCode from SharpDevelop, Copyright (c) AlphaSierraPapa.
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.ir.ExceptionHandler;
import com.strobel.assembler.ir.Instruction;
import com.strobel.assembler.metadata.Flags;
import com.strobel.assembler.metadata.LanguageFeature;
import com.strobel.assembler.metadata.MethodBody;
import com.strobel.assembler.metadata.ParameterDefinition;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.core.StringUtilities;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.ast.Variable;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.patterns.*;
import com.strobel.decompiler.semantics.ResolveResult;

import java.util.ArrayList;
import java.util.List;

import static com.strobel.core.CollectionUtilities.*;
import static com.strobel.core.Comparer.coalesce;
import static com.strobel.decompiler.languages.java.ast.transforms.ConvertLoopsTransform.*;

public class NewTryWithResourcesTransform extends ContextTrackingVisitor<Void> {
    private static final String RESOURCE_TO_DISPOSE_NAME = "resourceToDispose";
    private static final String ERROR_NAME = "error";
    private static final String RESOURCE_NAME = "resource";
    private static final String RESOURCE_DISPOSAL_NAME = "resourceDisposal";
    private static final String CLOSE_NAME = "close";

    private final Statement _resourceDeclaration;
    private final TryCatchStatement _tryPattern;
    private final JavaResolver _resolver;

    private AstBuilder _builder;

    public NewTryWithResourcesTransform(final DecompilerContext context) {
        super(context);

        _resolver = new JavaResolver(context);

        final VariableDeclarationStatement rv = new VariableDeclarationStatement(
            new AnyNode().toType(),
            Pattern.ANY_STRING,
            new AnyNode().toExpression()
        );

        rv.setAnyModifiers(true);

        _resourceDeclaration = new Choice(new NamedNode(RESOURCE_NAME, rv),
                                          new NamedNode("assignment",
                                                        new ExpressionStatement(
                                                            new AssignmentExpression(new NamedNode(RESOURCE_NAME,
                                                                                                   new IdentifierExpression(Pattern.ANY_STRING)).toExpression(),
                                                                                     new NamedNode("resourceInitializer", new AnyNode()).toExpression())
                                                        ))).toStatement();

        final TryCatchStatement tryPattern = new TryCatchStatement(Expression.MYSTERY_OFFSET);

        final TryCatchStatement nestedTryWithResourceDisposal = new TryCatchStatement();

        nestedTryWithResourceDisposal.setTryBlock(new AnyNode().toBlockStatement());
        nestedTryWithResourceDisposal.getCatchClauses().add(new Repeat(new AnyNode()).toCatchClause());

        final Expression resourceReference = new Choice(new DeclaredVariableBackReference(RESOURCE_NAME),
                                                        new IdentifierBackReference(RESOURCE_NAME)).toExpression();

        nestedTryWithResourceDisposal.setFinallyBlock(
            new BlockStatement(
                new Repeat(new AnyNode()).toStatement(),
                new NamedNode(
                    RESOURCE_DISPOSAL_NAME,
                    new Choice(
                        new ExpressionStatement(resourceReference.invoke(CLOSE_NAME)),
                        new IfElseStatement(
                            Expression.MYSTERY_OFFSET,
                            new BinaryOperatorExpression(resourceReference.clone(),
                                                         BinaryOperatorType.INEQUALITY,
                                                         new NullReferenceExpression()),
                            new BlockStatement(new ExpressionStatement(resourceReference.clone().invoke(CLOSE_NAME)))
                        )
                    )
                ).toStatement()
            )
        );

        final BlockStatement tryContent = new NamedNode(
            "tryContent",
            new BlockStatement(
                new Repeat(new AnyNode()).toStatement(),
                new Choice(
                    new NamedNode(
                        RESOURCE_DISPOSAL_NAME,
                        new Choice(
                            new ExpressionStatement(resourceReference.clone().invoke(CLOSE_NAME)),
                            new IfElseStatement(
                                Expression.MYSTERY_OFFSET,
                                new BinaryOperatorExpression(resourceReference.clone(),
                                                             BinaryOperatorType.INEQUALITY,
                                                             new NullReferenceExpression()),
                                new BlockStatement(new ExpressionStatement(resourceReference.clone().invoke(CLOSE_NAME)))
                            )
                        )
                    ),
                    nestedTryWithResourceDisposal
                ).toStatement(),
                new Repeat(
                    new NamedNode(
                        "outerResourceDisposal",
                        new Choice(
                            new IfElseStatement(
                                Expression.MYSTERY_OFFSET,
                                new BinaryOperatorExpression(new NamedNode("otherId",
                                                                           new IdentifierExpression(Pattern.ANY_STRING)).toExpression(),
                                                             BinaryOperatorType.INEQUALITY,
                                                             new NullReferenceExpression()),
                                new BlockStatement(new ExpressionStatement(new IdentifierBackReference("otherId").toExpression().invoke(CLOSE_NAME)))
                            ),
                            new ExpressionStatement(new IdentifierExpression(Pattern.ANY_STRING).invoke(CLOSE_NAME))
                        ).toStatement()
                    )
                ).toStatement(),
                new OptionalNode(new AnyNode("finalStatement")).toStatement()
            )
        ).toBlockStatement();

        tryPattern.setTryBlock(tryContent);

        final TryCatchStatement disposeTry = new TryCatchStatement(Expression.MYSTERY_OFFSET);

        disposeTry.setTryBlock(
            new BlockStatement(
                new ExpressionStatement(new NamedNode(RESOURCE_TO_DISPOSE_NAME, resourceReference.clone()).toExpression().invoke(CLOSE_NAME))
            )
        );

        final Expression outerException = new NamedNode(ERROR_NAME, new IdentifierExpression(Pattern.ANY_STRING)).toExpression();

        final CatchClause disposeCatch = new CatchClause(
            new BlockStatement(
                new ExpressionStatement(
                    outerException.invoke("addSuppressed",
                                          new NamedNode("innerError", new IdentifierExpression(Pattern.ANY_STRING)).toExpression())
                )
            )
        );

        disposeCatch.setVariableName(Pattern.ANY_STRING);
        disposeCatch.getExceptionTypes().add(new SimpleType("Throwable"));

        disposeTry.getCatchClauses().add(disposeCatch);

        final CatchClause catchClause = new CatchClause(
            new BlockStatement(
                new Choice(new NamedNode("disposeTry", disposeTry),
                           new IfElseStatement(Expression.MYSTERY_OFFSET,
                                               new BinaryOperatorExpression(new NamedNode(RESOURCE_TO_DISPOSE_NAME, resourceReference.clone()).toExpression(),
                                                                            BinaryOperatorType.INEQUALITY,
                                                                            new NullReferenceExpression()),
                                               new BlockStatement(new NamedNode("disposeTry", disposeTry).toStatement()))).toStatement(),
                new ThrowStatement(new BackReference(ERROR_NAME).toExpression())
            )
        );

        catchClause.setVariableName(Pattern.ANY_STRING);
        catchClause.getExceptionTypes().add(new SimpleType("Throwable"));
        tryPattern.getCatchClauses().add(catchClause);

        _tryPattern = tryPattern;
    }

    @Override
    public void run(final AstNode compilationUnit) {
        if (_tryPattern == null || !context.isSupported(LanguageFeature.TRY_WITH_RESOURCES)) {
            return;
        }

        final AstBuilder builder = context.getUserData(Keys.AST_BUILDER);

        if (builder == null) {
            return;
        }

        final AstBuilder oldBuilder = _builder;

        _builder = builder;

        try {
            super.run(compilationUnit);
            new EmptyTryWithResourcesRewriter().run(compilationUnit); // check for empty patterns last.
        }
        finally {
            _builder = oldBuilder;
        }
    }

    @Override
    public Void visitTryCatchStatement(final TryCatchStatement node, final Void data) {
        super.visitTryCatchStatement(node, data);

        if (!(node.getParent() instanceof BlockStatement) || node.getCatchClauses().firstOrNullObject().isNull()) {
            return null;
        }

        final BlockStatement parent = (BlockStatement) node.getParent();
        final Statement initResource = node.getPreviousSibling(BlockStatement.STATEMENT_ROLE);

        Match m = Match.createNew();

        m.add(RESOURCE_NAME, new IdentifierExpression(Pattern.ANY_STRING));

        if (_tryPattern.getCatchClauses().firstOrNullObject().matches(node.getCatchClauses().firstOrNullObject(), m)) {
            final AstNode declaration;
            final boolean isParameter;

            final IdentifierExpression resource = firstOrDefault(m.<IdentifierExpression>get(RESOURCE_TO_DISPOSE_NAME));

            if (resource == null) {
                return null;
            }

            m = Match.createNew();
            m.add(RESOURCE_NAME, resource);

            final List<Statement> returnDisposals = new ArrayList<>();
            final boolean normalPattern = _tryPattern.matches(node, m);

            if (!normalPattern) {
                m = Match.createNew();
                m.add(RESOURCE_NAME, resource);

                if (node.getCatchClauses().size() != 1 || !node.getFinallyBlock().isNull() ||
                    !_tryPattern.getCatchClauses().firstOrNullObject().matches(node.getCatchClauses().firstOrNullObject(), m) ||
                    !(node.getCatchClauses().firstOrNullObject().getBody().getStatements().firstOrNullObject() instanceof IfElseStatement) ||
                    !findReturnDisposals(node.getTryBlock(), resource, returnDisposals)) {
                    return null;
                }
            }

            final Statement initialization = splitCopiedResource(initResource, resource.getIdentifier());

            if (initialization != null && _resourceDeclaration.matches(initialization, m) &&
                isResourceDeclaration(firstOrDefault(skip(m.<AstNode>get(RESOURCE_NAME), 1)), resource.getIdentifier())) {

                declaration = firstOrDefault(skip(m.<AstNode>get(RESOURCE_NAME), 1));
                isParameter = false;
            }
            else {
                final ParameterDeclaration p = findDeclaration(resource, node);

                if (p == null || !context.isSupported(LanguageFeature.TRY_EXPRESSION_RESOURCE)) {
                    return null;
                }

                declaration = p;
                isParameter = true;
            }

            final Statement declarationStatement;
            final TypeReference resourceType;

            if (isParameter) {
                declarationStatement = null;
                resourceType = ((ParameterDeclaration) declaration).getType().toTypeReference();
            }
            else {
                if (!(declaration instanceof VariableDeclarationStatement || declaration instanceof IdentifierExpression)) {
                    return null;
                }

                declarationStatement = declaration instanceof Statement ? (Statement) declaration : declaration.getParent(Statement.class);

                if (declarationStatement == null ||
                    declarationStatement.isNull() ||
                    !(declarationStatement.getParent() instanceof BlockStatement) ||
                    !canMoveVariableDeclaration(declarationStatement, resource, node)) {
                    return null;
                }

                final ResolveResult resourceResult = _resolver.apply(declaration);

                if (resourceResult == null) {
                    return null;
                }

                resourceType = resourceResult.getType();
            }

            if (resourceType == null) {
                return null;
            }

            final BlockStatement tryContent = normalPattern ? first(m.<BlockStatement>get("tryContent")) : node.getTryBlock();
            final IdentifierExpression caughtException = first(m.<IdentifierExpression>get(ERROR_NAME));
            final IdentifierExpression innerError = first(m.<IdentifierExpression>get("innerError"));

            final CatchClause caughtParent = firstOrDefault(caughtException.getAncestors(CatchClause.class),
                                                            clause -> StringUtilities.equals(caughtException.getIdentifier(), clause.getVariableName()));

            final CatchClause innerErrorParent = firstOrDefault(innerError.getAncestors(CatchClause.class),
                                                                clause -> StringUtilities.equals(innerError.getIdentifier(), clause.getVariableName()));

            if (caughtParent == null || innerErrorParent == null || !caughtParent.isAncestorOf(innerErrorParent)) {
                return null;
            }

            if (!normalPattern && !closesOutsideProtectedRanges(caughtParent, returnDisposals)) {
                return null;
            }

            if (notEffectivelyFinal(resource.getIdentifier(), tryContent, null)) {
                return null;
            }

            final VariableDeclarationStatement vd;

            if (isParameter) {
                final ParameterDeclaration pd = (ParameterDeclaration) declaration;
                final IdentifierExpression resourceId = new IdentifierExpression(pd.getName());
                final ParameterDefinition p = pd.getUserData(Keys.PARAMETER_DEFINITION);
                final Variable v = pd.getUserData(Keys.VARIABLE);

                if (p != null) {
                    resourceId.putUserData(Keys.PARAMETER_DEFINITION, p);
                }
                if (v != null) {
                    resourceId.putUserData(Keys.VARIABLE, v);
                }

                node.getExternalResources().add(resourceId);
            }
            else {
                if (declaration instanceof VariableDeclarationStatement) {
                    vd = (VariableDeclarationStatement) declaration;
                }
                else {
                    final IdentifierExpression identifier = (IdentifierExpression) declaration;
                    final AssignmentExpression assignment = declaration.getParent(AssignmentExpression.class);

                    if (assignment == null || assignment.isNull()) {
                        return null;
                    }

                    final Expression initializer = assignment.getRight();

                    initializer.remove();

                    final VariableDeclarationStatement outer = findVariableDeclaration(node, identifier.getIdentifier());
                    final AstType type = outer != null && outer.getType().hasTypeAnnotations() ? outer.getType().clone()
                                                                                               : _builder.convertType(resourceType);

                    vd = new VariableDeclarationStatement(type, identifier.getIdentifier(), initializer);
                }

                vd.addModifier(Flags.Flag.FINAL);
                declarationStatement.remove();
                node.getDeclaredResources().add(vd);
            }

            caughtParent.remove();

            for (final Statement disposal : returnDisposals) {
                disposal.remove();
            }

            final AstNode resourceDisposal = firstOrDefault(m.<AstNode>get(RESOURCE_DISPOSAL_NAME));

            if (resourceDisposal != null) {
                resourceDisposal.remove();
            }

            for (final Statement outerResourceDisposal : m.<Statement>get("outerResourceDisposal")) {
                outerResourceDisposal.remove();
                parent.getStatements().insertAfter(node, outerResourceDisposal);
            }
        }

        return null;
    }

    /**
     * javac closes an unnamed copy of an existing variable in {@code try (variable)}.  When the variable
     * is initialized just before, both assignments are merged into {@code variable = copy = value}.
     * Splits them again, so that the copy is what the 'try' declares, and the variable stays outside.
     *
     * @return the statement which now initializes the resource.
     */
    private static Statement splitCopiedResource(final Statement statement, final String resourceName) {
        if (!(statement instanceof ExpressionStatement)) {
            return statement;
        }

        final Expression expression = ((ExpressionStatement) statement).getExpression();

        if (!(expression instanceof AssignmentExpression)) {
            return statement;
        }

        final AssignmentExpression outer = (AssignmentExpression) expression;

        if (outer.getOperator() != AssignmentOperatorType.ASSIGN ||
            !(outer.getLeft() instanceof IdentifierExpression) ||
            !(outer.getRight() instanceof AssignmentExpression)) {
            return statement;
        }

        final AssignmentExpression inner = (AssignmentExpression) outer.getRight();

        if (inner.getOperator() != AssignmentOperatorType.ASSIGN ||
            !isResourceDeclaration(inner.getLeft(), resourceName)) {
            return statement;
        }

        final Expression variable = outer.getLeft();
        final Expression copy = inner.getLeft();
        final Expression value = inner.getRight();

        copy.remove();
        value.remove();
        inner.replaceWith(value);

        final Statement copyStatement = new ExpressionStatement(
            new AssignmentExpression(copy, AssignmentOperatorType.ASSIGN, variable.clone())
        );

        ((BlockStatement) statement.getParent()).getStatements().insertAfter(statement, copyStatement);
        return copyStatement;
    }

    /** A normal close must not be protected by the resource's own suppression handler. */
    private boolean closesOutsideProtectedRanges(final CatchClause handler, final List<Statement> disposals) {
        final MethodBody body = context.getCurrentMethod().getBody();
        final Instruction exceptionalClose = closeInstruction(body, handler);
        final List<ExceptionHandler> ranges = new ArrayList<>();

        for (final ExceptionHandler h : body.getExceptionHandlers()) {
            if (h.isCatch() && "java/lang/Throwable".equals(h.getCatchType().getInternalName()) &&
                h.getHandlerBlock().contains(exceptionalClose)) {
                ranges.add(h);
            }
        }

        return !ranges.isEmpty() && all(disposals, d -> closesOutside(closeInstruction(body, d), ranges));
    }

    private static boolean closesOutside(final Instruction close, final List<ExceptionHandler> ranges) {
        return close != null && !any(ranges, h -> h.getTryBlock().contains(close));
    }

    private static Instruction closeInstruction(final MethodBody body, final AstNode node) {
        final AstNode call = firstOrDefault(where(node.getDescendants(), NewTryWithResourcesTransform::isCloseCall));

        return call != null ? body.getInstructions().tryGetAtOffset(((InvocationExpression) call).getOffset()) : null;
    }

    private static boolean isCloseCall(final AstNode n) {
        return n instanceof InvocationExpression &&
               ((InvocationExpression) n).getTarget() instanceof MemberReferenceExpression &&
               CLOSE_NAME.equals(((MemberReferenceExpression) ((InvocationExpression) n).getTarget()).getMemberName());
    }

    private static boolean isResourceDeclaration(final AstNode declaration, final String name) {
        return declaration instanceof IdentifierExpression && name.equals(((IdentifierExpression) declaration).getIdentifier()) ||
               declaration instanceof VariableDeclarationStatement &&
               name.equals(((VariableDeclarationStatement) declaration).getVariables().firstOrNullObject().getName());
    }

    /** A resource may only leave normally via returns with an inlined close immediately before them. */
    private static boolean findReturnDisposals(
        final BlockStatement body,
        final IdentifierExpression resource,
        final List<Statement> disposals) {

        final Statement last = body.getStatements().lastOrNullObject();

        if (!(last instanceof ReturnStatement || last instanceof ThrowStatement)) {
            return false;
        }

        final Statement close = new ExpressionStatement(resource.clone().invoke(CLOSE_NAME));
        final Statement guardedClose = new IfElseStatement(
            new BinaryOperatorExpression(resource.clone(), BinaryOperatorType.INEQUALITY, new NullReferenceExpression()),
            new BlockStatement(close.clone())
        );

        for (final AstNode n : body.getDescendantsAndSelf()) {
            if (n instanceof GotoStatement || n instanceof BreakStatement || n instanceof ContinueStatement ||
                n instanceof LambdaExpression || n instanceof TypeDeclaration) {
                return false;
            }

            if (!(n instanceof ReturnStatement)) {
                continue;
            }

            final Statement disposal = findReturnDisposal((ReturnStatement) n, body, guardedClose);

            if (disposal == null) {
                return false;
            }

            disposals.add(disposal);
        }

        return !disposals.isEmpty();
    }

    private static Statement findReturnDisposal(
        final ReturnStatement ret,
        final BlockStatement body,
        final Statement guardedClose) {

        for (AstNode ancestor = ret.getParent(); ancestor != body; ancestor = ancestor.getParent()) {
            if (ancestor.getRole() == TryCatchStatement.FINALLY_BLOCK_ROLE) {
                return null;
            }
        }

        final Expression value = ret.getExpression();

        if (!value.isNull() && !(value instanceof PrimitiveExpression || value instanceof NullReferenceExpression ||
            value instanceof IdentifierExpression && value.getUserData(Keys.VARIABLE) != null)) {
            return null;
        }

        final Statement prev = ret.getPreviousStatement();

        if (prev == null || !guardedClose.matches(prev)) {
            return null;
        }

        return prev;
    }

    private boolean notEffectivelyFinal(final String resourceName, final BlockStatement scope, final Statement startingPoint) {
        final Statement lastStatement;
        final Statement firstStatement = coalesce(startingPoint, firstOrDefault(scope.getStatements()));

        if (firstStatement == null || (lastStatement = lastOrDefault(scope.getStatements())) == null) {
            return false;
        }

        final DefiniteAssignmentAnalysis analysis = new DefiniteAssignmentAnalysis(context, scope);

        analysis.setAnalyzedRange(firstStatement, lastStatement);
        analysis.analyze(resourceName, DefiniteAssignmentStatus.DEFINITELY_NOT_ASSIGNED);

        // Resource declarations are effectively final; if it's reassigned, we can't rewrite.
        return analysis.isPotentiallyAssigned();
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private boolean canMoveVariableDeclaration(final Statement initializeResource, final IdentifierExpression resource, final Statement node) {
        final AstNode parent = node.getParent();
        final VariableDeclarationStatement resourceDeclaration = findVariableDeclaration(node, resource.getIdentifier());

        if (resourceDeclaration == null || !(resourceDeclaration.getParent() instanceof BlockStatement) || !(parent instanceof BlockStatement)) {
            return false;
        }

        final BlockStatement outerTemp = new BlockStatement();
        final BlockStatement temp = new BlockStatement();
        final BlockStatement placeholder = new BlockStatement();

        initializeResource.replaceWith(placeholder);

        node.replaceWith(outerTemp);

        temp.add(initializeResource);
        temp.add(node);

        outerTemp.add(temp);

        //
        // Now verify that we can move the variable declaration into the 'try'.
        //

        final Statement declarationPoint = canMoveVariableDeclarationIntoStatement(context, resourceDeclaration, node);

        node.remove();
        outerTemp.replaceWith(node);

        initializeResource.remove();
        placeholder.replaceWith(initializeResource);

        //
        // Can we move the declaration into the 'try' block?
        //
        return declarationPoint == outerTemp;
    }

    private static ParameterDeclaration findDeclaration(final IdentifierExpression id, final AstNode source) {
        if (id == null || StringUtilities.isNullOrEmpty(id.getIdentifier()) || Pattern.ANY_STRING.equals(id.getIdentifier())) {
            return null;
        }

        final NameResolveResult rr = JavaNameResolver.resolve(id.getIdentifier(), source);

        if (!rr.hasMatch() || rr.isAmbiguous()) {
            return null;
        }

        final Object c = first(rr.getCandidates());
        final boolean isParameter = c instanceof ParameterDefinition;

        if (!isParameter) {
            return null;
        }

        for (final MethodDeclaration md : source.getAncestors(MethodDeclaration.class)) {
            for (final ParameterDeclaration pd : md.getParameters()) {
                if (pd.getUserData(Keys.PARAMETER_DEFINITION) == c) {
                    return pd;
                }
            }
        }

        return null;
    }

    protected final class EmptyTryWithResourcesRewriter extends ContextTrackingVisitor<Void> {
        private final IfElseStatement _emptyPattern = new IfElseStatement(
            new BinaryOperatorExpression(new NamedNode(RESOURCE_NAME, new IdentifierExpression(Pattern.ANY_STRING)).toExpression(),
                                         BinaryOperatorType.INEQUALITY,
                                         new NullReferenceExpression()),
            new BlockStatement(
                new ExpressionStatement(new IdentifierBackReference(RESOURCE_NAME).toExpression().invoke(CLOSE_NAME))
            )
        );

        public EmptyTryWithResourcesRewriter() {
            super(NewTryWithResourcesTransform.this.context);
        }

        @Override
        public Void visitIfElseStatement(final IfElseStatement node, final Void data) {
            super.visitIfElseStatement(node, data);

            final Match m = Match.createNew();

            // A close within a 'finally' block belongs to the statement around it.
            if (!_emptyPattern.matches(node, m) || node.getParent().getRole() == TryCatchStatement.FINALLY_BLOCK_ROLE) {
                return null;
            }

            final IdentifierExpression resource = first(m.<IdentifierExpression>get(RESOURCE_NAME));
            final String resourceId = resource.getIdentifier();

            final MethodDeclaration md = node.getParent(MethodDeclaration.class);
            final BlockStatement body = md != null ? md.getBody() : null;

            if (body == null || body.isNull()) {
                return null;
            }

            final VariableDeclarationStatement vd = findVariableDeclaration(node, resourceId);
            final Statement declaration;
            final boolean isExternal;

            Expression initializer = null;

            if (vd != null) {
                final Statement prev = node.getPreviousStatement();
                final Match m2 = Match.createNew();

                if (_resourceDeclaration.matches(prev, m2)) {
                    // The resource capture is an identifier for assignments, not a statement.
                    final AstNode matchedResource = firstOrDefault(m2.<AstNode>get(RESOURCE_NAME));

                    if (matchedResource != vd &&
                        (!(matchedResource instanceof IdentifierExpression) ||
                         !resourceId.equals(((IdentifierExpression) matchedResource).getIdentifier()))) {
                        return null;
                    }

                    declaration = prev;
                    initializer = firstOrDefault(m2.<Expression>get("resourceInitializer"));
                }
                else {
                    declaration = vd;
                }

                if (!canMoveVariableDeclaration(declaration, resource, node) || notEffectivelyFinal(resourceId, body, node)) {
                    return null;
                }

                isExternal = false;
            }
            else {
                if (!context.isSupported(LanguageFeature.TRY_EXPRESSION_RESOURCE)) {
                    return null;
                }

                final NameResolveResult rr = JavaNameResolver.resolve(resourceId, node);

                if (!rr.hasMatch() || rr.isAmbiguous()) {
                    return null;
                }

                final Object d = first(rr.getCandidates());

                if (!(d instanceof ParameterDefinition) || notEffectivelyFinal(resourceId, body, null)) {
                    return null;
                }

                declaration = null;
                isExternal = true;
            }

            resource.remove();

            if (declaration != null) {
                declaration.remove();
            }

            final TryCatchStatement tryCatch = new TryCatchStatement();

            tryCatch.setTryBlock(new BlockStatement());

            if (isExternal) {
                tryCatch.getExternalResources().add(resource);
            }
            else {
                if (initializer != null) {
                    initializer.remove();
                    vd.getVariables().firstOrNullObject().setInitializer(initializer);
                }

                vd.remove();
                vd.addModifier(Flags.Flag.FINAL);
                tryCatch.getDeclaredResources().add(vd);
            }

            node.replaceWith(tryCatch);
            return null;
        }
    }
}
