package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.*;
import com.strobel.core.StringUtilities;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.semantics.ResolveResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
 * Jumps to enclosing loops make the variables be declared further out; they are then only assigned here.
 * Anything which does not have exactly this shape is left unchanged.
 */
final class GuardedTypeSwitchRewriter {
    private static final class Section {
        SwitchSection node;
        Integer index;
        /** The statement which gives the binding its value, and the one which declares it. */
        Statement binding;
        VariableDeclarationStatement declaration;
        IfElseStatement guard;
        List<Statement> restartTail;
        AssignmentExpression selectorRefresh;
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
    private EcjRecordSwitchTail _recordTail;
    private boolean _hasNull;
    /** Set when the restart index is declared apart from the statement which sets it to zero. */
    private Statement _restartAssignment;
    /** Set when the selector can be declared where it is assigned, rather than further out. */
    private VariableDeclarationStatement _selectorDeclaration;
    private Statement _selectorAssignment;
    private final Set<String> _selectorCopies = new HashSet<>();
    private final Map<String, VariableDeclarationStatement> _guardCopies = new LinkedHashMap<>();

    GuardedTypeSwitchRewriter(final DecompilerContext context, final WhileStatement loop) {
        _context = context;
        _loop = loop;
    }

    void rewrite() {
        if (matchLoop()) {
            final VariableDeclarationStatement restart = restartDeclaration();
            findSelectorCopies();
            if (restart != null && matchSections() && selectorCopiesAreStable() && restartIsOnlyUsedByGuards(restart) &&
                hoistedBindingsAreLocal() && matchSelector()) {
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

        if (_labels == null || !(_labels.restart() instanceof IdentifierExpression) ||
            _context.getUserData(Keys.AST_BUILDER) == null) {
            return false;
        }
        _recordTail = EcjRecordSwitchTail.match(_context, _outer, _switch, _labels);
        if (_recordTail != null) {
            _outer = _recordTail.outer;
        }
        return true;
    }

    private String restartName() {
        return ((IdentifierExpression) _labels.restart()).getIdentifier();
    }

    private VariableDeclarationStatement restartDeclaration() {
        for (AstNode node = _outer.getPreviousSibling(); node != null; node = node.getPreviousSibling()) {
            if (node instanceof VariableDeclarationStatement && declares((VariableDeclarationStatement) node, restartName())) {
                final VariableDeclarationStatement declaration = (VariableDeclarationStatement) node;
                return isZero(declaration.getVariables().firstOrNullObject().getInitializer()) ? declaration : null;
            }
            final AssignmentExpression assignment = assignmentTo(node, restartName());
            if (assignment != null) {
                _restartAssignment = (Statement) node;
                return isZero(assignment.getRight()) ? hoistedDeclaration(node, restartName()) : null;
            }
        }
        return null;
    }

    private static boolean isZero(final Expression value) {
        return isIndex(value, 0);
    }

    private static boolean isIndex(final Expression value, final int index) {
        if (!(value instanceof PrimitiveExpression)) {
            return false;
        }
        final Object literal = ((PrimitiveExpression) value).getValue();
        return Integer.valueOf(index).equals(literal) || index == 0 && Boolean.FALSE.equals(literal) ||
               index == 1 && Boolean.TRUE.equals(literal);
    }

    private static boolean declares(final VariableDeclarationStatement declaration, final String name) {
        return declaration.getVariables().size() == 1 && name.equals(declaration.getVariables().firstOrNullObject().getName());
    }

    /** Returns the plain assignment which the statement consists of, if it is one. */
    private static AssignmentExpression assignmentIn(final AstNode statement) {
        if (!(statement instanceof ExpressionStatement) ||
            !(((ExpressionStatement) statement).getExpression() instanceof AssignmentExpression)) {
            return null;
        }
        final AssignmentExpression assignment = (AssignmentExpression) ((ExpressionStatement) statement).getExpression();
        return assignment.getOperator() == AssignmentOperatorType.ASSIGN ? assignment : null;
    }

    private static AssignmentExpression assignmentTo(final AstNode statement, final String name) {
        final AssignmentExpression assignment = assignmentIn(statement);
        return assignment != null && isNamed(assignment.getLeft(), name) ? assignment : null;
    }

    private static boolean isNamed(final AstNode node, final String name) {
        return node instanceof IdentifierExpression && name.equals(((IdentifierExpression) node).getIdentifier());
    }

    /** Finds the declaration without a value, ahead of the statement or of a statement which contains it. */
    private static VariableDeclarationStatement hoistedDeclaration(final AstNode use, final String name) {
        for (AstNode node = use; node != null; node = node.getParent()) {
            for (AstNode previous = node.getPreviousSibling(); previous != null; previous = previous.getPreviousSibling()) {
                if (previous instanceof VariableDeclarationStatement && declares((VariableDeclarationStatement) previous, name)) {
                    final VariableDeclarationStatement declaration = (VariableDeclarationStatement) previous;
                    return declaration.getVariables().firstOrNullObject().getInitializer().isNull() ? declaration : null;
                }
            }
        }
        return null;
    }

    private String selectorName() {
        return ((IdentifierExpression) _labels.call().getArguments().firstOrNullObject()).getIdentifier();
    }

    private boolean isSelectorCopy(final Expression expression) {
        return isCopy(_selectorCopies, expression);
    }

    /** ECJ puts the selector on the stack again when restarting the bootstrap. The stack temporary
     * and the local supplying it are aliases if they were initialized from the same local. */
    private void findSelectorCopies() {
        final String selector = selectorName();
        _selectorCopies.add(selector);
        for (AstNode node = _outer.getPreviousSibling(); node != null; node = node.getPreviousSibling()) {
            if (!(node instanceof VariableDeclarationStatement) && assignmentIn(node) == null) {
                return;
            }
            final Set<String> copies = new HashSet<>();
            final Expression value = copySource(node, copies);
            if (!copies.contains(selector)) {
                continue;
            }
            if (isLocalIdentifier(value)) {
                copies.add(((IdentifierExpression) value).getIdentifier());
                if (copiesUnchanged(copies, node) && refreshesSelector(copies)) {
                    _selectorCopies.addAll(copies);
                }
            }
            return;
        }
    }

    /** Reads an initialization such as {@code temp = source} or {@code local = (temp = source)}. */
    private static Expression copySource(final AstNode node, final Set<String> copies) {
        Expression value = assignmentIn(node);
        if (node instanceof VariableDeclarationStatement) {
            final VariableDeclarationStatement declaration = (VariableDeclarationStatement) node;
            if (declaration.getVariables().size() != 1) {
                return Expression.NULL;
            }
            final VariableInitializer variable = declaration.getVariables().firstOrNullObject();
            copies.add(variable.getName());
            value = variable.getInitializer();
        }
        while (value instanceof AssignmentExpression) {
            final AssignmentExpression assignment = (AssignmentExpression) value;
            if (assignment.getOperator() != AssignmentOperatorType.ASSIGN || !isLocalIdentifier(assignment.getLeft())) {
                return Expression.NULL;
            }
            copies.add(((IdentifierExpression) assignment.getLeft()).getIdentifier());
            value = assignment.getRight();
        }
        return value;
    }

    private boolean refreshesSelector(final Set<String> copies) {
        for (final AstNode node : _switch.getDescendantsAndSelf()) {
            if (node instanceof ExpressionStatement) {
                final AssignmentExpression assignment = assignmentTo(node, selectorName());
                if (assignment != null && isCopy(copies, assignment.getRight())) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean copiesUnchanged(final Set<String> copies, final AstNode initialization) {
        for (AstNode node = initialization.getNextSibling(); node != _outer; node = node.getNextSibling()) {
            for (final AstNode part : node.getDescendantsAndSelf()) {
                if (writesCopy(copies, part)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean isCopy(final Set<String> copies, final Expression expression) {
        return isLocalIdentifier(expression) && copies.contains(((IdentifierExpression) expression).getIdentifier());
    }

    private static boolean isLocalIdentifier(final Expression expression) {
        return expression instanceof IdentifierExpression && !(expression.getUserData(Keys.MEMBER_REFERENCE) instanceof FieldReference);
    }

    private static boolean writesCopy(final Set<String> copies, final AstNode node) {
        if (node instanceof AssignmentExpression) {
            return isCopy(copies, ((AssignmentExpression) node).getLeft());
        }
        if (!(node instanceof UnaryOperatorExpression)) {
            return false;
        }
        final UnaryOperatorExpression unary = (UnaryOperatorExpression) node;
        switch (unary.getOperator()) {
            case INCREMENT:
            case DECREMENT:
            case POST_INCREMENT:
            case POST_DECREMENT:
                return isCopy(copies, unary.getExpression());
            default:
                return false;
        }
    }

    private boolean selectorCopiesAreStable() {
        if (_selectorCopies.size() == 1) {
            return true;
        }
        for (final AstNode node : _switch.getDescendantsAndSelf()) {
            if (writesCopy(_selectorCopies, node) && _sections.stream().noneMatch(section -> section.selectorRefresh == node)) {
                return false;
            }
        }
        return true;
    }

    /** A selector copy used in a guard must be effectively final, even inside an enclosing loop. */
    private void collectGuardCopies() {
        final Set<String> names = TypeSwitchLabels.usedNames(_outer);
        for (final Section section : _sections) {
            if (section.guard != null) {
                collectGuardCopies(section.guard.getCondition(), names);
            }
        }
    }

    private void collectGuardCopies(final Expression condition, final Set<String> names) {
        for (final AstNode node : condition.getDescendantsAndSelf()) {
            collectGuardCopy(node, names);
        }
    }

    private void collectGuardCopy(final AstNode node, final Set<String> names) {
        if (!isGuardCopy(node)) {
            return;
        }
        final IdentifierExpression identifier = (IdentifierExpression) node;
        final String original = identifier.getIdentifier();
        if (_guardCopies.containsKey(original)) {
            return;
        }
        final VariableDeclarationStatement declaration = hoistedDeclaration(_outer, original);
        if (declaration == null) {
            return;
        }
        String name = "guardValue";
        for (int i = 2; !names.add(name); ++i) {
            name = "guardValue" + i;
        }
        final VariableDeclarationStatement copy = new VariableDeclarationStatement(declaration.getType().clone(), name, identifier.clone());
        copy.addModifier(Flags.Flag.FINAL);
        _guardCopies.put(original, copy);
    }

    private boolean isGuardCopy(final AstNode node) {
        return node instanceof IdentifierExpression && !isNamed(node, selectorName()) && isSelectorCopy((Expression) node);
    }

    private void declareGuardCopies() {
        for (final VariableDeclarationStatement copy : _guardCopies.values()) {
            ((BlockStatement) _outer.getParent()).getStatements().insertBefore(_outer, copy);
        }
    }

    private void replaceGuardCopies(final Expression condition) {
        for (final AstNode node : condition.getDescendantsAndSelf()) {
            if (node instanceof IdentifierExpression) {
                final IdentifierExpression identifier = (IdentifierExpression) node;
                final VariableDeclarationStatement copy = _guardCopies.get(identifier.getIdentifier());
                if (copy != null) {
                    identifier.setIdentifier(copy.getVariables().firstOrNullObject().getName());
                }
            }
        }
    }

    /**
     * A guard may only name effectively final variables, which a selector declared outside a loop is not.  Its
     * declaration moves to the assignment ahead of the switch, unless it has other uses.
     */
    private boolean matchSelector() {
        final Expression selector = _labels.call().getArguments().firstOrNullObject();

        if (!(selector instanceof IdentifierExpression)) {
            return true;
        }

        final String name = ((IdentifierExpression) selector).getIdentifier();
        final VariableDeclarationStatement declaration = hoistedDeclaration(_outer, name);

        if (declaration == null) {
            return true;
        }

        AstNode previous = _outer.getPreviousSibling();

        if (previous != null && previous == _restartAssignment) {
            previous = previous.getPreviousSibling();
        }

        final AssignmentExpression assignment = assignmentTo(previous, name);

        if (assignment != null && isOnlyUsedBySwitch(declaration, name, assignment)) {
            _selectorDeclaration = declaration;
            _selectorAssignment = (Statement) previous;
            return true;
        }

        return !isNamedByGuard(name);
    }

    private boolean isOnlyUsedBySwitch(final VariableDeclarationStatement declaration, final String name,
                                       final AssignmentExpression assignment) {
        for (final AstNode node : declaration.getParent().getDescendantsAndSelf()) {
            if (isNamed(node, name) && node != assignment.getLeft() && !_switch.isAncestorOf(node)) {
                return false;
            }
        }
        return true;
    }

    private boolean isNamedByGuard(final String name) {
        for (final Section section : _sections) {
            if (section.guard == null) {
                continue;
            }
            for (final AstNode node : section.guard.getCondition().getDescendantsAndSelf()) {
                if (isNamed(node, name)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean matchSections() {
        boolean guarded = false;

        for (final SwitchSection node : _recordTail == null ? toList(_switch.getSwitchSections()) : _recordTail.sections(_switch)) {
            if (node.getCaseLabels().size() != 1) {
                return false;
            }

            final Section section = new Section();
            section.node = node;

            if (!matchIndex(section) || !matchBody(section, unwrap(node.getStatements()))) {
                return false;
            }

            if (_recordTail != null && node == _recordTail.record && (section.binding == null || section.guard != null)) {
                return false;
            }

            guarded |= section.guard != null;
            _sections.add(section);
        }

        _sections.sort(Comparator.comparingInt(section -> section.index != null ? section.index : Integer.MAX_VALUE));
        return guarded && coversEveryLabel();
    }

    /** Accepts the default section, {@code case -1} for null, and otherwise a bootstrap index. */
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

        return section.index >= 0 && section.index < _labels.size();
    }

    // javac gives a final unconditional pattern no index of its own: it is the default target.
    private boolean coversEveryLabel() {
        int expected = 0;
        for (final Section section : _sections) {
            if (section.index == null || section.index < 0) {
                continue;
            }
            if (section.index != expected) {
                return false;
            }
            ++expected;
        }
        return expected == _labels.size() ||
               expected == _labels.size() - 1 && _fallback != null &&
               _labels.isTotal(expected, unwrap(_fallback.node.getStatements()));
    }

    private boolean matchBody(final Section section, final List<Statement> body) {
        final boolean labelled = section.index != null && section.index >= 0;
        final TypeReference type = labelled ? _labels.type(section.index) : null;

        if (labelled && type == null && _labels.constant(section.index) == null) {
            return false;
        }

        final List<Statement> work = type == null ? body : matchBindingAndGuard(section, type, body);

        if (work.isEmpty() || !leavesSwitch(work.get(work.size() - 1))) {
            return false;
        }

        for (final Statement statement : work) {
            if (!matchJumps(section, statement)) {
                return false;
            }
        }

        return true;
    }

    /** Returns the arm's statements after recovering its binding and guard. */
    private List<Statement> matchBindingAndGuard(final Section section, final TypeReference type, final List<Statement> body) {
        final int start = !body.isEmpty() && matchBinding(section, type, body.get(0)) ? 1 : 0;
        if (start >= body.size() || !(body.get(start) instanceof IfElseStatement)) {
            return body.subList(start, body.size());
        }
        final IfElseStatement guard = (IfElseStatement) body.get(start);
        if (!guard.getFalseStatement().isNull()) {
            return body.subList(start, body.size());
        }
        if (matchRestart(section, unwrap(guard.getTrueStatement()))) {
            section.guard = guard;
            return body.subList(start + 1, body.size());
        }
        // ECJ may jump out on success and carry the selector and next index back on failure.
        final List<Statement> tail = body.subList(start + 1, body.size());
        if (matchRestart(section, tail)) {
            section.guard = guard;
            section.restartTail = tail;
            return unwrap(guard.getTrueStatement());
        }
        return body.subList(start, body.size());
    }

    private boolean leavesSwitch(final Statement last) {
        return last instanceof ReturnStatement || last instanceof ThrowStatement ||
               last instanceof BreakStatement && targetsLoop((BreakStatement) last, _trailingBreak) ||
               leavesEnclosingStatement(last);
    }

    // A jump to a label further out means the same without the loop.
    private boolean leavesEnclosingStatement(final Statement last) {
        final String target;

        if (last instanceof BreakStatement) {
            target = ((BreakStatement) last).getLabel();
        }
        else if (last instanceof ContinueStatement) {
            target = ((ContinueStatement) last).getLabel();
        }
        else {
            return false;
        }

        return !StringUtilities.isNullOrEmpty(target) && !target.equals(_label);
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

    /** Accepts {@code T t = (T) value;}, or {@code t = (T) value;} where {@code t} was declared further out. */
    private boolean matchBinding(final Section section, final TypeReference expected, final Statement statement) {
        final VariableDeclarationStatement declaration = boundDeclaration(statement);

        if (declaration == null || !TypeSwitchLabels.sameClass(expected, declaration.getType().toTypeReference())) {
            return false;
        }

        Expression value = statement == declaration ? declaration.getVariables().firstOrNullObject().getInitializer()
                                                    : assignmentIn(statement).getRight();

        if (value instanceof CastExpression) {
            value = ((CastExpression) value).getExpression();
        }
        if (!isSelectorCopy(value)) {
            return false;
        }

        section.binding = statement;
        section.declaration = declaration;
        return true;
    }

    /** Returns the declaration of the variable which the statement declares, or assigns a cast to. */
    private static VariableDeclarationStatement boundDeclaration(final Statement statement) {
        if (statement instanceof VariableDeclarationStatement) {
            final VariableDeclarationStatement declaration = (VariableDeclarationStatement) statement;
            return declaration.getVariables().size() == 1 ? declaration : null;
        }

        final AssignmentExpression assignment = assignmentIn(statement);

        if (assignment == null || !(assignment.getLeft() instanceof IdentifierExpression) ||
            !(assignment.getRight() instanceof CastExpression)) {
            return null;
        }

        return hoistedDeclaration(statement, ((IdentifierExpression) assignment.getLeft()).getIdentifier());
    }

    /** A binding declared further out can move into its labels only if nothing else uses the variable. */
    private boolean hoistedBindingsAreLocal() {
        for (final Section section : _sections) {
            if (section.binding == null || section.binding == section.declaration) {
                continue;
            }
            final String name = section.declaration.getVariables().firstOrNullObject().getName();
            for (final AstNode node : section.declaration.getParent().getDescendantsAndSelf()) {
                if (isNamed(node, name) && !isInSectionBinding(node, section.declaration)) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean isInSectionBinding(final AstNode node, final VariableDeclarationStatement declaration) {
        for (final Section section : _sections) {
            if (section.declaration == declaration && section.node.isAncestorOf(node)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchRestart(final Section section, final List<Statement> body) {
        final int size = body.size();
        if (size < 2 || size > 3 || !(body.get(size - 1) instanceof ContinueStatement)) {
            return false;
        }
        final String target = ((ContinueStatement) body.get(size - 1)).getLabel();
        final AssignmentExpression restart = assignmentTo(body.get(size - 2), restartName());
        if (!StringUtilities.isNullOrEmpty(target) && !target.equals(_label) || restart == null ||
            !isIndex(restart.getRight(), section.index + 1)) {
            return false;
        }
        if (size == 3) {
            final AssignmentExpression copy = assignmentTo(body.get(0), selectorName());
            if (copy == null || !isSelectorCopy(copy.getRight())) {
                return false;
            }
            section.selectorRefresh = copy;
        }
        return true;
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
        return uses == guards + (_restartAssignment != null ? 2 : 1);
    }

    private void apply(final VariableDeclarationStatement restart) {
        final Expression selector = _labels.call().getArguments().firstOrNullObject();
        final boolean rejectsNull = RewriteTypeSwitchTransform.rejectsNull(_outer, selector);
        collectGuardCopies();
        if (_recordTail != null) {
            _recordTail.removeOldSections();
        }

        for (final Section section : _sections) {
            if (section.index != null) {
                rewriteLabel(section);
                section.node.remove();
                _switch.getSwitchSections().add(section.node);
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

        removeHoistedDeclarations(restart);
        declareSelector();
        declareGuardCopies();
        selector.remove();
        _switch.setExpression(selector);
        _switch.remove();
        restart.remove();

        (isLabelUsed() ? _loop : _outer).replaceWith(_switch);
    }

    private void removeHoistedDeclarations(final VariableDeclarationStatement restart) {
        if (_restartAssignment != null) {
            _restartAssignment.remove();
        }
        for (final Section section : _sections) {
            // Sections may share a variable, and a removed declaration has no parent.
            if (section.declaration != null && section.declaration != restart && section.declaration.getParent() != null) {
                section.declaration.remove();
            }
        }
    }

    private void declareSelector() {
        if (_selectorDeclaration == null) {
            return;
        }
        final VariableDeclarationStatement declaration = (VariableDeclarationStatement) _selectorDeclaration.clone();
        final Expression value = ((AssignmentExpression) ((ExpressionStatement) _selectorAssignment).getExpression()).getRight();
        value.remove();
        declaration.getVariables().firstOrNullObject().setInitializer(value);
        declaration.addModifier(Flags.Flag.FINAL);
        _selectorAssignment.replaceWith(declaration);
        _selectorDeclaration.remove();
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
            final ParameterDeclaration pattern;
            if (_recordTail != null && section.node == _recordTail.record) {
                pattern = new ParameterDeclaration(null, section.declaration.getType().clone());
                pattern.getRecordComponents().add(_recordTail.component);
            }
            else {
                pattern = new ParameterDeclaration(section.declaration.getVariables().firstOrNullObject().getName(),
                                                   section.declaration.getType().clone());
            }
            label.setPattern(pattern);
            section.binding.remove();
        }
        else {
            label.setPattern(_labels.unusedBinding(section.index, section.node));
        }

        if (section.guard != null) {
            final Expression condition = section.guard.getCondition();
            condition.remove();
            replaceGuardCopies(condition);
            if (section.restartTail == null) {
                label.setGuard(negate(condition));
                section.guard.remove();
            }
            else {
                label.setGuard(condition);
                final Statement success = section.guard.getTrueStatement();
                success.remove();
                section.guard.replaceWith(success);
                for (final Statement statement : section.restartTail) {
                    statement.remove();
                }
            }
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
