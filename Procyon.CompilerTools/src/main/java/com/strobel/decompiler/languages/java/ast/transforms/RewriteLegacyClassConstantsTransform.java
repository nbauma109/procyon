package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.annotations.Nullable;
import com.strobel.assembler.metadata.*;
import com.strobel.core.VerifyArgument;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.patterns.*;

import static com.strobel.core.CollectionUtilities.firstOrDefault;

public class RewriteLegacyClassConstantsTransform implements IAstTransform {
    private static final String CATCH_NAME = "catch";
    private static final String FIELD_ACCESS_NAME = "fieldAccess";

    private static final int CANDIDATE_MAX_CODE_SIZE = 32;
    private final DecompilerContext _context;

    public RewriteLegacyClassConstantsTransform(final DecompilerContext context) {
        _context = context;
    }

    @Override
    public void run(final AstNode compilationUnit) {
        final TypeDefinition currentType = _context.getCurrentType();

        if (currentType.getCompilerTarget().hasClassLiterals()) {
            return;
        }

        final MethodDefinition classMethod = tryLocateClassMethod(currentType, compilationUnit);

        if (classMethod != null &&
            classMethod.getDeclaringType() != null) {

            new Rewriter(_context, classMethod).run(compilationUnit);
        }
    }

    private MethodDefinition tryLocateClassMethod(final TypeDefinition currentType, final AstNode compilationUnit) {
        final ClassMethodLocator locator = new ClassMethodLocator(_context);

        locator.run(compilationUnit);

        if (locator.classMethod != null) {
            return locator.classMethod;
        }

        if (currentType.isNested()) {
            return tryLocateClassMethodOutOfScope(currentType);
        }

        return null;
    }

    @Nullable
    private MethodDefinition tryLocateClassMethodOutOfScope(final TypeDefinition currentType) {
        final TypeDefinition enclosingType = MetadataHelper.getOutermostEnclosingType(currentType);

        if (enclosingType == null) {
            return null;
        }

        final AstBuilder builder = _context.getUserData(Keys.AST_BUILDER);

        for (final MethodDefinition m : enclosingType.getDeclaredMethods()) {
            if (ClassMethodLocator.isClassMethodCandidate(m)) {
                final MethodBody body = m.getBody();

                if (body != null &&
                    body.getCodeSize() <= CANDIDATE_MAX_CODE_SIZE) {

                    final MethodDeclaration method = builder.createMethod(m);

                    if (ClassMethodLocator.PATTERN.matches(method)) {
                        return m;
                    }
                }
            }
        }

        return null;
    }

    // <editor-fold defaultstate="collapsed" desc="ClassMethodLocator Class">

    private static final class ClassMethodLocator extends ContextTrackingVisitor<Void> {
        static final MethodDeclaration PATTERN = createPattern();

        private TypeDeclaration _currentType;

        MethodDefinition classMethod;

        protected ClassMethodLocator(final DecompilerContext context) {
            super(context);
        }

        @Override
        protected boolean shouldContinue() {
            return classMethod == null;
        }

        @Override
        protected Void visitTypeDeclarationOverride(final TypeDeclaration typeDeclaration, final Void p) {
            if (_currentType != null) {
                return null;
            }

            _currentType = typeDeclaration;

            try {
                return super.visitTypeDeclarationOverride(typeDeclaration, p);
            }
            finally {
                _currentType = null;
            }
        }

        @Override
        public Void visitConstructorDeclaration(final ConstructorDeclaration node, final Void p) {
            return null;
        }

        @Override
        public Void visitFieldDeclaration(final FieldDeclaration node, final Void data) {
            return null;
        }

        @Override
        protected Void visitChildren(final AstNode node, final Void data) {
            AstNode next;

            for (AstNode child = node.getFirstChild(); child != null; child = next) {
                //
                // Store next to allow the loop to continue if the visitor removes/replaces child.
                //
                next = child.getNextSibling();
                child.acceptVisitor(this, data);
            }

            return null;
        }

        @Override
        protected Void visitMethodDeclarationOverride(final MethodDeclaration node, final Void p) {
            final MethodDefinition m = node.getUserData(Keys.METHOD_DEFINITION);

            if (isClassMethodCandidate(m) && PATTERN.matches(node)) {
                this.classMethod = m;
            }

            return null;
        }

        static boolean isClassMethodCandidate(final MethodDefinition m) {
            return m != null &&
                   m.isSynthetic() &&
                   m.isStatic() &&
                   m.isPackagePrivate() &&
                   m.getParameters().size() == 1 &&
                   CommonTypeReferences.Class.isEquivalentTo(m.getReturnType()) &&
                   CommonTypeReferences.String.isEquivalentTo(m.getParameters().get(0).getParameterType());
        }

        // <editor-fold defaultstate="collapsed" desc="Pattern Construction">

        private static MethodDeclaration createPattern() {
            //
            // static /* synthetic */ Class class$(String s) {
            //     ClassNotFoundException ex;
            //     try {
            //         return Class.forName(s);
            //     }
            //     catch (ClassNotFoundException ex) {
            //         /* 1.4 */ throw new NoClassDefFoundError().initCause((Throwable)ex);
            //         /* 1.2 */ throw new NoClassDefFoundError(ex.getMessage());
            //     }
            // }
            //

            final MethodDeclaration method = new MethodDeclaration();
            final MetadataParser parser = new MetadataParser();

            final TypeReference classNotFoundException = CommonTypeReferences.ClassNotFoundException;
            final TypeReference noClassDefFoundError = CommonTypeReferences.NoClassDefFoundError;

            final AstType classType = new AstTypeMatch(CommonTypeReferences.Class).toType();
            final AstType throwable = new AstTypeMatch(CommonTypeReferences.Throwable).toType();

            method.setName(Pattern.ANY_STRING);
            method.getModifiers().add(new JavaModifierToken(Flags.Flag.STATIC));
            method.setReturnType(classType);

            method.getParameters().add(
                new ParameterDeclaration(
                    Pattern.ANY_STRING,
                    new AstTypeMatch(CommonTypeReferences.String).toType()
                )
            );

            final BlockStatement tryBlock = new BlockStatement(
                classType.clone()
                         .makeReference()
                         .invoke("forName", new ParameterReferenceNode(0).toExpression())
                         .makeReturn()
            );

            final BlockStatement catchBlock = new Choice(
                // Java 1.4 Pattern: throw new NoClassDefFoundError().initCause((Throwable)ex);
                new BlockStatement(
                    new AstTypeMatch(noClassDefFoundError)
                        .toType()
                        .makeNew()
                        .invoke("initCause", new IdentifierBackReference(CATCH_NAME).toExpression().cast(throwable))
                        .makeThrow()
                ),
                // Java 1.2 Pattern: throw new NoClassDefFoundError(ex.getMessage());
                new BlockStatement(
                    new AstTypeMatch(noClassDefFoundError)
                        .toType()
                        .makeNew(new IdentifierBackReference(CATCH_NAME).toExpression().invoke("getMessage"))
                        .makeThrow()
                )
            ).toBlockStatement();

            final CatchClause catchClause = new CatchClause();

            catchClause.setVariableName(Pattern.ANY_STRING);
            catchClause.getExceptionTypes().add(new AstTypeMatch(classNotFoundException).toType());
            catchClause.setBody(catchBlock);

            final TryCatchStatement tryCatch = new TryCatchStatement();

            tryCatch.setTryBlock(tryBlock);
            tryCatch.getCatchClauses().add(new NamedNode(CATCH_NAME, catchClause).toCatchClause());

            method.setBody(
                new BlockStatement(
                    // As yet un-removed variable declaration: ClassNotFoundException ex;
                    new VariableDeclarationStatement(
                        new AstTypeMatch(classNotFoundException).toType(),
                        Pattern.ANY_STRING
                    ).makeOptional().toStatement(),
                    tryCatch
                )
            );

            return method;
        }

        // </editor-fold>
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Rewriter Class">

    private static final class Rewriter extends ContextTrackingVisitor<Void> {
        private static final ConditionalExpression PATTERN = createPattern();

        private final MethodDefinition _method;
        private final MetadataParser _parser;

        protected Rewriter(final DecompilerContext context, final MethodDefinition classMethod) {
            super(context);

            _method = VerifyArgument.notNull(classMethod, "classMethod");
            _parser = new MetadataParser(classMethod.getDeclaringType());
        }

        /**
         * The monitor of {@code synchronized (X.class)} keeps a copy of the constant, which leaves each
         * branch storing it in two variables, and so no conditional expression to rewrite:
         * <pre>
         * if (X.class$X == null) { first = (X.class$X = (second = class$("X"))); }
         * else { second = (first = X.class$X); }
         * </pre>
         */
        @Override
        public Void visitIfElseStatement(final IfElseStatement node, final Void data) {
            super.visitIfElseStatement(node, data);

            final Expression condition = node.getCondition();
            final AssignmentExpression cached = singleAssignment(node.getTrueStatement());
            final AssignmentExpression loaded = singleAssignment(node.getFalseStatement());

            if (!(condition instanceof BinaryOperatorExpression) || cached == null || loaded == null ||
                !(cached.getRight() instanceof AssignmentExpression) || !(loaded.getRight() instanceof AssignmentExpression)) {

                return null;
            }

            final BinaryOperatorExpression test = (BinaryOperatorExpression) condition;
            final AssignmentExpression cache = (AssignmentExpression) cached.getRight();
            final AssignmentExpression load = (AssignmentExpression) loaded.getRight();
            final Expression field = test.getLeft();

            if (test.getOperator() != BinaryOperatorType.EQUALITY ||
                !(test.getRight() instanceof NullReferenceExpression) ||
                !(cache.getRight() instanceof AssignmentExpression) ||
                !field.matches(cache.getLeft()) || !field.matches(load.getRight()) ||
                !cached.getLeft().matches(load.getLeft())) {

                return null;
            }

            final AssignmentExpression call = (AssignmentExpression) cache.getRight();

            if (!call.getLeft().matches(loaded.getLeft())) {
                return null;
            }

            final ClassOfExpression replacement = classLiteral(call.getRight());

            if (replacement == null) {
                return null;
            }

            final Expression first = cached.getLeft();
            final Expression second = loaded.getLeft();

            first.remove();
            second.remove();

            final AstNodeCollection<Statement> statements = ((BlockStatement) node.getParent()).getStatements();

            statements.insertBefore(node, new ExpressionStatement(new AssignmentExpression(first, replacement)));
            statements.insertBefore(node, new ExpressionStatement(new AssignmentExpression(second, first.clone())));
            node.remove();

            return null;
        }

        private static AssignmentExpression singleAssignment(final Statement statement) {
            if (!(statement instanceof BlockStatement)) {
                return null;
            }

            final Statement only = firstOrDefault(((BlockStatement) statement).getStatements());

            if (!(only instanceof ExpressionStatement) || only.getNextSibling() instanceof Statement) {
                return null;
            }

            final Expression expression = ((ExpressionStatement) only).getExpression();

            return expression instanceof AssignmentExpression ? (AssignmentExpression) expression : null;
        }

        private ClassOfExpression classLiteral(final Expression expression) {
            if (!(expression instanceof InvocationExpression)) {
                return null;
            }

            final InvocationExpression call = (InvocationExpression) expression;
            final MemberReference method = call.getUserData(Keys.MEMBER_REFERENCE);
            final Expression argument = firstOrDefault(call.getArguments());

            if (method == null || !method.isEquivalentTo(_method) || !(argument instanceof PrimitiveExpression)) {
                return null;
            }

            final Object className = ((PrimitiveExpression) argument).getValue();

            if (!(className instanceof String)) {
                return null;
            }

            final AstBuilder builder = context.getUserData(Keys.AST_BUILDER);
            final TypeReference classType = _parser.parseTypeDescriptor(((String) className).replace('.', '/'));

            return new ClassOfExpression(call.getOffset(), builder.convertType(classType));
        }

        @Override
        public Void visitConditionalExpression(final ConditionalExpression node, final Void data) {
            super.visitConditionalExpression(node, data);

            final Match m = PATTERN.match(node);

            if (m.success()) {
                final InvocationExpression call = firstOrDefault(m.<InvocationExpression>get("methodCall"));
                final MemberReference method = call != null ? call.getUserData(Keys.MEMBER_REFERENCE) : null;

                if (method == null || !method.isEquivalentTo(_method)) {
                    return null;
                }

                final PrimitiveExpression className = firstOrDefault(m.<PrimitiveExpression>get("class"));

                if (className != null &&
                    className.getValue() instanceof String) {

                    final AstBuilder builder = context.getUserData(Keys.AST_BUILDER);
                    final String dottedName = (String) className.getValue();
                    final TypeReference classType = _parser.parseTypeDescriptor(dottedName.replace('.', '/'));

                    final ClassOfExpression replacement = new ClassOfExpression(
                        call.getOffset(),
                        builder.convertType(classType)
                    );

                    node.replaceWith(replacement);
                }
            }

            return null;
        }

        // <editor-fold defaultstate="collapsed" desc="Pattern Construction">

        private static ConditionalExpression createPattern() {
            final Expression target = new TypeReferenceExpression(new AnyNode().toType()).makeOptional().toExpression();
            final MemberReferenceExpression access = new MemberReferenceExpression(target, Pattern.ANY_STRING);

            @SuppressWarnings("UnnecessaryLocalVariable")
            final ConditionalExpression pattern = new ConditionalExpression(
                new BinaryOperatorExpression(
                    access.withName(FIELD_ACCESS_NAME).toExpression(),
                    BinaryOperatorType.EQUALITY,
                    new NullReferenceExpression()
                ),
                new AssignmentExpression(
                    new BackReference(FIELD_ACCESS_NAME).toExpression(),
                    AssignmentOperatorType.ASSIGN,
                    target.clone()
                          .invoke(Pattern.ANY_STRING, new TypedLiteralNode("class", String.class).toExpression())
                          .withName("methodCall")
                          .toExpression()
                ),
                new BackReference(FIELD_ACCESS_NAME).toExpression()
            );

            return pattern;
        }

        // </editor-fold>
    }

    // </editor-fold>
}
