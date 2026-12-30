package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.ir.ExceptionHandler;
import com.strobel.assembler.ir.Instruction;
import com.strobel.assembler.ir.attributes.AttributeNames;
import com.strobel.assembler.ir.attributes.RecordAttribute;
import com.strobel.assembler.ir.attributes.RecordComponentInfo;
import com.strobel.assembler.ir.attributes.SourceAttribute;
import com.strobel.assembler.metadata.CompilerTarget;
import com.strobel.assembler.metadata.Flags;
import com.strobel.assembler.metadata.MethodBody;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.MethodReference;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.LanguageFeature;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.ast.Variable;
import com.strobel.decompiler.languages.java.analysis.Correlator;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.patterns.*;

import java.util.Collections;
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
        final IfElseStatement test = recordPatternTest(node);
        if (test == null) {
            return null;
        }
        final MethodDefinition method = context.getCurrentMethod();
        final MethodBody methodBody = method != null ? method.getBody() : null;
        if (methodBody == null) {
            return null;
        }
        final InstanceOfExpression pattern = (InstanceOfExpression) test.getCondition();
        final TypeReference patternType = pattern.getType().toTypeReference();
        final TypeDefinition recordType = patternType != null ? patternType.resolve() : null;
        final RecordAttribute attribute = recordType != null && recordType.isRecord() ?
                                         SourceAttribute.find(AttributeNames.Record, recordType.getSourceAttributes()) : null;
        if (attribute == null || attribute.getComponents().isEmpty()) {
            return null;
        }
        final TryCatchStatement guarded = accessorTry(test);
        if (guarded == null) {
            return null;
        }
        final List<Statement> body = toList(guarded.getTryBlock().getStatements());
        final List<RecordComponentInfo> components = attribute.getComponents();
        final List<ParameterDeclaration> bindings = recordBindings(methodBody, pattern, recordType, components, body);
        if (bindings.isEmpty()) {
            return null;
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

    private IfElseStatement recordPatternTest(final WhileStatement node) {
        final CompilerTarget target = context.getSettings().getForcedCompilerTarget() != null ?
                                      context.getSettings().getForcedCompilerTarget() : context.getCurrentType().getCompilerTarget();
        if (target.compareTo(CompilerTarget.JDK21) < 0 ||
            !new PrimitiveExpression(Expression.MYSTERY_OFFSET, true).matches(node.getCondition()) ||
            !(node.getEmbeddedStatement() instanceof BlockStatement) || !(node.getParent() instanceof BlockStatement) ||
            node.getNextSibling(BlockStatement.STATEMENT_ROLE) != null) {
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
        return pattern.getIdentifier().isNull() && pattern.getExpression() instanceof IdentifierExpression ? test : null;
    }

    private static TryCatchStatement accessorTry(final IfElseStatement test) {
        final List<Statement> matched = toList(((BlockStatement) test.getTrueStatement()).getStatements());
        if (matched.size() != 2 || !(matched.get(0) instanceof TryCatchStatement) ||
            !(matched.get(1) instanceof ReturnStatement) || !((ReturnStatement) matched.get(1)).getExpression().isNull()) {
            return null;
        }
        final TryCatchStatement guarded = (TryCatchStatement) matched.get(0);
        if (guarded.getCatchClauses().size() != 1 || !guarded.getFinallyBlock().isNull()) {
            return null;
        }
        return isMatchExceptionHandler(guarded.getCatchClauses().firstOrNullObject()) ? guarded : null;
    }

    private static List<ParameterDeclaration> recordBindings(final MethodBody methodBody, final InstanceOfExpression pattern,
                                                              final TypeDefinition recordType, final List<RecordComponentInfo> components,
                                                              final List<Statement> body) {
        final List<ExceptionHandler> handlers = methodBody.getExceptionHandlers();
        if (body.size() < components.size() || handlers.size() != components.size() || hasBackwardBranch(methodBody)) {
            return Collections.emptyList();
        }
        final java.util.ArrayList<ParameterDeclaration> bindings = new java.util.ArrayList<>();
        for (int i = 0; i < components.size(); ++i) {
            final RecordComponentInfo component = components.get(i);
            if (!isAccessorHandler(handlers.get(i), handlers.get(0), recordType, component)) {
                return Collections.emptyList();
            }
            final ParameterDeclaration binding = recordBinding(body.get(i), pattern, recordType, component);
            if (binding == null) {
                return Collections.emptyList();
            }
            bindings.add(binding);
        }
        return bindings;
    }

    // A genuine source loop must not be rewritten. This javac shape has no backward branches.
    private static boolean hasBackwardBranch(final MethodBody methodBody) {
        for (final Instruction instruction : methodBody.getInstructions()) {
            if (instruction.getOpCode().isBranch() && instruction.getOperandCount() != 0 &&
                (!(instruction.getOperand(0) instanceof Instruction) ||
                 ((Instruction) instruction.getOperand(0)).getOffset() <= instruction.getOffset())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAccessorHandler(final ExceptionHandler original, final ExceptionHandler first,
                                             final TypeDefinition recordType, final RecordComponentInfo component) {
        final Instruction call = original.getTryBlock().getFirstInstruction();
        return original.isCatch() && "java/lang/Throwable".equals(original.getCatchType().getInternalName()) &&
               original.getHandlerBlock().equals(first.getHandlerBlock()) &&
               call == original.getTryBlock().getLastInstruction() && call.getOperandCount() != 0 &&
               call.getOperand(0) instanceof MethodReference &&
               isAccessor((MethodReference) call.getOperand(0), recordType, component);
    }

    private static ParameterDeclaration recordBinding(final Statement statement, final InstanceOfExpression pattern,
                                                       final TypeDefinition recordType, final RecordComponentInfo component) {
        if (!(statement instanceof VariableDeclarationStatement)) {
            return null;
        }
        final VariableDeclarationStatement declaration = (VariableDeclarationStatement) statement;
        if (declaration.getVariables().size() != 1 || declaration.getType().toTypeReference() == null ||
            !component.getType().isEquivalentTo(declaration.getType().toTypeReference())) {
            return null;
        }
        final VariableInitializer binding = declaration.getVariables().firstOrNullObject();
        if (!(binding.getInitializer() instanceof InvocationExpression)) {
            return null;
        }
        final InvocationExpression invocation = (InvocationExpression) binding.getInitializer();
        final Object accessor = invocation.getUserData(Keys.MEMBER_REFERENCE);
        if (!(accessor instanceof MethodReference) || !isAccessor((MethodReference) accessor, recordType, component) ||
            !(invocation.getTarget() instanceof MemberReferenceExpression) ||
            !pattern.getExpression().matches(((MemberReferenceExpression) invocation.getTarget()).getTarget())) {
            return null;
        }
        return new ParameterDeclaration(binding.getName(), declaration.getType().clone());
    }

    private static boolean isAccessor(final MethodReference method, final TypeDefinition recordType, final RecordComponentInfo component) {
        return method.getDeclaringType().isEquivalentTo(recordType) && method.getName().equals(component.getName()) &&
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
        final IfElseStatement outer = booleanPatternTest(node);
        if (outer == null) {
            return null;
        }
        final InstanceOfExpression pattern = (InstanceOfExpression) outer.getCondition();
        final IfElseStatement inner = nestedBooleanTest(outer);
        if (inner == null) {
            return null;
        }
        final List<Statement> statements = toList(((BlockStatement) node.getStatement()).getStatements());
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
        replaceBooleanMaterialization(node, whenTrue, pattern, inner.getCondition());
        return null;
    }

    private static IfElseStatement booleanPatternTest(final LabeledStatement node) {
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
        return ((InstanceOfExpression) outer.getCondition()).getIdentifier().isNull() ? null : outer;
    }

    private static IfElseStatement nestedBooleanTest(final IfElseStatement outer) {
        final List<Statement> nested = toList(((BlockStatement) outer.getTrueStatement()).getStatements());
        if (nested.size() != 1 || !(nested.get(0) instanceof IfElseStatement)) {
            return null;
        }
        final IfElseStatement inner = (IfElseStatement) nested.get(0);
        return inner.getFalseStatement().isNull() && inner.getTrueStatement() instanceof BlockStatement ? inner : null;
    }

    private static void replaceBooleanMaterialization(final LabeledStatement node, final IdentifierExpression whenTrue,
                                                      final InstanceOfExpression pattern, final Expression condition) {
        // Recreate the conditional evaluation, leaving the store in its original position unless it is safe to inline.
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
        if (hasConflictingEvaluation(first, temporary) || hasConflictingEvaluation(second, temporary)) {
            return null;
        }
        final Expression use = findInlineArgument(call, temporary);
        return use != null && !usedOutsideLabel(label, temporary, use) ? variable : null;
    }

    private static boolean hasConflictingEvaluation(final Expression condition, final IdentifierExpression temporary) {
        for (final AstNode n : condition.getDescendantsAndSelf()) {
            if (n instanceof AssignmentExpression || n instanceof UnaryOperatorExpression &&
                isMutatingUnary(((UnaryOperatorExpression) n).getOperator()) || n.matches(temporary)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isMutatingUnary(final UnaryOperatorType operator) {
        return operator == UnaryOperatorType.INCREMENT || operator == UnaryOperatorType.DECREMENT ||
               operator == UnaryOperatorType.POST_INCREMENT || operator == UnaryOperatorType.POST_DECREMENT;
    }

    private static Expression findInlineArgument(final InvocationExpression call, final IdentifierExpression temporary) {
        for (final Expression arg : call.getArguments()) {
            if (arg.matches(temporary)) {
                return arg;
            }
            if (!(arg instanceof IdentifierExpression) || arg.getUserData(Keys.VARIABLE) == null) {
                return null;
            }
        }
        return null;
    }

    private static boolean usedOutsideLabel(final LabeledStatement label, final IdentifierExpression temporary, final Expression use) {
        for (final AstNode n : label.getParent().getDescendantsAndSelf()) {
            if (n instanceof IdentifierExpression && n.matches(temporary) && n != use && !label.isAncestorOf(n)) {
                return true;
            }
        }
        return false;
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

            // The annotations of the pattern variable are on the type which it was declared with.
            if (v.getType().hasTypeAnnotations() && !io.getType().hasTypeAnnotations()) {
                io.setType(v.getType().clone());
            }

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
