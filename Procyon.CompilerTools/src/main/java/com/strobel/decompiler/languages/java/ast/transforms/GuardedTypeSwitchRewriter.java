package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.*;
import com.strobel.core.StringUtilities;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.semantics.ResolveResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.strobel.core.CollectionUtilities.toList;

/**
 * Turns the loop which javac generates around a guarded pattern switch back into a switch statement
 * with {@code when} clauses. A failed guard sets the restart index and runs the bootstrap again:
 * <pre>
 * int restart = 0;
 * while (true) {
 *     switch (typeSwitch(value, restart)) {
 *         case 0: {
 *             final T t = (T) value;
 *             if (!guard) { restart = 1; continue; }
 *             ...
 * </pre>
 * Anything which does not have exactly this shape is left unchanged.
 */
final class GuardedTypeSwitchRewriter {
    private static final class Section {
        SwitchSection node;
        Integer index;
        VariableDeclarationStatement binding;
        IfElseStatement guard;
        final List<BreakStatement> loopBreaks = new ArrayList<>();
    }

    private final DecompilerContext _context;
    private final WhileStatement _loop;
    private final List<Section> _sections = new ArrayList<>();

    private SwitchStatement _switch;
    private TypeSwitchLabels _labels;
    private Statement _outer;
    private String _label;
    private boolean _trailingBreak;
    private Section _fallback;
    private boolean _hasNull;
    private int _expected;

    GuardedTypeSwitchRewriter(final DecompilerContext context, final WhileStatement loop) {
        _context = context;
        _loop = loop;
    }

    void rewrite() {
        if (matchLoop()) {
            final VariableDeclarationStatement restart = restartDeclaration();
            if (restart != null && matchSections() && restartIsOnlyUsedByGuards(restart)) {
                apply(restart);
            }
        }
    }

    private boolean matchLoop() {
        final Expression condition = _loop.getCondition();
        if (!condition.isNull() &&
            (!(condition instanceof PrimitiveExpression) || !Boolean.TRUE.equals(((PrimitiveExpression) condition).getValue()))) {
            return false;
        }

        _outer = _loop;

        if (_loop.getParent() instanceof LabeledStatement) {
            _outer = (LabeledStatement) _loop.getParent();
            _label = ((LabeledStatement) _outer).getLabel();
        }

        if (!(_outer.getParent() instanceof BlockStatement)) {
            return false;
        }

        final List<Statement> body = unwrap(_loop.getEmbeddedStatement());

        if (body.isEmpty() || body.size() > 2 || !(body.get(0) instanceof SwitchStatement)) {
            return false;
        }

        if (body.size() == 2) {
            if (!(body.get(1) instanceof BreakStatement) || !targetsLoop((BreakStatement) body.get(1), true)) {
                return false;
            }
            _trailingBreak = true;
        }

        _switch = (SwitchStatement) body.get(0);
        _labels = TypeSwitchLabels.of(_context, _switch.getExpression());

        return _labels != null && _labels.restart() instanceof IdentifierExpression &&
               _context.getUserData(Keys.AST_BUILDER) != null;
    }

    private String restartName() {
        return ((IdentifierExpression) _labels.restart()).getIdentifier();
    }

    private VariableDeclarationStatement restartDeclaration() {
        for (AstNode node = _outer.getPreviousSibling(); node != null; node = node.getPreviousSibling()) {
            if (node instanceof VariableDeclarationStatement) {
                final VariableDeclarationStatement declaration = (VariableDeclarationStatement) node;
                final VariableInitializer variable = declaration.getVariables().firstOrNullObject();
                if (declaration.getVariables().size() == 1 && restartName().equals(variable.getName())) {
                    final Expression value = variable.getInitializer();
                    return value instanceof PrimitiveExpression &&
                           Integer.valueOf(0).equals(((PrimitiveExpression) value).getValue()) ? declaration : null;
                }
            }
        }
        return null;
    }

    private boolean matchSections() {
        boolean guarded = false;

        for (final SwitchSection node : _switch.getSwitchSections()) {
            if (node.getCaseLabels().size() != 1) {
                return false;
            }

            final Section section = new Section();
            section.node = node;

            if (!matchIndex(section) || !matchBody(section, unwrap(node.getStatements()))) {
                return false;
            }

            guarded |= section.guard != null;
            _sections.add(section);
        }

        return guarded && coversEveryLabel();
    }

    /** Accepts the default section, {@code case -1} for null, and otherwise the next bootstrap index. */
    private boolean matchIndex(final Section section) {
        final Expression label = section.node.getCaseLabels().firstOrNullObject().getExpression();

        if (label.isNull()) {
            final boolean first = _fallback == null;
            _fallback = section;
            return first;
        }

        if (!(label instanceof PrimitiveExpression) || !(((PrimitiveExpression) label).getValue() instanceof Integer)) {
            return false;
        }

        section.index = (Integer) ((PrimitiveExpression) label).getValue();

        if (section.index == -1 && !_hasNull) {
            _hasNull = true;
            return true;
        }

        return section.index == _expected++ && section.index < _labels.size();
    }

    // javac gives a final unconditional pattern no index of its own: it is the default target.
    private boolean coversEveryLabel() {
        return _expected == _labels.size() ||
               _expected == _labels.size() - 1 && _fallback != null &&
               _labels.isTotal(_expected, unwrap(_fallback.node.getStatements()));
    }

    private boolean matchBody(final Section section, final List<Statement> body) {
        final boolean labelled = section.index != null && section.index >= 0;
        final TypeReference type = labelled ? _labels.type(section.index) : null;

        if (labelled && type == null && _labels.constant(section.index) == null) {
            return false;
        }

        final int start = type == null ? 0 : matchBindingAndGuard(section, type, body);

        if (start >= body.size() || !leavesSwitch(body.get(body.size() - 1))) {
            return false;
        }

        for (final Statement statement : body.subList(start, body.size())) {
            if (!matchJumps(section, statement)) {
                return false;
            }
        }

        return true;
    }

    /** Returns the number of leading statements which declare the binding and test the guard. */
    private int matchBindingAndGuard(final Section section, final TypeReference type, final List<Statement> body) {
        int start = 0;

        if (!body.isEmpty() && isBinding(body.get(0), type)) {
            section.binding = (VariableDeclarationStatement) body.get(start++);
        }

        if (start < body.size() && isGuard(body.get(start), section.index + 1)) {
            section.guard = (IfElseStatement) body.get(start++);
        }

        return start;
    }

    private boolean leavesSwitch(final Statement last) {
        return last instanceof ReturnStatement || last instanceof ThrowStatement ||
               last instanceof BreakStatement && targetsLoop((BreakStatement) last, _trailingBreak);
    }

    /** Rejects jumps which would mean something else without the loop, and collects the breaks out of it. */
    private boolean matchJumps(final Section section, final Statement root) {
        for (final AstNode node : root.getDescendantsAndSelf()) {
            if (node instanceof ContinueStatement && continuesLoop((ContinueStatement) node, root)) {
                return false;
            }
            if (node instanceof BreakStatement && !matchBreak(section, (BreakStatement) node, root)) {
                return false;
            }
        }
        return true;
    }

    private boolean continuesLoop(final ContinueStatement jump, final Statement root) {
        final String target = jump.getLabel();
        return StringUtilities.isNullOrEmpty(target) ? !isNested(jump, root, false) : target.equals(_label);
    }

    private boolean matchBreak(final Section section, final BreakStatement exit, final Statement root) {
        final boolean nested = isNested(exit, root, true);

        if (StringUtilities.isNullOrEmpty(exit.getLabel())) {
            // An unlabelled break leaves only the switch, so the loop must end right after it.
            return nested || _trailingBreak;
        }

        if (!nested && exit.getLabel().equals(_label)) {
            section.loopBreaks.add(exit);
        }

        return true;
    }

    private boolean targetsLoop(final BreakStatement exit, final boolean unlabelledAllowed) {
        if (!exit.getValue().isNull()) {
            return false;
        }
        return StringUtilities.isNullOrEmpty(exit.getLabel()) ? unlabelledAllowed : exit.getLabel().equals(_label);
    }

    private static boolean isNested(final AstNode node, final Statement root, final boolean switchesCatchIt) {
        for (AstNode parent = node; parent != root.getParent(); parent = parent.getParent()) {
            if (parent != node && (AstNode.isLoop(parent) || switchesCatchIt && parent instanceof SwitchStatement)) {
                return true;
            }
        }
        return false;
    }

    private boolean isBinding(final Statement statement, final TypeReference expected) {
        if (!(statement instanceof VariableDeclarationStatement)) {
            return false;
        }
        final VariableDeclarationStatement declaration = (VariableDeclarationStatement) statement;
        final TypeReference declared = declaration.getType().toTypeReference();
        if (declaration.getVariables().size() != 1 || !TypeSwitchLabels.sameClass(expected, declared)) {
            return false;
        }
        Expression value = declaration.getVariables().firstOrNullObject().getInitializer();
        if (value instanceof CastExpression) {
            value = ((CastExpression) value).getExpression();
        }
        return _labels.call().getArguments().firstOrNullObject().matches(value);
    }

    private boolean isGuard(final Statement statement, final int next) {
        if (!(statement instanceof IfElseStatement) || !((IfElseStatement) statement).getFalseStatement().isNull()) {
            return false;
        }
        final List<Statement> body = unwrap(((IfElseStatement) statement).getTrueStatement());
        if (body.size() != 2 || !(body.get(0) instanceof ExpressionStatement) || !(body.get(1) instanceof ContinueStatement)) {
            return false;
        }
        final String target = ((ContinueStatement) body.get(1)).getLabel();
        final Expression assignment = ((ExpressionStatement) body.get(0)).getExpression();
        if (!StringUtilities.isNullOrEmpty(target) && !target.equals(_label) || !(assignment instanceof AssignmentExpression)) {
            return false;
        }
        final Expression left = ((AssignmentExpression) assignment).getLeft();
        final Expression right = ((AssignmentExpression) assignment).getRight();
        return ((AssignmentExpression) assignment).getOperator() == AssignmentOperatorType.ASSIGN &&
               left instanceof IdentifierExpression && restartName().equals(((IdentifierExpression) left).getIdentifier()) &&
               right instanceof PrimitiveExpression && Integer.valueOf(next).equals(((PrimitiveExpression) right).getValue());
    }

    private boolean restartIsOnlyUsedByGuards(final VariableDeclarationStatement restart) {
        int uses = 0;
        int guards = 0;
        for (final AstNode node : restart.getParent().getDescendantsAndSelf()) {
            if (node instanceof IdentifierExpression && restartName().equals(((IdentifierExpression) node).getIdentifier())) {
                ++uses;
            }
        }
        for (final Section section : _sections) {
            if (section.guard != null) {
                ++guards;
            }
        }
        return uses == guards + 1;
    }

    private void apply(final VariableDeclarationStatement restart) {
        final Expression selector = _labels.call().getArguments().firstOrNullObject();
        final boolean rejectsNull = RewriteTypeSwitchTransform.rejectsNull((Statement) _outer, selector);

        for (final Section section : _sections) {
            if (section.index != null) {
                rewriteLabel(section);
            }
            for (final BreakStatement exit : section.loopBreaks) {
                exit.replaceWith(new BreakStatement(exit.getOffset()));
            }
        }

        if (_fallback != null) {
            // A default label would dominate any pattern label which follows it.
            _fallback.node.remove();
            _switch.getSwitchSections().add(_fallback.node);
            if (!_hasNull && !rejectsNull) {
                RewriteTypeSwitchTransform.acceptNull(_fallback.node);
            }
        }
        else {
            final SwitchSection section = new SwitchSection();
            section.getCaseLabels().add(new CaseLabel());
            section.getStatements().add(new BreakStatement(Expression.MYSTERY_OFFSET));
            _switch.getSwitchSections().add(section);
        }

        selector.remove();
        _switch.setExpression(selector);
        _switch.remove();
        restart.remove();

        (isLabelUsed() ? _loop : _outer).replaceWith(_switch);
    }

    private void rewriteLabel(final Section section) {
        final CaseLabel label = section.node.getCaseLabels().firstOrNullObject();

        label.getExpression().remove();

        if (section.index == -1) {
            label.setExpression(new NullReferenceExpression());
            return;
        }

        final TypeReference type = _labels.type(section.index);

        if (type == null) {
            label.setExpression(_labels.constant(section.index));
            return;
        }

        if (section.binding != null) {
            label.setPattern(new ParameterDeclaration(section.binding.getVariables().firstOrNullObject().getName(),
                                                      section.binding.getType().clone()));
            section.binding.remove();
        }
        else {
            label.setPattern(_labels.unusedBinding(section.index, section.node));
        }

        if (section.guard != null) {
            final Expression condition = section.guard.getCondition();
            condition.remove();
            label.setGuard(negate(condition));
            section.guard.remove();
        }
    }

    private boolean isLabelUsed() {
        if (_label == null) {
            return false;
        }
        for (final AstNode node : _switch.getDescendantsAndSelf()) {
            if (node instanceof BreakStatement && _label.equals(((BreakStatement) node).getLabel())) {
                return true;
            }
        }
        return false;
    }

    /** The condition under which the guard holds, given the condition under which it fails. */
    private Expression negate(final Expression condition) {
        if (condition instanceof UnaryOperatorExpression &&
            ((UnaryOperatorExpression) condition).getOperator() == UnaryOperatorType.NOT) {
            final Expression operand = ((UnaryOperatorExpression) condition).getExpression();
            operand.remove();
            return operand;
        }

        if (condition instanceof BinaryOperatorExpression) {
            final BinaryOperatorExpression binary = (BinaryOperatorExpression) condition;
            final BinaryOperatorType operator = binary.getOperator();

            switch (operator) {
                case LOGICAL_AND:
                case LOGICAL_OR: {
                    final Expression left = binary.getLeft();
                    final Expression right = binary.getRight();
                    left.remove();
                    right.remove();
                    return new BinaryOperatorExpression(negate(left),
                                                        operator == BinaryOperatorType.LOGICAL_AND ? BinaryOperatorType.LOGICAL_OR
                                                                                                   : BinaryOperatorType.LOGICAL_AND,
                                                        negate(right));
                }
                case EQUALITY:
                    binary.setOperator(BinaryOperatorType.INEQUALITY);
                    return binary;
                case INEQUALITY:
                    binary.setOperator(BinaryOperatorType.EQUALITY);
                    return binary;
                case GREATER_THAN:
                    return negateOrder(binary, BinaryOperatorType.LESS_THAN_OR_EQUAL);
                case GREATER_THAN_OR_EQUAL:
                    return negateOrder(binary, BinaryOperatorType.LESS_THAN);
                case LESS_THAN:
                    return negateOrder(binary, BinaryOperatorType.GREATER_THAN_OR_EQUAL);
                case LESS_THAN_OR_EQUAL:
                    return negateOrder(binary, BinaryOperatorType.GREATER_THAN);
                default:
                    break;
            }
        }

        return new UnaryOperatorExpression(UnaryOperatorType.NOT, condition);
    }

    private Expression negateOrder(final BinaryOperatorExpression binary, final BinaryOperatorType inverse) {
        // NaN fails every ordering, so a floating-point comparison can only be negated as a whole.
        if (isIntegral(binary.getLeft()) && isIntegral(binary.getRight())) {
            binary.setOperator(inverse);
            return binary;
        }
        return new UnaryOperatorExpression(UnaryOperatorType.NOT, binary);
    }

    private boolean isIntegral(final Expression expression) {
        final ResolveResult result = new JavaResolver(_context).apply(expression);
        if (result == null || result.getType() == null) {
            return false;
        }
        switch (MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(result.getType()).getSimpleType()) {
            case Byte:
            case Character:
            case Short:
            case Integer:
            case Long:
                return true;
            default:
                return false;
        }
    }

    private static List<Statement> unwrap(final Statement statement) {
        return statement instanceof BlockStatement ? toList(((BlockStatement) statement).getStatements())
                                                   : Collections.singletonList(statement);
    }

    private static List<Statement> unwrap(final Iterable<Statement> statements) {
        final List<Statement> list = toList(statements);
        return list.size() == 1 ? unwrap(list.get(0)) : list;
    }
}
