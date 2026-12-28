package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.ir.ExceptionHandler;
import com.strobel.assembler.ir.Instruction;
import com.strobel.assembler.ir.attributes.AttributeNames;
import com.strobel.assembler.ir.attributes.RecordAttribute;
import com.strobel.assembler.ir.attributes.RecordComponentInfo;
import com.strobel.assembler.ir.attributes.SourceAttribute;
import com.strobel.assembler.metadata.CompilerTarget;
import com.strobel.assembler.metadata.Flags;
import com.strobel.assembler.metadata.MethodReference;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.LanguageFeature;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.ast.Variable;
import com.strobel.decompiler.languages.java.analysis.Correlator;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.patterns.*;

import java.util.List;

import static com.strobel.core.CollectionUtilities.*;

public class IntroducePatternMatchingTransform extends ContextTrackingVisitor<Void> {
    private static final String EXPRESSION_NAME = "expression";
    private static final String VARIABLE_DECLARATION_NAME = "variableDeclaration";
    private static final String USAGE_VIA_CAST_NAME = "usageViaCast";


    private final IfElseStatement simplePattern;

    public IntroducePatternMatchingTransform(final DecompilerContext context) {
        super(context);

        final VariableDeclarationStatement v = new VariableDeclarationStatement(
            new BackReference("type").toType(),
            Pattern.ANY_STRING,
            new CastExpression(new BackReference("type").toType(), new BackReference(EXPRESSION_NAME).toExpression())
        );

        v.setAnyModifiers(true);

        simplePattern = new IfElseStatement(
            new NamedNode("instanceOf",
                          new InstanceOfExpression(new NamedNode(EXPRESSION_NAME, new AnyNode()).toExpression(),
                                                   new NamedNode("type", new AnyNode()).toType())).toExpression(),
            new BlockStatement(
                new Choice(new NamedNode(VARIABLE_DECLARATION_NAME, v),
                           new SubtreeMatch(new CastExpression(new BackReference("type").toType(),
                                                               new BackReference(EXPRESSION_NAME).toExpression()),
                                            USAGE_VIA_CAST_NAME,
                                            true)).toStatement(),
                new Repeat(new AnyNode()).toStatement()
            ),
            new OptionalNode(new AnyNode()).toStatement()
        );
    }

    @Override
    public void run(final AstNode compilationUnit) {
        if (context.isSupported(LanguageFeature.PATTERN_MATCHING)) {
            super.run(compilationUnit);
        }
    }

    @Override
    public Void visitIfElseStatement(final IfElseStatement node, final Void data) {
        super.visitIfElseStatement(node, data);

        //noinspection IfStatementWithIdenticalBranches
        if (trySimplePatternMatch(node)) {
            return null;
        }

        // TODO: Handle more complex cases, like the `instanceof` test appearing before/after an &&, ||, etc.

        return null;
    }

    /** A javac record pattern has a shared MatchException handler protecting only the component accessor calls. */
    @Override
    public Void visitWhileStatement(final WhileStatement node, final Void data) {
        super.visitWhileStatement(node, data);
        final CompilerTarget target = context.getSettings().getForcedCompilerTarget() != null ?
                                      context.getSettings().getForcedCompilerTarget() : context.getCurrentType().getCompilerTarget();
        if (target.compareTo(CompilerTarget.JDK21) < 0 || !new PrimitiveExpression(Expression.MYSTERY_OFFSET, true).matches(node.getCondition()) ||
            !(node.getEmbeddedStatement() instanceof BlockStatement) || !(node.getParent() instanceof BlockStatement) ||
            node.getNextSibling(BlockStatement.STATEMENT_ROLE) != null || context.getCurrentMethod() == null ||
            context.getCurrentMethod().getBody() == null) {
            return null;
        }
        final List<Statement> loop = toList(((BlockStatement) node.getEmbeddedStatement()).getStatements());
        if (loop.size() != 2 || !(loop.get(0) instanceof IfElseStatement) || !(loop.get(1) instanceof ContinueStatement)) {
            return null;
        }
        final IfElseStatement test = (IfElseStatement) loop.get(0);
        if (!(test.getCondition() instanceof InstanceOfExpression) || !(test.getTrueStatement() instanceof BlockStatement) ||
            !test.getFalseStatement().isNull()) {
            return null;
        }
        final InstanceOfExpression pattern = (InstanceOfExpression) test.getCondition();
        if (!pattern.getIdentifier().isNull() || !(pattern.getExpression() instanceof IdentifierExpression)) {
            return null;
        }
        final TypeReference patternType = pattern.getType().toTypeReference();
        final TypeDefinition record = patternType != null ? patternType.resolve() : null;
        final RecordAttribute attribute = record != null && record.isRecord() ?
                                         SourceAttribute.find(AttributeNames.Record, record.getSourceAttributes()) : null;
        if (attribute == null || attribute.getComponents().isEmpty()) {
            return null;
        }
        final List<Statement> matched = toList(((BlockStatement) test.getTrueStatement()).getStatements());
        if (matched.size() != 2 || !(matched.get(0) instanceof TryCatchStatement) ||
            !(matched.get(1) instanceof ReturnStatement) || !((ReturnStatement) matched.get(1)).getExpression().isNull()) {
            return null;
        }
        final TryCatchStatement guarded = (TryCatchStatement) matched.get(0);
        if (guarded.getCatchClauses().size() != 1 || !guarded.getFinallyBlock().isNull()) {
            return null;
        }
        final CatchClause handler = guarded.getCatchClauses().firstOrNullObject();
        if (!isMatchExceptionHandler(handler)) {
            return null;
        }
        final List<Statement> body = toList(guarded.getTryBlock().getStatements());
        final List<RecordComponentInfo> components = attribute.getComponents();
        final List<ExceptionHandler> handlers = context.getCurrentMethod().getBody().getExceptionHandlers();
        if (body.size() < components.size() || handlers.size() != components.size()) {
            return null;
        }
        // A genuine source loop must not be rewritten. This javac shape has no backward branches.
        for (final Instruction instruction : context.getCurrentMethod().getBody().getInstructions()) {
            if (instruction.getOpCode().isBranch() && instruction.getOperandCount() != 0 &&
                (!(instruction.getOperand(0) instanceof Instruction) ||
                 ((Instruction) instruction.getOperand(0)).getOffset() <= instruction.getOffset())) {
                return null;
            }
        }
        final java.util.ArrayList<ParameterDeclaration> bindings = new java.util.ArrayList<>();
        for (int i = 0; i < components.size(); ++i) {
            final RecordComponentInfo component = components.get(i);
            final ExceptionHandler original = handlers.get(i);
            final Instruction call = original.getTryBlock().getFirstInstruction();
            if (!original.isCatch() || !"java/lang/Throwable".equals(original.getCatchType().getInternalName()) ||
                !original.getHandlerBlock().equals(handlers.get(0).getHandlerBlock()) ||
                call != original.getTryBlock().getLastInstruction() || call.getOperandCount() == 0 ||
                !(call.getOperand(0) instanceof MethodReference) ||
                !isAccessor((MethodReference) call.getOperand(0), record, component) ||
                !(body.get(i) instanceof VariableDeclarationStatement)) {
                return null;
            }
            final VariableDeclarationStatement declaration = (VariableDeclarationStatement) body.get(i);
            final VariableInitializer binding = declaration.getVariables().firstOrNullObject();
            if (declaration.getVariables().size() != 1 || !(binding.getInitializer() instanceof InvocationExpression) ||
                declaration.getType().toTypeReference() == null ||
                !component.getType().isEquivalentTo(declaration.getType().toTypeReference())) {
                return null;
            }
            final InvocationExpression invocation = (InvocationExpression) binding.getInitializer();
            final Object accessor = invocation.getUserData(Keys.MEMBER_REFERENCE);
            if (!(accessor instanceof MethodReference) || !isAccessor((MethodReference) accessor, record, component) ||
                !(invocation.getTarget() instanceof MemberReferenceExpression) ||
                !pattern.getExpression().matches(((MemberReferenceExpression) invocation.getTarget()).getTarget())) {
                return null;
            }
            bindings.add(new ParameterDeclaration(binding.getName(), declaration.getType().clone()));
        }
        for (int i = 0; i < components.size(); ++i) {
            body.get(i).remove();
        }
        pattern.getRecordComponents().addAll(bindings);
        final BlockStatement unguarded = guarded.getTryBlock();
        unguarded.remove();
        test.setTrueStatement(unguarded);
        test.remove();
        node.replaceWith(test);
        return null;
    }

    private static boolean isAccessor(final MethodReference method, final TypeDefinition record, final RecordComponentInfo component) {
        return method.getDeclaringType().isEquivalentTo(record) && method.getName().equals(component.getName()) &&
               method.getParameters().isEmpty() && method.getReturnType().isEquivalentTo(component.getType());
    }

    private static boolean isMatchExceptionHandler(final CatchClause handler) {
        final List<Statement> statements = toList(handler.getBody().getStatements());
        if (statements.size() != 1 || !(statements.get(0) instanceof ThrowStatement) ||
            !(((ThrowStatement) statements.get(0)).getExpression() instanceof ObjectCreationExpression)) {
            return false;
        }
        final ObjectCreationExpression creation = (ObjectCreationExpression) ((ThrowStatement) statements.get(0)).getExpression();
        final TypeReference type = creation.getType().toTypeReference();
        final List<Expression> args = toList(creation.getArguments());
        if (type == null || !"java/lang/MatchException".equals(type.getInternalName()) || args.size() != 2 ||
            !(args.get(0) instanceof InvocationExpression) || !(args.get(1) instanceof IdentifierExpression)) {
            return false;
        }
        final InvocationExpression message = (InvocationExpression) args.get(0);
        return message.getArguments().isEmpty() && message.getTarget() instanceof MemberReferenceExpression &&
               "toString".equals(((MemberReferenceExpression) message.getTarget()).getMemberName()) &&
               args.get(1).matches(((MemberReferenceExpression) message.getTarget()).getTarget()) &&
               handler.getVariableName().equals(((IdentifierExpression) args.get(1)).getIdentifier());
    }

    /** Recover the short-circuit expression that javac uses to materialize a boolean argument. */
    @Override
    public Void visitLabeledStatement(final LabeledStatement node, final Void data) {
        super.visitLabeledStatement(node, data);
        if (!(node.getStatement() instanceof BlockStatement) || !(node.getParent() instanceof BlockStatement)) {
            return null;
        }
        final List<Statement> statements = toList(((BlockStatement) node.getStatement()).getStatements());
        if (statements.size() != 2 || !(statements.get(0) instanceof IfElseStatement)) {
            return null;
        }
        final IfElseStatement outer = (IfElseStatement) statements.get(0);
        if (!(outer.getCondition() instanceof InstanceOfExpression) || !outer.getFalseStatement().isNull() ||
            !(outer.getTrueStatement() instanceof BlockStatement)) {
            return null;
        }
        final InstanceOfExpression pattern = (InstanceOfExpression) outer.getCondition();
        if (pattern.getIdentifier().isNull()) {
            return null;
        }
        final List<Statement> nested = toList(((BlockStatement) outer.getTrueStatement()).getStatements());
        if (nested.size() != 1 || !(nested.get(0) instanceof IfElseStatement)) {
            return null;
        }
        final IfElseStatement inner = (IfElseStatement) nested.get(0);
        if (!inner.getFalseStatement().isNull() || !(inner.getTrueStatement() instanceof BlockStatement)) {
            return null;
        }
        final List<Statement> success = toList(((BlockStatement) inner.getTrueStatement()).getStatements());
        if (success.size() != 2 || !(success.get(1) instanceof BreakStatement) ||
            !node.getLabel().equals(((BreakStatement) success.get(1)).getLabel())) {
            return null;
        }
        final IdentifierExpression whenTrue = assignedBoolean(success.get(0), true);
        final IdentifierExpression whenFalse = assignedBoolean(statements.get(1), false);
        if (whenTrue == null || whenFalse == null || !whenTrue.matches(whenFalse)) {
            return null;
        }
        // Recreate the conditional evaluation, leaving the store in its original position unless it is safe to inline.
        final Expression condition = inner.getCondition();
        final VariableInitializer temporary = inlineTemporary(node, whenTrue, pattern, condition);
        final Statement next = node.getNextSibling(BlockStatement.STATEMENT_ROLE);
        pattern.remove();
        condition.remove();
        whenTrue.remove();
        final BinaryOperatorExpression combined = new BinaryOperatorExpression(pattern, BinaryOperatorType.LOGICAL_AND, condition);
        if (temporary != null) {
            final InvocationExpression invocation = (InvocationExpression) ((ExpressionStatement) next).getExpression();
            for (final Expression arg : invocation.getArguments()) {
                if (arg.matches(whenTrue)) {
                    arg.replaceWith(combined);
                    break;
                }
            }
            temporary.getParent().remove();
            node.remove();
        }
        else {
            node.replaceWith(new ExpressionStatement(new AssignmentExpression(whenTrue, combined)));
        }
        return null;
    }

    private static VariableInitializer inlineTemporary(final LabeledStatement label, final IdentifierExpression temporary,
                                                       final Expression first, final Expression second) {
        final Statement previous = label.getPreviousSibling(BlockStatement.STATEMENT_ROLE);
        final Statement next = label.getNextSibling(BlockStatement.STATEMENT_ROLE);
        if (!(previous instanceof VariableDeclarationStatement) || !(next instanceof ExpressionStatement) ||
            !(((ExpressionStatement) next).getExpression() instanceof InvocationExpression)) {
            return null;
        }
        final VariableDeclarationStatement declaration = (VariableDeclarationStatement) previous;
        final VariableInitializer variable = declaration.getVariables().firstOrNullObject();
        final InvocationExpression call = (InvocationExpression) ((ExpressionStatement) next).getExpression();
        if (declaration.getVariables().size() != 1 || !temporary.getIdentifier().equals(variable.getName()) ||
            !new PrimitiveExpression(Expression.MYSTERY_OFFSET, false).matches(variable.getInitializer()) ||
            !(call.getTarget() instanceof MemberReferenceExpression) ||
            !(((MemberReferenceExpression) call.getTarget()).getTarget() instanceof ThisReferenceExpression)) {
            return null;
        }
        // Preceding arguments may only read locals; the moved condition must not write to them.
        for (final Expression condition : new Expression[]{first, second}) {
            for (final AstNode n : condition.getDescendantsAndSelf()) {
                if (n instanceof AssignmentExpression || n instanceof UnaryOperatorExpression &&
                    (((UnaryOperatorExpression) n).getOperator() == UnaryOperatorType.INCREMENT ||
                     ((UnaryOperatorExpression) n).getOperator() == UnaryOperatorType.DECREMENT ||
                     ((UnaryOperatorExpression) n).getOperator() == UnaryOperatorType.POST_INCREMENT ||
                     ((UnaryOperatorExpression) n).getOperator() == UnaryOperatorType.POST_DECREMENT) || n.matches(temporary)) {
                    return null;
                }
            }
        }
        Expression use = null;
        for (final Expression arg : call.getArguments()) {
            if (arg.matches(temporary)) {
                use = arg;
                break;
            }
            if (!(arg instanceof IdentifierExpression) || arg.getUserData(Keys.VARIABLE) == null) {
                return null;
            }
        }
        if (use == null) {
            return null;
        }
        for (final AstNode n : label.getParent().getDescendantsAndSelf()) {
            if (n instanceof IdentifierExpression && n.matches(temporary) && n != use && !label.isAncestorOf(n)) {
                return null;
            }
        }
        return variable;
    }

    private static IdentifierExpression assignedBoolean(final Statement statement, final boolean value) {
        if (!(statement instanceof ExpressionStatement) || !(((ExpressionStatement) statement).getExpression() instanceof AssignmentExpression)) {
            return null;
        }
        final AssignmentExpression assignment = (AssignmentExpression) ((ExpressionStatement) statement).getExpression();
        return assignment.getOperator() == AssignmentOperatorType.ASSIGN && assignment.getLeft() instanceof IdentifierExpression &&
               assignment.getRight() instanceof PrimitiveExpression && Boolean.valueOf(value).equals(((PrimitiveExpression) assignment.getRight()).getValue()) ?
               (IdentifierExpression) assignment.getLeft() : null;
    }

    private boolean trySimplePatternMatch(final IfElseStatement node) {
        final Match m = simplePattern.match(node);

        if (!m.success()) {
            return false;
        }

        final InstanceOfExpression io = first(m.<InstanceOfExpression>get("instanceOf"));

        final Identifier nameToken;

        if (m.has(VARIABLE_DECLARATION_NAME)) {
            final VariableDeclarationStatement v = first(m.<VariableDeclarationStatement>get(VARIABLE_DECLARATION_NAME));
            final VariableInitializer vi = first(v.getVariables());
            nameToken = vi.getNameToken();

            v.remove();
            nameToken.remove();
            io.setModifiers(v.getModifiers());

            final Variable variable = vi.getUserData(Keys.VARIABLE);

            if (variable != null) {
                io.putUserData(Keys.VARIABLE, variable);
            }
        }
        else if (m.has(USAGE_VIA_CAST_NAME)) {
            final NameVariables nv;
            final MethodDeclaration md = node.getParent(MethodDeclaration.class);

            if (md == null || (nv = md.getUserData(Keys.NAME_VARIABLES)) == null) {
                return false;
            }

            final AstType astType = first(m.<AstType>get("type"));
            final TypeReference type = astType.toTypeReference();
            final List<CastExpression> casts = toList(m.<CastExpression>get(USAGE_VIA_CAST_NAME));

            if (type == null) {
                return false;
            }

            nameToken = Identifier.create(nv.getNameForType(type));

            if (casts.size() > 1 && io.getExpression() instanceof IdentifierExpression) {
                //
                // Replace additional casts only if (1) the test expression is a simple identifier; and
                // (2) the target identifier is not reassigned anywhere in the block.
                //

                final String id = ((IdentifierExpression) io.getExpression()).getIdentifier();
                final Statement parentStatement = casts.get(0).getParent(Statement.class);

                if (parentStatement == null || parentStatement.getParent() == null) {
                    return false;
                }

                final BlockStatement placeholder = new BlockStatement();

                parentStatement.replaceWith(placeholder);

                final boolean correlated = Correlator.areCorrelated(new IdentifierExpression(id), node.getTrueStatement());

                placeholder.replaceWith(parentStatement);

                if (!correlated) {
                    for (int i = 1; i < casts.size(); i++) {
                        casts.get(i).replaceWith(new IdentifierExpression(casts.get(i).getOffset(), nameToken.clone()));
                    }
                }
            }

            casts.get(0).replaceWith(new IdentifierExpression(casts.get(0).getOffset(), nameToken.clone()));
            io.addModifier(Flags.Flag.FINAL);
        }
        else {
            return false;
        }

        io.setIdentifier(nameToken);

        return true;
    }
}
