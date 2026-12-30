/*
 * AstMethodBodyBuilder.java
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

package com.strobel.decompiler.languages.java.ast;

import com.strobel.annotations.NotNull;
import com.strobel.assembler.metadata.*;
import com.strobel.assembler.metadata.annotations.CustomAnnotation;
import com.strobel.assembler.metadata.annotations.TypeAnnotation;
import com.strobel.core.ExceptionUtilities;
import com.strobel.core.Predicates;
import com.strobel.core.StringUtilities;
import com.strobel.core.VerifyArgument;
import com.strobel.decompiler.DecompilationOptions;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.PlainTextOutput;
import com.strobel.decompiler.ast.*;
import com.strobel.decompiler.ast.Label;
import com.strobel.decompiler.languages.Languages;
import com.strobel.decompiler.patterns.AnyNode;
import com.strobel.decompiler.patterns.Choice;
import com.strobel.decompiler.patterns.INode;
import com.strobel.decompiler.patterns.Match;
import com.strobel.decompiler.patterns.OptionalNode;
import com.strobel.decompiler.semantics.ResolveResult;
import com.strobel.functions.Function;
import com.strobel.util.ContractUtils;

import java.util.*;
import java.util.function.UnaryOperator;

import static com.strobel.core.CollectionUtilities.*;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.accepts;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.classVariables;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.isApplicable;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.isLessSpecific;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.isOverloaded;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.isStrict;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.isThrown;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.overloads;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.receiverVariables;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.typesOf;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.variableChain;
import static com.strobel.decompiler.languages.java.ast.FunctionalInterfaceDescriptors.descriptorOf;
import static com.strobel.decompiler.languages.java.ast.FunctionalInterfaceDescriptors.descriptorsOf;

public class AstMethodBodyBuilder {

    /** Tells whether the arguments being adjusted are those of a creation, not of {@code this} or {@code super}. */
    private boolean _adjustingCreation;
    private final AstBuilder _astBuilder;
    private final MethodDefinition _method;
    private final MetadataParser _parser;
    private final DecompilerContext _context;
    private final ReceiverSpecialization _receiverSpecialization;
    private final Set<Variable> _localVariablesToDefine = new LinkedHashSet<>();
    // The exception types of the handlers around the statements being transformed.
    private final Deque<List<TypeReference>> _handledTypes = new ArrayDeque<>();
    private final Set<Variable> _widenedVariables = new HashSet<>();
    private final Map<Variable, List<TypeReference>> _widenedLocals = new HashMap<>();
    private final Map<Variable, Expression> _widenedValues = new HashMap<>();
    private final Map<Variable, Set<TypeAnnotation>> _variableAnnotations = new IdentityHashMap<>();
    private final Set<TypeAnnotation> _placedAnnotations = new HashSet<>();
    /** The type annotations of the code of the method whose body is being transformed. */
    private List<TypeAnnotation> _codeAnnotations;

    private static final INode LAMBDA_BODY_PATTERN;
    private static final INode EMPTY_LAMBDA_BODY_PATTERN;

    static {
        LAMBDA_BODY_PATTERN = new Choice(
            new BlockStatement(
                new ExpressionStatement(new AnyNode("body").toExpression()),
                new OptionalNode(new ReturnStatement(Expression.MYSTERY_OFFSET)).toStatement()
            ),
            new BlockStatement(
                new ReturnStatement(Expression.MYSTERY_OFFSET, new AnyNode("body").toExpression())
            ),
            new AnyNode("body").toBlockStatement()
        );

        EMPTY_LAMBDA_BODY_PATTERN = new BlockStatement(new ReturnStatement(Expression.MYSTERY_OFFSET));
    }

    public static BlockStatement createMethodBody(
        final AstBuilder astBuilder,
        final MethodDefinition method,
        final DecompilerContext context,
        final Iterable<ParameterDeclaration> parameters) {

        VerifyArgument.notNull(astBuilder, "astBuilder");
        VerifyArgument.notNull(method, "method");
        VerifyArgument.notNull(context, "context");

        final MethodDefinition oldCurrentMethod = context.getCurrentMethod();

/*
        assert oldCurrentMethod == null ||
               oldCurrentMethod == method ||
               method.getDeclaringType().getDeclaringMethod() == oldCurrentMethod;
*/

        context.setCurrentMethod(method);

        try {
            final AstMethodBodyBuilder builder = new AstMethodBodyBuilder(astBuilder, method, context);
            return builder.createMethodBody(parameters);
        }
        catch (final Throwable t) {
            return createErrorBlock(astBuilder, context, method, t);
        }
        finally {
            context.setCurrentMethod(oldCurrentMethod);
        }
    }

    private static BlockStatement createErrorBlock(
        final AstBuilder astBuilder,
        final DecompilerContext context,
        final MethodDefinition method,
        final Throwable t) {

        final BlockStatement block = new BlockStatement();

        final List<String> lines = StringUtilities.split(
            ExceptionUtilities.getStackTraceString(t),
            true,
            '\r',
            '\n'
        );

        block.addChild(new Comment(" ", CommentType.SingleLine), Roles.COMMENT);
        block.addChild(new Comment(" This method could not be decompiled.", CommentType.SingleLine), Roles.COMMENT);
        block.addChild(new Comment(" ", CommentType.SingleLine), Roles.COMMENT);

        try {
            final PlainTextOutput bytecodeOutput = new PlainTextOutput();
            final DecompilationOptions bytecodeOptions = new DecompilationOptions();

            bytecodeOptions.getSettings().setIncludeLineNumbersInBytecode(false);

            Languages.bytecode().decompileMethod(method, bytecodeOutput, bytecodeOptions);

            final List<String> bytecodeLines = StringUtilities.split(
                bytecodeOutput.toString(),
                true,
                '\r',
                '\n'
            );

            block.addChild(new Comment(" Original Bytecode:", CommentType.SingleLine), Roles.COMMENT);
            block.addChild(new Comment(" ", CommentType.SingleLine), Roles.COMMENT);

            for (int i = 4; i < bytecodeLines.size(); i++) {
                final String line = StringUtilities.removeLeft(bytecodeLines.get(i), "      ");

                block.addChild(new Comment(line.replace("\t", "  "), CommentType.SingleLine), Roles.COMMENT);
            }

            block.addChild(new Comment(" ", CommentType.SingleLine), Roles.COMMENT);
        }
        catch (final Throwable ignored) {
            block.addChild(new Comment(" Could not show original bytecode, likely due to the same error.", CommentType.SingleLine), Roles.COMMENT);
            block.addChild(new Comment(" ", CommentType.SingleLine), Roles.COMMENT);
        }

        if (context.getSettings().getIncludeErrorDiagnostics()) {
            block.addChild(new Comment(" The error that occurred was:", CommentType.SingleLine), Roles.COMMENT);
            block.addChild(new Comment(" ", CommentType.SingleLine), Roles.COMMENT);

            for (final String line : lines) {
                block.addChild(new Comment(" " + line.replace("\t", "    "), CommentType.SingleLine), Roles.COMMENT);
            }

            block.addChild(new Comment(" ", CommentType.SingleLine), Roles.COMMENT);
        }

        try {
            final TypeDefinition currentType = astBuilder.getContext().getCurrentType();
            final IMetadataResolver resolver = currentType != null ? currentType.getResolver() : MetadataSystem.instance();
            final MetadataParser parser = new MetadataParser(resolver);

            block.add(
                new ThrowStatement(
                    new ObjectCreationExpression(
                           Expression.MYSTERY_OFFSET,
                        astBuilder.convertType(parser.parseTypeDescriptor("java/lang/IllegalStateException")),
                        new PrimitiveExpression( Expression.MYSTERY_OFFSET, "An error occurred while decompiling this method.")
                    )
                )
            );
        }
        catch (final Throwable ignored) {
            block.add(new EmptyStatement());
        }

        return block;
    }

    private AstMethodBodyBuilder(final AstBuilder astBuilder, final MethodDefinition method, final DecompilerContext context) {
        _astBuilder = astBuilder;
        _method = method;
        _codeAnnotations = TypeAnnotationApplier.codeAnnotations(method);
        _context = context;
        _parser = new MetadataParser(method.getDeclaringType());
        _receiverSpecialization = new ReceiverSpecialization(
            astBuilder, context, _parser, _widenedValues, this::isTypeVariableInScope
        );
    }

    private BlockStatement createMethodBody(final Iterable<ParameterDeclaration> parameters) {
        final MethodBody body = _method.getBody();

        if (body == null) {
            return null;
        }

        final Block method = new Block();

        method.getBody().addAll(
            com.strobel.decompiler.ast.AstBuilder.build(body, true, _context)
        );

        AstOptimizer.optimize(_context, method);

        final MethodVariables mv = new MethodVariables(_method);

        populateVariables(mv, method);
        updateParameterDeclarations(mv.methodVariables, parameters);

        final BlockStatement astBlock = transformBlock(method);

        CommentStatement.replaceAll(astBlock);
        markEarlierLoads(astBlock);

        declareVariables(mv.methodVariables, astBlock);

        astBlock.acceptVisitor(
            new DepthFirstAstVisitor<MethodVariables, Void>() {
                @Override
                public Void visitLambdaExpression(final LambdaExpression node, final MethodVariables mv) {
                    super.visitLambdaExpression(node, mv);

                    final AstNode lambdaBody = node.getBody();
                    final DynamicCallSite callSite = node.getUserData(Keys.DYNAMIC_CALL_SITE);
                    final Lambda lambda = mv.lambdas.get(callSite);

                    if (lambda == null || !(lambdaBody instanceof BlockStatement)) {
                        return null;
                    }

                    final VariableInfo<Lambda> vi = mv.lambdaVariables.get(lambda);
                    final AstNodeCollection<ParameterDeclaration> parameterDeclarations = node.getParameters();

                    declareVariables(vi, (BlockStatement) lambdaBody);
                    updateParameterDeclarations(vi, parameterDeclarations);

                    final Match m = LAMBDA_BODY_PATTERN.match(lambdaBody);

                    if (m.success()) {
                        final AstNode bodyNode = first(m.<AstNode>get("body"));

                        // The body takes over the offset of its statement, or that of the first instruction, for its
                        // line number to be known.
                        if (bodyNode instanceof Expression && bodyNode.getParent() instanceof Statement &&
                            ((Expression) bodyNode).getOffset() == Expression.MYSTERY_OFFSET) {

                            ((Expression) bodyNode).setOffset(Math.max(0, ((Statement) bodyNode.getParent()).getOffset()));
                        }

                        bodyNode.remove();
                        node.setBody(bodyNode);

                        if (EMPTY_LAMBDA_BODY_PATTERN.matches(bodyNode)) {
                            bodyNode.getChildrenByRole(BlockStatement.STATEMENT_ROLE).clear();
                        }
                    }

                    return null;
                }
            },
            mv
        );

        return astBlock;
    }

    private void updateParameterDeclarations(final VariableInfo<?> vi, final Iterable<ParameterDeclaration> parameterDeclarations) {
        for (final Variable p : vi.methodParameters) {
            final ParameterDeclaration declaration = firstOrDefault(
                parameterDeclarations,
                pd -> pd.getUserData(Keys.PARAMETER_DEFINITION) == p.getOriginalParameter()
            );

            if (declaration != null) {
                declaration.setName(p.getName());
            }
        }
    }

    /** Applies the casts which a raw receiver requires to an invocation built before the widening. */
    private void keepEarlierMemberSelection(final InvocationExpression invocation) {
        final MemberReference member = invocation.getUserData(Keys.MEMBER_REFERENCE);

        if (!(member instanceof MethodReference)) {
            return;
        }

        if (specializeEarlierReceiver(invocation, (MethodReference) member)) {
            return;
        }

        if (takesClassTypeVariables((MethodReference) member) &&
            (throwsOwnVariable((MethodReference) member) ||
             takesGenericFunction((MethodReference) member, new ArrayList<>(invocation.getArguments())) ||
             takesClassGenericFunction((MethodReference) member, new ArrayList<>(invocation.getArguments()))) &&
            specializeFromArguments(invocation, (MethodReference) member)) {

            return;
        }

        // Only a receiver left raw needs its arguments cast to erasures.
        if (takesClassTypeVariables((MethodReference) member)) {
            final List<Expression> arguments = new ArrayList<>(invocation.getArguments());

            invocation.getArguments().clear();
            keepMemberSelection((MethodReference) member, arguments);
            invocation.getArguments().addAll(arguments);
        }
        else if (invocation.getTarget() instanceof MemberReferenceExpression &&
                 (throwsOwnVariable((MethodReference) member) || takesGenericFunction((MethodReference) member, new ArrayList<>(invocation.getArguments())))) {

            final MemberReferenceExpression access = (MemberReferenceExpression) invocation.getTarget();
            final Expression receiver = access.getTarget();

            receiver.remove();
            access.setTarget(new ParenthesizedExpression(
                wildcardReceiver(receiver, member.getDeclaringType())
            ));
        }
    }

    /** Specializes the receiver of an earlier invocation with the types which its arguments determine. */
    private boolean specializeFromArguments(final InvocationExpression invocation, final MethodReference method) {
        final Expression access = invocation.getTarget();

        if (!(access instanceof MemberReferenceExpression)) {
            return false;
        }

        final Expression receiver = ((MemberReferenceExpression) access).getTarget();
        final List<Expression> arguments = new ArrayList<>(invocation.getArguments());

        receiver.remove();

        final Expression specialized = receiverFromArguments(receiver, method, arguments);

        ((MemberReferenceExpression) access).setTarget(
            specialized != receiver ? new ParenthesizedExpression(specialized) : receiver
        );

        return specialized != receiver;
    }

    /** Specializes a receiver with the types of its class variables which some arguments determine. */
    private Expression receiverFromArguments(
        final Expression receiver,
        final MethodReference method,
        final List<Expression> arguments) {

        final Map<String, TypeReference> typeArguments = _receiverSpecialization.argumentTypeArguments(method, arguments);

        // The arguments of type variables of the method say nothing of the receiver.
        typeArguments.keySet().retainAll(classVariableNames(method));

        return typeArguments.isEmpty()
               ? receiver
               : _receiverSpecialization.specializedReceiver(receiver,
                                     method.getDeclaringType(),
                                     typeArguments,
                                     typeArguments.keySet().iterator().next());
    }

    /** Specializes the receiver of an earlier invocation which would otherwise throw a bound. */
    private boolean specializeEarlierReceiver(final InvocationExpression invocation, final MethodReference method) {
        final Expression access = invocation.getTarget();

        if (!(access instanceof MemberReferenceExpression)) {
            return false;
        }

        final Expression receiver = ((MemberReferenceExpression) access).getTarget();
        final Map<String, TypeReference> thrown = _receiverSpecialization.thrownTypeArguments(method, receiver.getOffset());

        if (thrown.isEmpty()) {
            return false;
        }

        final Map<String, TypeReference> typeArguments =
            _receiverSpecialization.argumentTypeArguments(method, new ArrayList<>(invocation.getArguments()));

        ReceiverSpecialization.addThrownTypeArguments(typeArguments, thrown);
        receiver.remove();

        final Expression specialized = _receiverSpecialization.specializedReceiver(
            receiver,
            method.getDeclaringType(),
            typeArguments,
            thrown.keySet().iterator().next()
        );

        ((MemberReferenceExpression) access).setTarget(
            specialized != receiver ? new ParenthesizedExpression(specialized) : receiver
        );

        return specialized != receiver;
    }

    /**
     * A load may be built before the assignment which widens its local, as in the body of a loop: mark
     * it, along with the accesses to its members.
     */
    private void markEarlierLoads(final BlockStatement astBlock) {
        for (final AstNode node : astBlock.getDescendantsAndSelf()) {
            if (!(node instanceof IdentifierExpression) || node.getUserData(Keys.WIDENED_RECEIVER) != null) {
                continue;
            }

            Expression access = (Expression) node;

            if (!markLocalLoad(access)) {
                continue;
            }

            while (true) {
                AstNode parent = access.getParent();

                if (parent instanceof MemberReferenceExpression &&
                    ((MemberReferenceExpression) parent).getTarget() == access) {

                    final AstNode invocation = parent.getParent();

                    if (invocation instanceof InvocationExpression &&
                        ((InvocationExpression) invocation).getTarget() == parent) {

                        parent = invocation;
                    }
                }
                else if (!(parent instanceof IndexerExpression) || ((IndexerExpression) parent).getTarget() != access) {
                    break;
                }

                markWidened((Expression) parent, access);

                if (parent instanceof InvocationExpression) {
                    final InvocationExpression invocation = (InvocationExpression) parent;
                    keepEarlierMemberSelection(invocation);

                    final MemberReference member = invocation.getUserData(Keys.MEMBER_REFERENCE);

                    if (member instanceof MethodReference &&
                        invocation.getTarget() instanceof MemberReferenceExpression) {

                        markRawReceiverResult(invocation,
                                              ((MemberReferenceExpression) invocation.getTarget()).getTarget(),
                                              (MethodReference) member);
                    }
                }

                access = (Expression) parent;
            }
        }
    }

    /**
     * Returns the type a variable can be declared with.  Anonymous classes have no name, and a
     * variable cannot be declared with an intersection type: its uses are cast as needed.
     */
    private static TypeReference declarableType(final TypeReference variableType) {
        final TypeDefinition resolvedType = variableType.resolve();
        TypeReference type = variableType;

        if (resolvedType != null && resolvedType.isAnonymous()) {
            type = resolvedType.getExplicitInterfaces().isEmpty() ? resolvedType.getBaseType()
                                                                  : resolvedType.getExplicitInterfaces().get(0);
        }

        if (type instanceof ICompoundType) {
            final TypeReference baseType = ((ICompoundType) type).getBaseType();

            return baseType != null && baseType != BuiltinTypes.Null ? baseType
                                                                     : ((ICompoundType) type).getInterfaces().get(0);
        }

        return type;
    }

    private void declareVariables(final VariableInfo<?> vi, final BlockStatement astBlock) {
        final AstNodeCollection<Statement> statements = astBlock.getStatements();
        final Statement insertionPoint = firstOrDefault(statements);

        for (final Variable v : _localVariablesToDefine) {
            if (!vi.localVariables.contains(v)) {
                continue;
            }

            final AstType type = _astBuilder.convertType(declarableType(v.getType()));
            final VariableDeclarationStatement declaration = new VariableDeclarationStatement(type, v.getName(), Expression.MYSTERY_OFFSET);

            declaration.putUserData(Keys.VARIABLE, v);

            final Set<TypeAnnotation> annotations = _variableAnnotations.get(v);

            if (annotations != null) {
                for (final TypeAnnotation annotation : annotations) {
                    new TypeAnnotationApplier(_astBuilder).annotate(type, annotation);
                }
            }

            statements.insertBefore(insertionPoint, declaration);
        }

        astBlock.putUserData(Keys.NAME_VARIABLES, vi.nv);
    }

    private BlockStatement transformBlock(final Block block) {
        final BlockStatement astBlock = new BlockStatement();

        if (block != null) {
            final List<Node> children = block.getChildren();
            for (int i = 0; i < children.size(); i++) {
                final Node node = children.get(i);

                final Statement statement = transformNode(
                    node,
                    i < children.size() - 1 ? children.get(i + 1) : null
                );

                astBlock.getStatements().add(statement);

                if (statement instanceof SynchronizedStatement) {
                    i++;
                }
            }
        }

        return astBlock;
    }

    private Statement transformNode(final Node node, final Node next) {
        if (node instanceof Label) {
            return new LabelStatement(Expression.MYSTERY_OFFSET,((Label) node).getName());
        }

        if (node instanceof Block) {
            return transformBlock((Block) node);
        }

        if (node instanceof com.strobel.decompiler.ast.Expression) {
            final com.strobel.decompiler.ast.Expression expression = (com.strobel.decompiler.ast.Expression) node;

            if (expression.getCode() == AstCode.MonitorEnter &&
                next instanceof TryCatchBlock) {

                final TryCatchBlock tryCatch = (TryCatchBlock) next;
                final Block finallyBlock = tryCatch.getFinallyBlock();

                if (finallyBlock != null &&
                    finallyBlock.getBody().size() == 1) {

                    final Node finallyNode = finallyBlock.getBody().get(0);

                    if (finallyNode instanceof com.strobel.decompiler.ast.Expression &&
                        ((com.strobel.decompiler.ast.Expression) finallyNode).getCode() == AstCode.MonitorExit) {

                        return transformSynchronized(expression, tryCatch);
                    }
                }
            }

            final List<Range> ranges = new ArrayList<>();

            final List<com.strobel.decompiler.ast.Expression> childExpressions = node.getSelfAndChildrenRecursive(
                com.strobel.decompiler.ast.Expression.class
            );

            for (final com.strobel.decompiler.ast.Expression e : childExpressions) {
                ranges.addAll(e.getRanges());
            }

            // Joining ranges also updates the original range objects.
            Range.orderAndJoint(ranges);
            final AstNode codeExpression = transformExpression((com.strobel.decompiler.ast.Expression) node, true);

            if (codeExpression != null) {
                if (codeExpression instanceof Expression) {
                    return new ExpressionStatement(discardResultCast((Expression) codeExpression));
                }
                return (Statement) codeExpression;
            }
        }

        if (node instanceof Loop) {
            final Loop loop = (Loop) node;
            final Statement loopStatement;
            final com.strobel.decompiler.ast.Expression loopCondition = loop.getCondition();

            if (loopCondition != null) {
                if (loop.getLoopType() == LoopType.PostCondition) {
                    final DoWhileStatement doWhileStatement = new DoWhileStatement(loopCondition.getOffset());
                    doWhileStatement.setCondition((Expression) transformExpression(loopCondition, false));
                    loopStatement = doWhileStatement;
                }
                else {
                    final WhileStatement whileStatement = new WhileStatement(loopCondition.getOffset());
                    whileStatement.setCondition((Expression) transformExpression(loopCondition, false));
                    loopStatement = whileStatement;
                }
            }
            else {
                final WhileStatement whileStatement = new WhileStatement(Expression.MYSTERY_OFFSET);
                loopStatement = whileStatement;
                whileStatement.setCondition(new PrimitiveExpression(Expression.MYSTERY_OFFSET, true));
            }

            loopStatement.setChildByRole(Roles.EMBEDDED_STATEMENT, transformBlock(loop.getBody()));

            return loopStatement;
        }

        if (node instanceof Condition) {
            final Condition condition = (Condition) node;
            final com.strobel.decompiler.ast.Expression testCondition = condition.getCondition();
            final Block trueBlock = condition.getTrueBlock();
            final Block falseBlock = condition.getFalseBlock();
            final boolean hasFalseBlock = falseBlock.getEntryGoto() != null || !falseBlock.getBody().isEmpty();

            return new IfElseStatement(
                testCondition.getOffset(),
                (Expression) transformExpression(testCondition, false),
                transformBlock(trueBlock),
                hasFalseBlock ? transformBlock(falseBlock) : null
            );
        }

        if (node instanceof Switch) {
            final Switch switchNode = (Switch) node;
            final com.strobel.decompiler.ast.Expression testCondition = switchNode.getCondition();

            if (TypeAnalysis.isBoolean(testCondition.getInferredType())) {
                testCondition.setExpectedType(BuiltinTypes.Integer);
            }

            final List<CaseBlock> caseBlocks = switchNode.getCaseBlocks();
            final SwitchStatement switchStatement = new SwitchStatement((Expression) transformExpression(testCondition, false));

            for (final CaseBlock caseBlock : caseBlocks) {
                final SwitchSection section = new SwitchSection();
                final AstNodeCollection<CaseLabel> caseLabels = section.getCaseLabels();

                if (caseBlock.getValues().isEmpty()) {
                    caseLabels.add(new CaseLabel());
                }
                else {
                    final TypeReference referenceType;

                    if (testCondition.getExpectedType() != null) {
                        referenceType = testCondition.getExpectedType();
                    }
                    else {
                        referenceType = testCondition.getInferredType();
                    }

                    for (final Integer value : caseBlock.getValues()) {
                        final CaseLabel caseLabel = new CaseLabel();
                        caseLabel.setExpression(AstBuilder.makePrimitive(value, referenceType));
                        caseLabels.add(caseLabel);
                    }
                }

                section.getStatements().add(transformBlock(caseBlock));
                switchStatement.getSwitchSections().add(section);
            }

            return switchStatement;
        }

        if (node instanceof TryCatchBlock) {
            final TryCatchBlock tryCatchNode = ((TryCatchBlock) node);
            final Block finallyBlock = tryCatchNode.getFinallyBlock();
            final List<CatchBlock> catchBlocks = tryCatchNode.getCatchBlocks();

            final TryCatchStatement tryCatch = new TryCatchStatement( Expression.MYSTERY_OFFSET);

            final List<TypeReference> handledTypes = new ArrayList<>();

            for (final CatchBlock catchBlock : catchBlocks) {
                handledTypes.addAll(catchBlock.getCaughtTypes());
            }

            _handledTypes.push(handledTypes);
            tryCatch.setTryBlock(transformBlock(tryCatchNode.getTryBlock()));
            _handledTypes.pop();

            for (final CatchBlock catchBlock : catchBlocks) {
                final CatchClause catchClause = new CatchClause(transformBlock(catchBlock));
                final AstNodeCollection<AstType> exceptionTypes = catchClause.getExceptionTypes();

                for (final TypeReference caughtType : catchBlock.getCaughtTypes()) {
                    exceptionTypes.add(_astBuilder.convertType(caughtType));
                }

                final Variable exceptionVariable = catchBlock.getExceptionVariable();

                if (exceptionVariable != null) {
                    catchClause.setVariableName(exceptionVariable.getName());
                    catchClause.putUserData(Keys.VARIABLE, exceptionVariable);
                }

                tryCatch.getCatchClauses().add(catchClause);
            }

            if (finallyBlock != null && (!finallyBlock.getBody().isEmpty() || catchBlocks.isEmpty())) {
                tryCatch.setFinallyBlock(transformBlock(finallyBlock));
            }

            return tryCatch;
        }

        if (node instanceof BasicBlock) {
            final BasicBlock b = (BasicBlock) node;
            if (b.getChildren().size() == 1 && b.getChildren().get(0) instanceof Label) {
                final Label label = (Label) b.getChildren().get(0);
                return new LabelStatement(Expression.MYSTERY_OFFSET, label.getName());
            }
        }

        throw new IllegalArgumentException("Unknown node type: " + node);
    }

    private SynchronizedStatement transformSynchronized(final com.strobel.decompiler.ast.Expression expression, final TryCatchBlock tryCatch) {
        final SynchronizedStatement s = new SynchronizedStatement( expression.getOffset());

        s.setExpression((Expression) transformExpression(expression.getArguments().get(0), false));

        if (tryCatch.getCatchBlocks().isEmpty()) {
            s.setEmbeddedStatement(transformBlock(tryCatch.getTryBlock()));
        }
        else {
            tryCatch.setFinallyBlock(null);
            s.setEmbeddedStatement(new BlockStatement(transformNode(tryCatch, null)));
        }

        return s;
    }

    private AstNode transformExpression(final com.strobel.decompiler.ast.Expression e, final boolean isTopLevel) {
        // Claimed before the operands are transformed, so that a cast among them does not take them.
        final List<TypeAnnotation> operandAnnotations = claimOperandStartAnnotations(e);
        final AstNode node = transformByteCode(e, isTopLevel);

        if (!_codeAnnotations.isEmpty()) {
            annotateTypes(node, e);
        }

        for (final TypeAnnotation annotation : operandAnnotations) {
            final AstType type = node instanceof CastExpression ? ((CastExpression) node).getType()
                                                                : node instanceof InstanceOfExpression
                                                                  ? ((InstanceOfExpression) node).getType()
                                                                  : null;

            if (type != null) {
                new TypeAnnotationApplier(_astBuilder).annotate(type, annotation);
            }
        }

        return node;
    }

    /**
     * Older compilers, such as that of Java 8, place the annotations of a cast or of an {@code instanceof} test where the
     * computation of its operand starts, rather than on the instruction.
     */
    private List<TypeAnnotation> claimOperandStartAnnotations(final com.strobel.decompiler.ast.Expression byteCode) {
        final AstCode code = byteCode.getCode();

        if (_codeAnnotations.isEmpty() || code != AstCode.CheckCast && code != AstCode.InstanceOf) {
            return Collections.emptyList();
        }

        final int target = code == AstCode.CheckCast ? TypeAnnotation.CAST : TypeAnnotation.INSTANCEOF;
        final int start = expressionStart(byteCode);
        final List<TypeAnnotation> claimed = new ArrayList<>();

        for (final TypeAnnotation annotation : _codeAnnotations) {
            if (annotation.getTargetType() == target &&
                annotation.getIndex() == 0 &&
                annotation.getOffset() == start &&
                start < byteCode.getOffset() &&
                _placedAnnotations.add(annotation)) {

                claimed.add(annotation);
            }
        }

        return claimed;
    }

    /** Puts the type annotations of an instruction on the type which its expression names. */
    private void annotateTypes(final AstNode node, final com.strobel.decompiler.ast.Expression byteCode) {
        final TypeAnnotationApplier applier = new TypeAnnotationApplier(_astBuilder);
        final Integer newOffset = byteCode.getUserData(AstKeys.NEW_OFFSET);
        final int offset = newOffset != null ? newOffset : byteCode.getOffset();

        // The compiler places the annotations of an array creation where the computation of its lengths starts.
        final boolean isArray = node instanceof ArrayCreationExpression;
        final int start = isArray ? arrayCreationStart(byteCode) : offset;

        for (final TypeAnnotation annotation : _codeAnnotations) {
            if (annotation.getOffset() < start || annotation.getOffset() > offset) {
                continue;
            }

            // A creation nested in the lengths of another one is transformed first, and takes them.
            if (isArray && !_placedAnnotations.add(annotation)) {
                continue;
            }

            switch (annotation.getTargetType()) {
                case TypeAnnotation.CAST:
                    if (node instanceof CastExpression && annotation.getIndex() == 0) {
                        applier.annotate(((CastExpression) node).getType(), annotation);
                    }
                    break;

                case TypeAnnotation.INSTANCEOF:
                    if (node instanceof InstanceOfExpression) {
                        applier.annotate(((InstanceOfExpression) node).getType(), annotation);
                    }
                    break;

                case TypeAnnotation.NEW:
                    if (node instanceof ArrayCreationExpression) {
                        applier.annotate((ArrayCreationExpression) node, annotation);
                    }
                    else if (node instanceof ObjectCreationExpression) {
                        applier.annotate(((ObjectCreationExpression) node).getType(), annotation);
                    }
                    else if (node instanceof AnonymousObjectCreationExpression) {
                        applier.annotate(((AnonymousObjectCreationExpression) node).getType(), annotation);
                    }
                    break;

                case TypeAnnotation.CONSTRUCTOR_REFERENCE:
                case TypeAnnotation.METHOD_REFERENCE:
                    if (node instanceof MethodGroupExpression &&
                        ((MethodGroupExpression) node).getTarget() instanceof TypeReferenceExpression) {

                        applier.annotate(((TypeReferenceExpression) ((MethodGroupExpression) node).getTarget()).getType(), annotation);
                    }
                    break;

                default:
                    break;
            }
        }
    }

    private static int arrayCreationStart(final com.strobel.decompiler.ast.Expression creation) {
        // The length of an initialized array is pushed by an instruction of at most three bytes, which is gone.
        return creation.getCode() == AstCode.InitArray ? creation.getOffset() - 3 : expressionStart(creation);
    }

    /** The offset of the first instruction which computes an expression. */
    private static int expressionStart(final com.strobel.decompiler.ast.Expression expression) {
        int start = expression.getOffset();

        for (final com.strobel.decompiler.ast.Expression e : expression.getSelfAndChildrenRecursive(com.strobel.decompiler.ast.Expression.class)) {
            final Integer newOffset = e.getUserData(AstKeys.NEW_OFFSET);
            final int offset = newOffset != null ? newOffset : e.getOffset();

            if (offset >= 0 && offset < start) {
                start = offset;
            }
        }

        return start;
    }

    /**
     * Notes the type annotations of a local variable which an instruction accesses: a variable is live from the
     * instruction after the one which first stores it.
     */
    private void collectVariableAnnotations(final Variable variable, final int offset) {
        final VariableDefinition original = variable.getOriginalVariable();

        if (original == null || variable.isParameter()) {
            return;
        }

        for (final TypeAnnotation annotation : _codeAnnotations) {
            for (int i = 0; i < annotation.getLocalRangeCount(); i++) {
                final int start = annotation.getLocalStart(i);
                final int end = start + annotation.getLocalLength(i);

                // A store is at most four bytes long.
                if (annotation.getLocalSlot(i) == original.getSlot() && offset >= start - 4 && offset < end) {
                    Set<TypeAnnotation> annotations = _variableAnnotations.get(variable);

                    if (annotations == null) {
                        _variableAnnotations.put(variable, annotations = new LinkedHashSet<>());
                    }

                    annotations.add(annotation);
                }
            }
        }
    }

    @SuppressWarnings("ConstantConditions")
    /**
     * Makes the body of a lambda refer to the variables it captures.  Without debug information,
     * the name of the synthetic parameter which receives one has nothing to do with its own.
     */
    private static void referToCapturedVariables(final Lambda lambda, final List<com.strobel.decompiler.ast.Expression> captures) {
        final List<ParameterDefinition> parameters = lambda.getCapturedParameters();

        if (parameters.isEmpty()) {
            return;
        }

        for (final com.strobel.decompiler.ast.Expression e : lambda.getSelfAndChildrenRecursive(com.strobel.decompiler.ast.Expression.class)) {
            if (e.getOperand() instanceof Variable) {
                final int index = parameters.indexOf(((Variable) e.getOperand()).getOriginalParameter());

                if (index >= 0) {
                    e.setOperand(captures.get(index).getOperand());
                }
            }
        }
    }

    private AstNode transformByteCode(final com.strobel.decompiler.ast.Expression byteCode, final boolean isTopLevel) {
        final Object operand = byteCode.getOperand();
        final Label label = operand instanceof Label ? (Label) operand : null;
        final AstType operandType = operand instanceof TypeReference ? _astBuilder.convertType((TypeReference) operand) : AstType.NULL;
        final Variable variableOperand = operand instanceof Variable ? (Variable) operand : null;
        final FieldReference fieldOperand = operand instanceof FieldReference ? (FieldReference) operand : null;

        final List<Expression> arguments = new ArrayList<>();

        for (final com.strobel.decompiler.ast.Expression e : byteCode.getArguments()) {
            arguments.add((Expression) transformExpression(e, false));
        }

        final Expression arg1 = arguments.isEmpty() ? null : arguments.get(0);
        final Expression arg2 = arguments.size() >= 2 ? arguments.get(1) : null;
        final Expression arg3 = arguments.size() >= 3 ? arguments.get(2) : null;

        switch (byteCode.getCode()) {
            case Nop:
                return null;

            case AConstNull:
                return new NullReferenceExpression( byteCode.getOffset());

            case LdC: {
                if (operand instanceof TypeReference) {
                    operandType.getChildrenByRole(Roles.TYPE_ARGUMENT).clear();
                    return new ClassOfExpression(byteCode.getOffset(), operandType);
                }

                if (operand instanceof MethodHandle) {
                    return new MethodHandlePlaceholder((MethodHandle) operand);
                }

                final TypeReference type = byteCode.getInferredType() != null ? byteCode.getInferredType()
                                                                              : byteCode.getExpectedType();

                if (type != null) {
                    switch (type.getSimpleType()) {
                        case Byte:
                        case Short:
                            return new PrimitiveExpression(
                                byteCode.getOffset(),
                                JavaPrimitiveCast.cast(JvmType.Integer, operand)
                            );

                        default:
                            return new PrimitiveExpression(
                                byteCode.getOffset(),
                                JavaPrimitiveCast.cast(type.getSimpleType(), operand)
                            );
                    }
                }

                return new PrimitiveExpression(byteCode.getOffset(), operand);
            }

            case Pop:
            case Pop2:
            case Dup:
            case DupX1:
            case DupX2:
            case Dup2:
            case Dup2X1:
            case Dup2X2:
                return arg1;

            case Swap:
                return arg1;

            case I2L:
                return new CastExpression(_astBuilder.convertType(BuiltinTypes.Long), arg1);
            case I2F:
                return new CastExpression(_astBuilder.convertType(BuiltinTypes.Float), arg1);
            case I2D:
                return new CastExpression(_astBuilder.convertType(BuiltinTypes.Double), arg1);
            case L2I:
                return new CastExpression(_astBuilder.convertType(BuiltinTypes.Integer), arg1);
            case L2F:
                return new CastExpression(_astBuilder.convertType(BuiltinTypes.Float), arg1);
            case L2D:
                return new CastExpression(_astBuilder.convertType(BuiltinTypes.Double), arg1);
            case F2I:
                return new CastExpression(_astBuilder.convertType(BuiltinTypes.Integer), arg1);
            case F2L:
                return new CastExpression(_astBuilder.convertType(BuiltinTypes.Long), arg1);
            case F2D:
                return new CastExpression(_astBuilder.convertType(BuiltinTypes.Double), arg1);
            case D2I:
                return new CastExpression(_astBuilder.convertType(BuiltinTypes.Integer), arg1);
            case D2L:
                return new CastExpression(_astBuilder.convertType(BuiltinTypes.Long), arg1);
            case D2F:
                return new CastExpression(_astBuilder.convertType(BuiltinTypes.Float), arg1);
            case I2B:
                return new CastExpression(_astBuilder.convertType(BuiltinTypes.Byte), arg1);
            case I2C:
                return new CastExpression(_astBuilder.convertType(BuiltinTypes.Character), arg1);
            case I2S:
                return new CastExpression(_astBuilder.convertType(BuiltinTypes.Short), arg1);

            case Goto:
                return new GotoStatement(byteCode.getOffset(), ((Label) operand).getName());

            case GetStatic: {
                final FieldReference field = sourceReference(fieldOperand, fieldOperand.resolve());
                final ConvertTypeOptions options = new ConvertTypeOptions();
                options.setIncludeTypeParameterDefinitions(false);
                final MemberReferenceExpression fieldReference = _astBuilder.convertType(field.getDeclaringType(), options)
                                                                            .member(field.getName());
                fieldReference.putUserData(Keys.MEMBER_REFERENCE, field);
                return fieldReference;
            }

            case PutStatic: {
                final ConvertTypeOptions options = new ConvertTypeOptions();
                options.setIncludeTypeParameterDefinitions(false);

                final FieldDefinition resolvedField = fieldOperand.resolve();
                final FieldReference field = sourceReference(fieldOperand, resolvedField);
                final Expression fieldReference;

                if (resolvedField != null &&
                    resolvedField.isFinal() &&
                    StringUtilities.equals(resolvedField.getDeclaringType().getInternalName(), _context.getCurrentType().getInternalName())) {

                    //
                    // Fields marked 'static final' cannot be initialized using a fully qualified name.
                    //

                    fieldReference = new IdentifierExpression( byteCode.getOffset(), fieldOperand.getName());
                }
                else {
                    fieldReference = _astBuilder.convertType(field.getDeclaringType(), options)
                                                .member(field.getName());
                }

                fieldReference.putUserData(Keys.MEMBER_REFERENCE, field);
                return new AssignmentExpression(fieldReference, eraseConsumedResult(arg1));
            }

            case GetField: {
                final boolean widened = isWidened(arg1);
                final MemberReferenceExpression fieldReference = instanceField(arg1, fieldOperand, null, widened);

                if (widened) {
                    markWidened(fieldReference, fieldReference.getTarget());
                }

                return fieldReference;
            }

            case PutField: {
                final boolean widened = isWidened(arg1);
                final MemberReferenceExpression fieldReference = instanceField(arg1, fieldOperand, arg2, widened);

                final Expression value = eraseConsumedResult(arg2);

                return new AssignmentExpression(
                    fieldReference,
                    widened && isTypedByClassVariables(fieldOperand)
                    // Only a raw value still fits a field typed as before the widening.
                    ? eraseParameterizedResult(declaredType(fieldOperand),
                                               keepFieldSpecialization(fieldOperand, fieldReference.getTarget(), value))
                    : value
                );
            }

            case InvokeSpecial:
            case InvokeStatic:
                return transformCall(false, byteCode, arguments);
            case InvokeVirtual:
            case InvokeInterface:
                return transformCall(true, byteCode, arguments);

            case InvokeDynamic: {
                final DynamicCallSite callSite = (DynamicCallSite) operand;
                final MethodReference bootstrapMethod = callSite.getBootstrapMethod();

                if (CommonTypeReferences.LambdaMetafactory.isEquivalentTo(bootstrapMethod.getDeclaringType()) &&
                    ("metafactory".equals(bootstrapMethod.getName()) || "altMetafactory".equals(bootstrapMethod.getName())) &&
                    callSite.getBootstrapArguments().size() >= 3 &&
                    callSite.getBootstrapArguments().get(1) instanceof MethodHandle) {

                    final MethodHandle targetMethodHandle = (MethodHandle) callSite.getBootstrapArguments().get(1);
                    final MethodReference targetMethod = targetMethodHandle.getMethod();
                    final TypeReference declaringType = targetMethod.getDeclaringType();
                    final String methodName = targetMethod.isConstructor() ? "new" : targetMethod.getName();

                    final boolean hasInstanceArgument;

                    switch (targetMethodHandle.getHandleType()) {
                        case GetField:
                        case PutField:
                        case InvokeVirtual:
                        case InvokeInterface:
                        case InvokeSpecial:
//                            assert arg1 != null;
                            hasInstanceArgument = arg1 != null;
                            break;

                        default:
                            hasInstanceArgument = false;
                            break;
                    }

                    final MethodGroupExpression methodGroup = new MethodGroupExpression(
                        byteCode.getOffset(),
                        hasInstanceArgument ? arg1
                                            : new TypeReferenceExpression( byteCode.getOffset(), _astBuilder.convertType(declaringType)),
                        methodName
                    );

                    methodGroup.getClosureArguments().addAll(
                        hasInstanceArgument ? arguments.subList(1, arguments.size()) : arguments
                    );

                    methodGroup.putUserData(Keys.DYNAMIC_CALL_SITE, callSite);
                    methodGroup.putUserData(Keys.MEMBER_REFERENCE, targetMethod);

                    if (byteCode.getInferredType() != null) {
                        methodGroup.putUserData(Keys.TYPE_REFERENCE, byteCode.getInferredType());
                    }

                    // A raw receiver could select another overload or erase the method's exception inference.
                    if (hasInstanceArgument &&
                        isWidened(arg1) &&
                        (isOverloadedOnClassVariables(targetMethod) ||
                         takesClassTypeVariables(targetMethod) && throwsOwnVariable(targetMethod)) &&
                        callSite.getBootstrapArguments().get(2) instanceof IMethodSignature) {

                        final Map<String, TypeReference> typeArguments = _receiverSpecialization.receiverTypeArguments(
                            targetMethod,
                            (IMethodSignature) callSite.getBootstrapArguments().get(2),
                            byteCode.getInferredType()
                        );

                        ReceiverSpecialization.addThrownTypeArguments(typeArguments,
                                               _receiverSpecialization.thrownByDescriptor(targetMethod, byteCode.getInferredType()));

                        for (final String variable : typeArguments.keySet()) {
                            if (_receiverSpecialization.specializeReceiver(methodGroup, declaringType, typeArguments, variable)) {
                                return methodGroup;
                            }
                        }
                    }

                    // A widened receiver would throw the bound of its type variable.
                    if (hasInstanceArgument && isWidened(arg1)) {
                        final Map<String, TypeReference> thrown = _receiverSpecialization.thrownByDescriptor(targetMethod,
                                                                                    byteCode.getInferredType());

                        if (!thrown.isEmpty()) {
                            final Object signature = callSite.getBootstrapArguments().get(2);
                            final Map<String, TypeReference> typeArguments =
                                signature instanceof IMethodSignature
                                ? _receiverSpecialization.receiverTypeArguments(targetMethod,
                                                        (IMethodSignature) signature,
                                                        byteCode.getInferredType())
                                : new HashMap<>();

                            ReceiverSpecialization.addThrownTypeArguments(typeArguments, thrown);

                            if (_receiverSpecialization.specializeReceiver(
                                    methodGroup,
                                    declaringType,
                                    typeArguments,
                                    thrown.keySet().iterator().next()
                                )) {

                                return methodGroup;
                            }
                        }
                    }

                    // The result of a member of a widened receiver only fits the raw functional interface.
                    TypeReference returned = declaredType(targetMethod);

                    while (returned != null && returned.isArray()) {
                        returned = returned.getElementType();
                    }

                    if (hasInstanceArgument &&
                        isWidened(arg1) &&
                        returned != null &&
                        returned.isGenericParameter()) {

                        final TypeReference functionType = byteCode.getInferredType();
                        final boolean generic = functionType instanceof IGenericInstance;
                        final Object implemented = callSite.getBootstrapArguments().get(2);

                        // Neither an inherited nor a fixed descriptor can be adapted, so the receiver is
                        // specialized.
                        if ((!generic ||
                             !acceptsErasedReferenceResult(functionType, targetMethod) ||
                             !targetMethod.getParameters().isEmpty() && withObjectResult(functionType) == null) &&
                            implemented instanceof IMethodSignature &&
                            _receiverSpecialization.specializeReceiver(
                                methodGroup,
                                declaringType,
                                _receiverSpecialization.receiverTypeArguments(targetMethod, (IMethodSignature) implemented, functionType),
                                returned.getSimpleName()
                            )) {

                            return methodGroup;
                        }

                        if (generic) {
                            return adaptReturnType(methodGroup, targetMethod, (IGenericInstance) functionType);
                        }
                    }

                    if (hasInstanceArgument &&
                        isWidened(arg1) &&
                        !takesClassTypeVariables(targetMethod) &&
                        throwsOwnVariable(targetMethod)) {

                        final Expression receiver = methodGroup.getTarget();

                        receiver.remove();
                        methodGroup.setTarget(new ParenthesizedExpression(
                            wildcardReceiver(receiver, declaringType)
                        ));
                    }

                    return methodGroup;
                }

                break;
            }

            case Bind: {
                final Lambda lambda = (Lambda) byteCode.getOperand();
                final LambdaExpression lambdaExpression = new LambdaExpression(byteCode.getOffset());
                final AstNodeCollection<ParameterDeclaration> declarations = lambdaExpression.getParameters();

                for (final Variable v : lambda.getParameters()) {
                    final ParameterDefinition p = v.getOriginalParameter();
                    final ParameterDeclaration d = new ParameterDeclaration(v.getName(), null);

                    d.putUserData(Keys.PARAMETER_DEFINITION, p);
                    d.putUserData(Keys.VARIABLE, v);

                    for (final CustomAnnotation annotation : p.getAnnotations()) {
                        d.getAnnotations().add(_astBuilder.createAnnotation(annotation));
                    }

                    declarations.add(d);

                    if (p.isFinal()) {
                        EntityDeclaration.addModifier(d, Flags.Flag.FINAL);
                    }
                }

                referToCapturedVariables(lambda, byteCode.getArguments());

                final List<TypeAnnotation> enclosingAnnotations = _codeAnnotations;
                _codeAnnotations = TypeAnnotationApplier.codeAnnotations(lambda.getBodyMethod());

                final BlockStatement body = transformBlock(lambda.getBody());

                _codeAnnotations = enclosingAnnotations;

                lambdaExpression.setBody(body);
                lambdaExpression.putUserData(Keys.TYPE_REFERENCE, byteCode.getInferredType());

                lambdaExpression.putUserData(Keys.LAMBDA_METHOD, lambda.getBodyMethod());

                final DynamicCallSite callSite = lambda.getCallSite();

                if (callSite != null) {
                    lambdaExpression.putUserData(Keys.DYNAMIC_CALL_SITE, callSite);
                }

                return lambdaExpression;
            }

            case ArrayLength:
                final MemberReferenceExpression length = discardResultCast(arg1).member("length");
                final Variable array = arg1.getUserData(Keys.VARIABLE);
                final TypeReference arrayType = _widenedVariables.contains(array)
                                                ? array.getType()
                                                : single(byteCode.getArguments()).getInferredType();

                if (arrayType != null) {
                    length.putUserData(
                        Keys.MEMBER_REFERENCE,
                        _parser.parseField(arrayType, "length", "I")
                    );
                }

                return length;

            case AThrow:
                return new ThrowStatement(castToThrownVariable(arg1));

            case CheckCast:
                return new CastExpression(operandType, arg1);

            case InstanceOf:
                return new InstanceOfExpression( byteCode.getOffset(), arg1, operandType);

            case MonitorEnter:
            case MonitorExit:
                break;

            case MultiANewArray: {
                final ArrayCreationExpression arrayCreation =
                        new ArrayCreationExpression( byteCode.getOffset());

                int rank = 0;
                AstType elementType = operandType;

                while (elementType instanceof ComposedType) {
                    rank += ((ComposedType) elementType).getArraySpecifiers().size();
                    elementType = ((ComposedType) elementType).getBaseType();
                }

                arrayCreation.setType(elementType.clone());

                for (int i = 0; i < arguments.size(); i++) {
                    arrayCreation.getDimensions().add(arguments.get(i));
                    --rank;
                }

                for (int i = 0; i < rank; i++) {
                    arrayCreation.getAdditionalArraySpecifiers().add(new ArraySpecifier());
                }

                return arrayCreation;
            }

            case Breakpoint:
                return null;

            case Load: {
                if (!variableOperand.isParameter()) {
                    _localVariablesToDefine.add(variableOperand);
                }
                if (variableOperand.isParameter() && variableOperand.getOriginalParameter().getPosition() < 0) {
                    final ThisReferenceExpression self = new ThisReferenceExpression( byteCode.getOffset());
                    self.putUserData(Keys.TYPE_REFERENCE, _context.getCurrentType());
                    return self;
                }
                final IdentifierExpression name = new IdentifierExpression( byteCode.getOffset(),
                        variableOperand.getName());
                name.putUserData(Keys.VARIABLE, variableOperand);

                markLocalLoad(name);
                collectVariableAnnotations(variableOperand, byteCode.getOffset());

                return name;
            }

            case Store: {
                if (!variableOperand.isParameter()) {
                    _localVariablesToDefine.add(variableOperand);
                }
                final IdentifierExpression name = new IdentifierExpression( byteCode.getOffset(),
                        variableOperand.getName());
                name.putUserData(Keys.VARIABLE, variableOperand);
                widenVariable(variableOperand, arg1);
                collectVariableAnnotations(variableOperand, byteCode.getOffset());
                return new AssignmentExpression(name, eraseConsumedResult(arg1));
            }

            case LoadElement: {
                // The compiler may cast an array of the widened type before accessing its elements.
                final Expression indexed = unwrapUnmarkedCasts(arg1);

                final TypeReference indexedType = indexed.getUserData(Keys.WIDENED_TYPE);
                final boolean widened = isWidened(indexed) || indexedType != null && indexedType.isArray();
                final Expression source = indexed == arg1 ? null : indexed;
                final IndexerExpression element = new IndexerExpression( byteCode.getOffset(), discardResultCast(arg1), arg2);

                if (widened) {
                    markWidened(element, source != null ? source : element.getTarget());
                }

                final TypeReference widenedArray = element.getTarget().getUserData(Keys.WIDENED_TYPE);

                if (widenedArray != null && widenedArray.isArray()) {
                    element.putUserData(Keys.WIDENED_TYPE, widenedArray.getElementType());
                }

                return element;
            }
            case StoreElement: {
                final boolean widened = isWidened(arg1);
                final Expression target = discardResultCast(arg1);
                final TypeReference storedArray = widened ? declaredTypeOf(target) : null;
                final Expression value = eraseConsumedResult(arg3);

                return new AssignmentExpression(
                    new IndexerExpression( byteCode.getOffset(), target, arg2),
                    storedArray != null && storedArray.isArray()
                    // Only a raw value still fits an element typed as before the widening.
                    ? eraseParameterizedResult(storedArray.getElementType(), keepElementSpecialization(target, value))
                    : value
                );
            }

            case Add:
                return new BinaryOperatorExpression(arg1, BinaryOperatorType.ADD, arg2);
            case Sub:
                return new BinaryOperatorExpression(arg1, BinaryOperatorType.SUBTRACT, arg2);
            case Mul:
                return new BinaryOperatorExpression(arg1, BinaryOperatorType.MULTIPLY, arg2);
            case Div:
                return new BinaryOperatorExpression(arg1, BinaryOperatorType.DIVIDE, arg2);
            case Rem:
                return new BinaryOperatorExpression(arg1, BinaryOperatorType.MODULUS, arg2);
            case Neg:
                return new UnaryOperatorExpression(UnaryOperatorType.MINUS, arg1);
            case Shl:
                return new BinaryOperatorExpression(arg1, BinaryOperatorType.SHIFT_LEFT, arg2);
            case Shr:
                return new BinaryOperatorExpression(arg1, BinaryOperatorType.SHIFT_RIGHT, arg2);
            case UShr:
                return new BinaryOperatorExpression(arg1, BinaryOperatorType.UNSIGNED_SHIFT_RIGHT, arg2);
            case And:
                return new BinaryOperatorExpression(arg1, BinaryOperatorType.BITWISE_AND, arg2);
            case Or:
                return new BinaryOperatorExpression(arg1, BinaryOperatorType.BITWISE_OR, arg2);
            case Not:
                return new UnaryOperatorExpression(UnaryOperatorType.NOT, arg1);
            case Xor:
                return new BinaryOperatorExpression(arg1, BinaryOperatorType.EXCLUSIVE_OR, arg2);

            case Inc: {
                if (!variableOperand.isParameter()) {
                    _localVariablesToDefine.add(variableOperand);
                }

                final IdentifierExpression name = new IdentifierExpression( byteCode.getOffset(),
                        variableOperand.getName());

                name.getIdentifierToken().putUserData(Keys.VARIABLE, variableOperand);
                name.putUserData(Keys.VARIABLE, variableOperand);

                final PrimitiveExpression deltaExpression = (PrimitiveExpression) arg1;
                final int delta = (int) JavaPrimitiveCast.cast(JvmType.Integer, deltaExpression.getValue());

                switch (delta) {
                    case -1:
                        return new UnaryOperatorExpression(UnaryOperatorType.DECREMENT, name);
                    case 1:
                        return new UnaryOperatorExpression(UnaryOperatorType.INCREMENT, name);
                    default:
                        return new AssignmentExpression(name, AssignmentOperatorType.ADD, arg1);
                }
            }

            case CmpEq:
                return new BinaryOperatorExpression(arg1, BinaryOperatorType.EQUALITY, arg2);
            case CmpNe:
                return new BinaryOperatorExpression(arg1, BinaryOperatorType.INEQUALITY, arg2);
            case CmpLt:
                return comparison(byteCode, arg1, BinaryOperatorType.LESS_THAN, arg2);
            case CmpGe:
                return comparison(byteCode, arg1, BinaryOperatorType.GREATER_THAN_OR_EQUAL, arg2);
            case CmpGt:
                return comparison(byteCode, arg1, BinaryOperatorType.GREATER_THAN, arg2);
            case CmpLe:
                return comparison(byteCode, arg1, BinaryOperatorType.LESS_THAN_OR_EQUAL, arg2);

            case Return:
                return new ReturnStatement(byteCode.getOffset(), arg1 != null ? eraseConsumedResult(arg1) : null);

            case NewArray: {
                final ArrayCreationExpression arrayCreation =
                        new ArrayCreationExpression( byteCode.getOffset());

                TypeReference elementType = operandType.getUserData(Keys.TYPE_REFERENCE);

                while (elementType.isArray()) {
                    arrayCreation.getAdditionalArraySpecifiers().add(new ArraySpecifier());
                    elementType = elementType.getElementType();
                }

                arrayCreation.setType(_astBuilder.convertType(elementType));
                arrayCreation.getDimensions().add(arg1);

                return arrayCreation;
            }

            case LogicalNot:
                return new UnaryOperatorExpression(UnaryOperatorType.NOT, arg1);

            case LogicalAnd:
                return new BinaryOperatorExpression(arg1, BinaryOperatorType.LOGICAL_AND, arg2);
            case LogicalOr:
                return new BinaryOperatorExpression(arg1, BinaryOperatorType.LOGICAL_OR, arg2);

            case InitObject:
                return transformCall(false, byteCode, arguments);

            case InitArray: {
                final ArrayCreationExpression arrayCreation =
                        new ArrayCreationExpression( byteCode.getOffset());

                TypeReference elementType = operandType.getUserData(Keys.TYPE_REFERENCE);

                while (elementType.isArray()) {
                    arrayCreation.getAdditionalArraySpecifiers().add(new ArraySpecifier());
                    elementType = elementType.getElementType();
                }

                arrayCreation.setType(_astBuilder.convertType(elementType));
                arrayCreation.setInitializer(new ArrayInitializerExpression(arguments));

                return arrayCreation;
            }

            case Wrap:
                return null;

            case TernaryOp:
                return new ConditionalExpression(arg1, arg2, arg3);

            case LoopOrSwitchBreak:
                return label != null ? new GotoStatement(byteCode.getOffset(), label.getName()) : new BreakStatement(byteCode.getOffset());

            case LoopContinue:
                return label != null ? new ContinueStatement(byteCode.getOffset(), label.getName()) : new ContinueStatement( byteCode.getOffset());

            case CompoundAssignment:
                throw ContractUtils.unreachable();

            case PreIncrement: {
                final Integer incrementAmount = (Integer) operand;
                if (incrementAmount < 0) {
                    return new UnaryOperatorExpression(UnaryOperatorType.DECREMENT, arg1);
                }
                return new UnaryOperatorExpression(UnaryOperatorType.INCREMENT, arg1);
            }

            case PostIncrement: {
                final Integer incrementAmount = (Integer) operand;
                if (incrementAmount < 0) {
                    return new UnaryOperatorExpression(UnaryOperatorType.POST_DECREMENT, arg1);
                }
                return new UnaryOperatorExpression(UnaryOperatorType.POST_INCREMENT, arg1);
            }

            case Box:
            case Unbox:
                throw ContractUtils.unreachable();

            case Leave:
            case EndFinally:
                return null;

            case DefaultValue:
                return AstBuilder.makeDefaultValue((TypeReference) operand);
        }

        final Expression inlinedAssembly = inlineAssembly(byteCode, arguments);

        if (operand instanceof DynamicCallSite) {
            inlinedAssembly.putUserData(Keys.DYNAMIC_CALL_SITE, (DynamicCallSite) operand);
        }

        if (isTopLevel) {
            return new ExpressionStatement(inlinedAssembly);
        }

        return inlinedAssembly;
    }

    /**
     * Returns the reference to use in the source code for a static member.  The compiler names the class
     * from which the member is accessed, which has no name of its own if it is anonymous: the type
     * declaring the inherited member must be used instead, as in the body of an enum constant accessing
     * another constant.
     */
    private static BinaryOperatorExpression comparison(
        final com.strobel.decompiler.ast.Expression byteCode,
        final Expression left,
        final BinaryOperatorType operator,
        final Expression right) {

        final BinaryOperatorExpression result = new BinaryOperatorExpression(left, operator, right);

        result.putUserData(AstKeys.FLOATING_COMPARISON, byteCode.getUserData(AstKeys.FLOATING_COMPARISON));
        return result;
    }

    private static <T extends MemberReference> T sourceReference(final T member, final IMemberDefinition definition) {
        final TypeDefinition qualifier = member.getDeclaringType().resolve();

        if (qualifier != null && qualifier.isAnonymous() && definition != null) {
            @SuppressWarnings("unchecked")
            final T declared = (T) definition;
            return declared;
        }

        return member;
    }

    private Expression transformCall(
        final boolean isVirtual,
        final com.strobel.decompiler.ast.Expression byteCode,
        final List<Expression> arguments) {

        MethodReference methodReference = (MethodReference) byteCode.getOperand();

        if (byteCode.getCode() == AstCode.InvokeStatic) {
            methodReference = sourceReference(methodReference, methodReference.resolve());
        }

        final boolean hasThis = byteCode.getCode() == AstCode.InvokeVirtual ||
                                byteCode.getCode() == AstCode.InvokeInterface ||
                                byteCode.getCode() == AstCode.InvokeSpecial;

        Expression target;
        boolean widenedReceiver = false;

        final TypeReference declaringType = methodReference.getDeclaringType();

        if (hasThis) {
            final Expression receiver = arguments.remove(0);

            widenedReceiver = isWidened(receiver);

            // A widened receiver would throw the bound of its type variable.
            final Map<String, TypeReference> thrown =
                widenedReceiver ? _receiverSpecialization.thrownTypeArguments(methodReference, byteCode.getOffset())
                                : Collections.<String, TypeReference>emptyMap();
            final boolean takesVariables = widenedReceiver && takesClassTypeVariables(methodReference);

            if (takesVariables && thrown.isEmpty() &&
                (throwsOwnVariable(methodReference) ||
                 takesGenericFunction(methodReference, arguments) ||
                 takesClassGenericFunction(methodReference, arguments))) {

                // A raw receiver would erase what the method throws and the types of its lambdas, so the
                // arguments specialize it.
                final Expression discarded = receiverForMemberAccess(receiver);

                target = receiverFromArguments(discarded, methodReference, arguments);

                if (target == discarded) {
                    target = rawReceiver(discarded, declaringType);
                }
            }
            else if (takesVariables && thrown.isEmpty()) {
                // Only a raw receiver still takes the arguments typed as before the widening.
                target = rawReceiver(receiver, declaringType);
            }
            else {
                final Expression discarded = receiverForMemberAccess(receiver);

                target = discarded;

                if (!thrown.isEmpty()) {
                    final Map<String, TypeReference> typeArguments = _receiverSpecialization.argumentTypeArguments(methodReference, arguments);

                    ReceiverSpecialization.addThrownTypeArguments(typeArguments, thrown);
                    target = _receiverSpecialization.specializedReceiver(
                        discarded,
                        declaringType,
                        typeArguments,
                        thrown.keySet().iterator().next()
                    );
                }

                if (takesVariables && target == discarded) {
                    target = rawReceiver(discarded, declaringType);
                }
            }

            if (widenedReceiver && thrown.isEmpty() && !takesVariables &&
                (throwsOwnVariable(methodReference) || takesGenericFunction(methodReference, arguments))) {

                // A raw receiver would erase the type variables of the method, along with what it throws and
                // the types of its lambdas.
                target = wildcardReceiver(target, declaringType);
            }

            if (target instanceof NullReferenceExpression) {
                target = new CastExpression(_astBuilder.convertType(declaringType), target);
            }
        }
        else {
            final MethodDefinition resolvedMethod;

            if (byteCode.getCode() == AstCode.InvokeStatic &&
                declaringType.isEquivalentTo(_context.getCurrentType()) &&
                (!_context.getSettings().getForceExplicitTypeArguments() ||
                 (resolvedMethod = methodReference.resolve()) == null ||
                 !resolvedMethod.isGenericMethod())) {

                target = Expression.NULL;
            }
            else {
                final ConvertTypeOptions options = new ConvertTypeOptions();
                options.setIncludeTypeArguments(false);
                options.setIncludeTypeParameterDefinitions(false);
                options.setAllowWildcards(false);
                target = new TypeReferenceExpression( byteCode.getOffset(), _astBuilder.convertType(declaringType, options));
            }
        }

        if (target instanceof ThisReferenceExpression) {
            if (!isVirtual && !declaringType.isEquivalentTo(_method.getDeclaringType())) {
                target = new SuperReferenceExpression( byteCode.getOffset());
                target.putUserData(Keys.TYPE_REFERENCE, declaringType);
            }
        }
        else if (methodReference.isConstructor()) {
            final ObjectCreationExpression creation;
            final TypeDefinition resolvedType = declaringType.resolve();

            if (resolvedType != null) {
                final AstType declaredType;

                TypeReference instantiatedType;

                if (resolvedType.isAnonymous()) {
                    if (resolvedType.getExplicitInterfaces().isEmpty()) {
                        instantiatedType = resolvedType.getBaseType();
                    }
                    else {
                        instantiatedType = resolvedType.getExplicitInterfaces().get(0);
                    }
                }
                else {
                    instantiatedType = resolvedType;
                }

                final List<TypeReference> typeArguments = byteCode.getUserData(AstKeys.TYPE_ARGUMENTS);

                if (typeArguments != null &&
                    resolvedType.isGenericDefinition() &&
                    typeArguments.size() == resolvedType.getGenericParameters().size()) {

                    instantiatedType = instantiatedType.makeGenericType(typeArguments);
                }

                declaredType = _astBuilder.convertType(instantiatedType);

                if (resolvedType.isAnonymous()) {
                    creation = new AnonymousObjectCreationExpression(
                        byteCode.getOffset(),
                        _astBuilder.createType(resolvedType).clone(),
                        declaredType
                    );
                }
                else {
                    creation = new ObjectCreationExpression( byteCode.getOffset(), declaredType);
                }
            }
            else {
                final ConvertTypeOptions options = new ConvertTypeOptions();
                options.setIncludeTypeParameterDefinitions(false);
                creation = new ObjectCreationExpression( byteCode.getOffset(), _astBuilder.convertType(declaringType, options));
            }

            _adjustingCreation = true;

            try {
                creation.getArguments().addAll(adjustArgumentsForMethodCall(methodReference, null, arguments));
            }
            finally {
                _adjustingCreation = false;
            }

            creation.putUserData(Keys.MEMBER_REFERENCE, methodReference);

            return creation;
        }

        final InvocationExpression invocation;

        if (methodReference.isConstructor()) {
            invocation = new InvocationExpression(
                byteCode.getOffset(),
                target,
                adjustArgumentsForMethodCall(seenFromThisClass(methodReference), null, arguments)
            );
        }
        else {
            final TypeReference rawArgumentResult = inferRawArgumentResult(methodReference, arguments);
            final List<Expression> adjustedArguments = adjustArgumentsForMethodCall(
                methodReference,
                hasThis ? target : null,
                arguments
            );

            if (isRawCast(target) && takesClassTypeVariables(methodReference)) {
                keepMemberSelection(methodReference, adjustedArguments);
            }

            // The type arguments inferred from the arguments do not hold for a widened argument.
            final boolean widened = any(adjustedArguments, a -> a.getUserData(Keys.SELECTS_OVERLOAD) != null);

            final List<AstType> typeArguments = widened ? widenedTypeArguments(methodReference, adjustedArguments)
                                                        : convertTypeArguments(methodReference);

            if (target.isNull() && !typeArguments.isEmpty()) {
                final ConvertTypeOptions options = new ConvertTypeOptions();
                options.setIncludeTypeArguments(false);
                options.setIncludeTypeParameterDefinitions(false);
                options.setAllowWildcards(false);
                target = new TypeReferenceExpression(byteCode.getOffset(), _astBuilder.convertType(declaringType, options));
            }

            invocation = target.invoke(methodReference.getName(), typeArguments, adjustedArguments);

            if (target.isNull()) {
                invocation.setOffset(byteCode.getOffset());
            }

            if (widened) {
                invocation.putUserData(Keys.MEMBER_REFERENCE, methodReference);
                invocation.putUserData(Keys.WIDENED_BOUNDS, widenedBounds(methodReference.resolve(), adjustedArguments));

                final TypeReference resultType = widenedResultType(methodReference.resolve(), adjustedArguments);

                if (resultType != null) {
                    invocation.putUserData(Keys.WIDENED_TYPE, resultType);

                    if (!resultType.isArray()) {
                        invocation.putUserData(Keys.WIDENED_RECEIVER, true);
                    }
                }

                final MethodDefinition definition = methodReference.resolve();
                final TypeReference returned = definition.getReturnType();

                if (returned.getDeclaringType() instanceof IGenericInstance &&
                    resultDependsOnWidening(definition, adjustedArguments)) {

                    invocation.putUserData(Keys.WIDENED_RECEIVER, true);
                    invocation.putUserData(Keys.WIDENED_TYPE, MetadataHelper.erase(returned));
                }

                final TypeReference dependentBound = dependentResultBound(definition, adjustedArguments);

                if (dependentBound != null) {
                    return eraseParameterizedResult(dependentBound, invocation);
                }

                return resultDependsOnWidening(definition, adjustedArguments) ||
                       invocation.getTarget() instanceof MemberReferenceExpression &&
                       ((MemberReferenceExpression) invocation.getTarget()).getTypeArguments().isEmpty() &&
                       any(definition.getGenericParameters(), v -> !isInferredFromArguments(v, definition) &&
                                                                  mentions(definition.getReturnType(), v.getSimpleName()))
                       ? eraseParameterizedResult(definition.getReturnType(), invocation)
                       : invocation;
            }

            if (!widenedReceiver && rawArgumentResult != null) {
                invocation.putUserData(Keys.WIDENED_TYPE, rawArgumentResult);
                markWidened(invocation, Collections.<TypeReference>emptyList());
            }
        }

        invocation.putUserData(Keys.MEMBER_REFERENCE, methodReference);

        if (widenedReceiver) {
            markWidened(invocation, target);
            markRawReceiverResult(invocation, target, methodReference);
        }

        return invocation;
    }

    /**
     * Preserves the inferred raw result of a generic call when an argument changes a returned
     * type variable, without discarding independent type arguments.
     */
    private static TypeReference inferRawArgumentResult(
        final MethodReference method,
        final List<Expression> arguments) {

        final MethodDefinition definition = method.resolve();
        final Map<Integer, TypeReference> widened = rawResultArguments(method, arguments);

        if (definition == null || widened.isEmpty()) {
            return null;
        }

        final Map<TypeReference, TypeReference> substitutions = new HashMap<>();
        final List<GenericParameter> variables = definition.getGenericParameters();

        if (method instanceof IGenericInstance) {
            final List<TypeReference> inferred = ((IGenericInstance) method).getTypeArguments();

            for (int i = 0; i < variables.size() && i < inferred.size(); i++) {
                substitutions.put(variables.get(i), inferred.get(i));
            }
        }

        for (final Map.Entry<Integer, TypeReference> entry : widened.entrySet()) {
            final TypeReference variable = definition.getParameters().get(entry.getKey()).getParameterType();

            if (MetadataHelper.isSameType(definition.getReturnType(), variable, true)) {
                return entry.getValue();
            }

            substitutions.put(variable, entry.getValue());
        }

        return TypeSubstitutionVisitor.instance().visit(definition.getReturnType(), substitutions);
    }

    /** Identifies independently inferred result variables whose arguments have become raw. */
    private static Map<Integer, TypeReference> rawResultArguments(
        final MethodReference method,
        final List<Expression> arguments) {

        final MethodDefinition definition = method.resolve();

        if (definition == null || definition.getParameters().size() != arguments.size()) {
            return Collections.emptyMap();
        }

        final Map<Integer, TypeReference> widened = new HashMap<>();

        for (final GenericParameter variable : definition.getGenericParameters()) {
            if (!mentions(definition.getReturnType(), variable.getSimpleName())) {
                continue;
            }

            final int index = resultArgumentIndex(definition, variable, arguments);

            if (index < 0) {
                continue;
            }

            final Expression argument = arguments.get(index);
            final TypeReference type = isRawCast(argument)
                                       ? ((CastExpression) argument).getType().toTypeReference()
                                       : widenedTypeOf(argument);

            if (type != null && (MetadataHelper.isRawType(type) || type.isGenericDefinition())) {
                widened.put(index, MetadataHelper.erase(type));
            }
        }

        return widened;
    }

    private static int resultArgumentIndex(
        final MethodDefinition method,
        final TypeReference returned,
        final List<Expression> arguments) {
        final String name = returned.getSimpleName();

        if (any(method.getGenericParameters(), variable -> !MetadataHelper.isSameType(variable, returned, true) &&
                                                           variable.hasExtendsBound() &&
                                                           mentions(variable.getExtendsBound(), name))) {

            return -1;
        }

        int index = -1;
        final List<ParameterDefinition> parameters = method.getParameters();

        for (int i = 0; i < parameters.size(); i++) {
            final TypeReference parameter = parameters.get(i).getParameterType();

            if (arguments.get(i) instanceof NullReferenceExpression) {
                continue;
            }

            if (MetadataHelper.isSameType(returned, parameter, true)) {
                if (index >= 0) {
                    return -1;
                }

                index = i;
            }
            else if (mentions(parameter, name)) {
                return -1;
            }
        }

        return index;
    }

    /** Records the erased return type when a widened receiver has lost its type arguments. */
    private void markRawReceiverResult(
        final InvocationExpression invocation,
        final Expression receiver,
        final MethodReference method) {

        final MethodDefinition definition = method.resolve();

        if (definition == null || receiverVariables(definition.getDeclaringType()).isEmpty()) {
            return;
        }

        final TypeReference declared = definition.getReturnType();
        final TypeReference erased = MetadataHelper.erase(declared);

        if (MetadataHelper.isSameType(declared, erased)) {
            return;
        }

        if (isRawCast(receiver)) {
            invocation.putUserData(Keys.WIDENED_TYPE, erased);
            return;
        }

        if (receiver instanceof CastExpression && hasReceiverTypeArguments(((CastExpression) receiver).getType())) {
            return;
        }

        final TypeReference widened = widenedTypeOf(receiver);
        final ResolveResult resolved = new JavaResolver(_context).apply(receiver);
        final TypeReference type = widened != null ? widened : resolved != null ? resolved.getType() : null;

        if (type != null && (MetadataHelper.isRawType(type) || type.isGenericDefinition())) {
            invocation.putUserData(Keys.WIDENED_TYPE, erased);
        }
        else if (widened != null && type instanceof IGenericInstance && mentionsAny(declared, definition)) {
            final TypeReference specialized = MetadataHelper.asMemberOf(definition, type).getReturnType();
            invocation.putUserData(Keys.WIDENED_TYPE, MetadataHelper.erase(specialized));
        }
    }

    /**
     * Widening an argument also changes the type arguments of a parameterized result which depends on
     * it, and no cast of that result survives erasure: the raw type is compatible with what was
     * expected.
     */
    private Expression eraseParameterizedResult(final TypeReference declared, final Expression result) {
        TypeReference element = declared;

        while (element.isArray()) {
            element = element.getElementType();
        }

        if (element instanceof IGenericInstance &&
            element.containsGenericParameters() &&
            !(result instanceof NullReferenceExpression)) {
            TypeReference target = MetadataHelper.erase(declared);

            if (!isAccessibleType(element)) {
                // Such a result can only be consumed as one of its supertypes.
                target = accessibleGenericSupertype(element);

                if (target == null) {
                    return result;
                }

                for (TypeReference type = declared; type.isArray(); type = type.getElementType()) {
                    target = target.makeArrayType();
                }
            }

            final CastExpression cast = resultCast(target, result);
            cast.putUserData(Keys.WIDENED_TYPE, target);
            return cast;
        }

        return result;
    }

    /**
     * Returns the type of a result declared as a type variable of a widened parameter, or as an array of
     * it, or {@code null}.
     */
    private static TypeReference widenedResultType(final MethodDefinition method, final List<Expression> arguments) {
        TypeReference declared = method.getReturnType();
        int rank = 0;

        while (declared.isArray()) {
            declared = declared.getElementType();
            rank++;
        }

        if (!declared.isGenericParameter()) {
            return null;
        }

        for (int i = 0; i < arguments.size(); i++) {
            TypeReference type = arguments.get(i).getUserData(Keys.SELECTS_OVERLOAD);

            if (type != null &&
                variableChain(method.getParameters().get(i).getParameterType()).contains(declared.getSimpleName())) {

                // Of an intersection, the first type is the one to which the compiler erases it.
                if (type instanceof ICompoundType) {
                    final ICompoundType intersection = (ICompoundType) type;

                    type = intersection.getBaseType() != null ? intersection.getBaseType()
                                                              : first(intersection.getInterfaces());
                }

                while (rank-- > 0) {
                    type = type.makeArrayType();
                }

                return type;
            }
        }

        return null;
    }

    /** Returns the widened type of a value, which may come from either branch of nested conditionals. */
    private static TypeReference widenedTypeOf(final Expression value) {
        if (!(value instanceof ConditionalExpression)) {
            return value.getUserData(Keys.WIDENED_TYPE);
        }

        final TypeReference first = widenedTypeOf(((ConditionalExpression) value).getTrueExpression());
        final TypeReference second = widenedTypeOf(((ConditionalExpression) value).getFalseExpression());

        if (first == null || second != null && MetadataHelper.isAssignableFrom(second, first)) {
            return second;
        }

        return second == null || MetadataHelper.isAssignableFrom(first, second)
               ? first
               : MetadataHelper.findCommonSuperType(first, second);
    }

    /**
     * Without debug information, the type of a local was inferred from the argument before its widening.
     */
    private void widenVariable(final Variable variable, final Expression value) {
        if (value instanceof ConditionalExpression) {
            final Expression whenTrue = ((ConditionalExpression) value).getTrueExpression();
            final Expression whenFalse = ((ConditionalExpression) value).getFalseExpression();
            final TypeReference first = widenedTypeOf(whenTrue);
            final TypeReference second = widenedTypeOf(whenFalse);

            // Either branch may hold the widened value.
            widenVariable(variable, whenTrue);
            widenVariable(variable, whenFalse);

            final TypeReference current = variable.getType();

            if (first != null && second != null && current != null &&
                _widenedVariables.contains(variable) &&
                (!MetadataHelper.isAssignableFrom(current, first) ||
                 !MetadataHelper.isAssignableFrom(current, second))) {

                variable.setType(MetadataHelper.findCommonSuperType(first, second));
            }

            return;
        }

        final TypeReference type = value.getUserData(Keys.WIDENED_TYPE);
        final VariableDefinition original = variable.getOriginalVariable();

        if (variable.isParameter() || original != null && original.isFromMetadata()) {
            return;
        }

        final Expression source = unwrapUnmarkedCasts(value);
        final List<TypeReference> bounds = source.getUserData(Keys.WIDENED_BOUNDS);

        if (bounds != null) {
            // The members of the local are only known as far as the widening allows.
            _widenedLocals.put(variable, bounds);
            _widenedValues.put(variable, source);
        }

        if (type != null &&
            variable.getType() != null &&
            MetadataHelper.isAssignableFrom(type, variable.getType())) {

            variable.setType(type);
            _widenedVariables.add(variable);
        }
        else if (type != null &&
                 _widenedVariables.contains(variable) &&
                 !MetadataHelper.isAssignableFrom(variable.getType(), type)) {

            // Another assignment widened the local to an unrelated type.
            variable.setType(MetadataHelper.findCommonSuperType(variable.getType(), type));
        }
    }

    /**
     * An argument whose type depends on a widened type variable, such as a {@code List<T>} beside a
     * {@code T}, is only still accepted as a raw type.
     */
    private void reconcileDependentArguments(
        final MethodReference method,
        final List<ParameterDefinition> parameters,
        final List<Expression> originals,
        final Map<Integer, TypeReference> argumentTypes,
        final List<Expression> arguments) {

        final Set<String> widened = new HashSet<>();
        final Map<TypeReference, TypeReference> substitutions = new HashMap<>();
        final MethodDefinition definition = method.resolve();

        for (int i = 0; i < arguments.size(); i++) {
            final TypeReference bound = arguments.get(i).getUserData(Keys.SELECTS_OVERLOAD);

            if (bound != null) {
                final TypeReference variable = definition.getParameters().get(parameters.get(i).getPosition()).getParameterType();

                widened.addAll(variableChain(variable));
                substitutions.put(variable, bound);
            }
        }

        if (widened.isEmpty()) {
            return;
        }

        for (int i = 0; i < arguments.size(); i++) {
            final TypeReference declared = definition.getParameters().get(parameters.get(i).getPosition()).getParameterType();
            final Expression original = originals.get(i);

            TypeReference element = declared;

            while (element.isArray()) {
                element = element.getElementType();
            }

            final TypeReference argumentType = argumentTypes.get(parameters.get(i).getPosition());

            if (element instanceof IGenericInstance &&
                !(original instanceof NullReferenceExpression) &&
                any(widened, name -> mentions(declared, name)) &&
                !remainsCompatible(declared, substitutions, original, argumentType)) {

                final TypeReference rawType = MetadataHelper.erase(declared);

                original.remove();

                final CastExpression cast = new CastExpression(
                    _astBuilder.convertType(rawType),
                    keepSpecialization(original)
                );

                cast.putUserData(Keys.SELECTS_OVERLOAD, rawType);
                arguments.set(i, cast);
            }
        }
    }

    /** Tells whether an argument can still be passed once the widened variables are substituted. */
    private static boolean remainsCompatible(
        final TypeReference declared,
        final Map<TypeReference, TypeReference> substitutions,
        final Expression argument,
        final TypeReference argumentType) {

        if (argumentType == null ||
            argument instanceof LambdaExpression ||
            argument instanceof MethodGroupExpression) {

            return false;
        }

        final TypeReference substituted = TypeSubstitutionVisitor.instance().visit(declared, substitutions);

        return substituted != declared && accepts(substituted, argumentType);
    }

    /**
     * A lambda or method reference takes its parameter types from its functional interface, which a
     * raw cast alone would erase.
     */
    private Expression keepSpecialization(final Expression argument) {
        final TypeReference type = argument instanceof LambdaExpression || argument instanceof MethodGroupExpression
                                   ? argument.getUserData(Keys.TYPE_REFERENCE)
                                   : null;

        return keepSpecialization(argument, type);
    }

    private Expression keepSpecialization(final Expression argument, final TypeReference type) {
        if (!(type instanceof IGenericInstance)) {
            return argument;
        }

        return resultCast(type, argument);
    }

    /** Recovers the functional target of an array element before erasing its type. */
    private Expression keepElementSpecialization(final Expression target, final Expression value) {
        if (!isInlineFunction(value)) {
            return value;
        }

        Expression source = target;
        int depth = 1;

        while (source instanceof IndexerExpression) {
            source = ((IndexerExpression) source).getTarget();
            depth++;
        }

        final MemberReference member = source.getUserData(Keys.MEMBER_REFERENCE);

        if (member instanceof FieldReference && source instanceof MemberReferenceExpression) {
            return keepFieldSpecialization(
                (FieldReference) member,
                ((MemberReferenceExpression) source).getTarget(),
                value,
                depth
            );
        }

        return keepSpecialization(value);
    }

    /** Recovers the field's functional target before erasing its widened receiver. */
    private Expression keepFieldSpecialization(
        final FieldReference field,
        final Expression receiver,
        final Expression value) {

        return keepFieldSpecialization(field, receiver, value, 0);
    }

    private Expression keepFieldSpecialization(
        final FieldReference field,
        final Expression receiver,
        final Expression value,
        final int depth) {

        if (!isInlineFunction(value)) {
            return value;
        }

        final FieldDefinition definition = field.resolve();
        final TypeReference declared = definition != null ? elementTypeAt(definition.getFieldType(), depth) : null;

        if (!(declared instanceof IGenericInstance)) {
            return keepSpecialization(value);
        }

        for (final TypeReference origin : _receiverSpecialization.originalTypes(receiver)) {
            final TypeReference viewed = MetadataHelper.asSuper(definition.getDeclaringType(), origin);

            if (viewed instanceof IGenericInstance) {
                final TypeReference type = elementTypeAt(MetadataHelper.asMemberOf(definition, viewed).getFieldType(), depth);

                if (type instanceof IGenericInstance && !type.containsGenericParameters()) {
                    return keepSpecialization(value, type);
                }
            }
        }

        final Map<String, TypeReference> inferred = new HashMap<>();
        final Map<TypeReference, TypeReference> substitutions = new HashMap<>();

        _receiverSpecialization.addFunctionTypeArguments(inferred, declared, value);

        for (final GenericParameter variable : receiverVariables(definition.getDeclaringType())) {
            final TypeReference type = inferred.get(variable.getSimpleName());

            if (type != null) {
                substitutions.put(variable, type);
            }
        }

        final TypeReference specialized = TypeSubstitutionVisitor.instance().visit(declared, substitutions);

        return !specialized.containsGenericParameters() ? keepSpecialization(value, specialized)
                                                        : keepSpecialization(value);
    }

    private static TypeReference elementTypeAt(final TypeReference type, final int depth) {
        TypeReference element = type;

        for (int i = 0; i < depth; i++) {
            if (!element.isArray()) {
                return null;
            }

            element = element.getElementType();
        }

        return element;
    }

    /**
     * Returns the bounds to which the arguments were widened.  None is known of the result when another
     * argument is passed raw, as the compiler then erases it, or when no argument tells the compiler
     * what one of the type variables stands for.
     */
    private static List<TypeReference> widenedBounds(final MethodDefinition method, final List<Expression> arguments) {
        final List<TypeReference> bounds = new ArrayList<>();

        if (any(method.getGenericParameters(), v -> !isInferredFromArguments(v, method))) {
            return bounds;
        }

        for (int i = 0; i < arguments.size(); i++) {
            final TypeReference bound = arguments.get(i).getUserData(Keys.SELECTS_OVERLOAD);

            if (bound != null) {
                if (!method.getParameters().get(i).getParameterType().isGenericParameter()) {
                    return Collections.emptyList();
                }

                bounds.add(bound);
            }
        }

        return bounds;
    }

    /**
     * Casts a method reference to its raw functional interface, whose result accepts any type.  Where
     * the method takes arguments, their types are first kept by naming only the result type as the bound
     * of its variable.
     */
    private static boolean acceptsErasedReferenceResult(
        final TypeReference functionType,
        final MethodReference method) {

        final MethodDefinition definition = method.resolve();

        if (definition == null) {
            return false;
        }

        final TypeReference returned = MetadataHelper.erase(definition.getReturnType());

        return all(descriptorsOf(functionType.resolve()), descriptor ->
            descriptor.getReturnType().getSimpleType() == JvmType.Void ||
            MetadataHelper.isAssignableFrom(MetadataHelper.erase(descriptor.getReturnType()), returned));
    }

    private Expression adaptReturnType(
        final MethodGroupExpression methodGroup,
        final MethodReference method,
        final IGenericInstance functionType) {

        final TypeReference type = (TypeReference) functionType;
        final TypeReference accepting = method.getParameters().isEmpty() ? null : withObjectResult(type);

        final Expression value = accepting != null ? resultCast(accepting, methodGroup) : methodGroup;

        return resultCast(MetadataHelper.erase(type), value);
    }

    /**
     * Returns a functional interface with the type argument of its result replaced by the bound of its
     * variable, or {@code null} if its result is not declared as a variable with such a bound.
     */
    private static TypeReference withObjectResult(final TypeReference type) {
        final TypeDefinition definition = type != null ? type.resolve() : null;

        if (definition == null) {
            return null;
        }

        final List<TypeReference> arguments = new ArrayList<>(((IGenericInstance) type).getTypeArguments());
        final List<GenericParameter> variables = definition.getGenericParameters();

        for (final MethodDefinition method : definition.getDeclaredMethods()) {
            final TypeReference returned = method.getReturnType();

            if (!method.isAbstract() || !returned.isGenericParameter()) {
                continue;
            }

            for (int i = 0; i < variables.size() && i < arguments.size(); i++) {
                final GenericParameter variable = variables.get(i);

                if (variable.getSimpleName().equals(returned.getSimpleName())) {
                    // Replacing a variable which also types the parameters would widen them too.
                    if (any(method.getParameters(),
                            p -> mentions(p.getParameterType(), variable.getSimpleName()))) {

                        return null;
                    }

                    final TypeReference bound = variable.hasExtendsBound() ? variable.getExtendsBound()
                                                                           : BuiltinTypes.Object;

                    // A bound which depends on type variables cannot be named here.
                    if (bound.isGenericParameter() || bound.containsGenericParameters()) {
                        return null;
                    }

                    arguments.set(i, bound);
                    return definition.makeGenericType(arguments);
                }
            }
        }

        return null;
    }

    /**
     * A raw receiver erases the parameters typed by its class variables, so that another overload could
     * take the arguments: they are cast to those erasures.
     */
    private void keepMemberSelection(final MethodReference method, final List<Expression> arguments) {
        final MethodDefinition definition = method.resolve();

        if (definition == null || overloads(definition).size() < 2) {
            return;
        }

        final List<ParameterDefinition> parameters = definition.getParameters();

        for (int i = 0; i < arguments.size() && i < parameters.size(); i++) {
            final TypeReference declared = parameters.get(i).getParameterType();

            TypeReference element = declared;
            int rank = 0;

            while (element.isArray()) {
                element = element.getElementType();
                rank++;
            }

            final boolean typed = element.isGenericParameter()
                                  ? ((GenericParameter) element).getOwner() instanceof TypeReference
                                  : element instanceof IGenericInstance && mentionsAny(element, definition);

            if (typed) {
                TypeReference erased = element.isGenericParameter()
                                       ? MetadataHelper.erase(MetadataHelper.getUpperBound(element))
                                       : MetadataHelper.erase(element);

                while (rank-- > 0) {
                    erased = erased.makeArrayType();
                }

                arguments.set(i, resultCast(erased, arguments.get(i)));
            }
        }
    }

    private static boolean isOverloadedOnClassVariables(final MethodReference method) {
        return takesClassTypeVariables(method) && overloads(method.resolve()).size() > 1;
    }

    /** Tells whether a type mentions a type variable of the class declaring a method. */
    private static boolean mentionsAny(final TypeReference type, final MethodDefinition method) {
        return any(classVariables(method), variable -> mentions(type, variable.getSimpleName()));
    }

    private MemberReferenceExpression instanceField(
        final Expression receiver,
        final FieldReference field,
        final Expression value,
        final boolean widened) {

        final Expression target;

        if (receiver instanceof ThisReferenceExpression &&
            MetadataHelper.isSubType(_context.getCurrentType(), field.getDeclaringType()) &&
            !StringUtilities.equals(field.getDeclaringType().getInternalName(), _context.getCurrentType().getInternalName())) {

            target = new SuperReferenceExpression(receiver.getOffset());
        }
        else if (value != null && widened && hasWildcardResult(receiver) && isTypedByClassVariables(field)) {
            target = writableReceiver(receiver, field, value);
        }
        else {
            target = receiverForMemberAccess(receiver);
        }

        final MemberReferenceExpression access = target.member(field.getName());
        access.putUserData(Keys.MEMBER_REFERENCE, field);
        return access;
    }

    /** Tells whether the result of a method is a type with wildcard type arguments. */
    private static boolean hasWildcardResult(final Expression receiver) {
        final Expression invocation = receiver.getUserData(Keys.RESULT_CAST) != null
                                      ? ((CastExpression) receiver).getExpression()
                                      : receiver;
        final TypeReference declared = declaredTypeOf(invocation);

        return declared instanceof IGenericInstance &&
               any(((IGenericInstance) declared).getTypeArguments(), TypeReference::isWildcardType);
    }

    /**
     * Returns the receiver of a field write specialized with the type of the value, or else made raw.
     */
    private Expression writableReceiver(final Expression receiver, final FieldReference field, final Expression value) {
        final ResolveResult resolved = new JavaResolver(_context).apply(value);
        final TypeReference declared = declaredType(field);

        if (resolved != null && resolved.getType() != null && declared != null && declared.isGenericParameter()) {
            final Expression discarded = discardResultCast(receiver);
            final Expression specialized = _receiverSpecialization.specializedReceiver(
                discarded,
                field.getDeclaringType(),
                Collections.singletonMap(declared.getSimpleName(), resolved.getType()),
                declared.getSimpleName()
            );

            return specialized != discarded ? specialized : rawReceiver(discarded, field.getDeclaringType());
        }

        return rawReceiver(receiver, field.getDeclaringType());
    }

    /** Tells whether a receiver was cast to a raw type, rather than specialized. */
    private static boolean isRawCast(final Expression receiver) {
        return receiver.getUserData(Keys.RESULT_CAST) != null &&
               receiver instanceof CastExpression &&
               !hasReceiverTypeArguments(((CastExpression) receiver).getType());
    }

    private static boolean hasReceiverTypeArguments(final AstType type) {
        if (!type.getChildrenByRole(Roles.TYPE_ARGUMENT).isEmpty()) {
            return true;
        }

        return type instanceof SimpleType &&
               !((SimpleType) type).getOwnerType().isNull() &&
               hasReceiverTypeArguments(((SimpleType) type).getOwnerType());
    }

    /** Tells whether a method of a generic class throws one of its own type variables. */
    private static boolean throwsOwnVariable(final MethodReference method) {
        final MethodDefinition definition = method.resolve();

        return definition != null &&
               !receiverVariables(definition.getDeclaringType()).isEmpty() &&
               any(definition.getThrownTypes(),
                   thrown -> thrown.isGenericParameter() &&
                             any(definition.getGenericParameters(),
                                 variable -> variable.getSimpleName().equals(thrown.getSimpleName())));
    }

    private static List<String> classVariableNames(final MethodReference method) {
        final List<String> names = new ArrayList<>();

        for (final GenericParameter variable : classVariables(method.resolve())) {
            names.add(variable.getSimpleName());
        }

        return names;
    }

    /** Tells whether erasing a receiver would erase the type of a functional argument. */
    private static boolean takesGenericFunction(
        final MethodReference method,
        final List<Expression> arguments) {

        final MethodDefinition definition = method.resolve();

        if (definition == null || receiverVariables(definition.getDeclaringType()).isEmpty()) {
            return false;
        }

        final List<ParameterDefinition> parameters = definition.getParameters();

        for (int i = 0, n = Math.min(parameters.size(), arguments.size()); i < n; i++) {
            final TypeReference parameter = parameters.get(i).getParameterType();

            if (isGenericFunction(parameter, definition) ||
                isInlineFunction(arguments.get(i)) &&
                parameter instanceof IGenericInstance &&
                isFunctionalInterface(parameter.resolve())) {

                return true;
            }
        }

        return false;
    }

    private static boolean isGenericFunction(final TypeReference type, final MethodDefinition method) {
        // A variable of the method may be bounded by the function.
        if (type.isGenericParameter() &&
            any(method.getGenericParameters(),
                variable -> variable.getSimpleName().equals(type.getSimpleName())) &&
            ((GenericParameter) type).hasExtendsBound()) {

            return any(typesOf(((GenericParameter) type).getExtendsBound()),
                       bound -> bound instanceof IGenericInstance && isFunctionalInterface(bound.resolve()));
        }

        final TypeDefinition definition = type instanceof IGenericInstance ? type.resolve() : null;

        return isFunctionalInterface(definition) &&
               any(method.getGenericParameters(), variable -> mentions(type, variable.getSimpleName()));
    }

    /** Tells whether an inline functional argument needs the class variables of its receiver. */
    private static boolean takesClassGenericFunction(
        final MethodReference method,
        final List<Expression> arguments) {

        final MethodDefinition definition = method.resolve();

        if (definition == null) {
            return false;
        }

        final List<ParameterDefinition> parameters = definition.getParameters();

        for (int i = 0, n = Math.min(arguments.size(), parameters.size()); i < n; i++) {
            if (isInlineFunction(arguments.get(i)) &&
                isClassGenericFunction(parameters.get(i).getParameterType(), definition)) {

                return true;
            }
        }

        return false;
    }

    static boolean isInlineFunction(final Expression expression) {
        return expression instanceof LambdaExpression || expression instanceof MethodGroupExpression;
    }

    static boolean isClassGenericFunction(final TypeReference type, final MethodDefinition method) {
        return type instanceof IGenericInstance &&
               isFunctionalInterface(type.resolve()) &&
               any(classVariables(method), variable -> mentions(type, variable.getSimpleName()));
    }

    private static boolean isFunctionalInterface(final TypeDefinition type) {
        return type != null && type.isInterface() && descriptorOf(type) != null;
    }

    /** Casts a receiver to its class with unknown type arguments. */
    private Expression wildcardReceiver(final Expression receiver, final TypeReference declaringType) {
        final TypeDefinition definition = declaringType.resolve();
        final CastExpression cast = new CastExpression(
            _receiverSpecialization.receiverType(definition, Collections.<GenericParameter, TypeReference>emptyMap()),
            receiver
        );

        cast.putUserData(Keys.RESULT_CAST, true);
        cast.putUserData(Keys.WIDENED_BOUNDS, receiver.getUserData(Keys.WIDENED_BOUNDS));
        return cast;
    }

    private CastExpression resultCast(final TypeReference type, final Expression expression) {
        final CastExpression cast = new CastExpression(_astBuilder.convertType(type), expression);
        cast.putUserData(Keys.RESULT_CAST, true);
        return cast;
    }

    private Expression rawReceiver(final Expression receiver, final TypeReference declaringType) {
        if (receiver.getUserData(Keys.RESULT_CAST) != null) {
            receiver.putUserData(Keys.WIDENED_BOUNDS, Collections.<TypeReference>emptyList());
            return receiver;
        }

        final CastExpression cast = resultCast(MetadataHelper.erase(declaringType), receiver);
        cast.putUserData(Keys.WIDENED_BOUNDS, Collections.<TypeReference>emptyList());
        return cast;
    }

    /** Tells whether the parameters of a method depend on the type variables of its class. */
    private static boolean takesClassTypeVariables(final MethodReference method) {
        final MethodDefinition definition = method.resolve();

        return definition != null &&
               any(
                   classVariables(definition),
                   variable -> any(definition.getParameters(),
                                   p -> mentions(p.getParameterType(), variable.getSimpleName()))
               );
    }

    /** Tells whether the type of a field depends on the type variables of its class. */
    private static boolean isTypedByClassVariables(final FieldReference field) {
        final FieldDefinition definition = field.resolve();

        return definition != null &&
               any(definition.getDeclaringType().getGenericParameters(),
                   variable -> mentions(definition.getFieldType(), variable.getSimpleName()));
    }

    private boolean markLocalLoad(final Expression expression) {
        final List<TypeReference> bounds = _widenedLocals.get(expression.getUserData(Keys.VARIABLE));

        if (bounds == null) {
            return false;
        }

        markWidened(expression, bounds);
        return true;
    }

    /** Marks an expression accessing a value whose type depends on a widened argument. */
    private static void markWidened(final Expression expression, final Expression source) {
        markWidened(expression, source.getUserData(Keys.WIDENED_BOUNDS));
    }

    private static void markWidened(final Expression expression, final List<TypeReference> bounds) {
        expression.putUserData(Keys.WIDENED_RECEIVER, true);
        expression.putUserData(Keys.WIDENED_BOUNDS, bounds);
    }

    private static Expression unwrapUnmarkedCasts(final Expression expression) {
        Expression source = expression;

        while (source instanceof CastExpression && !isWidened(source)) {
            source = ((CastExpression) source).getExpression();
        }

        return source;
    }

    /** Tells whether the type of an expression depends on a widened argument. */
    private static boolean isWidened(final Expression expression) {
        if (expression instanceof ConditionalExpression) {
            final ConditionalExpression conditional = (ConditionalExpression) expression;

            return isWidened(conditional.getTrueExpression()) || isWidened(conditional.getFalseExpression());
        }

        return expression.getUserData(Keys.RESULT_CAST) != null ||
               expression.getUserData(Keys.WIDENED_RECEIVER) != null;
    }

    /**
     * Returns the nearest generic superclass or interface of a type which can be named here, as a raw
     * type, or {@code null}.
     */
    private TypeReference accessibleGenericSupertype(final TypeReference type) {
        final List<TypeDefinition> classes = new ArrayList<>();

        for (TypeDefinition definition = type.resolve(); definition != null; ) {
            classes.add(definition);

            final TypeReference baseType = definition.getBaseType();

            definition = baseType != null ? baseType.resolve() : null;
        }

        final List<TypeReference> supertypes = new ArrayList<>(classes);

        for (final TypeDefinition definition : classes) {
            supertypes.addAll(definition.getExplicitInterfaces());
        }

        // Interfaces may in turn be reached through others; the list grows as it is walked.
        for (int i = 0; i < supertypes.size(); i++) {
            final TypeDefinition definition = supertypes.get(i).resolve();

            if (definition != null && definition.isInterface()) {
                for (final TypeReference superInterface : definition.getExplicitInterfaces()) {
                    if (!supertypes.contains(superInterface)) {
                        supertypes.add(superInterface);
                    }
                }
            }
        }

        for (final TypeReference supertype : supertypes) {
            final TypeDefinition definition = supertype.resolve();

            if (definition != null && definition.isGenericDefinition() && isAccessibleType(definition)) {
                return MetadataHelper.erase(definition);
            }
        }

        return null;
    }

    /**
     * A value which depends on a widened result, such as its iterator, one of its fields or an element
     * of its array, no longer has the parameterized type expected where it is stored, returned or passed.
     */
    private Expression eraseConsumedResult(final Expression value) {
        if (value instanceof ConditionalExpression) {
            return rewriteBranches((ConditionalExpression) value, this::eraseConsumedResult);
        }

        if (value.getUserData(Keys.WIDENED_RECEIVER) == null) {
            return value;
        }

        final TypeReference declared = declaredTypeOf(value);

        return declared != null ? eraseParameterizedResult(declared, value) : value;
    }

    /**
     * Returns the type with which the value of a member, or of an element of the array which it holds,
     * is declared, if it is known.
     */
    private static TypeReference declaredTypeOf(final Expression value) {
        Expression source = value;
        int depth = 0;

        while (source instanceof IndexerExpression) {
            source = ((IndexerExpression) source).getTarget();
            depth++;
        }

        TypeReference declared = declaredType(source.getUserData(Keys.MEMBER_REFERENCE));

        while (declared != null && depth-- > 0 && declared.isArray()) {
            declared = declared.getElementType();
        }

        return declared;
    }

    /** Returns the type with which a field or the result of a method is declared, if it is known. */
    private static TypeReference declaredType(final MemberReference member) {
        if (member instanceof MethodReference) {
            final MethodDefinition method = ((MethodReference) member).resolve();

            return method != null ? method.getReturnType() : null;
        }

        final FieldDefinition field = member instanceof FieldReference ? ((FieldReference) member).resolve() : null;

        return field != null ? field.getFieldType() : null;
    }

    /**
     * Removes the cast to a raw type where the result is discarded, as a cast cannot stand as a statement,
     * or where its members or elements are accessed, as their types would be erased too.
     */
    private Expression receiverForMemberAccess(final Expression receiver) {
        if (receiver instanceof CastExpression && receiver.getUserData(Keys.RESULT_CAST) != null) {
            final TypeReference declared = declaredTypeOf(((CastExpression) receiver).getExpression());

            if (declared != null && !isAccessibleType(declared)) {
                return receiver;
            }
        }

        return discardResultCast(receiver);
    }

    private static ConditionalExpression rewriteBranches(
        final ConditionalExpression conditional,
        final UnaryOperator<Expression> rewrite) {

        final Expression whenTrue = conditional.getTrueExpression();
        final Expression whenFalse = conditional.getFalseExpression();

        whenTrue.remove();
        whenFalse.remove();
        conditional.setTrueExpression(rewrite.apply(whenTrue));
        conditional.setFalseExpression(rewrite.apply(whenFalse));
        return conditional;
    }

    private static Expression discardResultCast(final Expression expression) {
        if (expression instanceof ConditionalExpression) {
            final ConditionalExpression conditional = rewriteBranches(
                (ConditionalExpression) expression, AstMethodBodyBuilder::discardResultCast
            );
            final Expression second = conditional.getFalseExpression();
            final List<TypeReference> bounds = conditional.getTrueExpression().getUserData(Keys.WIDENED_BOUNDS);

            conditional.putUserData(Keys.WIDENED_BOUNDS,
                                    bounds != null ? bounds : second.getUserData(Keys.WIDENED_BOUNDS));

            return conditional;
        }

        if (expression.getUserData(Keys.RESULT_CAST) == null) {
            return expression;
        }

        final Expression invocation = ((CastExpression) expression).getExpression();

        invocation.remove();
        return invocation;
    }

    @SuppressWarnings("UnusedParameters")
    private List<AstType> convertTypeArguments(final MethodReference methodReference) {
        return _context.getSettings().getForceExplicitTypeArguments() ? explicitTypeArguments(methodReference)
                                                                     : Collections.<AstType>emptyList();
    }

    private List<AstType> explicitTypeArguments(final MethodReference methodReference) {
        if (methodReference instanceof IGenericInstance) {
            final List<TypeReference> typeArguments = ((IGenericInstance) methodReference).getTypeArguments();

            if (!typeArguments.isEmpty()) {
                final List<AstType> astTypeArguments = new ArrayList<>();

                for (final TypeReference type : typeArguments) {
                    astTypeArguments.add(_astBuilder.convertType(type));
                }

                return astTypeArguments;
            }
        }

        return Collections.emptyList();
    }

    /**
     * Returns the explicit type arguments of a call with widened arguments: the type variables of the
     * widened parameters take the types of the casts, while the others are kept.  They are needed when
     * forced, or when no argument lets the compiler infer one of them.
     */
    private List<AstType> widenedTypeArguments(final MethodReference method, final List<Expression> arguments) {
        final MethodDefinition definition = method.resolve();
        final List<GenericParameter> variables = definition.getGenericParameters();
        final boolean needed = _context.getSettings().getForceExplicitTypeArguments() ||
                               any(variables, v -> !isInferredFromArguments(v, definition));
        final List<AstType> typeArguments = needed ? explicitTypeArguments(method)
                                                   : Collections.<AstType>emptyList();

        if (typeArguments.size() != variables.size()) {
            return Collections.emptyList();
        }

        for (int i = 0; i < arguments.size(); i++) {
            final TypeReference bound = arguments.get(i).getUserData(Keys.SELECTS_OVERLOAD);

            if (bound == null || !definition.getParameters().get(i).getParameterType().isGenericParameter()) {
                continue;
            }

            // An intersection of types cannot be written as a type argument.
            if (bound instanceof ICompoundType) {
                return Collections.emptyList();
            }

            TypeReference type = definition.getParameters().get(i).getParameterType();

            while (type.isGenericParameter()) {
                final String name = type.getSimpleName();

                for (int j = 0; j < variables.size(); j++) {
                    if (variables.get(j).getSimpleName().equals(name)) {
                        typeArguments.set(j, _astBuilder.convertType(bound));
                    }
                }

                if (!((GenericParameter) type).hasExtendsBound()) {
                    break;
                }

                type = ((GenericParameter) type).getExtendsBound();

                // The erasure of a parameterized bound is not within that bound.
                if (type instanceof IGenericInstance) {
                    return Collections.emptyList();
                }
            }
        }

        // Types which depend on a widened variable are left to the inference of the compiler.
        return dependentVariables(definition, arguments).isEmpty() ? typeArguments
                                                                   : Collections.<AstType>emptyList();
    }

    /** Returns the type variables of a method whose parameterized bounds mention a widened one. */
    private static List<GenericParameter> dependentVariables(
        final MethodDefinition method,
        final List<Expression> arguments) {

        final Set<String> widened = new HashSet<>();

        for (int i = 0; i < arguments.size(); i++) {
            if (arguments.get(i).getUserData(Keys.SELECTS_OVERLOAD) != null) {
                widened.addAll(variableChain(method.getParameters().get(i).getParameterType()));
            }
        }

        final List<GenericParameter> dependent = new ArrayList<>();

        for (final GenericParameter variable : method.getGenericParameters()) {
            if (!widened.contains(variable.getSimpleName()) &&
                variable.hasExtendsBound() &&
                variable.getExtendsBound() instanceof IGenericInstance &&
                any(widened, name -> mentions(variable.getExtendsBound(), name))) {

                dependent.add(variable);
            }
        }

        return dependent;
    }

    private static boolean resultDependsOnWidening(
        final MethodDefinition method,
        final List<Expression> arguments) {

        for (int i = 0; i < arguments.size(); i++) {
            if (arguments.get(i).getUserData(Keys.SELECTS_OVERLOAD) == null) {
                continue;
            }

            final TypeReference parameter = method.getParameters().get(i).getParameterType();

            if (any(variableChain(parameter), name -> mentions(method.getReturnType(), name)) ||
                MetadataHelper.getUpperBound(parameter) instanceof IGenericInstance) {

                return true;
            }
        }

        return any(dependentVariables(method, arguments), v -> mentions(method.getReturnType(), v.getSimpleName()));
    }

    /** Returns the bound of a result whose type depends on a widened variable, or {@code null}. */
    private static TypeReference dependentResultBound(
        final MethodDefinition method,
        final List<Expression> arguments) {

        final TypeReference returned = method.getReturnType();

        for (final GenericParameter variable : dependentVariables(method, arguments)) {
            if (returned.isGenericParameter() && returned.getSimpleName().equals(variable.getSimpleName())) {
                return variable.getExtendsBound();
            }
        }

        return null;
    }

    private static boolean isInferredFromArguments(final GenericParameter variable, final MethodDefinition method) {
        final String name = variable.getSimpleName();

        return any(method.getParameters(), p -> mentions(p.getParameterType(), name));
    }

    /** Tells whether a type mentions a type variable, directly or as a bound of another one. */
    private static boolean mentions(final TypeReference type, final String name) {
        if (type.isGenericParameter()) {
            final GenericParameter parameter = (GenericParameter) type;

            return parameter.getSimpleName().equals(name) ||
                   parameter.hasExtendsBound() &&
                   parameter.getExtendsBound().isGenericParameter() &&
                   mentions(parameter.getExtendsBound(), name);
        }

        if (type.isArray()) {
            return mentions(type.getElementType(), name);
        }

        if (type.isWildcardType()) {
            return type.hasSuperBound() ? mentions(type.getSuperBound(), name)
                                        : type.hasExtendsBound() && mentions(type.getExtendsBound(), name);
        }

        if (type instanceof IGenericInstance &&
            any(((IGenericInstance) type).getTypeArguments(), argument -> mentions(argument, name))) {
            return true;
        }

        final TypeReference owner = type.getDeclaringType();

        return owner instanceof IGenericInstance && mentions(owner, name);
    }

    @SuppressWarnings("UnusedParameters")
    /**
     * The constructor of {@code super(...)} with the types its parameters have for the class which calls it: {@code Base(List<E>)}
     * takes a {@code List<E>} of the subclass {@code Sub<E> extends Base<E>}, and an argument of another type needs the cast
     * of the source.  The constructor of {@code this(...)} is left as it is, since the type arguments inferred for it, which
     * a cast may have to name, are those of the call. Generic super constructors are likewise left as they are: viewing
     * their declaration through the superclass would lose their own type arguments and could change overload selection.
     */
    private MethodReference seenFromThisClass(final MethodReference constructor) {
        final TypeDefinition current = _context.getCurrentType();
        final MethodDefinition definition = constructor.resolve();

        // A generic constructor is left as it is referenced: a cast may be what selects it.
        if (current == null || definition == null || constructor.getParameters().isEmpty() ||
            !definition.getGenericParameters().isEmpty()) {

            return constructor;
        }

        // Another constructor of this class is declared with the very variables which are in scope here.
        if (MetadataHelper.isSameType(MetadataHelper.erase(current), MetadataHelper.erase(constructor.getDeclaringType()))) {
            return definition;
        }

        final TypeReference owner = MetadataHelper.asSuper(constructor.getDeclaringType(), current);

        return owner instanceof IGenericInstance ? MetadataHelper.asMemberOf(definition, owner) : constructor;
    }

    private List<Expression> adjustArgumentsForMethodCall(
        final MethodReference method,
        final Expression receiver,
        final List<Expression> arguments) {

        if (!arguments.isEmpty() && method.isConstructor()) {
            final TypeDefinition resolvedType = method.getDeclaringType().resolve();

            if (resolvedType != null && !resolvedType.isEnum()) {
                if (resolvedType.isLocalClass()) {
                    return arguments;
                }

                final MethodDefinition resolvedMethod = method.resolve();

                if (resolvedMethod != null &&
                    resolvedMethod.isSynthetic() &&
                    (resolvedMethod.getFlags() & Flags.AccessFlags) == 0) {

                    //
                    // This is an accessor which lets other classes of the nest call a private constructor.
                    // The constructor may belong to a nested class or to the top-level class itself.
                    //

                    final List<ParameterDefinition> parameters = resolvedMethod.getParameters();

                    int start = 0;
                    int end = arguments.size();

                    for (int i = parameters.size() - 1; i >= 0; i--) {
                        final TypeReference parameterType = parameters.get(i).getParameterType();
                        final TypeDefinition resolvedParameterType = parameterType.resolve();

                        if (resolvedParameterType != null && resolvedParameterType.isAnonymous()) {
                            --end;
                        }
                        else {
                            break;
                        }
                    }

                    if (resolvedType.isNested() &&
                        !resolvedType.isStatic() &&
                        !_context.getSettings().getShowSyntheticMembers() &&
                        takesEnclosingInstance(resolvedType, parameters)) {

                        ++start;
                    }

                    // ECJ marks its accessor with one more parameter of the class itself, instead of an anonymous one.
                    // With synthetic members shown, the accessor is declared with its marker, which its calls then pass.
                    if (end == parameters.size() &&
                        !_context.getSettings().getShowSyntheticMembers() &&
                        isEcjAccessor(resolvedType, parameters)) {

                        --end;
                    }

                    start = Math.min(start, end);

                    // Another instance than the enclosing ones qualifies the creation, so it has to stay with the arguments.
                    final boolean qualified = start == 1 && !isEnclosingInstance(arguments.get(0));
                    final List<Expression> adjusted = adjustArgumentsForMethodCallCore(
                        method,
                        receiver,
                        method.getParameters().subList(start, end),
                        arguments.subList(start, end)
                    );

                    return qualified ? prepend(arguments.get(0), adjusted) : adjusted;
                }
            }
        }

        return adjustArgumentsForMethodCallCore(method, receiver, method.getParameters(), arguments);
    }

    /** Tells whether an expression is {@code this}, or what holds the instance of an enclosing class. */
    private boolean isEnclosingInstance(final Expression instance) {
        return instance instanceof ThisReferenceExpression ||
               instance instanceof MemberReferenceExpression && ((MemberReferenceExpression) instance).getMemberName().startsWith("this$") ||
               isEnclosingInstanceParameter(instance);
    }

    /** Before the call of {@code super(...)}, the enclosing instance is read from the parameter which the constructor takes it by. */
    private boolean isEnclosingInstanceParameter(final Expression instance) {
        final Variable variable = instance.getUserData(Keys.VARIABLE);
        final ParameterDefinition parameter = variable != null ? variable.getOriginalParameter() : null;
        final MethodDefinition method = _context.getCurrentMethod();

        return parameter != null &&
               parameter.getPosition() == 0 &&
               method.isConstructor() &&
               !method.getDeclaringType().isStatic() &&
               MetadataResolver.areEquivalent(
                   MetadataHelper.erase(parameter.getParameterType()),
                   MetadataHelper.erase(method.getDeclaringType().getDeclaringType())
               );
    }

    private static List<Expression> prepend(final Expression first, final List<Expression> rest) {
        final List<Expression> result = new ArrayList<>(rest.size() + 1);

        result.add(first);
        result.addAll(rest);

        return result;
    }

    /**
     * Tells whether a synthetic constructor is the accessor which ECJ generates for a private one: it takes the parameters of
     * the private constructor, followed by one of the class itself.
     */
    private static boolean isEcjAccessor(final TypeDefinition type, final List<ParameterDefinition> parameters) {
        final int count = parameters.size() - 1;

        return MetadataResolver.areEquivalent(
                   MetadataHelper.erase(parameters.get(count).getParameterType()),
                   MetadataHelper.erase(type)
               ) &&
               any(type.getDeclaredMethods(), m -> m.isConstructor() && m.isPrivate() && takesLeading(m, parameters, count));
    }

    private static boolean takesLeading(final MethodDefinition constructor, final List<ParameterDefinition> parameters, final int count) {
        final List<ParameterDefinition> declared = constructor.getParameters();

        if (declared.size() != count) {
            return false;
        }

        for (int i = 0; i < count; i++) {
            if (!MetadataResolver.areEquivalent(
                MetadataHelper.erase(declared.get(i).getParameterType()),
                MetadataHelper.erase(parameters.get(i).getParameterType()))) {

                return false;
            }
        }

        return true;
    }

    /**
     * Tells whether the first parameter of a constructor is the instance of the enclosing class.  A class which
     * is not marked static may still have none: javac 9 and later no longer marks an anonymous class of a
     * static initializer, whose first parameter is then an argument of its superclass.
     */
    private static boolean takesEnclosingInstance(final TypeDefinition type, final List<ParameterDefinition> parameters) {
        // The type is nested and not local, so that it has an enclosing class; and a call has arguments to adjust.
        return MetadataResolver.areEquivalent(
            MetadataHelper.erase(parameters.get(0).getParameterType()),
            MetadataHelper.erase(type.getDeclaringType())
        );
    }

    /**
     * Casts a thrown value to the type variable which the method declares for it: the cast leaves nothing in
     * the bytecode, and without it javac reports what the value may be, such as the {@code CAP#1} which a
     * {@code Supplier<? extends Exception>} throws, as an unreported exception.
     */
    private Expression castToThrownVariable(final Expression thrown) {
        final ResolveResult result = new JavaResolver(_context).apply(thrown);
        final TypeReference type = result != null ? result.getType() : null;
        final MethodDefinition method = _context.getCurrentMethod();

        // A handler around the statement which may take the value needs it as it is: after the cast, javac
        // would find that the handler is never reached.
        if (type == null || method == null || type.isGenericParameter() || !isCheckedException(type) ||
            any(method.getThrownTypes(), t -> !t.isGenericParameter() && MetadataHelper.isAssignableFrom(t, type)) ||
            any(_handledTypes, handled -> any(handled, t -> MetadataHelper.isAssignableFrom(t, type) ||
                                                            MetadataHelper.isAssignableFrom(type, t)))) {

            return thrown;
        }

        final TypeReference variable = firstOrDefault(
            method.getThrownTypes(),
            t -> t.isGenericParameter() && MetadataHelper.isAssignableFrom(MetadataHelper.erase(t), type)
        );

        if (variable == null) {
            return thrown;
        }

        thrown.remove();

        return new CastExpression(_astBuilder.convertType(variable), thrown);
    }

    private static boolean isCheckedException(final TypeReference type) {
        for (TypeReference current = type; current != null; current = MetadataHelper.getBaseType(current)) {
            final String name = current.getInternalName();

            if ("java/lang/RuntimeException".equals(name) || "java/lang/Error".equals(name)) {
                return false;
            }
        }

        return true;
    }

    private List<Expression> adjustArgumentsForMethodCallCore(
        final MethodReference method,
        final Expression receiver,
        final List<ParameterDefinition> parameters,
        final List<Expression> arguments) {

        final int parameterCount = parameters.size();

        assert parameterCount == arguments.size();

        final JavaResolver resolver = new JavaResolver(_context);
        final ConvertTypeOptions options = new ConvertTypeOptions();
        final Set<Integer> rawArguments = isOverloaded(method)
                                          ? Collections.<Integer>emptySet()
                                          : rawResultArguments(method, arguments).keySet();
        for (int i = 0, n = arguments.size(); i < n; i++) {
            arguments.set(i, eraseConsumedResult(arguments.get(i)));
        }

        final List<Expression> originals = new ArrayList<>(arguments);

        // The accessor of a private member only has a descriptor: the types it names say nothing of the
        // source, and the accessor itself is replaced by the access it makes.
        final MethodDefinition definition = method.resolve();
        final boolean takesDescriptorTypes = definition != null && definition.isSynthetic() && definition.isStatic();
        // So does the accessor of a private constructor, to which a value of a type variable goes as it is.
        final boolean constructsThroughAccessor = definition != null && definition.isSynthetic() && definition.isConstructor();

        options.setAllowWildcards(false);

        final Map<Integer, TypeReference> argumentTypes = new HashMap<>();

        for (int i = 0, n = arguments.size(); i < n; i++) {
            final ResolveResult result = resolver.apply(arguments.get(i));

            if (result != null && result.getType() != null) {
                argumentTypes.put(parameters.get(i).getPosition(), result.getType());
            }
        }

        for (int i = 0, n = arguments.size(); i < n; i++) {
            final Expression argument = arguments.get(i);

            final boolean castsMethodReference =
                (argument instanceof MethodGroupExpression || isLambdaWithKnownTarget(argument, parameters.get(i).getParameterType())) &&
                competesWithFunctionalOverload(method, parameters.get(i).getPosition(), parameters.get(i).getParameterType(), argument instanceof LambdaExpression ? (LambdaExpression) argument : null,
                                             arguments);

            if (castsMethodReference) {
                // The compiler cannot choose between functional interfaces by a method reference or a lambda alone.
                final Expression cast = new CastExpression(_astBuilder.convertType(castTargetOf(argument, parameters.get(i).getParameterType()), options), argument);

                cast.putUserData(Keys.DISAMBIGUATES_CALL, true);
                arguments.set(i, cast);
            }

            final boolean removedCast = removeInferredArrayCast(parameters.get(i).getParameterType(), arguments, i);
            final ResolveResult resolvedArgument = resolver.apply(arguments.get(i));

            if (removedCast ||
                castsMethodReference ||
                resolvedArgument == null ||
                argument instanceof LambdaExpression /*||
                argument instanceof MethodGroupExpression*/) {

                continue;
            }

            final ParameterDefinition p = parameters.get(i);

            final TypeReference aType = resolvedArgument.getType();
            final TypeReference pType = p.getParameterType();

            final ResolveResult resolvedReceiver = receiver != null ? resolver.apply(receiver) : null;
            final TypeReference boundType = overloadSelectingBound(
                method,
                resolvedReceiver != null ? resolvedReceiver.getType() : null,
                p.getPosition(),
                argumentTypes
            );

            final boolean ambiguous = boundType == null &&
                                      isAmbiguousForOverloads(
                                          method,
                                          resolvedReceiver != null ? resolvedReceiver.getType() : null,
                                          i,
                                          p.getPosition() - i,
                                          originals,
                                          argumentTypes,
                                          resolver
                                      );

            final TypeReference memberType = boundType == null && !ambiguous && !takesDescriptorTypes
                                             ? receiverParameterType(definition, receiver, p.getPosition(), argumentTypes, resolver)
                                             : null;

            final Expression typed = typedByReceiver(memberType, aType, argument, options);

            if (typed != null) {
                arguments.set(i, typed);
            }
            else             if (ambiguous && !specifyTypeArgument(argument, pType)) {
                final Expression cast = argument instanceof CastExpression && MetadataHelper.isSameType(aType, pType)
                                        ? argument
                                        : new CastExpression(_astBuilder.convertType(pType, options), argument);

                cast.putUserData(Keys.DISAMBIGUATES_CALL, true);
                arguments.set(i, cast);
            }
            else if (!ambiguous && receiver instanceof ThisReferenceExpression && definition != null &&
                     // The reference may name what was inferred from the argument where the declaration names a variable.
                     fixesVariableInScope(definition.getParameters().get(p.getPosition()).getParameterType(), aType)) {

                final CastExpression cast = new CastExpression(_astBuilder.convertType(MetadataHelper.erase(pType), options), argument);
                cast.putUserData(Keys.DISAMBIGUATES_CALL, true);
                arguments.set(i, cast);
            }
            else if (boundType != null) {
                final ConvertTypeOptions boundOptions = new ConvertTypeOptions();
                boundOptions.setIncludeIntersectionTypes(true);
                final CastExpression cast = new CastExpression(_astBuilder.convertType(boundType, boundOptions), argument);
                cast.putUserData(Keys.SELECTS_OVERLOAD, boundType);
                arguments.set(i, cast);
            }
            else if (!ambiguous &&
                     !takesDescriptorTypes &&
                     !pType.isWildcardType() &&
                     !(constructsThroughAccessor && isOfTypeVariable(aType)) &&
                     !rawArguments.contains(i) &&
                     isCastRequired(pType, aType, true) &&
                     !(definition == null && BuiltinTypes.Object.isEquivalentTo(pType) && isNewerThanRuntime(method) &&
                       !mayBeSpreadByVarargs(argument, aType)) &&
                     !mentionsForeignTypeVariable(pType) &&
                     !isTypedByTarget(method, argument, pType, aType) &&
                     !isErasedForGenericMethod(definition, argument, pType) &&
                     !isUpcastToErasedVariable(method, definition, p.getPosition(), pType, aType) &&
                     !losesBoundedVariables(method, method.getParameters().indexOf(p), pType, aType) &&
                     !hasUnwritableLowerBound(pType) &&
                     !leavesResultUnknown(argument, pType) &&
                     !isTypeVariableForErasedParameter(method, p.getPosition(), aType, resolvedReceiver, argumentTypes)) {

                // A raw creation has no type to name the variables of the class by, so its arguments are cast to the raw types.
                final TypeReference castType = method.isConstructor() && mentionsUnnameableVariable(pType)
                                               ? MetadataHelper.erase(pType)
                                               : pType;

                final AstType writtenType = _astBuilder.convertType(castType, options);

                if (!isRawForMethodVariables(definition, aType, writtenType) &&
                    // Where lambdas become anonymous classes, the cast is what gives the class its type arguments.
                    (!_context.isSupported(LanguageFeature.LAMBDA_EXPRESSIONS) ||
                     !claimsObjectParameters(argument, aType, pType, writtenType) ||
                     // Beside an erased value, such as a lambda parameter, the value has to accept objects too.
                     !(argument instanceof MethodGroupExpression) && isBesideAnObject(argumentTypes, p.getPosition())) &&
                    (argument instanceof MethodGroupExpression ||
                    !hasUnknownTypeArgument(writtenType) ||
                    // Beside an erased value, only the cast gives the variables a type which that value fits.
                    any(argumentTypes.entrySet(),
                        e -> e.getKey() != p.getPosition() && BuiltinTypes.Object.isEquivalentTo(e.getValue())) ||
                    !isInferredFromArgument(definition, p.getPosition(), aType))) {

                    arguments.set(i, new CastExpression(writtenType, argument));
                }
            }
        }

        reconcileDependentArguments(method, parameters, originals, argumentTypes, arguments);

        int first = 0;
        int last = parameterCount - 1;

        while (first < parameterCount && parameters.get(first).isSynthetic()) {
            ++first;
        }

        while (last >= 0 && parameters.get(last).isSynthetic()) {
            --last;
        }

        if (first >= parameterCount || last < 0) {
            return Collections.emptyList();
        }

        if (first == 0 && last == parameterCount - 1) {
            return arguments;
        }

        return arguments.subList(first, last + 1);
    }

    /**
     * Returns what to pass where the receiver says what the variable of its class stands for, which the erased parameter
     * does not: the argument itself or a cast of it.  Returns nothing where the receiver does not settle it.
     */
    private Expression typedByReceiver(
        final TypeReference memberType,
        final TypeReference argumentType,
        final Expression argument,
        final ConvertTypeOptions options) {

        if (memberType == null || argumentType == null) {
            return null;
        }

        if (argumentType == BuiltinTypes.Null || takesAsIs(memberType, argumentType) ||
            (argumentType.isGenericDefinition() || MetadataHelper.isRawType(argumentType)) && !memberType.isGenericParameter() &&
            MetadataHelper.isAssignableFrom(MetadataHelper.erase(memberType), MetadataHelper.erase(argumentType))) {

            return argument;
        }

        // Only an erased value needs the variable written: any other already has a type of its own.
        if (!memberType.isGenericParameter() || !BuiltinTypes.Object.isEquivalentTo(argumentType)) {
            return null;
        }

        final CastExpression cast = new CastExpression(_astBuilder.convertType(memberType, options), argument);
        cast.putUserData(Keys.DISAMBIGUATES_CALL, true);
        return cast;
    }

    /**
     * Returns the type which the parameter has as a member of the receiver, where the method declares it as a type variable of
     * its class and the receiver says what that variable stands for.
     */
    private TypeReference receiverParameterType(
        final MethodDefinition method,
        final Expression receiver,
        final int position,
        final Map<Integer, TypeReference> argumentTypes,
        final JavaResolver resolver) {

        if (method == null || receiver == null || method.isStatic() || method.isConstructor()) {
            return null;
        }

        final TypeReference declared = method.getParameters().get(position).getParameterType();

        if (!declared.isGenericParameter() ||
            ((GenericParameter) declared).getOwner() instanceof IMethodSignature ||
            hasCompetingOverload(method, argumentTypes)) {

            return null;
        }

        ResolveResult result = resolver.apply(receiver);

        // A call through a raw cast still has the type arguments of what is cast.
        if (receiver instanceof CastExpression && result != null && !(result.getType() instanceof IGenericInstance)) {
            result = resolver.apply(((CastExpression) receiver).getExpression());
        }

        final TypeReference receiverType = result != null ? result.getType() : null;

        // Inside the class, its variables stand for themselves.
        if (receiver instanceof ThisReferenceExpression && receiverType != null && receiverType.isGenericDefinition() &&
            MetadataResolver.areEquivalent(method.getDeclaringType(), receiverType)) {

            return declared;
        }

        if (!(receiverType instanceof IGenericInstance) ||
            any(((IGenericInstance) receiverType).getTypeArguments(), TypeReference::isWildcardType)) {

            return null;
        }

        final MethodReference member = MetadataHelper.asMemberOf(method, receiverType);
        final TypeReference type = member != null ? member.getParameters().get(position).getParameterType() : null;

        if (type == null || type.isWildcardType() ||
            type.isGenericParameter() && isForeignTypeVariable(type)) {

            return null;
        }

        return type;
    }

    /**
     * Tells whether {@code this} is asked to be erased only because nothing else binds the variables of a generic method:
     * the arguments beside it are erased, as the parameters of a method holding a lambda body are, and {@code this} is
     * what gives the variables their names in the source.
     */
    private static boolean isErasedForGenericMethod(final MethodDefinition method, final Expression argument, final TypeReference parameterType) {
        return argument instanceof ThisReferenceExpression &&
               method != null && method.isGenericMethod() &&
               parameterType instanceof IGenericInstance &&
               all(((IGenericInstance) parameterType).getTypeArguments(), BuiltinTypes.Object::isEquivalentTo);
    }

    /**
     * Tells whether an argument would be cast to Object only because that is the erasure of a variable of the invoked
     * class: the receiver may name a narrower type for it, which an Object cannot be passed as.
     */
    private boolean isUpcastToErasedVariable(
        final MethodReference method,
        final MethodDefinition definition,
        final int position,
        final TypeReference parameterType,
        final TypeReference argumentType) {

        return definition != null &&
               argumentType != null && !argumentType.isPrimitive() &&
               BuiltinTypes.Object.isEquivalentTo(parameterType) &&
               definition.getParameters().get(position).getParameterType().isGenericParameter() &&
               !isOverloaded(method);
    }

    /**
     * Tells whether a raw value is passed to a generic method where a cast could only write unbounded wildcards, which
     * would bind the variables of the method to captures, while the raw value converts unchecked.
     */
    private static boolean isRawForMethodVariables(final MethodDefinition definition, final TypeReference argumentType, final AstType written) {
        if (definition == null || !definition.isGenericMethod() || argumentType == null ||
            !MetadataHelper.isRawType(argumentType) || !(written instanceof SimpleType)) {

            return false;
        }

        final AstNodeCollection<AstType> typeArguments = ((SimpleType) written).getTypeArguments();

        return !typeArguments.isEmpty() &&
               all(typeArguments, AstMethodBodyBuilder::isUnboundedWildcard);
    }

    /**
     * Tells whether a cast would say less than the compiler knows without it.  {@code ? super Object} and a raw
     * interface are what is written for a type which is not resolved: neither types a method reference, nor a value which
     * already has type arguments of its own.
     */
    private static boolean claimsObjectParameters(
        final Expression argument,
        final TypeReference argumentType,
        final TypeReference parameterType,
        final AstType written) {

        if (!(written instanceof SimpleType) ||
            !(parameterType instanceof IGenericInstance || MetadataHelper.isRawType(parameterType))) {
            return false;
        }

        final AstNodeCollection<AstType> typeArguments = ((SimpleType) written).getTypeArguments();
        final boolean claimsObject = any(typeArguments, AstMethodBodyBuilder::isSuperObjectWildcard);

        if (argument instanceof MethodGroupExpression) {
            // Neither does a type argument which is itself left raw, which the method need not fit.
            return claimsObject || typeArguments.isEmpty() || any(typeArguments, AstMethodBodyBuilder::isRawName);
        }

        // A value of the parameter's own interface keeps the cast, which is what makes the other arguments fit.
        return claimsObject && argumentType instanceof IGenericInstance &&
               !MetadataHelper.isSameType(MetadataHelper.erase(parameterType), MetadataHelper.erase(argumentType)) &&
               MetadataHelper.isAssignableFrom(MetadataHelper.erase(parameterType), MetadataHelper.erase(argumentType));
    }

    private static boolean isBesideAnObject(final Map<Integer, TypeReference> argumentTypes, final int position) {
        return any(argumentTypes.entrySet(),
                   e -> e.getKey() != position && BuiltinTypes.Object.isEquivalentTo(e.getValue()));
    }

    private static boolean isRawName(final AstType type) {
        if (!(type instanceof SimpleType) || !((SimpleType) type).getTypeArguments().isEmpty()) {
            return false;
        }

        final TypeReference reference = type.toTypeReference();
        final TypeDefinition definition = reference != null ? reference.resolve() : null;

        return definition != null && definition.isGenericType();
    }

    private static boolean isSuperObjectWildcard(final AstType type) {
        if (!(type instanceof WildcardType)) {
            return false;
        }

        return any(
            ((WildcardType) type).getSuperBounds(),
            bound -> bound.toTypeReference() != null && BuiltinTypes.Object.isEquivalentTo(bound.toTypeReference())
        );
    }

    private static boolean isUnboundedWildcard(final AstType type) {
        return type instanceof WildcardType &&
               ((WildcardType) type).getExtendsBounds().isEmpty() &&
               ((WildcardType) type).getSuperBounds().isEmpty();
    }

    /** Tells whether a type is a type variable, or an array of one. */
    private static boolean isOfTypeVariable(final TypeReference type) {
        return type.isArray() ? isOfTypeVariable(type.getElementType()) : type.isGenericParameter();
    }

    /**
     * Tells whether an argument states a class where its parameter names a type variable which is in scope here, so that
     * only a cast to the raw parameter type lets the one be passed as the other.
     */
    private boolean fixesVariableInScope(final TypeReference parameterType, final TypeReference argumentType) {
        if (!(parameterType instanceof IGenericInstance) || argumentType == null) {
            return false;
        }

        final TypeDefinition resolved = parameterType.resolve();
        final TypeReference asSuper = resolved != null ? MetadataHelper.asSuper(resolved, argumentType) : null;

        if (!(asSuper instanceof IGenericInstance)) {
            return false;
        }

        final List<TypeReference> expected = ((IGenericInstance) parameterType).getTypeArguments();
        final List<TypeReference> given = ((IGenericInstance) asSuper).getTypeArguments();

        for (int i = 0; i < expected.size(); i++) {
            final TypeReference variable = expected.get(i);
            final TypeReference actual = given.get(i);

            // A variable of the invoked method is inferred, even where it is named like one of a class.
            if (variable.isGenericParameter() &&
                !(((GenericParameter) variable).getOwner() instanceof MethodReference) &&
                !actual.isGenericParameter() && !actual.isWildcardType() && !actual.containsGenericParameters() &&
                _context.getCurrentMethod().getDeclaringType().findTypeVariable(variable.getSimpleName()) != null) {

                return true;
            }
        }

        return false;
    }

    /** Tells whether a value goes to a parameter of the given type without a cast; a type variable only takes itself. */
    private static boolean takesAsIs(final TypeReference target, final TypeReference source) {
        if (target.isGenericParameter()) {
            return source.isGenericParameter() && source.getSimpleName().equals(target.getSimpleName());
        }

        return MetadataHelper.isAssignableFrom(target, source);
    }

    /** Tells whether a type is written with a bare wildcard, which a cast to it would capture. */
    private static boolean hasUnknownTypeArgument(final AstType type) {
        return type instanceof SimpleType &&
               any(((SimpleType) type).getTypeArguments(),
                   a -> a instanceof WildcardType &&
                        ((WildcardType) a).getExtendsBounds().isEmpty() &&
                        ((WildcardType) a).getSuperBounds().isEmpty());
    }

    /**
     * Tells whether the compiler infers the variables of a generic method from an argument as it is: the argument is a
     * subtype of the parameter for some choice of the variables.  A cast could only write wildcards in their place, which
     * capture, and then nothing matches.
     */
    private static boolean isInferredFromArgument(final MethodDefinition method, final int position, final TypeReference argumentType) {
        if (method == null || !method.isGenericMethod() || argumentType == null) {
            return false;
        }

        final TypeReference declared = method.getParameters().get(position).getParameterType();

        return declared instanceof IGenericInstance && matchesParameter(method, declared, argumentType);
    }

    private static boolean matchesParameter(final MethodDefinition method, final TypeReference declared, final TypeReference actual) {
        final TypeDefinition resolved = declared.resolve();
        final TypeReference asSuper = resolved != null ? MetadataHelper.asSuper(resolved, actual) : null;

        if (!(asSuper instanceof IGenericInstance)) {
            return false;
        }

        final List<TypeReference> expected = ((IGenericInstance) declared).getTypeArguments();
        final List<TypeReference> given = ((IGenericInstance) asSuper).getTypeArguments();

        for (int i = 0; i < expected.size(); i++) {
            final TypeReference e = expected.get(i);
            final TypeReference g = given.get(i);

            if (e.isWildcardType()) {
                if (e.hasSuperBound() && !e.getSuperBound().isGenericParameter() ||
                    e.hasExtendsBound() && !e.getExtendsBound().containsGenericParameters() &&
                    !e.getExtendsBound().equals(BuiltinTypes.Object)) {

                    return false;
                }
            }
            else if (!isMethodVariable(method, e) || g.isWildcardType()) {
                return false;
            }
        }

        return true;
    }

    private static boolean isMethodVariable(final MethodDefinition method, final TypeReference type) {
        return type.isGenericParameter() &&
               any(method.getGenericParameters(), v -> v.getSimpleName().equals(type.getSimpleName()));
    }

    /**
     * Tells whether casting a method reference to the parameter type would give the compiler no result type: javac takes
     * {@code Function<? super T, ?>} as a function to Object, and what the call collects is then typed by that.
     */
    private boolean leavesResultUnknown(final Expression argument, final TypeReference parameterType) {
        // Where lambdas become anonymous classes, the cast is what gives the class its type arguments.
        if (!(argument instanceof MethodGroupExpression) || !(parameterType instanceof IGenericInstance) ||
            !_context.isSupported(LanguageFeature.LAMBDA_EXPRESSIONS) ||
            widensResult((MethodGroupExpression) argument)) {

            return false;
        }

        return any(
            ((IGenericInstance) parameterType).getTypeArguments(),
            t -> t.isWildcardType() && !t.hasExtendsBound() && !t.hasSuperBound()
        );
    }

    /**
     * Tells whether a method reference is taken as a function to a supertype of what the method returns, which only a cast
     * keeps: {@code (Function<String, Object>) String::length} types what follows by Object.  A generic class which is
     * constructed gets its type arguments from the target instead.
     */
    private static boolean widensResult(final MethodGroupExpression methodGroup) {
        final DynamicCallSite callSite = methodGroup.getUserData(Keys.DYNAMIC_CALL_SITE);
        final MethodReference target = (MethodReference) methodGroup.getUserData(Keys.MEMBER_REFERENCE);

        if (callSite == null || target == null ||
            callSite.getBootstrapArguments().size() < 3 ||
            !(callSite.getBootstrapArguments().get(2) instanceof IMethodSignature)) {

            return false;
        }

        if (target.isConstructor()) {
            final TypeDefinition declaring = target.getDeclaringType().resolve();

            if (declaring != null && declaring.isGenericDefinition()) {
                return false;
            }
        }

        final TypeReference implemented = MetadataHelper.erase(((IMethodSignature) callSite.getBootstrapArguments().get(2)).getReturnType());
        final TypeReference returned = MetadataHelper.erase(
            MetadataHelper.getBoxedTypeOrSelf(target.isConstructor() ? target.getDeclaringType() : target.getReturnType())
        );

        return !implemented.isPrimitive() && !implemented.isVoid() &&
               !MetadataHelper.isSameType(implemented, returned) &&
               MetadataHelper.isAssignableFrom(implemented, returned);
    }

    /** Tells whether the value of a lambda is another lambda, as in {@code () -> () -> work()}. */
    private static boolean returnsLambda(final LambdaExpression lambda) {
        return lambda.getBody() instanceof LambdaExpression ||
               any(
                   lambda.getBody().getDescendants(),
                   d -> d instanceof ReturnStatement &&
                        ((ReturnStatement) d).getExpression() instanceof LambdaExpression &&
                        d.getParent(LambdaExpression.class) == lambda
               );
    }

    /**
     * Tells whether a lambda is made for a functional interface whose type arguments are all known, whose body is not another lambda
     * (whose own casts already tell the overloads apart): casting it to anything less would change what the compiler infers.
     */
    private static boolean isLambdaWithKnownTarget(final Expression argument, final TypeReference parameterType) {
        return argument instanceof LambdaExpression &&
               !returnsLambda((LambdaExpression) argument) &&
               functionalTarget((LambdaExpression) argument, parameterType) != null;
    }

    /**
     * The functional interface a lambda is cast to: the one it was made for, or else the parameter it is passed to when that one has
     * all its type arguments.  An Object may only be what a lambda without parameters returns.
     */
    private static TypeReference functionalTarget(final LambdaExpression lambda, final TypeReference parameterType) {
        final TypeReference target = lambda.getUserData(Keys.TYPE_REFERENCE);

        if (hasKnownArguments(target, lambda)) {
            return target;
        }

        return hasKnownArguments(parameterType, lambda) ? parameterType : null;
    }

    private static TypeReference castTargetOf(final Expression argument, final TypeReference parameterType) {
        return argument instanceof LambdaExpression ? functionalTarget((LambdaExpression) argument, parameterType) : parameterType;
    }

    private static boolean hasKnownArguments(final TypeReference type, final LambdaExpression lambda) {
        if (type != null && !(type instanceof IGenericInstance)) {
            // An interface without type arguments, such as Runnable, is all there is to know.
            final TypeDefinition resolved = type.resolve();

            return resolved != null && resolved.getGenericParameters().isEmpty();
        }

        return type != null &&
               !any(
                   ((IGenericInstance) type).getTypeArguments(),
                   t -> t.isWildcardType() || t.isGenericParameter() || t.containsGenericParameters() ||
                        !lambda.getParameters().isEmpty() && BuiltinTypes.Object.isEquivalentTo(t)
               );
    }

    /**
     * Tells whether another overload takes a different functional interface at a position, so that a
     * method reference passed there is ambiguous without a cast: {@code each(consumer::accept)}.
     */
    private boolean competesWithFunctionalOverload(
        final MethodReference method,
        final int position,
        final TypeReference parameterType,
        final LambdaExpression lambda,
        final List<Expression> arguments) {

        final TypeDefinition resolved = parameterType.resolve();

        if (method == null || resolved == null || !resolved.isInterface() || !isOverloaded(method)) {
            return false;
        }

        return any(
            overloads(method),
            other -> {
                // The method itself is listed among its overloads, with the type variables of its parameters.
                if (other.getErasedSignature().equals(method.getErasedSignature()) ||
                    other.getParameters().size() != method.getParameters().size() ||
                    !isAccessible(other) ||
                    rejectsAnotherFunction(other, arguments, arguments.get(position))) {
                    return false;
                }

                final TypeReference otherType = other.getParameters().get(position).getParameterType();
                final TypeDefinition resolvedOther = otherType.resolve();

                return resolvedOther != null &&
                       resolvedOther.isInterface() &&
                       !MetadataHelper.isAssignableFrom(otherType, parameterType) &&
                       !MetadataHelper.isAssignableFrom(parameterType, otherType) &&
                       sameShape(functionalMethod(resolved), functionalMethod(resolvedOther)) &&
                       // A lambda is compatible with an interface by the number of its parameters and by returning a value or not,
                       // and the call of a method, which is a statement as well as a value, is compatible with both.
                       (lambda == null || isStatementExpression(lambda.getBody()) ||
                        returnsValue(functionalMethod(resolved)) == returnsValue(functionalMethod(resolvedOther)));
            }
        );
    }

    /** Tells whether an overload cannot take another function of a call, so that no cast is needed to rule it out. */
    private static boolean rejectsAnotherFunction(
        final MethodReference other,
        final List<Expression> arguments,
        final Expression argument) {

        if (other.getParameters().size() != arguments.size()) {
            return false;
        }

        for (int i = 0; i < arguments.size(); i++) {
            final Expression another = arguments.get(i);

            if (another != argument && (another instanceof LambdaExpression || another instanceof MethodGroupExpression) &&
                other.getParameters().get(i).getParameterType().isPrimitive()) {

                return true;
            }
        }

        return false;
    }

    /** The only abstract method of an interface and its superinterfaces, or {@code null} when it has none or several. */
    private static MethodDefinition functionalMethod(final TypeDefinition type) {
        MethodDefinition found = null;

        for (final MethodDefinition method : declarationsOf(type, new HashMap<String, Map<String, MethodDefinition>>()).values()) {
            if (method.isAbstract()) {
                if (found != null) {
                    return null;
                }

                found = method;
            }
        }

        return found;
    }

    /**
     * The most derived declaration of each method an interface has, abstract or default: what it declares
     * itself overrides what its superinterfaces declare, and among them the one of the subinterface wins,
     * whichever path leads to it.
     */
    private static Map<String, MethodDefinition> declarationsOf(
        final TypeDefinition type,
        final Map<String, Map<String, MethodDefinition>> known) {

        // An interface reached by several paths is worked out once.
        final Map<String, MethodDefinition> cached = known.get(type.getInternalName());

        if (cached != null) {
            return cached;
        }

        final Map<String, MethodDefinition> declarations = new HashMap<>();

        for (final TypeReference superInterface : type.getExplicitInterfaces()) {
            final TypeDefinition resolved = superInterface.resolve();

            if (resolved == null) {
                continue;
            }

            for (final Map.Entry<String, MethodDefinition> inherited : declarationsOf(resolved, known).entrySet()) {
                final MethodDefinition existing = declarations.get(inherited.getKey());

                if (existing == null ||
                    MetadataHelper.isSubType(inherited.getValue().getDeclaringType(), existing.getDeclaringType())) {

                    declarations.put(inherited.getKey(), inherited.getValue());
                }
            }
        }

        for (final MethodDefinition method : type.getDeclaredMethods()) {
            // A private method is not inherited and a bridge only forwards to another declaration.
            if (!method.isStatic() && !method.isPrivate() && !method.isBridgeMethod() && !isPublicObjectMethod(method)) {
                declarations.put(signatureOf(method), method);
            }
        }

        known.put(type.getInternalName(), declarations);

        return declarations;
    }

    private static String signatureOf(final MethodDefinition method) {
        final StringBuilder signature = new StringBuilder(method.getName()).append('(');

        for (final ParameterDefinition parameter : method.getParameters()) {
            signature.append(parameter.getParameterType().getErasedSignature());
        }

        return signature.append(')').toString();
    }

    /** Tells whether an interface may declare the method without it being a function: those of {@code Object}. */
    private static boolean isPublicObjectMethod(final MethodDefinition method) {
        final String name = method.getName();
        final List<ParameterDefinition> parameters = method.getParameters();

        return "equals".equals(name) && parameters.size() == 1 &&
               CommonTypeReferences.Object.isEquivalentTo(parameters.get(0).getParameterType()) ||
               ("hashCode".equals(name) || "toString".equals(name)) && parameters.isEmpty();
    }

    /** Tells whether the body of a lambda is only a call, an assignment or a creation, which is printed as an expression whatever the interface returns. */
    private static boolean isStatementExpression(final AstNode body) {
        final AstNode expression = singleExpressionOf(body);

        return expression instanceof InvocationExpression || expression instanceof AssignmentExpression ||
               expression instanceof ObjectCreationExpression || isIncrementOrDecrement(expression);
    }

    private static boolean isIncrementOrDecrement(final AstNode expression) {
        if (!(expression instanceof UnaryOperatorExpression)) {
            return false;
        }

        switch (((UnaryOperatorExpression) expression).getOperator()) {
            case INCREMENT:
            case DECREMENT:
            case POST_INCREMENT:
            case POST_DECREMENT:
                return true;

            default:
                return false;
        }
    }

    private static AstNode singleExpressionOf(final AstNode body) {
        if (!(body instanceof BlockStatement) || ((BlockStatement) body).getStatements().size() != 1) {
            return body;
        }

        final Statement only = ((BlockStatement) body).getStatements().firstOrNullObject();

        if (only instanceof ReturnStatement) {
            return ((ReturnStatement) only).getExpression();
        }

        return only instanceof ExpressionStatement ? ((ExpressionStatement) only).getExpression() : only;
    }

    private static boolean returnsValue(final MethodDefinition method) {
        return method.getReturnType().getSimpleType() != JvmType.Void;
    }

    /** Tells whether a method reference may fit both functional methods: those take as many arguments (one which returns a value also fits a function which returns nothing). */
    private static boolean sameShape(final MethodDefinition first, final MethodDefinition second) {
        return first != null &&
               second != null &&
               first.getParameters().size() == second.getParameters().size();
    }

    /**
     * Tells whether an argument is the result of a generic method whose type only lambdas and method
     * references determine, passed to a method which another overload could take it as well.  The
     * compiler does not consider those before choosing: {@code println(make(StringBuilder::new))} is
     * ambiguous.
     */
    private boolean isAmbiguousForOverloads(
        final MethodReference method,
        final TypeReference receiverType,
        final int position,
        final int offset,
        final List<Expression> arguments,
        final Map<Integer, TypeReference> argumentTypes,
        final JavaResolver resolver) {

        // The arguments may not cover the leading parameters, such as the enclosing instance of an inner class.
        final Expression value = withoutCast(arguments.get(position));

        if (!(value instanceof InvocationExpression || value instanceof NullReferenceExpression) || method == null) {
            return false;
        }

        final TypeReference parameterType = method.getParameters().get(position + offset).getParameterType();

        if (parameterType.isPrimitive() || parameterType.containsGenericParameters() || !isOverloaded(method) ||
            value instanceof InvocationExpression && !isTypedByFunctionsOnly((InvocationExpression) value)) {

            return false;
        }

        return any(
            overloads(method),
            other -> {
                final TypeReference otherType = other.getParameters().get(position + offset).getParameterType();

                return !otherType.isPrimitive() &&
                       !MetadataHelper.isAssignableFrom(otherType, parameterType) &&
                       isAccessible(other) &&
                       isAccessibleThrough(other, receiverType) &&
                       acceptsOtherArguments(other, method, position, offset, arguments, argumentTypes, resolver);
            }
        );
    }

    private static boolean isTypedByFunctionsOnly(final InvocationExpression value) {
        final Object invoked = value.getUserData(Keys.MEMBER_REFERENCE);
        final MethodDefinition definition = invoked instanceof MethodReference ? ((MethodReference) invoked).resolve() : null;

        return definition != null && isTypedByFunctionsOnly(definition, value);
    }

    /**
     * Names the type argument of a generic result passed to an ambiguous call as a final class, which
     * is then the only type the result may have.  Unlike a cast, it also types the lambdas of the
     * invoked method, and it stays valid when only one overload turns out to be applicable.  Other
     * parameter types may be wider than what the lambdas need.  Returns {@code false} when the type
     * argument is not written.
     */
    private boolean specifyTypeArgument(final Expression argument, final TypeReference type) {
        final Expression value = withoutCast(argument);

        if (!(value instanceof InvocationExpression)) {
            return false;
        }

        final Expression target = ((InvocationExpression) value).getTarget();
        final MethodReference invoked = (MethodReference) value.getUserData(Keys.MEMBER_REFERENCE);
        final MethodDefinition definition = invoked != null ? invoked.resolve() : null;
        final TypeDefinition resolvedType = type.resolve();

        // Arguments which are not functions fix the type variable as well, and the one named could not take them:
        // make(new Object[0], () -> "ok") cannot be given <String>.
        if (hasArgumentOfTypeVariable(definition, (InvocationExpression) value)) {
            return false;
        }

        // A method reference may return a wider type than the one named, which only a cast tolerates:
        // an Object method reference does not fit a Supplier<String>.
        if (any(((InvocationExpression) value).getArguments(), MethodGroupExpression.class::isInstance) ||
            any(((InvocationExpression) value).getArguments(), a -> returnsWiderThan(a, type))) {

            return false;
        }

        if (definition == null || definition.getGenericParameters().size() != 1 ||
            resolvedType == null || !resolvedType.isFinal() || resolvedType.isGenericType() || type.isArray() ||
            !(target instanceof MemberReferenceExpression)) {

            return false;
        }

        final MemberReferenceExpression access = (MemberReferenceExpression) target;

        if (!isRawAssignable(definition.getReturnType(), type) ||
            access.getTarget().isNull() && !definition.isStatic()) {

            return false;
        }

        final ConvertTypeOptions options = new ConvertTypeOptions();

        options.setAllowWildcards(false);

        if (access.getTarget().isNull()) {
            final ConvertTypeOptions targetOptions = new ConvertTypeOptions();

            targetOptions.setIncludeTypeArguments(false);
            targetOptions.setIncludeTypeParameterDefinitions(false);
            access.setTarget(new TypeReferenceExpression(
                value.getOffset(),
                _astBuilder.convertType(invoked.getDeclaringType(), targetOptions)
            ));
        }

        access.getTypeArguments().clear();
        access.getTypeArguments().add(_astBuilder.convertType(type, options));
        return true;
    }

    /** Tells whether an argument which is neither a lambda nor a method reference is passed to a parameter typed by a type variable. */
    private static boolean hasArgumentOfTypeVariable(final MethodDefinition method, final InvocationExpression invocation) {
        final List<ParameterDefinition> parameters = method == null ? Collections.<ParameterDefinition>emptyList() : method.getParameters();
        final List<Expression> arguments = toList(invocation.getArguments());

        for (int i = 0, n = Math.min(parameters.size(), arguments.size()); i < n; i++) {
            final Expression argument = arguments.get(i);

            if (!(argument instanceof LambdaExpression) &&
                !(argument instanceof MethodGroupExpression) &&
                parameters.get(i).getParameterType().containsGenericParameters()) {

                return true;
            }
        }

        return false;
    }

    /** Tells whether an argument is a lambda which may return something which does not fit the given type. */
    private boolean returnsWiderThan(final Expression argument, final TypeReference type) {
        if (!(argument instanceof LambdaExpression)) {
            return false;
        }

        final AstNode body = ((LambdaExpression) argument).getBody();
        final List<Expression> returned = new ArrayList<>();

        if (body instanceof Expression) {
            returned.add((Expression) body);
        }
        else {
            for (final AstNode node : body.getDescendantsAndSelf()) {
                if (node instanceof ReturnStatement && !((ReturnStatement) node).getExpression().isNull()) {
                    returned.add(((ReturnStatement) node).getExpression());
                }
            }
        }

        // Without a returned expression to check, a cast is the safe choice.
        if (returned.isEmpty()) {
            return true;
        }

        final JavaResolver resolver = new JavaResolver(_context);

        return any(
            returned,
            expression -> {
                final ResolveResult result = resolver.apply(expression);

                return result == null ||
                       result.getType() == null ||
                       !MetadataHelper.isAssignableFrom(type, result.getType());
            }
        );
    }

    /**
     * Tells whether a parameter takes what a lower bounded wildcard captures.  A cast could only
     * write {@code Object}, which is not within the bound unless the bound is {@code Object}.
     */
    private static boolean hasUnwritableLowerBound(final TypeReference parameterType) {
        return parameterType.isWildcardType() &&
               parameterType.hasSuperBound() &&
               !BuiltinTypes.Object.isEquivalentTo(parameterType.getSuperBound());
    }

    /**
     * Tells whether a cast of an argument to its parameter type could only write bounded type
     * variables of the invoked method as wildcards.  What those capture is not within the bounds, so
     * such a cast never compiles: {@code largest((Iterable<?>) numbers)}.
     */
    private boolean losesBoundedVariables(
        final MethodReference method,
        final int position,
        final TypeReference parameterType,
        final TypeReference argumentType) {

        final MethodDefinition definition = method.resolve();

        // The reference and the definition of a constructor may differ by their synthetic parameters.
        if (definition == null || definition == _method ||
            position < 0 || definition.getParameters().size() != method.getParameters().size() ||
            !(parameterType instanceof IGenericInstance) ||
            !isRawAssignable(parameterType, argumentType)) {

            return false;
        }

        final TypeReference declared = definition.getParameters().get(position).getParameterType();

        if (!(declared instanceof IGenericInstance)) {
            return false;
        }

        final List<TypeReference> written = ((IGenericInstance) parameterType).getTypeArguments();
        final List<TypeReference> variables = ((IGenericInstance) declared).getTypeArguments();

        for (int i = 0, n = Math.min(written.size(), variables.size()); i < n; i++) {
            final TypeReference w = written.get(i);
            if ((isUnboundedWildcard(w) || MetadataHelper.isRawType(w)) &&
                isBoundedVariableOf(definition, variables.get(i))) {
                return true;
            }
        }

        return false;
    }

    private static boolean isUnboundedWildcard(final TypeReference type) {
        return type.isWildcardType() && !type.hasSuperBound() &&
               (!type.hasExtendsBound() || BuiltinTypes.Object.isEquivalentTo(type.getExtendsBound()));
    }

    private static boolean isBoundedVariableOf(final MethodDefinition method, final TypeReference typeArgument) {
        TypeReference type = typeArgument;

        if (type.isWildcardType()) {
            type = type.hasExtendsBound() ? type.getExtendsBound() : type.getSuperBound();
        }

        return type instanceof GenericParameter &&
               ((GenericParameter) type).hasExtendsBound() &&
               method.getGenericParameters().contains(type);
    }

    /** Tells whether the remaining arguments leave an overload applicable. */
    private static boolean acceptsOtherArguments(
        final MethodReference candidate,
        final MethodReference method,
        final int position,
        final int offset,
        final List<Expression> arguments,
        final Map<Integer, TypeReference> argumentTypes,
        final JavaResolver resolver) {

        for (int i = 0, n = arguments.size(); i < n; i++) {
            if (i != position &&
                !canTake(
                    candidate.getParameters().get(i + offset).getParameterType(),
                    arguments.get(i),
                    argumentTypes.get(method.getParameters().get(i + offset).getPosition()),
                    resolver
                )) {

                return false;
            }
        }

        return true;
    }

    /**
     * Tells whether a parameter may take an argument.  The result of a generic method depends on the
     * parameter it is passed to, but only as far as the arguments of that method allow.
     */
    private static boolean canTake(
        final TypeReference parameterType,
        final Expression argument,
        final TypeReference argumentType,
        final JavaResolver resolver) {

        final Expression value = withoutCast(argument);
        final MemberReference invoked = value.getUserData(Keys.MEMBER_REFERENCE);

        if (!(value instanceof InvocationExpression) || !(invoked instanceof MethodReference)) {
            return argumentType == null || accepts(parameterType, argumentType);
        }

        final MethodDefinition definition = ((MethodReference) invoked).resolve();

        if (definition == null) {
            return true;
        }

        final TypeReference returnType = definition.getReturnType();

        if (returnType.isGenericParameter()) {
            return !definition.getGenericParameters().contains(returnType) ||
                   isWithinBound(parameterType, returnType) &&
                   canBind(parameterType, definition, (InvocationExpression) value, resolver);
        }

        if (returnType.containsGenericParameters()) {
            return returnType.isArray() ? canHoldArray(parameterType, returnType)
                                        : parameterType.isGenericParameter() || isRawAssignable(parameterType, returnType);
        }

        return argumentType == null || accepts(parameterType, argumentType);
    }

    /** Tells whether a parameter may take an array whose element type depends on type variables. */
    private static boolean canHoldArray(final TypeReference parameterType, final TypeReference arrayType) {
        if (parameterType.isGenericParameter()) {
            return true;
        }

        if (!parameterType.isArray()) {
            return isRawAssignable(parameterType, arrayType);
        }

        final TypeReference target = parameterType.getElementType();
        final TypeReference element = arrayType.getElementType();

        if (target == null || element == null) {
            return true;
        }

        // A type variable never stands for a primitive type.
        if (target.isPrimitive()) {
            return false;
        }

        if (element.isArray()) {
            return canHoldArray(target, element);
        }

        if (element.isGenericParameter()) {
            return isWithinBound(target, element);
        }

        return target.isGenericParameter() || isRawAssignable(target, element);
    }

    private static boolean isRawAssignable(final TypeReference target, final TypeReference source) {
        return MetadataHelper.isAssignableFrom(MetadataHelper.erase(target), MetadataHelper.erase(source));
    }

    /**
     * Tells whether some type may be both within the bound of a type variable and passed to a
     * parameter.  Two classes only share a subtype when one of them extends the other.
     */
    private static boolean isWithinBound(final TypeReference parameterType, final TypeReference variable) {
        if (parameterType.isGenericParameter()) {
            return true;
        }

        final TypeReference bound = MetadataHelper.erase(variable);
        final TypeReference target = MetadataHelper.erase(MetadataHelper.getBoxedTypeOrSelf(parameterType));

        return MetadataHelper.isAssignableFrom(bound, target) ||
               MetadataHelper.isAssignableFrom(target, bound) ||
               !target.isArray() && (isInterfaceOrUnknown(bound) || isInterfaceOrUnknown(target));
    }

    private static boolean isInterfaceOrUnknown(final TypeReference type) {
        final TypeDefinition definition = type.resolve();

        return definition == null || definition.isInterface();
    }

    /** Tells whether a parameter may take whatever the arguments of a generic method make it return. */
    private static boolean canBind(
        final TypeReference parameterType,
        final MethodDefinition method,
        final InvocationExpression invocation,
        final JavaResolver resolver) {

        final List<ParameterDefinition> parameters = method.getParameters();
        final List<Expression> arguments = toList(invocation.getArguments());

        if (parameters.size() != arguments.size()) {
            return true;
        }

        for (int i = 0, n = parameters.size(); i < n; i++) {
            if (MetadataHelper.isSameType(parameters.get(i).getParameterType(), method.getReturnType())) {
                final ResolveResult result = resolver.apply(arguments.get(i));

                if (!canTake(parameterType, arguments.get(i), result != null ? result.getType() : null, resolver)) {
                    return false;
                }
            }
        }

        return true;
    }

    private static Expression withoutCast(final Expression expression) {
        return expression instanceof CastExpression ? ((CastExpression) expression).getExpression()
                                                    : expression;
    }

    private static boolean isTypedByFunctionsOnly(final MethodDefinition method, final InvocationExpression invocation) {
        final TypeReference returnType = method.getReturnType();

        if (!returnType.isGenericParameter() || !method.getGenericParameters().contains(returnType)) {
            return false;
        }

        final List<ParameterDefinition> parameters = method.getParameters();
        final List<Expression> arguments = toList(invocation.getArguments());

        if (parameters.size() != arguments.size()) {
            return false;
        }

        boolean typedByFunction = false;

        for (int i = 0; i < parameters.size(); i++) {
            final TypeReference type = parameters.get(i).getParameterType();

            if (MetadataHelper.isSameType(type, returnType)) {
                // A value which only its target types leaves the variable as free as it found it.
                if (!isTypedByTargetOnly(arguments.get(i))) {
                    return false;
                }

                typedByFunction = true;
            }
            else if (type instanceof IGenericInstance &&
                any(((IGenericInstance) type).getTypeArguments(), t -> mentions(t, returnType))) {

                final Expression argument = arguments.get(i);

                if (!(argument instanceof LambdaExpression) && !(argument instanceof MethodGroupExpression)) {
                    return false;
                }

                typedByFunction = true;
            }
        }

        return typedByFunction;
    }

    /** Tells whether a value is what a method returns for a type variable which none of its parameters mentions. */
    private static boolean isTypedByTargetOnly(final Expression value) {
        final Object member = withoutCast(value).getUserData(Keys.MEMBER_REFERENCE);
        final MethodDefinition method = member instanceof MethodReference ? ((MethodReference) member).resolve() : null;

        if (method == null) {
            return false;
        }

        final TypeReference returnType = method.getReturnType();

        return returnType.isGenericParameter() &&
               method.getGenericParameters().contains(returnType) &&
               !any(method.getParameters(), p -> p.getParameterType().getSignature().contains("T" + returnType.getSimpleName() + ";"));
    }

    private static boolean mentions(final TypeReference type, final TypeReference variable) {
        if (!type.isWildcardType()) {
            return type == variable;
        }

        return type.hasExtendsBound() && mentions(type.getExtendsBound(), variable) ||
               type.hasSuperBound() && mentions(type.getSuperBound(), variable);
    }

    /**
     * Tells whether an argument takes its type from the parameter it is passed to, so that casting it
     * is not wanted.  The type arguments of such a cast come from the bytecode and are only known up
     * to erasure: {@code collect((Collector<? super Object, ?, List<String>>) Collectors.toList())}
     * does not compile where {@code collect(Collectors.toList())} does.
     * <p>
     * The cast is kept when it can carry some meaning: when the invoked method is overloaded, when a
     * method reference adapts the return type of its target, or when the compiler would accept it, as
     * it may then be what selects the type arguments.
     */
    private static boolean isTypedByTarget(
        final MethodReference method,
        final Expression argument,
        final TypeReference parameterType,
        final TypeReference argumentType) {

        if (!(parameterType instanceof IGenericInstance) ||
            !MetadataHelper.isAssignableFrom(MetadataHelper.erase(parameterType), MetadataHelper.erase(argumentType)) ||
            isOverloaded(method)) {

            return false;
        }

        if (argument instanceof MethodGroupExpression) {
            return !isOverloaded((MethodReference) argument.getUserData(Keys.MEMBER_REFERENCE)) &&
                   !adaptsReturnType((MethodGroupExpression) argument);
        }

        if (argument instanceof InvocationExpression) {
            final MemberReference invoked = argument.getUserData(Keys.MEMBER_REFERENCE);

            if (invoked instanceof MethodReference) {
                final MethodDefinition definition = ((MethodReference) invoked).resolve();

                if (definition == null) {
                    return false;
                }

                return !isLegalCast(
                    parameterType,
                    definition.isGenericMethod() ? instantiateWithBounds(definition) : argumentType
                );
            }
        }

        return false;
    }

    /**
     * Tells whether a method reference implements a function returning something else than what the
     * referenced method returns, e.g. {@code (Function<String, Object>) String::length}.
     */
    private static boolean adaptsReturnType(final MethodGroupExpression methodGroup) {
        final DynamicCallSite callSite = methodGroup.getUserData(Keys.DYNAMIC_CALL_SITE);
        final MethodReference target = (MethodReference) methodGroup.getUserData(Keys.MEMBER_REFERENCE);

        if (callSite == null || target == null ||
            callSite.getBootstrapArguments().size() < 3 ||
            !(callSite.getBootstrapArguments().get(2) instanceof IMethodSignature)) {

            return true;
        }

        final TypeReference implemented = ((IMethodSignature) callSite.getBootstrapArguments().get(2)).getReturnType();

        if (implemented.isPrimitive()) {
            return false;
        }

        final TypeReference returned = target.isConstructor() ? target.getDeclaringType()
                                                              : target.getReturnType();

        return !MetadataHelper.isSameType(
            MetadataHelper.erase(implemented),
            MetadataHelper.erase(MetadataHelper.getBoxedTypeOrSelf(returned))
        );
    }

    /**
     * Returns the type of a generic method invocation which nothing but the bounds of the type
     * variables constrains, as in the operand of a cast.
     */
    private static TypeReference instantiateWithBounds(final MethodDefinition method) {
        final Map<TypeReference, TypeReference> mappings = new HashMap<>();

        for (final GenericParameter parameter : method.getGenericParameters()) {
            mappings.put(parameter, MetadataHelper.eraseRecursive(parameter));
        }

        return TypeSubstitutionVisitor.instance().visit(method.getReturnType(), mappings);
    }

    /**
     * Tells whether the type arguments of a cast contain those of the type being cast.
     */
    private static boolean isLegalCast(final TypeReference targetType, final TypeReference sourceType) {
        if (!(sourceType instanceof IGenericInstance) ||
            !MetadataHelper.isSameType(MetadataHelper.erase(targetType), MetadataHelper.erase(sourceType))) {

            return true;
        }

        final List<TypeReference> targets = ((IGenericInstance) targetType).getTypeArguments();
        final List<TypeReference> sources = ((IGenericInstance) sourceType).getTypeArguments();

        for (int i = 0, n = Math.min(targets.size(), sources.size()); i < n; i++) {
            final TypeReference target = targets.get(i);
            final TypeReference source = sources.get(i);

            if (source.isWildcardType() || source.isGenericParameter()) {
                continue;
            }

            final boolean contained;

            if (!target.isWildcardType()) {
                contained = target.isGenericParameter() || MetadataHelper.isSameType(target, source);
            }
            else if (target.hasSuperBound()) {
                contained = MetadataHelper.isAssignableFrom(source, target.getSuperBound());
            }
            else {
                contained = !target.hasExtendsBound() ||
                            MetadataHelper.isAssignableFrom(target.getExtendsBound(), source);
            }

            if (!contained) {
                return false;
            }
        }

        return true;
    }

    /**
     * Tells whether a type is a type variable of a generic method other than the one being decompiled.
     * It cannot be named here, so a cast to it would not compile.
     */
    private boolean isForeignTypeVariable(final TypeReference type) {
        return type.isGenericParameter() &&
               ((GenericParameter) type).getOwner() instanceof IMethodSignature &&
               _context.getCurrentMethod().findTypeVariable(type.getSimpleName()) != type;
    }

    /**
     * Tells whether an argument could bind to a parameter of variable arity, whose elements it would then
     * be: an array of references, and null.  A cast to Object keeps it as the one element it was.
     */
    private static boolean mayBeSpreadByVarargs(final Expression argument, final TypeReference argumentType) {
        final TypeReference element = argumentType.getElementType();

        return argument instanceof NullReferenceExpression || element != null && !element.isPrimitive();
    }

    /**
     * Tells whether a method belongs to a class of the Java platform, of which the runtime has no method by
     * that name: it is newer than the Java which the decompiler runs on, as List.of is for Java 8.  A cast to
     * Object of its arguments selects none of the overloads of the newer API, and it makes javac infer Object.
     * A class which is not found at all may have overloads which the cast selects, and keeps it.
     */
    private static boolean isNewerThanRuntime(final MethodReference method) {
        final TypeReference declaringType = method.getDeclaringType();

        return declaringType.resolve() != null &&
               declaringType.getFullName().startsWith("java.") &&
               overloads(method).isEmpty();
    }

    /** javac casts what a method infers to the erasure of the parameter, which the source does not do. */
    private static boolean removeInferredArrayCast(final TypeReference parameterType, final List<Expression> arguments, final int index) {
        final Expression argument = arguments.get(index);

        if (!(argument instanceof CastExpression) ||
            !isArrayOfInferredElements(parameterType, ((CastExpression) argument).getExpression())) {

            return false;
        }

        final Expression operand = ((CastExpression) argument).getExpression();

        operand.remove();
        arguments.set(index, operand);
        return true;
    }

    /**
     * Tells whether a value is what a method infers its return type for, passed where an array of objects is wanted: an
     * {@code Object[]} cast would tell the compiler to infer no more than that for the elements.
     */
    private static boolean isArrayOfInferredElements(final TypeReference parameterType, final Expression argument) {
        final MemberReference invoked = argument.getUserData(Keys.MEMBER_REFERENCE);

        if (!parameterType.isArray() ||
            !BuiltinTypes.Object.isEquivalentTo(parameterType.getElementType()) ||
            !(argument instanceof InvocationExpression) ||
            !(invoked instanceof MethodReference)) {

            return false;
        }

        final MethodDefinition method = ((MethodReference) invoked).resolve();

        return method != null && method.getReturnType().isGenericParameter() &&
               ((GenericParameter) method.getReturnType()).getOwner() instanceof IMethodSignature;
    }

    /** Tells whether a type mentions a type variable which is not one of the method or class being written. */
    private boolean mentionsUnnameableVariable(final TypeReference type) {
        if (type.isGenericParameter()) {
            // A superclass constructor names the variables of its own class, which can be written where the class
            // which extends it declares them by the same name.  Another creation has no such tie.
            final GenericParameter inScope = _context.getCurrentMethod().findTypeVariable(type.getSimpleName());

            return _adjustingCreation ? inScope != type : inScope == null;
        }

        if (type.isArray()) {
            return mentionsUnnameableVariable(type.getElementType());
        }

        if (type.isWildcardType()) {
            return type.hasExtendsBound() && mentionsUnnameableVariable(type.getExtendsBound()) ||
                   type.hasSuperBound() && mentionsUnnameableVariable(type.getSuperBound());
        }

        return type instanceof IGenericInstance &&
               any(((IGenericInstance) type).getTypeArguments(), this::mentionsUnnameableVariable);
    }

    /** Tells whether a type is, or has among its type arguments, a type variable which cannot be named here. */
    private boolean mentionsForeignTypeVariable(final TypeReference type) {
        if (isForeignTypeVariable(type)) {
            return true;
        }

        if (type.isArray()) {
            return mentionsForeignTypeVariable(type.getElementType());
        }

        if (type.isWildcardType()) {
            return type.hasExtendsBound() && mentionsForeignTypeVariable(type.getExtendsBound()) ||
                   type.hasSuperBound() && mentionsForeignTypeVariable(type.getSuperBound());
        }

        return type instanceof IGenericInstance &&
               any(((IGenericInstance) type).getTypeArguments(), this::mentionsForeignTypeVariable);
    }

    /**
     * Returns the type to which an argument of a generic parameter must be cast to select the invoked
     * method, or {@code null} if no cast is needed: the argument may be accepted by the corresponding
     * parameter of another overload, which the compiler would then prefer, e.g. when
     * {@code append(StringBuffer)} delegates to {@code <B extends Appendable> append(B)}.
     */
    private TypeReference overloadSelectingBound(
        final MethodReference method,
        final TypeReference receiverType,
        final int position,
        final Map<Integer, TypeReference> argumentTypes) {

        final TypeReference argumentType = argumentTypes.get(position);

        final MethodDefinition definition = method.isConstructor() ? null : method.resolve();

        if (definition == null) {
            return null;
        }

        final TypeReference declared = definition.getParameters().get(position).getParameterType();

        if (!isForeignTypeVariable(declared)) {
            return null;
        }

        final String signature = definition.getErasedSignature();
        final List<TypeReference> competing = new ArrayList<>();

        for (final MethodReference candidate : overloads(definition)) {
            final TypeReference other = candidate.getParameters().get(position).getParameterType();

            if (!candidate.getErasedSignature().equals(signature) &&
                !other.isGenericParameter() &&
                isAccessible(candidate) &&
                isAccessibleThrough(candidate, receiverType) &&
                (!isStrict(definition, argumentTypes) || isStrict(candidate, argumentTypes)) &&
                MetadataHelper.isAssignableFrom(MetadataHelper.erase(other), argumentType) &&
                isApplicable(candidate, argumentTypes) &&
                !isLessSpecific(candidate, definition) &&
                (!isThrown((GenericParameter) declared, definition) ||
                 !isExcludedByAnotherCast(candidate, definition, position))) {

                competing.add(MetadataHelper.erase(other));
            }
        }

        if (competing.isEmpty()) {
            return null;
        }

        final TypeReference bound = selectingBound((GenericParameter) declared, definition, receiverType);

        if (isThrown((GenericParameter) declared, definition)) {
            // Casting to the bound would widen what the method throws, so stay close to the argument.
            final TypeReference narrower = accessibleSubstitute(typesOf(bound), argumentType, competing);

            if (narrower != null) {
                return narrower;
            }

            if (bound instanceof ICompoundType) {
                final TypeReference intersection = narrowerIntersection((ICompoundType) bound, argumentType, competing);

                if (intersection != null) {
                    return intersection;
                }
            }
        }

        if (bound.isGenericParameter() || all(typesOf(bound), this::isAccessibleType)) {
            return bound;
        }

        return accessibleSubstitute(typesOf(bound), argumentType, competing);
    }

    /**
     * Tells whether the cast of another argument, which does not change what the method throws, already
     * rules an overload out.
     */
    private static boolean isExcludedByAnotherCast(
        final MethodReference candidate,
        final MethodDefinition method,
        final int position) {

        final List<ParameterDefinition> parameters = method.getParameters();

        for (int i = 0, n = parameters.size(); i < n; i++) {
            final TypeReference declared = parameters.get(i).getParameterType();

            if (i != position &&
                declared.isGenericParameter() &&
                !isThrown((GenericParameter) declared, method) &&
                !accepts(candidate.getParameters().get(i).getParameterType(), MetadataHelper.erase(declared))) {

                return true;
            }
        }

        return false;
    }

    /**
     * Tells whether a protected method of another package may be invoked through the receiver, which
     * requires it to be of the type being decompiled, or of one enclosing it.
     */
    private boolean isAccessibleThrough(final MethodReference method, final TypeReference receiverType) {
        final MethodDefinition definition = method.resolve();

        if (receiverType == null ||
            definition == null ||
            definition.isStatic() ||
            !definition.isProtected() ||
            StringUtilities.equals(definition.getDeclaringType().getPackageName(),
                                   _context.getCurrentType().getPackageName())) {

            return true;
        }

        for (TypeDefinition type = _context.getCurrentType(); type != null; ) {
            if (MetadataHelper.isSubType(MetadataHelper.erase(receiverType), MetadataHelper.erase(type))) {
                return true;
            }

            final TypeReference declaringType = type.getDeclaringType();

            type = declaringType != null ? declaringType.resolve() : null;
        }

        return false;
    }

    /**
     * Returns the type variable in scope which bounds a generic parameter, as erasing it would not
     * satisfy the parameter, or else the erasure of its bound, as seen from the receiver.
     */
    private TypeReference selectingBound(
        final GenericParameter parameter,
        final MethodDefinition method,
        final TypeReference receiverType) {

        TypeReference bound = parameter;

        while (isForeignTypeVariable(bound) && ((GenericParameter) bound).hasExtendsBound()) {
            bound = ((GenericParameter) bound).getExtendsBound();
        }

        if (bound.isGenericParameter()) {
            final GenericParameter variable = (GenericParameter) bound;

            // The receiver may substitute another type for a variable which is also in scope here.
            final TypeReference argument = typeArgumentOf(variable, method.getDeclaringType(), receiverType);

            if (argument != null) {
                return argument.isGenericParameter() ? argument : eraseBound(argument);
            }

            if (isClassTypeVariableInScope(variable)) {
                return variable;
            }
        }

        return eraseBound(MetadataHelper.getUpperBound(parameter));
    }

    /**
     * Returns the type, nameable here, which the receiver substitutes for a type variable of the class
     * declaring the invoked method, or {@code null}.
     */
    private TypeReference typeArgumentOf(
        final GenericParameter variable,
        final TypeDefinition declaringType,
        final TypeReference receiverType) {

        final TypeReference asDeclaringType = receiverType != null ? MetadataHelper.asSuper(declaringType, receiverType)
                                                                   : null;

        if (!(asDeclaringType instanceof IGenericInstance)) {
            return null;
        }

        final List<TypeReference> arguments = ((IGenericInstance) asDeclaringType).getTypeArguments();
        final List<GenericParameter> variables = declaringType.getGenericParameters();

        for (int i = 0; i < variables.size() && i < arguments.size(); i++) {
            TypeReference argument = arguments.get(i);

            // Only the lower bound of a wildcard is known to be accepted by its capture.
            if (argument.isWildcardType() && argument.hasSuperBound()) {
                argument = argument.getSuperBound();
            }

            if (variables.get(i).getSimpleName().equals(variable.getSimpleName()) &&
                !argument.isWildcardType() &&
                (!argument.isGenericParameter() || isTypeVariableInScope((GenericParameter) argument))) {

                return argument;
            }
        }

        return null;
    }

    /**
     * Finds a superclass of the argument which can be named here instead of an inaccessible bound: it
     * must satisfy the bound and still be rejected by the other overloads.
     */
    private TypeReference accessibleSubstitute(
        final List<TypeReference> bounds,
        final TypeReference argumentType,
        final List<TypeReference> competing) {

        TypeDefinition type = argumentType.resolve();

        while (type != null) {
            final TypeDefinition candidate = type;

            if (isAccessibleType(candidate) &&
                all(bounds, bound -> MetadataHelper.isAssignableFrom(bound, candidate)) &&
                !any(competing, other -> MetadataHelper.isAssignableFrom(other, candidate))) {

                return candidate;
            }

            final TypeReference baseType = candidate.getBaseType();

            type = baseType != null ? baseType.resolve() : null;
        }

        return null;
    }

    private TypeReference narrowerIntersection(
        final ICompoundType bound,
        final TypeReference argument,
        final List<TypeReference> competing) {

        final TypeReference base = bound.getBaseType();

        if (base == null || !all(bound.getInterfaces(), this::isAccessibleType)) {
            return null;
        }

        for (TypeDefinition type = argument.resolve(); type != null; ) {
            final TypeDefinition candidate = type;

            if (isAccessibleType(candidate) &&
                MetadataHelper.isAssignableFrom(base, candidate) &&
                !any(competing, other -> MetadataHelper.isAssignableFrom(other, candidate))) {

                return new CompoundTypeReference(candidate, bound.getInterfaces(), bound.getResolver());
            }

            final TypeReference parent = candidate.getBaseType();
            type = parent != null ? parent.resolve() : null;
        }

        return null;
    }

    private boolean isTypeVariableInScope(final GenericParameter variable) {
        final GenericParameter inScope = _context.getCurrentMethod().findTypeVariable(variable.getSimpleName());

        return isClassTypeVariableInScope(variable) ||
               inScope != null &&
               inScope.getOwner() instanceof IMethodSignature &&
               variable.getOwner() instanceof IMethodSignature;
    }

    private boolean isClassTypeVariableInScope(final GenericParameter variable) {
        final MethodDefinition currentMethod = _context.getCurrentMethod();
        final GenericParameter inScope = currentMethod.findTypeVariable(variable.getSimpleName());

        return !currentMethod.isStatic() &&
               inScope != null &&
               inScope.getOwner() instanceof TypeReference &&
               variable.getOwner() instanceof TypeReference &&
               ((TypeReference) inScope.getOwner()).isEquivalentTo((TypeReference) variable.getOwner());
    }

    /** Tells whether the compiler may select a method from the type being decompiled. */
    private boolean isAccessible(final MethodReference method) {
        final MethodDefinition definition = method.resolve();

        return definition == null || isAccessible(definition, definition.getDeclaringType());
    }

    /** Tells whether a type, along with the types enclosing it, can be named in the type being decompiled. */
    private boolean isAccessibleType(final TypeReference type) {
        for (TypeDefinition definition = type.resolve(); definition != null; ) {
            final TypeReference declaringType = definition.getDeclaringType();

            if (!isAccessible(definition, declaringType != null ? declaringType : definition)) {
                return false;
            }

            definition = declaringType != null ? declaringType.resolve() : null;
        }

        return true;
    }

    private boolean isAccessible(final IMemberDefinition member, final TypeReference declaringType) {
        if (member.isPublic()) {
            return true;
        }

        final TypeReference currentType = _context.getCurrentType();

        if (member.isPrivate()) {
            return outermostType(declaringType).isEquivalentTo(outermostType(currentType));
        }

        if (outermostType(declaringType).getPackageName().equals(outermostType(currentType).getPackageName())) {
            return true;
        }

        if (member.isProtected()) {
            for (TypeReference type = currentType; type != null; type = type.getDeclaringType()) {
                if (MetadataHelper.isSubType(type, declaringType)) {
                    return true;
                }
            }
        }

        return false;
    }

    private static TypeReference outermostType(final TypeReference type) {
        TypeReference outermost = type;

        while (outermost.getDeclaringType() != null) {
            outermost = outermost.getDeclaringType();
        }

        return outermost;
    }

    /**
     * Erases a bound, which may mention type variables which cannot be named at the call site.  All the
     * types of an intersection are kept, as the argument must satisfy each of them.
     */
    private static TypeReference eraseBound(final TypeReference bound) {
        if (!(bound instanceof ICompoundType)) {
            return MetadataHelper.erase(bound);
        }

        final ICompoundType intersection = (ICompoundType) bound;
        final List<TypeReference> interfaces = new ArrayList<>();

        for (final TypeReference type : intersection.getInterfaces()) {
            interfaces.add(MetadataHelper.erase(type));
        }

        final TypeReference baseType = intersection.getBaseType();

        return new CompoundTypeReference(
            baseType != null ? MetadataHelper.erase(baseType) : null,
            interfaces,
            intersection.getResolver()
        );
    }

    @SuppressWarnings("SameParameterValue")
    /**
     * Tells whether a type variable is passed to a parameter which the method declares as a type variable of
     * a parameterized receiver: a descriptor names {@code Object} for a parameter {@code I}, and the variable
     * which the receiver was given for it is no less right than the cast to {@code Object}, which would not
     * take its place.  The same goes for a type variable which the method declares for itself, whatever its
     * receiver, and for an array of such a variable.  A parameter which is declared as {@code Object} keeps its
     * cast, as it may select an overload.
     */
    private boolean isTypeVariableForErasedParameter(
        final MethodReference method,
        final int position,
        final TypeReference argumentType,
        final ResolveResult receiver,
        final Map<Integer, TypeReference> argumentTypes) {

        final MethodDefinition definition = method.resolve();

        if (definition == null) {
            return false;
        }

        TypeReference declared = definition.getParameters().get(position).getParameterType();
        TypeReference argument = argumentType;

        // An array of the variable, as in T[], is passed as the variable is.
        while (argument.isArray() && declared.isArray()) {
            argument = argument.getElementType();
            declared = declared.getElementType();
        }

        if (!argument.isGenericParameter()) {
            return false;
        }

        // The variable of a generic method is inferred whoever the receiver is, and the descriptor of a call
        // to the method being decompiled names its bound, which a cast of the argument would write.  The
        // variable has to be one which the method being decompiled can name: that of another call is not.
        return declared.isGenericParameter() &&
               (receiver != null && receiver.getType() instanceof IGenericInstance ||
                ((GenericParameter) declared).getOwner() instanceof IMethodSignature && !isForeignTypeVariable(argument)) &&
               !hasCompetingOverload(method, argumentTypes);
    }

    /** Tells whether another method of the same name and arity takes the arguments, so that the cast may select. */
    private static boolean hasCompetingOverload(final MethodReference method, final Map<Integer, TypeReference> argumentTypes) {
        for (final MethodReference candidate : overloads(method)) {
            if (!StringUtilities.equals(candidate.getErasedSignature(), method.getErasedSignature()) &&
                takesArguments(candidate, argumentTypes)) {

                return true;
            }
        }

        return false;
    }

    private static boolean takesArguments(final MethodReference candidate, final Map<Integer, TypeReference> argumentTypes) {
        final MethodDefinition definition = candidate.resolve();

        for (final Map.Entry<Integer, TypeReference> argument : argumentTypes.entrySet()) {
            final TypeReference parameter = upperBoundOf(candidate.getParameters().get(argument.getKey()).getParameterType());

            // What inference makes of the type variables of the overload is not weighed, but a concrete type
            // argument which clashes still rules it out.
            final TypeReference target = definition == null || mentionsVariableOf(definition, parameter)
                                         ? MetadataHelper.erase(parameter)
                                         : parameter;

            if (!MetadataHelper.isAssignableFrom(target, argument.getValue())) {
                return false;
            }
        }

        return true;
    }

    private static boolean mentionsVariableOf(final MethodDefinition method, final TypeReference type) {
        return any(method.getGenericParameters(), variable -> mentions(type, variable.getSimpleName()));
    }

    /** What a type variable of an overload may be inferred as: its bound, or {@code Object}. */
    private static TypeReference upperBoundOf(final TypeReference type) {
        if (!type.isGenericParameter()) {
            return type;
        }

        return type.hasExtendsBound() ? type.getExtendsBound() : BuiltinTypes.Object;
    }

    private boolean isCastRequired(final TypeReference targetType, final TypeReference sourceType, final boolean exactMatch) {
        if (targetType == null || sourceType == null) {
            return false;
        }

        if (targetType.isPrimitive()) {
            return sourceType.getSimpleType() != targetType.getSimpleType();
        }

        if (exactMatch) {
            return !MetadataHelper.isSameType(targetType, sourceType, true);
        }

        return !MetadataHelper.isAssignableFrom(targetType, sourceType);
    }

    private static Expression inlineAssembly(final com.strobel.decompiler.ast.Expression byteCode, final List<Expression> arguments) {
        return new InlinedBytecodeExpression(byteCode.getOffset(), byteCode.getCode(), byteCode.getOperand()).invoke(arguments);
    }

    private static final class MethodVariables {
        final MethodDefinition method;
        final VariableInfo<MethodDefinition> methodVariables;
        final Map<DynamicCallSite, Lambda> lambdas;
        final @SuppressWarnings("MismatchedQueryAndUpdateOfCollection") Map<Lambda, VariableInfo<Lambda>> lambdaVariables;

        private MethodVariables(final MethodDefinition method) {
            this.method = VerifyArgument.notNull(method, "method");
            this.methodVariables = new VariableInfo<>(method, method.getParameters());
            this.lambdas = new LinkedHashMap<>();

            this.lambdaVariables = new DefaultMap<>(
                (Function<Lambda, VariableInfo<Lambda>>) lambda -> new VariableInfo<>(lambda, lambda.getMethod().getParameters())
            );
        }
    }

    private static final class VariableInfo<T> {
        final T owner;
        final List<ParameterDefinition> parameters;
        final Set<Variable> methodParameters = new LinkedHashSet<>();
        final Set<Variable> localVariables = new LinkedHashSet<>();
        final Set<ParameterDefinition> unmatchedParameters;

        NameVariables nv;

        public VariableInfo(final T owner, final List<ParameterDefinition> parameters) {
            this.owner = VerifyArgument.notNull(owner, "owner");
            this.parameters = VerifyArgument.notNull(parameters, "parameters");
            this.unmatchedParameters = new LinkedHashSet<>(parameters);
        }
    }

    private void populateVariables(final MethodVariables mv, final Block body) {
        final VariableInfo<?> vi = mv.methodVariables;

        populateVariables0(vi, body);

        for (final Lambda lambda : body.getSelfAndChildrenRecursive(Lambda.class)) {
            if (mv.lambdas.put(lambda.getCallSite(), lambda) == null) {
                populateVariables0(mv.lambdaVariables.get(lambda), lambda.getBody());
            }
        }

        final List<String> contextReservedNames = _context.getReservedVariableNames();
        final List<String> oldReservedVariables = new ArrayList<>(contextReservedNames);
        final Set<String> reservedNames = new HashSet<>(oldReservedVariables);

        nameVariables(body, vi, reservedNames);

        for (final Lambda lambda : mv.lambdas.values()) {
            nameVariables(lambda.getBody(), mv.lambdaVariables.get(lambda), reservedNames);
        }

        contextReservedNames.clear();
        contextReservedNames.addAll(oldReservedVariables);
    }

    private <T> void populateVariables0(final VariableInfo<T> vi, final Block body) {
        final List<Node> nodes = body.getSelfAndChildrenRecursive(Predicates.negate(Predicates.<Node>instanceOf(Lambda.class)), true);

        for (final Node n : nodes) {
            if (n instanceof com.strobel.decompiler.ast.Expression) {
                final com.strobel.decompiler.ast.Expression e = (com.strobel.decompiler.ast.Expression) n;
                final Object operand = e.getOperand();

                if (operand instanceof Variable) {
                    final Variable variable = (Variable) operand;

                    if (variable.isParameter()) {
                        vi.methodParameters.add(variable);
                        vi.unmatchedParameters.remove(variable.getOriginalParameter());
                    }
                    else {
                        vi.localVariables.add(variable);
                    }
                }

            }
            else if (n instanceof CatchBlock) {
                final CatchBlock catchBlock = (CatchBlock) n;
                final Variable exceptionVariable = catchBlock.getExceptionVariable();

                if (exceptionVariable != null) {
                    vi.localVariables.add(exceptionVariable);
                }
            }
        }

        final List<Variable> orderedParameters = new ArrayList<>();

        for (final ParameterDefinition p : vi.unmatchedParameters) {
            final Variable v = new Variable();
            v.setName(p.getName());
            v.setOriginalParameter(p);
            v.setType(p.getParameterType());
            orderedParameters.add(v);
        }

        orderedParameters.addAll(vi.methodParameters);

        Collections.sort(
            orderedParameters,
            new Comparator<Variable>() {
                @Override
                @SuppressWarnings("ConstantConditions")
                public int compare(@NotNull final Variable p1, @NotNull final Variable p2) {
                    return Integer.compare(p1.getOriginalParameter().getSlot(), p2.getOriginalParameter().getSlot());
                }
            }
        );

        vi.methodParameters.clear();
        vi.methodParameters.addAll(orderedParameters);
    }

    private void nameVariables(final Block body, final VariableInfo<?> vi, final Set<String> reservedNames) {
        final List<String> contextReservedNames = _context.getReservedVariableNames();

        contextReservedNames.clear();
        contextReservedNames.addAll(reservedNames);

        vi.nv = NameVariables.assignNamesToVariables(_context, vi.methodParameters, vi.localVariables, body);

        for (final Variable variable : vi.localVariables) {
            final String n = variable.getName();

            if (n != null) {
                reservedNames.add(n);
            }
        }
        for (final Variable variable : vi.methodParameters) {
            final String n = variable.getName();

            if (n != null) {
                reservedNames.add(n);
            }
        }
    }
}
