package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.ir.Instruction;
import com.strobel.assembler.ir.ExceptionHandler;
import com.strobel.assembler.ir.attributes.AttributeNames;
import com.strobel.assembler.ir.attributes.RecordAttribute;
import com.strobel.assembler.ir.attributes.RecordComponentInfo;
import com.strobel.assembler.ir.attributes.SourceAttribute;
import com.strobel.assembler.metadata.*;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static com.strobel.core.CollectionUtilities.toList;

/** ECJ may lay out a final record arm and the default target outside the guarded dispatch loop.
 * Match the original accessor exception range before recovering the arm: the bytecode AST may have
 * expanded the range to include the following return and the synthetic default throw. */
final class EcjRecordSwitchTail {
    final LabeledStatement outer;
    final SwitchSection oldRecord;
    final SwitchSection oldDefault;
    final SwitchSection record;
    final SwitchSection fallback;
    final ParameterDeclaration component;

    private EcjRecordSwitchTail(final LabeledStatement outer, final SwitchSection oldRecord,
                                final SwitchSection oldDefault, final SwitchSection record,
                                final SwitchSection fallback, final ParameterDeclaration component) {
        this.outer = outer;
        this.oldRecord = oldRecord;
        this.oldDefault = oldDefault;
        this.record = record;
        this.fallback = fallback;
        this.component = component;
    }

    static EcjRecordSwitchTail match(final DecompilerContext context, final Statement loop,
                                     final SwitchStatement dispatch, final TypeSwitchLabels labels) {
        if (!(loop instanceof LabeledStatement) || !(loop.getParent() instanceof BlockStatement) ||
            !(loop.getParent().getParent() instanceof LabeledStatement)) {
            return null;
        }
        final LabeledStatement inner = (LabeledStatement) loop;
        final LabeledStatement outer = (LabeledStatement) loop.getParent().getParent();
        final List<Statement> tail = toList(((BlockStatement) loop.getParent()).getStatements());
        if (tail.size() != 3 || tail.get(0) != loop || !(tail.get(1) instanceof VariableDeclarationStatement) ||
            !(tail.get(2) instanceof TryCatchStatement)) {
            return null;
        }
        if (labels.size() == 0) {
            return null;
        }
        final int index = labels.size() - 1;
        final SwitchSection record = section(dispatch, new PrimitiveExpression(index));
        final SwitchSection fallback = section(dispatch, Expression.NULL);
        if (!jumpsTo(record, inner.getLabel()) || !jumpsTo(fallback, outer.getLabel()) ||
            !onlyTailExits(dispatch, record, fallback, inner.getLabel(), outer.getLabel())) {
            return null;
        }
        final VariableDeclarationStatement binding = (VariableDeclarationStatement) tail.get(1);
        final TryCatchStatement guarded = (TryCatchStatement) tail.get(2);
        final TypeReference labelType = labels.type(index);
        final TypeDefinition type = labelType != null ? labelType.resolve() : null;
        final RecordComponentInfo component = singlePrimitiveComponent(type, binding);
        return component == null ? null : recover(context, outer, record, fallback, binding, guarded, component, labels);
    }

    private static SwitchSection section(final SwitchStatement dispatch, final Expression label) {
        for (final SwitchSection section : dispatch.getSwitchSections()) {
            if (section.getCaseLabels().size() == 1 && label.matches(section.getCaseLabels().firstOrNullObject().getExpression())) {
                return section;
            }
        }
        return null;
    }

    private static boolean jumpsTo(final SwitchSection section, final String label) {
        if (section == null) {
            return false;
        }
        List<Statement> body = toList(section.getStatements());
        if (body.size() == 1 && body.get(0) instanceof BlockStatement) {
            body = toList(((BlockStatement) body.get(0)).getStatements());
        }
        return body.size() == 1 && body.get(0) instanceof BreakStatement &&
               ((BreakStatement) body.get(0)).getValue().isNull() &&
               label.equals(((BreakStatement) body.get(0)).getLabel());
    }

    private static boolean onlyTailExits(final SwitchStatement dispatch, final SwitchSection record, final SwitchSection fallback,
                                         final String inner, final String outer) {
        for (final AstNode node : dispatch.getDescendantsAndSelf()) {
            if (node instanceof BreakStatement && !record.isAncestorOf(node) && !fallback.isAncestorOf(node)) {
                final String label = ((BreakStatement) node).getLabel();
                if (inner.equals(label) || outer.equals(label)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static RecordComponentInfo singlePrimitiveComponent(final TypeDefinition type, final VariableDeclarationStatement binding) {
        if (type == null || !type.isRecord() || binding.getVariables().size() != 1 ||
            !type.isEquivalentTo(binding.getType().toTypeReference())) {
            return null;
        }
        final RecordAttribute attribute = SourceAttribute.find(AttributeNames.Record, type.getSourceAttributes());
        if (attribute == null || attribute.getComponents().size() != 1) {
            return null;
        }
        final RecordComponentInfo component = attribute.getComponents().get(0);
        return component.getType().isPrimitive() ? component : null;
    }

    private static EcjRecordSwitchTail recover(final DecompilerContext context, final LabeledStatement outer,
                                                final SwitchSection record, final SwitchSection fallback,
                                                final VariableDeclarationStatement binding, final TryCatchStatement guarded,
                                                final RecordComponentInfo component, final TypeSwitchLabels labels) {
        final List<Statement> body = toList(guarded.getTryBlock().getStatements());
        if (body.size() < 3 || !(body.get(body.size() - 2) instanceof ReturnStatement) ||
            !(body.get(body.size() - 1) instanceof ThrowStatement) || guarded.getCatchClauses().size() != 1 ||
            !guarded.getFinallyBlock().isNull()) {
            return null;
        }
        final ThrowStatement failure = (ThrowStatement) body.get(body.size() - 1);
        final CatchClause handler = guarded.getCatchClauses().firstOrNullObject();
        final MethodBody method = context.getCurrentMethod() != null ? context.getCurrentMethod().getBody() : null;
        if (!isDefaultThrow(failure) || !IntroducePatternMatchingTransform.isMatchExceptionHandler(handler) ||
            !matchesBytecode(method, labels, failure, handler)) {
            return null;
        }

        final BlockStatement work = (BlockStatement) guarded.getTryBlock().clone();
        work.getStatements().lastOrNullObject().remove();
        final int accessorOffset = method.getExceptionHandlers().get(0).getTryBlock().getFirstInstruction().getOffset();
        final ParameterDeclaration parameter = recoverComponent(context, outer, binding, work, component, accessorOffset);
        if (parameter == null) {
            return null;
        }
        final SwitchSection restored = new SwitchSection();
        restored.getCaseLabels().add((CaseLabel) record.getCaseLabels().firstOrNullObject().clone());
        work.getStatements().insertBefore(work.getStatements().firstOrNullObject(), binding.clone());
        restored.getStatements().add(work);

        final SwitchSection defaultSection = new SwitchSection();
        defaultSection.getCaseLabels().add(new CaseLabel());
        defaultSection.getStatements().add(new BlockStatement(failure.clone()));
        return new EcjRecordSwitchTail(outer, record, fallback, restored, defaultSection, parameter);
    }

    private static boolean isDefaultThrow(final ThrowStatement statement) {
        if (!(statement.getExpression() instanceof ObjectCreationExpression)) {
            return false;
        }
        final ObjectCreationExpression creation = (ObjectCreationExpression) statement.getExpression();
        final TypeReference type = creation.getType().toTypeReference();
        final List<Expression> args = toList(creation.getArguments());
        return type != null && "java/lang/MatchException".equals(type.getInternalName()) &&
               args.size() == 2 && args.get(0) instanceof NullReferenceExpression && args.get(1) instanceof NullReferenceExpression;
    }

    private static boolean matchesBytecode(final MethodBody body, final TypeSwitchLabels labels, final ThrowStatement failure,
                                           final CatchClause handler) {
        if (body == null || body.getExceptionHandlers().size() != 1) {
            return false;
        }
        final ExceptionHandler exception = body.getExceptionHandlers().get(0);
        final Instruction call = exception.getTryBlock().getFirstInstruction();
        if (!exception.isCatch() || !"java/lang/Throwable".equals(exception.getCatchType().getInternalName()) ||
            call != exception.getTryBlock().getLastInstruction() ||
            handler.getBody().getStatements().firstOrNullObject().getOffset() != exception.getHandlerBlock().getFirstInstruction().getOffset()) {
            return false;
        }
        final Instruction bootstrap = body.getInstructions().tryGetAtOffset(labels.call().getOffset());
        final Instruction dispatch = bootstrap != null ? bootstrap.getNext() : null;
        return dispatch != null && dispatch.getOperandCount() == 1 && dispatch.getOperand(0) instanceof SwitchInfo &&
               ((SwitchInfo) dispatch.getOperand(0)).getDefaultTarget().getOffset() == failure.getOffset();
    }

    private static ParameterDeclaration recoverComponent(final DecompilerContext context, final AstNode outer,
                                                          final VariableDeclarationStatement binding, final BlockStatement work,
                                                          final RecordComponentInfo component, final int offset) {
        final Statement first = work.getStatements().firstOrNullObject();
        if (!(first instanceof VariableDeclarationStatement)) {
            return null;
        }
        final VariableDeclarationStatement declaration = (VariableDeclarationStatement) first;
        if (declaration.getVariables().size() != 1) {
            return null;
        }
        final VariableInitializer variable = declaration.getVariables().firstOrNullObject();
        final Expression initializer = variable.getInitializer();
        final InvocationExpression accessor = firstAccessor(initializer);
        final String record = binding.getVariables().firstOrNullObject().getName();
        if (!matchesAccessor(accessor, binding.getType().toTypeReference(), record, component, offset) ||
            !onlyAccessorUsesRecord(work, record, accessor)) {
            return null;
        }
        if (accessor == initializer && component.getType().isEquivalentTo(declaration.getType().toTypeReference())) {
            declaration.remove();
            return new ParameterDeclaration(variable.getName(), declaration.getType().clone());
        }
        final Set<String> names = TypeSwitchLabels.usedNames(outer);
        String name = component.getName();
        for (int i = 2; names.contains(name); i++) {
            name = component.getName() + i;
        }
        accessor.replaceWith(new IdentifierExpression(name));
        return new ParameterDeclaration(name, context.getUserData(Keys.AST_BUILDER).convertType(component.getType()));
    }

    // ECJ without debug information can inline the accessor into the first expression. Only
    // allow literals to precede it, so extracting the record binding cannot reorder effects.
    private static InvocationExpression firstAccessor(final Expression expression) {
        if (expression instanceof InvocationExpression) {
            return (InvocationExpression) expression;
        }
        if (expression instanceof BinaryOperatorExpression) {
            final BinaryOperatorExpression binary = (BinaryOperatorExpression) expression;
            if (binary.getOperator() == BinaryOperatorType.ADD && binary.getLeft() instanceof PrimitiveExpression) {
                return firstAccessor(binary.getRight());
            }
        }
        return null;
    }

    private static boolean matchesAccessor(final InvocationExpression accessor, final TypeReference type, final String name,
                                           final RecordComponentInfo component, final int offset) {
        if (accessor == null || accessor.getOffset() != offset || !(accessor.getTarget() instanceof MemberReferenceExpression)) {
            return false;
        }
        final Object member = accessor.getUserData(Keys.MEMBER_REFERENCE);
        final Expression receiver = ((MemberReferenceExpression) accessor.getTarget()).getTarget();
        return member instanceof MethodReference && receiver instanceof IdentifierExpression &&
               name.equals(((IdentifierExpression) receiver).getIdentifier()) &&
               IntroducePatternMatchingTransform.isAccessor((MethodReference) member, type, component);
    }

    private static boolean onlyAccessorUsesRecord(final BlockStatement work, final String name, final InvocationExpression accessor) {
        for (final AstNode node : work.getDescendantsAndSelf()) {
            if (node instanceof BreakStatement || node instanceof ContinueStatement) {
                return false;
            }
            if (node instanceof IdentifierExpression && name.equals(((IdentifierExpression) node).getIdentifier()) &&
                !accessor.isAncestorOf(node)) {
                return false;
            }
        }
        return true;
    }

    List<SwitchSection> sections(final SwitchStatement dispatch) {
        final List<SwitchSection> sections = new ArrayList<>();
        for (final SwitchSection section : dispatch.getSwitchSections()) {
            sections.add(section == oldRecord ? record : section == oldDefault ? fallback : section);
        }
        return sections;
    }

    void removeOldSections() {
        oldRecord.remove();
        oldDefault.remove();
    }
}
