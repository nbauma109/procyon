/*
 * BreakTargetRelocation.java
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

import com.strobel.core.StringUtilities;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;

import java.util.*;

import static com.strobel.core.CollectionUtilities.*;

public final class BreakTargetRelocation extends ContextTrackingVisitor<Void> {
    private Map<String, LabelInfo> _labels;

    public BreakTargetRelocation(final DecompilerContext context) {
        super(context);
    }

    private static final class LabelInfo {
        final String name;
        final List<GotoStatement> gotoStatements = new ArrayList<>();

        boolean labelIsLast;
        LabelStatement label;
        AstNode labelTarget;
        LabeledStatement newLabeledStatement;

        LabelInfo(final String name) {
            this.name = name;
        }

        LabelInfo(final LabelStatement label) {
            this.label = label;
            this.labelTarget = label.getNextSibling();
            this.name = label.getLabel();
        }
    }

    @Override
    protected Void visitMethodDeclarationOverride(final MethodDeclaration node, final Void p) {
        super.visitMethodDeclarationOverride(node, p);

        runForMethod(node);

        return null;
    }

    @Override
    public Void visitConstructorDeclaration(final ConstructorDeclaration node, final Void p) {
        super.visitConstructorDeclaration(node, p);

        runForMethod(node);

        return null;
    }

    private void runForMethod(final AstNode node) {
        final Map<String, LabelInfo> labels = new LinkedHashMap<>();

        for (final AstNode n : node.getDescendantsAndSelf()) {
            if (n instanceof LabelStatement) {
                final LabelStatement label = (LabelStatement) n;
                final LabelInfo labelInfo = labels.get(label.getLabel());

                if (labelInfo == null) {
                    labels.put(label.getLabel(), new LabelInfo(label));
                }
                else {
                    labelInfo.label = label;
                    labelInfo.labelTarget = label.getNextSibling();
                    labelInfo.labelIsLast = true;
                }
            }
            else if (n instanceof GotoStatement) {
                final GotoStatement gotoStatement = (GotoStatement) n;

                LabelInfo labelInfo = labels.get(gotoStatement.getLabel());

                if (labelInfo == null) {
                    labels.put(gotoStatement.getLabel(), labelInfo = new LabelInfo(gotoStatement.getLabel()));
                }
                else {
                    labelInfo.labelIsLast = false;
                }

                labelInfo.gotoStatements.add(gotoStatement);
            }
        }

        for (final LabelInfo labelInfo : labels.values()) {
            moveLabelOfEntryToDoWhileBeforeIt(labelInfo);
        }

        final Map<String, LabelInfo> oldLabels = _labels;
        _labels = labels;
        try {
            for (final LabelInfo labelInfo : labels.values()) {
                run(labelInfo);
            }
        }
        finally {
            _labels = oldLabels;
        }

        removeUnreachableBreaks(node);
        relocateDanglingContinues(node, labels);
    }

    /**
     * A {@code do} loop is entered at the first statement of its body, so a label which opens that body
     * is the same as a label before the loop, provided that no jump to it comes from inside the loop.
     * Placed before the loop, the label is a place where the code to jump to can be found in the enclosing
     * block, which a label in the body of a loop is not.
     */
    private static void moveLabelOfEntryToDoWhileBeforeIt(final LabelInfo labelInfo) {
        final LabelStatement label = labelInfo.label;

        if (label == null || labelInfo.gotoStatements.isEmpty() || !(label.getParent() instanceof BlockStatement)) {
            return;
        }

        final BlockStatement body = (BlockStatement) label.getParent();
        final AstNode loop = body.getParent();

        if (body.getStatements().firstOrNullObject() != label ||
            !(loop instanceof DoWhileStatement) ||
            !(loop.getParent() instanceof BlockStatement)) {

            return;
        }

        for (final GotoStatement gotoStatement : labelInfo.gotoStatements) {
            if (isAncestorOrSelf(loop, gotoStatement)) {
                return;
            }
        }

        label.remove();
        loop.getParent().insertChildBefore(loop, label, BlockStatement.STATEMENT_ROLE);
    }

    private static void relocateDanglingContinues(final AstNode method, final Map<String, LabelInfo> labels) {
        for (final AstNode node : method.getDescendantsAndSelf()) {
            if (node instanceof ContinueStatement) {
                relocateDanglingContinue((ContinueStatement) node, labels);
            }
        }
    }

    private static void relocateDanglingContinue(
        final ContinueStatement continueStatement,
        final Map<String, LabelInfo> labels) {

        final String labelName = continueStatement.getLabel();

        if (StringUtilities.isNullOrEmpty(labelName) || findEnclosingLabel(continueStatement, labelName) != null) {
            return;
        }

        final LabelInfo labelInfo = labels.get(labelName);
        if (labelInfo == null || labelInfo.label == null || labelInfo.label.getParent() == null) {
            return;
        }

        final AstNode loop = findFallThroughLoop(labelInfo.label);
        if (loop == null || !isAncestorOrSelf(loop, continueStatement)) {
            return;
        }

        continueStatement.setLabel(ensureLoopLabel(loop, labelName));

        if (labelInfo.gotoStatements.isEmpty()) {
            labelInfo.label.remove();
        }
    }

    private static AstNode findFallThroughLoop(final LabelStatement label) {
        AstNode current = label;

        while (current != null) {
            final AstNode parent = current.getParent();

            if (parent instanceof BlockStatement) {
                if (current.getNextSibling() != null) {
                    return null;
                }
                final AstNode grandParent = parent.getParent();
                if (AstNode.isLoop(grandParent)) {
                    return grandParent;
                }
                current = parent;
            }
            else if (parent instanceof IfElseStatement) {
                current = parent;
            }
            else {
                return null;
            }
        }

        return null;
    }

    private static String ensureLoopLabel(final AstNode loop, final String fallbackLabel) {
        if (loop.getParent() instanceof LabeledStatement) {
            return ((LabeledStatement) loop.getParent()).getLabel();
        }
        loop.replaceWith(input -> new LabeledStatement(fallbackLabel, (Statement) input));
        return fallbackLabel;
    }

    /**
     * Removes a {@code break} following a switch which cannot complete normally, as happens when
     * all of its sections jump beyond an enclosing statement.  Java rejects unreachable statements.
     */
    private static void removeUnreachableBreaks(final AstNode method) {
        final List<AstNode> nodes = new ArrayList<>();

        for (final AstNode node : method.getDescendantsAndSelf()) {
            nodes.add(node);
        }

        // Inner statements first, as removing a break can stop an enclosing switch from completing normally.
        for (int i = nodes.size() - 1; i >= 0; i--) {
            final AstNode node = nodes.get(i);

            if ((node instanceof SwitchStatement || node instanceof IfElseStatement || node instanceof TryCatchStatement) &&
                isAbrupt((Statement) node)) {

                AstNode next = node.getNextSibling();

                // The branches of an if statement are siblings too, but they are not one after the other.
                while (next instanceof Statement &&
                       !(next instanceof LabelStatement) &&
                       node.getRole() == next.getRole() &&
                       !containsLabelStatement(next)) {

                    final AstNode toRemove = next;
                    next = next.getNextSibling();
                    toRemove.remove();
                }
            }
        }
    }

    private static boolean containsLabelStatement(final AstNode root) {
        for (final AstNode descendant : root.getDescendantsAndSelf()) {
            if (descendant instanceof LabelStatement) {
                return true;
            }
        }
        return false;
    }

    private static boolean canCompleteNormally(final SwitchStatement statement) {
        final SwitchSection last = statement.getSwitchSections().lastOrNullObject();

        return last == null ||
               last.isNull() ||
               !hasDefaultLabel(statement) ||
               isTargetOfBreak(statement) ||
               !isAbrupt(last.getStatements().lastOrNullObject());
    }

    private static boolean hasDefaultLabel(final SwitchStatement statement) {
        for (final SwitchSection section : statement.getSwitchSections()) {
            for (final CaseLabel label : section.getCaseLabels()) {
                if (label.getExpression().isNull()) {
                    return true;
                }
            }
        }

        return false;
    }

    private static boolean isTargetOfBreak(final SwitchStatement statement) {
        final String label = statement.getParent() instanceof LabeledStatement
                             ? ((LabeledStatement) statement.getParent()).getLabel()
                             : null;

        for (final AstNode node : statement.getDescendantsAndSelf()) {
            if (!(node instanceof BreakStatement)) {
                continue;
            }

            final String target = ((BreakStatement) node).getLabel();

            if (StringUtilities.isNullOrEmpty(target) ? innermostBreakable(node) == statement
                                                      : target.equals(label)) {

                return true;
            }
        }

        return false;
    }

    private static AstNode innermostBreakable(final AstNode node) {
        AstNode current = node.getParent();

        while (current != null && !(current instanceof SwitchStatement) && !AstNode.isLoop(current)) {
            current = current.getParent();
        }

        return current;
    }

    /** Tells whether a statement certainly transfers control elsewhere. */
    private static boolean isAbrupt(final Statement statement) {
        if (statement instanceof BlockStatement) {
            return isAbrupt(((BlockStatement) statement).getStatements().lastOrNullObject());
        }

        if (statement instanceof SwitchStatement) {
            return !canCompleteNormally((SwitchStatement) statement);
        }

        if (statement instanceof IfElseStatement) {
            final IfElseStatement condition = (IfElseStatement) statement;

            // Without an else branch, the statement completes when the condition is false.
            return isAbrupt(condition.getTrueStatement()) && isAbrupt(condition.getFalseStatement());
        }

        if (statement instanceof TryCatchStatement) {
            final TryCatchStatement tryCatch = (TryCatchStatement) statement;

            if (!isAbrupt(tryCatch.getTryBlock())) {
                return false;
            }

            for (final CatchClause catchClause : tryCatch.getCatchClauses()) {
                if (!isAbrupt(catchClause.getBody())) {
                    return false;
                }
            }

            return true;
        }

        return statement instanceof ReturnStatement ||
               statement instanceof ThrowStatement ||
               statement instanceof ContinueStatement ||
               statement instanceof BreakStatement;
    }

    @SuppressWarnings("ConstantConditions")
    private void run(final LabelInfo labelInfo) {
        assert labelInfo != null;

        final LabelStatement label = labelInfo.label;

        if (label == null || labelInfo.gotoStatements.isEmpty()) {
            return;
        }

        final List<Stack<AstNode>> paths = new ArrayList<>();

        rebuildPaths(paths, labelInfo);

        final Statement gotoCommonAncestor = findLowestCommonAncestor(paths);

        rebuildPaths(paths, labelInfo);

        paths.add(buildPath(label));

        final Statement commonAncestor = findLowestCommonAncestor(paths);

        if (commonAncestor instanceof SwitchStatement && !labelInfo.gotoStatements.isEmpty()) {
            final SwitchSection parentSection = gotoCommonAncestor.getParent(SwitchSection.class);
            final SwitchSection targetSection = label.getParent(SwitchSection.class);

            if (parentSection != null &&
                targetSection != null &&
                parentSection.getParent() == commonAncestor &&
                targetSection.getParent() == commonAncestor &&
                label.getParent() instanceof BlockStatement &&
                label.getParent().getParent() == targetSection &&
                label.getParent().getParent().getParent() == commonAncestor) {

                //
                // We have a switch section that should fall through to another section.
                // Make sure the fall through target is positioned after the section with
                // the goto, then remove the goto and the target label.
                //

                final SwitchStatement parentSwitch = (SwitchStatement) commonAncestor;
                final SwitchSection nextSection = parentSection.getNextSibling(SwitchStatement.SWITCH_SECTION_ROLE);

                if (nextSection == null || nextSection != targetSection) {
                    parentSection.remove();
                    parentSwitch.getSwitchSections().insertBefore(targetSection, parentSection);
                }

                BlockStatement fallThroughBlock = gotoCommonAncestor instanceof BlockStatement ? (BlockStatement) gotoCommonAncestor
                                                                                               : gotoCommonAncestor.getParent(BlockStatement.class);

                if (fallThroughBlock != null && !parentSection.isAncestorOf(fallThroughBlock)) {
                    fallThroughBlock = null;
                }

                final BlockStatement parentBlock = (BlockStatement) label.getParent();

                if (fallThroughBlock != null) {
                    label.remove();

                    final GotoStatement firstGoto = labelInfo.gotoStatements.get(0);
                    final boolean isSingle = labelInfo.gotoStatements.size() == 1;

                    if (isSingle && fallThroughAfterIf(firstGoto, parentSection)) {
                        // The statements which followed the `if` are now the only ones skipped by falling through.
                    }
                    else if (isSingle &&
                             firstGoto.getNextSibling() == null &&
                             firstGoto.getParent() == fallThroughBlock &&
                             isAtEndOf(firstGoto, parentSection)) {

                        //
                        // If we had a single `goto`, and it was at the end of the switch section, remove the `goto`.
                        //
                        firstGoto.remove();

                        //
                        // If the `goto` removal left us with an empty section, remove the block.
                        //
                        if (fallThroughBlock.getStatements().isEmpty()) {
                            fallThroughBlock.remove();
                        }
                    }
                    else {
                        //
                        // Otherwise, move the label to the `goto` statements' parent block.  Convert the `goto`
                        // statements to `break`.
                        //
                        final LabeledStatement replacement = new LabeledStatement(Expression.MYSTERY_OFFSET, labelInfo.name);

                        // Breaking out of a block which statements follow would not fall through: label them too.
                        if (!isAtEndOf(fallThroughBlock, parentSection)) {
                            fallThroughBlock = blockOf(parentSection);
                        }

                        fallThroughBlock.replaceWith(replacement);
                        replacement.setStatement(fallThroughBlock);

                        for (final GotoStatement statement : labelInfo.gotoStatements) {
                            statement.replaceWith(new BreakStatement(statement.getOffset(), statement.getLabel()));
                        }
                    }

                    //
                    // If the removal of the label left the target block empty, remove the block.
                    //
                    if (parentBlock.getStatements().isEmpty()) {
                        parentBlock.remove();
                    }

                    return;
                }
            }
        }

        rebuildPaths(paths, labelInfo);

        paths.add(buildPath(label));

        final BlockStatement parent = findLowestCommonAncestorBlock(paths);

        if (parent == null) {
            return;
        }

        if (convertToContinue(parent, labelInfo, paths)) {
            return;
        }

        final Set<AstNode> remainingNodes = new LinkedHashSet<>();
        final LinkedList<AstNode> orderedNodes = new LinkedList<>();
        final AstNode startNode = paths.get(0).peek();

        assert startNode != null;

        for (final Stack<AstNode> path : paths) {
            if (path.isEmpty()) {
                return;
            }
            remainingNodes.add(path.peek());
        }

        AstNode current = startNode;

        while (lookAhead(current, remainingNodes)) {
            for (; current != null && !remainingNodes.isEmpty(); current = current.getNextSibling()) {
                if (current instanceof Statement) {
                    orderedNodes.addLast(current);
                }

                if (remainingNodes.remove(current)) {
                    break;
                }
            }
        }

        if (!remainingNodes.isEmpty()) {
            current = startNode.getPreviousSibling();

            while (lookBehind(current, remainingNodes)) {
                for (; current != null && !remainingNodes.isEmpty(); current = current.getPreviousSibling()) {
                    if (current instanceof Statement) {
                        orderedNodes.addFirst(current);
                    }

                    if (remainingNodes.remove(current)) {
                        break;
                    }
                }
            }
        }

        if (!remainingNodes.isEmpty()) {
            return;
        }

        final AstNode insertBefore = orderedNodes.getLast().getNextSibling();
        final AstNode insertAfter = orderedNodes.getFirst().getPreviousSibling();

        final BlockStatement newBlock = new BlockStatement();
        final AstNodeCollection<Statement> blockStatements = newBlock.getStatements();

        final AssessForLoopResult loopData = assessForLoop(commonAncestor, paths, label, labelInfo.gotoStatements);
        final boolean rewriteAsLoop = !loopData.continueStatements.isEmpty();

        if (rewriteAsLoop && orderedNodes.getFirst() != label && inlineTailForBackwardGotos(label, labelInfo, loopData)) {
            return;
        }

        for (final AstNode node : orderedNodes) {
            node.remove();
            blockStatements.add((Statement) node);
        }

        label.remove();

        final Statement insertedStatement;

        if (rewriteAsLoop) {
            final WhileStatement loop = new WhileStatement(new PrimitiveExpression( Expression.MYSTERY_OFFSET, true));

            loop.setEmbeddedStatement(newBlock);

            if (!AstNode.isUnconditionalBranch(lastOrDefault(newBlock.getStatements()))) {
                newBlock.getStatements().add(new BreakStatement(Expression.MYSTERY_OFFSET));
            }

            if (loopData.needsLabel) {
                final LabeledStatement labeledStatement = new LabeledStatement(label.getLabel(), loop);
                insertedStatement = labeledStatement;
                labelInfo.newLabeledStatement = labeledStatement;
            }
            else {
                insertedStatement = loop;
            }
        }
        else {
            if (newBlock.getStatements().hasSingleElement() && AstNode.isLoop(newBlock.getStatements().firstOrNullObject())) {
                final Statement loop = newBlock.getStatements().firstOrNullObject();

                loop.remove();

                final LabeledStatement labeledStatement = new LabeledStatement(label.getLabel(), loop);
                insertedStatement = labeledStatement;
                labelInfo.newLabeledStatement = labeledStatement;
            }
            else {
                final LabeledStatement labeledStatement = new LabeledStatement(label.getLabel(), newBlock);
                insertedStatement = labeledStatement;
                labelInfo.newLabeledStatement = labeledStatement;
            }
        }

        if (parent.getParent() instanceof LabelStatement) {
            AstNode insertionPoint = parent;

            while (insertionPoint != null && insertionPoint.getParent() instanceof LabelStatement) {
                insertionPoint = firstOrDefault(insertionPoint.getAncestors(BlockStatement.class));
            }

            if (insertionPoint == null) {
                return;
            }

            insertionPoint.addChild(insertedStatement, BlockStatement.STATEMENT_ROLE);
        }
        else if (insertBefore != null) {
            parent.insertChildBefore(insertBefore, insertedStatement, BlockStatement.STATEMENT_ROLE);
        }
        else if (insertAfter != null) {
            parent.insertChildAfter(insertAfter, insertedStatement, BlockStatement.STATEMENT_ROLE);
        }
        else {
            parent.getStatements().add(insertedStatement);
        }

        for (final GotoStatement gotoStatement : labelInfo.gotoStatements) {
            if (loopData.continueStatements.contains(gotoStatement)) {
                final ContinueStatement continueStatement = new ContinueStatement(Expression.MYSTERY_OFFSET);

                if (loopData.needsLabel) {
                    continueStatement.setLabel(gotoStatement.getLabel());
                }

                gotoStatement.replaceWith(continueStatement);
            }
            else {
                final BreakStatement breakStatement = new BreakStatement(Expression.MYSTERY_OFFSET);

                breakStatement.setLabel(gotoStatement.getLabel());

                gotoStatement.replaceWith(breakStatement);
            }
        }

        if (rewriteAsLoop) {
            relabelCapturedContinues(insertedStatement, label.getLabel(), loopData.preexistingContinueStatements);
        }
    }

    /**
     * Unlabelled {@code continue} statements which the new loop now encloses meant the loop around it.  Those of
     * loops inside the new one keep their meaning, and must be left alone.
     */
    private static void relabelCapturedContinues(final Statement inserted, final String label,
                                                 final Set<ContinueStatement> continues) {

        final AstNode existingLoop = firstOrDefault(inserted.getAncestors(), AstNode::isLoop);

        if (existingLoop == null) {
            return;
        }

        final AstNode newLoop = inserted instanceof LabeledStatement ? ((LabeledStatement) inserted).getStatement() : inserted;
        String loopLabel = null;

        for (final ContinueStatement statement : continues) {
            if (firstOrDefault(statement.getAncestors(), AstNode::isLoop) == newLoop) {
                if (loopLabel == null) {
                    // A loop which has a label keeps it, as only the label next to a loop can be continued.
                    loopLabel = ensureLoopLabel(existingLoop, label + "_Outer");
                }
                statement.setLabel(loopLabel);
            }
        }
    }

    /** Tells whether completing a statement normally completes the switch section which contains it. */
    private static boolean isAtEndOf(final AstNode statement, final SwitchSection section) {
        for (AstNode node = statement; node != null && node != section; node = node.getParent()) {
            final AstNode next = node.getNextSibling();

            if (AstNode.isLoop(node) || node instanceof SwitchStatement ||
                next instanceof Statement && next.getRole() == node.getRole()) {

                return false;
            }
        }

        return true;
    }

    /**
     * Rewrites {@code if (c) { a; goto L; } b;} at the end of a switch section which falls through to {@code L}
     * as {@code if (!c) { b; } a;}, when {@code b} cannot complete normally.
     */
    private static boolean fallThroughAfterIf(final GotoStatement jump, final SwitchSection section) {
        if (jump.getNextSibling() != null ||
            !(jump.getParent() instanceof BlockStatement) ||
            !(jump.getParent().getParent() instanceof IfElseStatement)) {

            return false;
        }

        final BlockStatement jumpBlock = (BlockStatement) jump.getParent();
        final IfElseStatement ifElse = (IfElseStatement) jumpBlock.getParent();

        if (ifElse.getTrueStatement() != jumpBlock ||
            !ifElse.getFalseStatement().isNull() ||
            !(ifElse.getParent() instanceof BlockStatement) ||
            !isAtEndOf(ifElse.getParent(), section)) {

            return false;
        }

        final BlockStatement parent = (BlockStatement) ifElse.getParent();
        final Statement last = lastOrDefault(parent.getStatements());

        if (last == ifElse || !AstNode.isUnconditionalBranch(last)) {
            return false;
        }

        final BlockStatement rest = new BlockStatement();

        for (AstNode next = ifElse.getNextSibling(); next != null; next = ifElse.getNextSibling()) {
            next.remove();
            rest.getStatements().add((Statement) next);
        }

        final Expression condition = ifElse.getCondition();

        condition.remove();
        ifElse.setCondition(new UnaryOperatorExpression(UnaryOperatorType.NOT, condition));
        jump.remove();
        jumpBlock.remove();
        ifElse.setTrueStatement(rest);

        for (final Statement statement : toList(jumpBlock.getStatements())) {
            statement.remove();
            parent.getStatements().add(statement);
        }

        return true;
    }

    private static BlockStatement blockOf(final SwitchSection section) {
        if (section.getStatements().hasSingleElement() &&
            section.getStatements().firstOrNullObject() instanceof BlockStatement) {

            return (BlockStatement) section.getStatements().firstOrNullObject();
        }

        final BlockStatement block = new BlockStatement();

        for (final Statement statement : toList(section.getStatements())) {
            statement.remove();
            block.getStatements().add(statement);
        }

        section.getStatements().add(block);
        return block;
    }

    private void rebuildPaths(final List<Stack<AstNode>> paths, final LabelInfo labelInfo) {
        paths.clear();

        for (final GotoStatement gotoStatement : labelInfo.gotoStatements) {
            paths.add(buildPath(gotoStatement));
        }
    }

    private boolean convertToContinue(final BlockStatement parent, final LabelInfo labelInfo, final List<Stack<AstNode>> paths) {
        if (!AstNode.isLoop(parent.getParent())) {
            return false;
        }

        final AstNode loop = parent.getParent();
        final AstNode nextAfterLoop = loop.getNextNode();

        AstNode n = labelInfo.label;

        while (n.getNextSibling() == null) {
            n = n.getParent();
        }

        n = n.getNextSibling();

        final boolean isContinue = n == nextAfterLoop ||
                                   (loop instanceof ForStatement &&
                                    n.getRole() == ForStatement.ITERATOR_ROLE &&
                                    n.getParent() == loop);

        if (!isContinue) {
            return false;
        }

        boolean loopNeedsLabel = false;

        for (final AstNode node : loop.getDescendantsAndSelf()) {
            if (node instanceof ContinueStatement &&
                StringUtilities.equals(((ContinueStatement) node).getLabel(), labelInfo.name)) {

                loopNeedsLabel = true;
            }
            else if (node instanceof BreakStatement &&
                     StringUtilities.equals(((BreakStatement) node).getLabel(), labelInfo.name)) {

                loopNeedsLabel = true;
            }
        }

        for (final Stack<AstNode> path : paths) {
            final AstNode start = path.firstElement();

            boolean continueNeedsLabel = false;

            if (start instanceof GotoStatement) {
                for (AstNode node = start;
                     node != null && node != loop;
                     node = node.getParent()) {

                    if (AstNode.isLoop(node)) {
                        loopNeedsLabel = continueNeedsLabel = true;
                        break;
                    }
                }

                final int offset = ((GotoStatement) start).getOffset();

                if (continueNeedsLabel) {
                    start.replaceWith(new ContinueStatement(offset, labelInfo.name));
                }
                else {
                    start.replaceWith(new ContinueStatement(offset));
                }
            }
        }

        labelInfo.label.remove();

        if (loopNeedsLabel) {
            loop.replaceWith(
                input -> new LabeledStatement(labelInfo.name, (Statement) input)
            );
        }

        return true;
    }

    private static final class AssessForLoopResult {
        final boolean needsLabel;
        final Set<GotoStatement> continueStatements;
        final Set<ContinueStatement> preexistingContinueStatements;

        private AssessForLoopResult(
            final boolean needsLabel,
            final Set<GotoStatement> continueStatements,
            final Set<ContinueStatement> preexistingContinueStatements) {

            this.needsLabel = needsLabel;
            this.continueStatements = continueStatements;
            this.preexistingContinueStatements = preexistingContinueStatements;
        }
    }

    private AssessForLoopResult assessForLoop(
        final AstNode commonAncestor,
        final List<Stack<AstNode>> paths,
        final LabelStatement label,
        final List<GotoStatement> statements) {

        final Set<GotoStatement> gotoStatements = new HashSet<>(statements);
        final Set<GotoStatement> continueStatements = new HashSet<>();
        final Set<ContinueStatement> preexistingContinueStatements = new HashSet<>();

        boolean labelSeen = false;
        boolean loopEncountered = false;

        for (final Stack<AstNode> path : paths) {
            if (firstOrDefault(path) == label) {
                continue;
            }

            loopEncountered = any(
                path,
                AstNode::isLoop
            );

            if (loopEncountered) {
                break;
            }
        }

        for (final AstNode node : commonAncestor.getDescendantsAndSelf()) {
            if (node == label) {
                labelSeen = true;
            }
            else if (labelSeen && node instanceof GotoStatement && gotoStatements.contains(node)) {
                continueStatements.add((GotoStatement) node);
            }
            else if (node instanceof ContinueStatement &&
                     StringUtilities.isNullOrEmpty(((ContinueStatement) node).getLabel())) {

                preexistingContinueStatements.add((ContinueStatement) node);
            }
        }

        return new AssessForLoopResult(loopEncountered, continueStatements, preexistingContinueStatements);
    }

    private boolean inlineTailForBackwardGotos(
        final LabelStatement label,
        final LabelInfo labelInfo,
        final AssessForLoopResult loopData) {

        if (!(label.getParent() instanceof BlockStatement)) {
            return false;
        }

        final List<Statement> tailStatements = new ArrayList<>();

        for (AstNode next = label.getNextSibling(); next != null; next = next.getNextSibling()) {
            if (next instanceof Statement) {
                tailStatements.add((Statement) next);
            }
        }

        if (tailStatements.isEmpty() || !isAbrupt(lastOrDefault(tailStatements))) {
            return false;
        }

        if (!loopData.continueStatements.stream().allMatch(jump -> jump.getParent() instanceof BlockStatement)) {
            return false;
        }

        if (!canCloneTail(tailStatements, labelInfo.name, loopData.continueStatements, _labels) ||
            leavesTryBlock(label, loopData.continueStatements)) {
            return false;
        }

        for (final GotoStatement gotoStatement : loopData.continueStatements) {
            final BlockStatement gotoParent = (BlockStatement) gotoStatement.getParent();

            for (final Statement tail : tailStatements) {
                final Statement cloned = tail.clone();
                gotoParent.insertChildBefore(gotoStatement, cloned, BlockStatement.STATEMENT_ROLE);
                registerClonedGotos(cloned, _labels);
            }

            gotoStatement.remove();
            labelInfo.gotoStatements.remove(gotoStatement);
        }

        if (labelInfo.gotoStatements.isEmpty()) {
            label.remove();
        }
        else {
            run(labelInfo);
        }

        return true;
    }

    /** Copies of the statements after a label which is in a try block are only handled alike within that block. */
    private static boolean leavesTryBlock(final LabelStatement label, final Collection<GotoStatement> jumps) {
        for (AstNode node = label.getParent(); node != null; node = node.getParent()) {
            if (node.getRole() == TryCatchStatement.TRY_BLOCK_ROLE) {
                for (final GotoStatement jump : jumps) {
                    if (!isAncestorOrSelf(node, jump)) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    private static boolean canCloneTail(
        final List<Statement> statements,
        final String sourceLabel,
        final Collection<GotoStatement> continueStatements,
        final Map<String, LabelInfo> labels) {

        for (final Statement statement : statements) {
            for (final AstNode node : statement.getDescendantsAndSelf()) {
                if (!isCloneableTailNode(node, statement, sourceLabel, continueStatements, labels)) {
                    return false;
                }
            }
        }

        return true;
    }

    private static boolean isCloneableTailNode(
        final AstNode node,
        final Statement tailStatement,
        final String sourceLabel,
        final Collection<GotoStatement> continueStatements,
        final Map<String, LabelInfo> labels) {

        if (node instanceof BreakStatement) {
            return hasEnclosingTargetLabel(node, ((BreakStatement) node).getLabel(), tailStatement, continueStatements);
        }
        if (node instanceof ContinueStatement) {
            return hasEnclosingTargetLabel(node, ((ContinueStatement) node).getLabel(), tailStatement, continueStatements);
        }
        if (node instanceof GotoStatement) {
            final String targetLabel = ((GotoStatement) node).getLabel();
            if (StringUtilities.equals(targetLabel, sourceLabel)) {
                return false;
            }
            final LabelInfo targetInfo = labels.get(targetLabel);
            return targetInfo != null && targetInfo.label != null && targetInfo.label.getParent() != null;
        }
        return true;
    }

    private static boolean hasEnclosingTargetLabel(
        final AstNode jump,
        final String targetLabel,
        final Statement tailStatement,
        final Collection<GotoStatement> continueStatements) {

        if (StringUtilities.isNullOrEmpty(targetLabel)) {
            return false;
        }

        final LabeledStatement target = findEnclosingLabel(jump, targetLabel);

        if (target == null) {
            return false;
        }

        if (isAncestorOrSelf(tailStatement, target)) {
            return true;
        }

        for (final GotoStatement gotoStatement : continueStatements) {
            if (!isAncestorOrSelf(target, gotoStatement)) {
                return false;
            }
        }

        return true;
    }

    private static LabeledStatement findEnclosingLabel(final AstNode start, final String label) {
        for (AstNode current = start.getParent(); current != null; current = current.getParent()) {
            if (current instanceof LabeledStatement &&
                StringUtilities.equals(((LabeledStatement) current).getLabel(), label)) {

                return (LabeledStatement) current;
            }
        }
        return null;
    }

    private static boolean isAncestorOrSelf(final AstNode ancestor, final AstNode node) {
        for (AstNode current = node; current != null; current = current.getParent()) {
            if (current == ancestor) {
                return true;
            }
        }
        return false;
    }

    private static void registerClonedGotos(final AstNode root, final Map<String, LabelInfo> labels) {
        for (final AstNode node : root.getDescendantsAndSelf()) {
            if (node instanceof GotoStatement) {
                final GotoStatement clonedGoto = (GotoStatement) node;
                final LabelInfo targetInfo = labels.get(clonedGoto.getLabel());
                if (targetInfo != null) {
                    targetInfo.gotoStatements.add(clonedGoto);
                }
            }
        }
    }

    private static boolean lookAhead(final AstNode start, final Set<AstNode> targets) {
        for (AstNode current = start;
             current != null && !targets.isEmpty();
             current = current.getNextSibling()) {

            if (targets.contains(current)) {
                return true;
            }
        }
        return false;
    }

    private static boolean lookBehind(final AstNode start, final Set<AstNode> targets) {
        for (AstNode current = start;
             current != null && !targets.isEmpty();
             current = current.getPreviousSibling()) {

            if (targets.contains(current)) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("DuplicatedCode")
    private BlockStatement findLowestCommonAncestorBlock(final List<Stack<AstNode>> paths) {
        if (paths.isEmpty()) {
            return null;
        }

        AstNode current = null;
        BlockStatement match = null;

        final Stack<AstNode> sinceLastMatch = new Stack<>();

    outer:
        while (true) {
            for (final Stack<AstNode> path : paths) {
                if (path.isEmpty()) {
                    break outer;
                }

                if (current == null) {
                    current = path.peek();
                }
                else if (path.peek() != current) {
                    break outer;
                }
            }

            for (final Stack<AstNode> path : paths) {
                path.pop();
            }

            if (current instanceof BlockStatement) {
                sinceLastMatch.clear();
                match = (BlockStatement) current;
            }
            else {
                sinceLastMatch.push(current);
            }

            current = null;
        }

        while (!sinceLastMatch.isEmpty()) {
            for (int i = 0, n = paths.size(); i < n; i++) {
                paths.get(i).push(sinceLastMatch.peek());
            }
            sinceLastMatch.pop();
        }

        return match;
    }

    @SuppressWarnings("DuplicatedCode")
    private Statement findLowestCommonAncestor(final List<Stack<AstNode>> paths) {
        if (paths.isEmpty()) {
            return null;
        }

        AstNode current = null;
        Statement match = null;

        final Stack<AstNode> sinceLastMatch = new Stack<>();

    outer:
        while (true) {
            for (final Stack<AstNode> path : paths) {
                if (path.isEmpty()) {
                    break outer;
                }

                if (current == null) {
                    current = path.peek();
                }
                else if (path.peek() != current) {
                    break outer;
                }
            }

            for (final Stack<AstNode> path : paths) {
                path.pop();
            }

            if (current instanceof Statement) {
                sinceLastMatch.clear();
                match = (Statement) current;
            }
            else {
                sinceLastMatch.push(current);
            }

            current = null;
        }

        while (!sinceLastMatch.isEmpty()) {
            for (int i = 0, n = paths.size(); i < n; i++) {
                paths.get(i).push(sinceLastMatch.peek());
            }
            sinceLastMatch.pop();
        }

        return match;
    }

    private Stack<AstNode> buildPath(final AstNode node) {
        assert node != null;

        final Stack<AstNode> path = new Stack<>();

        path.push(node);

        for (AstNode current = node; current != null; current = current.getParent()) {
            path.push(current);

            if (current instanceof MethodDeclaration) {
                break;
            }
        }

        return path;
    }
}
