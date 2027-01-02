/*
 * JavaOutputVisitor.java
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

package com.strobel.decompiler.languages.java;

import com.strobel.assembler.ir.attributes.AttributeNames;
import com.strobel.assembler.ir.attributes.LineNumberTableAttribute;
import com.strobel.assembler.ir.attributes.ModuleAttribute;
import com.strobel.assembler.ir.attributes.SourceAttribute;
import com.strobel.assembler.metadata.*;
import com.strobel.core.ArrayUtilities;
import com.strobel.core.CollectionUtilities;
import com.strobel.core.StringUtilities;
import com.strobel.core.VerifyArgument;
import com.strobel.decompiler.DecompilerHelpers;
import com.strobel.decompiler.DecompilerSettings;
import com.strobel.decompiler.ITextOutput;
import com.strobel.decompiler.languages.BytecodeLanguage;
import com.strobel.decompiler.languages.LineNumberPosition;
import com.strobel.decompiler.languages.TextLocation;
import com.strobel.decompiler.languages.java.TextOutputFormatter.LineNumberMode;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.languages.java.ast.UnionType;
import com.strobel.decompiler.languages.java.ast.WildcardType;
import com.strobel.decompiler.languages.java.utilities.TypeUtilities;
import com.strobel.decompiler.patterns.*;

import java.util.Iterator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Stack;

import static com.strobel.core.CollectionUtilities.*;
import static java.lang.String.format;

@SuppressWarnings("ConstantConditions")
public final class JavaOutputVisitor implements IAstVisitor<Void, Void> {
    private static final int MAX_SWITCH_EXPRESSION_ARM_VALUES_LENGTH = 40;

    final TextOutputFormatter formatter;
    final DecompilerSettings settings;
    final JavaFormattingOptions policy;
    final Stack<AstNode> containerStack = new Stack<>();
    final Stack<AstNode> positionStack = new Stack<>();
    final ITextOutput output;

    private TypeDefinition currentType;
    private LastWritten lastWritten;
    private boolean writingInlineStatement;

    public JavaOutputVisitor(final ITextOutput output, final DecompilerSettings settings) {
        this.output = output;
        this.settings = VerifyArgument.notNull(settings, "settings");
        this.formatter = new TextOutputFormatter(
            output, settings.getShowDebugLineNumbers() ?
                    LineNumberMode.WITH_DEBUG_LINE_NUMBERS : LineNumberMode.WITHOUT_DEBUG_LINE_NUMBERS
        );

        final JavaFormattingOptions formattingOptions = settings.getJavaFormattingOptions();

        this.policy = formattingOptions != null ? formattingOptions
                                                : JavaFormattingOptions.createDefault();
    }

    public List<LineNumberPosition> getLineNumberPositions() {
        return this.formatter.getLineNumberPositions();
    }

    // <editor-fold defaultstate="collapsed" desc="Start/End Node">

    void startNode(final AstNode node) {
        // Ensure that nodes are visited in the proper nested order.
        // Jumps to different subtrees are allowed only for the child of a placeholder node.
        assert containerStack.isEmpty() ||
               node.getParent() == containerStack.peek() ||
               containerStack.peek().getNodeType() == NodeType.PATTERN;

        if (!positionStack.isEmpty()) {
            writeSpecialsUpToNode(node);
        }
        containerStack.push(node);
        positionStack.push(node.getFirstChild());
        formatter.startNode(node);
    }

    void endNode(final AstNode node) {
        assert node == containerStack.peek();

        final AstNode position = positionStack.pop();

        assert position == null || position.getParent() == node;

        writeSpecials(position, null);
        containerStack.pop();
        formatter.endNode(node);
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Write Specials">

    private void writeSpecials(final AstNode start, final AstNode end) {
        for (AstNode current = start; current != end; current = current.getNextSibling()) {
            if (current.getRole() == Roles.COMMENT || current.getRole() == Roles.NEW_LINE) {
                current.acceptVisitor(this, null);
            }
        }
    }

    private void writeSpecialsUpToRole(final Role<?> role) {
        writeSpecialsUpToRole(role, null);
    }

    private void writeSpecialsUpToRole(final Role<?> role, final AstNode nextNode) {
        if (positionStack.isEmpty()) {
            return;
        }

        for (AstNode current = positionStack.peek();
             current != null && current != nextNode;
             current = current.getNextSibling()) {

            if (current.getRole() == role) {
                writeSpecials(positionStack.pop(), current);
                //
                // Push the next sibling because the node itself is not a special,
                // and should be considered to be already handled.
                //
                positionStack.push(current.getNextSibling());

                //
                // This is necessary for optionalComma() to work correctly.
                //
                break;
            }
        }
    }

    private void writeSpecialsUpToNode(final AstNode node) {
        if (positionStack.isEmpty()) {
            return;
        }

        for (AstNode current = positionStack.peek(); current != null; current = current.getNextSibling()) {
            if (current == node) {
                writeSpecials(positionStack.pop(), current);
                //
                // Push the next sibling because the node itself is not a special,
                // and should be considered to be already handled.
                //
                positionStack.push(current.getNextSibling());

                //
                // This is necessary for optionalComma() to work correctly.
                //
                break;
            }
        }
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Common Tokens">

    void leftParenthesis() {
        writeToken(Roles.LEFT_PARENTHESIS);
    }

    void rightParenthesis() {
        writeToken(Roles.RIGHT_PARENTHESIS);
    }

    void space() {
        formatter.space();
        lastWritten = LastWritten.Whitespace;
    }

    void space(final boolean addSpace) {
        if (addSpace) {
            space();
        }
    }

    void newLine() {
        formatter.newLine();
        lastWritten = LastWritten.Whitespace;
    }

    private void openBrace(final BraceStyle style, final boolean indentBody) {
        openBrace(style);

        if (!indentBody) {
            formatter.unindent();
        }
    }

    private void closeBrace(final BraceStyle style, final boolean indentBody) {
        if (!indentBody) {
            formatter.indent();
        }

        closeBrace(style);
    }

    void openBrace(final BraceStyle style) {
        writeSpecialsUpToRole(Roles.LEFT_BRACE);

        space(
            (style == BraceStyle.EndOfLine || style == BraceStyle.BannerStyle || style == BraceStyle.DoNotChange) &&
            lastWritten != LastWritten.Whitespace && lastWritten != LastWritten.LeftParenthesis
        );

        formatter.openBrace(style);

        lastWritten = style == BraceStyle.BannerStyle ? LastWritten.Other
                                                      : LastWritten.Whitespace;
    }

    void closeBrace(final BraceStyle style) {
        writeSpecialsUpToRole(Roles.RIGHT_BRACE);
        formatter.closeBrace(style);
        lastWritten = LastWritten.Other;
    }

    void writeIdentifier(final Identifier identifier, final String text) {
        // for now, set the start location to *here*
        identifier.setStartLocation(new TextLocation(output.getRow(), output.getColumn()));

        final boolean wroteSpace = writeIdentifier(text);

        if (wroteSpace) {
            // shift the start position over by one
            identifier.setStartLocation(new TextLocation(identifier.getStartLocation().line(), identifier.getStartLocation().column() + 1));
        }
    }

    boolean writeIdentifier(final String identifier) {
        return writeIdentifier(identifier, null);
    }

    boolean writeIdentifier(final String identifier, final Role<Identifier> identifierRole) {
        writeSpecialsUpToRole(identifierRole != null ? identifierRole : Roles.IDENTIFIER);

        boolean wroteSpace = false;

        if (isKeyword(identifier, containerStack.peek())) {
            if (lastWritten == LastWritten.KeywordOrIdentifier) {
                space();
                wroteSpace = true;
            }
            // this space is not strictly required, so we call space()
//            formatter.writeToken("$");
        }
        else if (lastWritten == LastWritten.KeywordOrIdentifier) {
            formatter.space();
            wroteSpace = true;
            // this space is strictly required, so we directly call the formatter
        }

        if (identifierRole == Roles.LABEL) {
            formatter.writeLabel(identifier);
        }
        else {
            formatter.writeIdentifier(identifier);
        }

        lastWritten = LastWritten.KeywordOrIdentifier;

        return wroteSpace;
    }

    void writeToken(final TokenRole tokenRole) {
        writeToken(tokenRole.getToken(), tokenRole);
    }

    void writeToken(final String token, final Role<?> role) {
        writeSpecialsUpToRole(role);

        if (lastWritten == LastWritten.Plus && token.charAt(0) == '+' ||
            lastWritten == LastWritten.Minus && token.charAt(0) == '-' ||
            lastWritten == LastWritten.Ampersand && token.charAt(0) == '&' ||
            lastWritten == LastWritten.QuestionMark && token.charAt(0) == '?' ||
            lastWritten == LastWritten.Division && token.charAt(0) == '*') {

            formatter.space();
        }

        if (role instanceof TokenRole) {
            final TokenRole tokenRole = (TokenRole) role;

            if (tokenRole.isKeyword()) {
                formatter.writeKeyword(token);
                lastWritten = LastWritten.KeywordOrIdentifier;
                return;
            }
            else if (tokenRole.isOperator()) {
                formatter.writeOperator(token);
                lastWritten = LastWritten.Operator;
                return;
            }
            else if (tokenRole.isDelimiter()) {
                formatter.writeDelimiter(token);
                lastWritten = "(".equals(token) ? LastWritten.LeftParenthesis : LastWritten.Delimiter;
                return;
            }
        }

        formatter.writeToken(token);

        switch (token) {
            case "+":
                lastWritten = LastWritten.Plus;
                break;
            case "-":
                lastWritten = LastWritten.Minus;
                break;
            case "&":
                lastWritten = LastWritten.Ampersand;
                break;
            case "?":
                lastWritten = LastWritten.QuestionMark;
                break;
            case "/":
                lastWritten = LastWritten.Division;
                break;
            case "(":
                lastWritten = LastWritten.LeftParenthesis;
                break;
            default:
                lastWritten = LastWritten.Other;
                break;
        }
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Commas">

    void comma(final AstNode nextNode) {
        comma(nextNode, false);
    }

    void comma(final AstNode nextNode, final boolean noSpaceAfterComma) {
        comma(nextNode, policy.SpaceBeforeBracketComma, !noSpaceAfterComma && policy.SpaceAfterBracketComma);
    }

    private void comma(final AstNode nextNode, final boolean spaceBefore, final boolean spaceAfter) {
        writeSpecialsUpToRole(Roles.COMMA, nextNode);
        space(spaceBefore);

        formatter.writeDelimiter(",");
        lastWritten = LastWritten.Other;
        space(spaceAfter);
    }

    void optionalComma() {
        // Look if there's a comma after the current node, and insert it if it exists.
        AstNode position = positionStack.peek();

        while (position != null && position.getNodeType() == NodeType.WHITESPACE) {
            position = position.getNextSibling();
        }

        if (position != null && position.getRole() == Roles.COMMA) {
            comma(null, true);
        }
    }

    void semicolon() {
        final Role<?> role = containerStack.peek().getRole();
        if (!(role == ForStatement.INITIALIZER_ROLE || role == ForStatement.ITERATOR_ROLE)) {
            writeToken(Roles.SEMICOLON);
            if (!writingInlineStatement) {
                newLine();
            }
        }
    }

    private void optionalSemicolon() {
        // Look if there's a Semicolon after the current node, and insert it if it exists.
        AstNode pos = positionStack.peek();
        while (pos != null && pos.getNodeType() == NodeType.WHITESPACE) {
            pos = pos.getNextSibling();
        }
        if (pos != null && pos.getRole() == Roles.SEMICOLON) {
            semicolon();
        }
    }

    private void writeCommaSeparatedList(final Iterable<? extends AstNode> list) {
        writeCommaSeparatedList(list, policy.SpaceBeforeBracketComma, policy.SpaceAfterBracketComma);
    }

    private void writeCommaSeparatedList(
        final Iterable<? extends AstNode> list,
        final boolean spaceBeforeComma,
        final boolean spaceAfterComma) {

        boolean isFirst = true;
        for (final AstNode node : list) {
            if (isFirst) {
                isFirst = false;
            }
            else {
                comma(node, spaceBeforeComma, spaceAfterComma);
            }
            node.acceptVisitor(this, null);
        }
    }

    private void writePipeSeparatedList(final Iterable<? extends AstNode> list) {
        boolean isFirst = true;
        for (final AstNode node : list) {
            if (isFirst) {
                isFirst = false;
            }
            else {
                space();
                writeToken(Roles.PIPE);
                space();
            }
            node.acceptVisitor(this, null);
        }
    }

    private void writeCommaSeparatedListInParenthesis(
        final Iterable<? extends AstNode> list,
        final boolean spaceWithin) {

        writeCommaSeparatedListInParenthesis(
            list,
            new ParenthesisSpacing(spaceWithin, false, policy.SpaceBeforeBracketComma, policy.SpaceAfterBracketComma)
        );
    }

    private void writeCommaSeparatedListInParenthesis(
        final Iterable<? extends AstNode> list,
        final ParenthesisSpacing spacing) {

        leftParenthesis();
        if (any(list)) {
            space(spacing.within);
            writeCommaSeparatedList(list, spacing.beforeComma, spacing.afterComma);
            space(spacing.within);
        }
        else {
            space(spacing.whenEmpty);
        }
        rightParenthesis();
    }

    private ParenthesisSpacing methodCallSpacing() {
        return new ParenthesisSpacing(
            policy.SpaceWithinMethodCallParentheses,
            policy.SpaceBetweenEmptyMethodCallParentheses,
            policy.SpaceBeforeMethodCallParameterComma,
            policy.SpaceAfterMethodCallParameterComma
        );
    }

    private ParenthesisSpacing newSpacing() {
        return new ParenthesisSpacing(
            policy.SpacesWithinNewParentheses,
            policy.SpacesBetweenEmptyNewParentheses,
            policy.SpaceBeforeNewParameterComma,
            policy.SpaceAfterNewParameterComma
        );
    }

    private ParenthesisSpacing methodDeclarationSpacing() {
        return new ParenthesisSpacing(
            policy.SpaceWithinMethodDeclarationParentheses,
            policy.SpaceBetweenEmptyMethodDeclarationParentheses,
            policy.SpaceBeforeMethodDeclarationParameterComma,
            policy.SpaceAfterMethodDeclarationParameterComma
        );
    }

    private ParenthesisSpacing constructorDeclarationSpacing() {
        return new ParenthesisSpacing(
            policy.SpaceWithinConstructorDeclarationParentheses,
            policy.SpaceBetweenEmptyConstructorDeclarationParentheses,
            policy.SpaceBeforeConstructorDeclarationParameterComma,
            policy.SpaceAfterConstructorDeclarationParameterComma
        );
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Write Constructs">

    private void writeConstructorTypeArguments(final ObjectCreationExpression node) {
        if (any(node.getTypeArguments())) {
            space();
            writeTypeArguments(node.getTypeArguments());
            space();
        }
    }

    private void writeTypeArguments(final Iterable<AstType> typeArguments) {
        if (any(typeArguments)) {
            writeToken(Roles.LEFT_CHEVRON);
            writeCommaSeparatedList(typeArguments);
            writeToken(Roles.RIGHT_CHEVRON);
        }
    }

    public void writeTypeParameters(final Iterable<TypeParameterDeclaration> typeParameters) {
        if (any(typeParameters)) {
            writeToken(Roles.LEFT_CHEVRON);
            writeCommaSeparatedList(typeParameters);
            writeToken(Roles.RIGHT_CHEVRON);
        }
    }

    private void writeModifiers(final Iterable<JavaModifierToken> modifierTokens) {
        for (final JavaModifierToken modifier : modifierTokens) {
            modifier.acceptVisitor(this, null);
        }
    }

    private void writeQualifiedIdentifier(final Iterable<Identifier> identifiers) {
        boolean first = true;

        for (final Identifier identifier : identifiers) {
            if (first) {
                first = false;
                if (lastWritten == LastWritten.KeywordOrIdentifier) {
                    formatter.space();
                }
            }
            else {
                writeSpecialsUpToRole(Roles.DOT, identifier);
                formatter.writeToken(".");
                lastWritten = LastWritten.Other;
            }

            writeSpecialsUpToNode(identifier);

            formatter.writeIdentifier(identifier.getName());
            lastWritten = LastWritten.KeywordOrIdentifier;
        }
    }

    void writeEmbeddedStatement(final Statement embeddedStatement) {
        if (embeddedStatement.isNull()) {
            newLine();
            return;
        }

        if (embeddedStatement instanceof BlockStatement) {
            visitBlockStatement((BlockStatement) embeddedStatement, null);
        }
        else if (loopBraceEnforcement(embeddedStatement.getParent()) == BraceEnforcement.AddBraces) {
            openBrace(policy.StatementBraceStyle, policy.IndentBlocks);
            embeddedStatement.acceptVisitor(this, null);
            closeBrace(policy.StatementBraceStyle, policy.IndentBlocks);
            newLine();
        }
        else if (policy.AlignEmbeddedIfStatements && embeddedStatement instanceof IfElseStatement) {
            newLine();
            embeddedStatement.acceptVisitor(this, null);
        }
        else {
            writeIndentedStatement(embeddedStatement);
        }
    }

    private void writeIndentedStatement(final AstNode statement) {
        newLine();
        formatter.indent();
        statement.acceptVisitor(this, null);
        formatter.unindent();
    }

    private BraceEnforcement loopBraceEnforcement(final AstNode loop) {
        if (loop instanceof ForStatement) {
            return policy.ForBraceEnforcement;
        }
        if (loop instanceof ForEachStatement) {
            return policy.ForEachBraceEnforcement;
        }
        return BraceEnforcement.DoNotChange;
    }

    private BraceEnforcement embeddedBraceEnforcement(final AstNode parent) {
        if (parent instanceof IfElseStatement) {
            return policy.IfElseBraceEnforcement;
        }
        if (parent instanceof WhileStatement) {
            return policy.WhileBraceEnforcement;
        }
        return loopBraceEnforcement(parent);
    }

    /**
     * Returns the only statement of a block if it neither declares anything nor can capture a following {@code else},
     * and the block holds no comment; otherwise returns {@code null}.
     */
    private static Statement soleSimpleStatement(final BlockStatement block) {
        final AstNodeCollection<Statement> statements = block.getStatements();

        if (statements.size() != 1 || any(block.getChildrenByRole(Roles.COMMENT))) {
            return null;
        }

        final Statement statement = statements.firstOrNullObject();

        return statement instanceof ExpressionStatement ||
               statement instanceof ReturnStatement ||
               statement instanceof BreakStatement ||
               statement instanceof ContinueStatement ||
               statement instanceof ThrowStatement ? statement : null;
    }

    private Statement inlineIfStatement(final BlockStatement block) {
        final AstNode parent = block.getParent();

        if (!policy.AllowIfBlockInline ||
            !(parent instanceof IfElseStatement) ||
            !((IfElseStatement) parent).getFalseStatement().isNull()) {

            return null;
        }

        final Statement statement = soleSimpleStatement(block);

        // Lambda bodies, anonymous classes and switch expressions span several lines.
        if (statement == null || containsMultiLineNode(statement)) {
            return null;
        }

        return statement;
    }

    private static boolean containsMultiLineNode(final AstNode node) {
        for (final AstNode child : node.getChildren()) {
            if (child instanceof BlockStatement ||
                child instanceof TypeDeclaration ||
                child instanceof SwitchExpression ||
                containsMultiLineNode(child)) {
                return true;
            }
        }
        return false;
    }

    private void writeInlineBlock(final Statement statement) {
        space();
        writeToken(Roles.LEFT_BRACE);
        space();

        writingInlineStatement = true;

        try {
            statement.acceptVisitor(this, null);
        }
        finally {
            writingInlineStatement = false;
        }

        space();
        writeToken(Roles.RIGHT_BRACE);
        newLine();
    }

    void writeMethodBody(final AstNodeCollection<TypeDeclaration> declaredTypes, final BlockStatement body) {
        if (body.isNull()) {
            semicolon();
            return;
        }

        startNode(body);

        final BraceStyle style;
        final BraceEnforcement braceEnforcement;
        final AstNode parent = body.getParent();

        if (parent instanceof ConstructorDeclaration) {
            style = policy.ConstructorBraceStyle;
            braceEnforcement = BraceEnforcement.AddBraces;
        }
        else if (parent instanceof MethodDeclaration) {
            style = policy.MethodBraceStyle;
            braceEnforcement = BraceEnforcement.AddBraces;
        }
//        else if (parent instanceof InstanceInitializer) {
//            style = policy.InitializerBlockBraceStyle;
//            braceEnforcement = BraceEnforcement.AddBraces;
//        }
        else {
            style = policy.StatementBraceStyle;

            if (parent instanceof IfElseStatement) {
                braceEnforcement = policy.IfElseBraceEnforcement;
            }
            else if (parent instanceof WhileStatement) {
                braceEnforcement = policy.WhileBraceEnforcement;
            }
            else {
                braceEnforcement = BraceEnforcement.AddBraces;
            }
        }

        final boolean addBraces;
        final AstNodeCollection<Statement> statements = body.getStatements();

        addBraces = braceEnforcement != BraceEnforcement.RemoveBraces;

        if (addBraces) {
            openBrace(style, policy.IndentMethodBody);
        }

        boolean needNewLine = false;

        if (declaredTypes != null && !declaredTypes.isEmpty()) {
            for (final TypeDeclaration declaredType : declaredTypes) {
                if (needNewLine) {
                    newLine();
                }

                declaredType.acceptVisitor(new JavaOutputVisitor(output, settings), null);
                needNewLine = true;
            }
        }

        if (needNewLine) {
            newLine();
        }

        for (final AstNode statement : statements) {
            statement.acceptVisitor(this, null);
        }

        if (addBraces) {
            closeBrace(style, policy.IndentMethodBody);
        }

        if (!(parent instanceof Expression)) {
            newLine();
        }

        endNode(body);
    }

    void writeAnnotations(final Iterable<Annotation> annotations, final boolean newLineAfter) {
        for (final Annotation annotation : annotations) {
            annotation.acceptVisitor(this, null);

            if (newLineAfter) {
                newLine();
            }
            else {
                space();
            }
        }
    }

    private void writeTypeAnnotations(final Iterable<Annotation> annotations) {
        for (final Annotation annotation : annotations) {
            if (lastWritten == LastWritten.KeywordOrIdentifier) {
                space();
            }

            annotation.acceptVisitor(this, null);
            space();
        }
    }

    void writePrivateImplementationType(final AstType privateImplementationType) {
        if (!privateImplementationType.isNull()) {
            privateImplementationType.acceptVisitor(this, null);
            writeToken(Roles.DOT);
        }
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Write Tokens">

    void writeKeyword(final TokenRole tokenRole) {
        writeKeyword(tokenRole.getToken(), tokenRole);
    }

    void writeKeyword(final String token) {
        writeKeyword(token, null);
    }

    void writeKeyword(final String token, final Role<?> tokenRole) {
        if (tokenRole != null) {
            writeSpecialsUpToRole(tokenRole);
        }

        if (lastWritten == LastWritten.KeywordOrIdentifier) {
            formatter.space();
        }

        formatter.writeKeyword(token);
        lastWritten = LastWritten.KeywordOrIdentifier;
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Patterns">

    void visitNodeInPattern(final INode childNode) {
        if (childNode instanceof AstNode) {
            ((AstNode) childNode).acceptVisitor(this, null);
        }
        else if (childNode instanceof IdentifierBackReference) {
            visitIdentifierExpressionBackReference((IdentifierBackReference) childNode);
        }
        else if (childNode instanceof Choice) {
            visitChoice((Choice) childNode);
        }
        else if (childNode instanceof AnyNode) {
            visitAnyNode((AnyNode) childNode);
        }
        else if (childNode instanceof BackReference) {
            visitBackReference((BackReference) childNode);
        }
        else if (childNode instanceof NamedNode) {
            visitNamedNode((NamedNode) childNode);
        }
        else if (childNode instanceof OptionalNode) {
            visitOptionalNode((OptionalNode) childNode);
        }
        else if (childNode instanceof Repeat) {
            visitRepeat((Repeat) childNode);
        }
        else if (childNode instanceof MemberReferenceTypeNode) {
            visitMemberReferenceTypeNode((MemberReferenceTypeNode) childNode);
        }
        else if (childNode instanceof TypedNode) {
            visitTypedNode((TypedNode) childNode);
        }
        else if (childNode instanceof ParameterReferenceNode) {
            visitParameterReferenceNode((ParameterReferenceNode) childNode);
        }
        else if (childNode instanceof AstTypeMatch) {
            visitAstTypeMatch((AstTypeMatch) childNode);
        }
        else {
            writePrimitiveValue(childNode);
        }
    }

    private void visitTypedNode(final TypedNode node) {
        writeKeyword("anyOf");
        leftParenthesis();
        writeIdentifier(node.getNodeType().getSimpleName());
        rightParenthesis();
    }

    private void visitParameterReferenceNode(final ParameterReferenceNode node) {
        writeKeyword("parameterAt");
        leftParenthesis();
        writePrimitiveValue(node.getParameterPosition());
        rightParenthesis();
    }

    private void visitIdentifierExpressionBackReference(final IdentifierBackReference node) {
        writeKeyword("identifierBackReference");
        leftParenthesis();
        writeIdentifier(node.getReferencedGroupName());
        rightParenthesis();
    }

    private void visitChoice(final Choice choice) {
        writeKeyword("choice");
        space();
        leftParenthesis();
        newLine();
        formatter.indent();

        final INode last = lastOrDefault(choice);

        for (final INode alternative : choice) {
            visitNodeInPattern(alternative);
            if (alternative != last) {
                writeToken(Roles.COMMA);
            }
            newLine();
        }

        formatter.unindent();
        rightParenthesis();
    }

    private void visitMemberReferenceTypeNode(final MemberReferenceTypeNode node) {
        writeKeyword("memberReference");
        writeToken(Roles.LEFT_BRACKET);
        writeIdentifier(node.getReferenceType().getSimpleName());
        writeToken(Roles.RIGHT_BRACKET);
        leftParenthesis();
        visitNodeInPattern(node.getTarget());
        rightParenthesis();
    }

    private void visitAnyNode(final AnyNode anyNode) {
        if (!StringUtilities.isNullOrEmpty(anyNode.getGroupName())) {
            writeIdentifier(anyNode.getGroupName());
            writeToken(Roles.COLON);
            writeIdentifier("*");
        }
    }

    private void visitBackReference(final BackReference backReference) {
        writeKeyword("backReference");
        leftParenthesis();
        writeIdentifier(backReference.getReferencedGroupName());
        rightParenthesis();
    }

    private void visitNamedNode(final NamedNode namedNode) {
        if (!StringUtilities.isNullOrEmpty(namedNode.getGroupName())) {
            writeIdentifier(namedNode.getGroupName());
            writeToken(Roles.COLON);
        }
        visitNodeInPattern(namedNode.getNode());
    }

    private void visitOptionalNode(final OptionalNode optionalNode) {
        writeKeyword("optional");
        leftParenthesis();
        visitNodeInPattern(optionalNode.getNode());
        rightParenthesis();
    }

    private void visitRepeat(final Repeat repeat) {
        writeKeyword("repeat");
        leftParenthesis();

        if (repeat.getMinCount() != 0 || repeat.getMaxCount() != Integer.MAX_VALUE) {
            writeIdentifier(String.valueOf(repeat.getMinCount()));
            writeToken(Roles.COMMA);
            writeIdentifier(String.valueOf(repeat.getMaxCount()));
            writeToken(Roles.COMMA);
        }

        visitNodeInPattern(repeat.getNode());
        rightParenthesis();
    }

    private void visitAstTypeMatch(final AstTypeMatch repeat) {
        final SimpleType t = new SimpleType(repeat.getType().getFullName());

        t.putUserData(Keys.TYPE_REFERENCE, repeat.getType());

        writeKeyword("astType");
        leftParenthesis();
        visitSimpleType(t, null);
        rightParenthesis();
    }

    // </editor-fold>

    @Override
    public Void visitComment(final Comment comment, final Void ignored) {
        if (lastWritten == LastWritten.Division) {
            formatter.space();
        }

        final int outdent = policy.KeepCommentsAtFirstColumn && comment.getCommentType() == CommentType.SingleLine
                            ? output.indentDepth()
                            : 0;

        for (int i = 0; i < outdent; i++) {
            formatter.unindent();
        }

        formatter.startNode(comment);
        formatter.writeComment(comment.getCommentType(), comment.getContent());
        formatter.endNode(comment);

        for (int i = 0; i < outdent; i++) {
            formatter.indent();
        }
        lastWritten = LastWritten.Whitespace;

        return null;
    }

    @Override
    public Void visitPatternPlaceholder(final AstNode node, final Pattern pattern, final Void ignored) {
        startNode(node);
        visitNodeInPattern(pattern);
        endNode(node);
        return null;
    }

    @Override
    public Void visitInvocationExpression(final InvocationExpression node, final Void ignored) {
        startNode(node);
        node.getTarget().acceptVisitor(this, null);
        space(policy.SpaceBeforeMethodCallParentheses);
        writeCommaSeparatedListInParenthesis(node.getArguments(), methodCallSpacing());
        endNode(node);
        return null;
    }

    @Override
    public Void visitTypeReference(final TypeReferenceExpression node, final Void ignored) {
        startNode(node);
        node.getType().acceptVisitor(this, null);
        endNode(node);
        return null;
    }

    @Override
    public Void visitJavaTokenNode(final JavaTokenNode node, final Void ignored) {
        node.setStartLocation(new TextLocation(output.getRow(), output.getColumn()));
        if (node instanceof JavaModifierToken) {
            final JavaModifierToken modifierToken = (JavaModifierToken) node;
            startNode(modifierToken);
            writeKeyword(JavaModifierToken.getModifierName(modifierToken.getModifier()));
            endNode(modifierToken);
        }
        else {
            startNode(node);
            writeKeyword(node.getText());
            endNode(node);
        }
        return null;
    }

    @Override
    public Void visitMemberReferenceExpression(final MemberReferenceExpression node, final Void ignored) {
        startNode(node);

        final Expression target = node.getTarget();

        if (!target.isNull()) {
            target.acceptVisitor(this, null);
            writeToken(Roles.DOT);
        }

        writeTypeArguments(node.getTypeArguments());
        writeIdentifier(node.getMemberNameToken(), node.getMemberName());
        endNode(node);
        return null;
    }

    @Override
    public Void visitIdentifier(final Identifier node, final Void ignored) {
        startNode(node);
        writeIdentifier(node, node.getName());
        endNode(node);
        return null;
    }

    @Override
    public Void visitNullReferenceExpression(final NullReferenceExpression node, final Void ignored) {
        node.setStartLocation(new TextLocation(output.getRow(), output.getColumn()));
        startNode(node);
        writeKeyword("null", node.getRole());
        endNode(node);
        return null;
    }

    @Override
    @SuppressWarnings("DuplicatedCode")
    public Void visitThisReferenceExpression(final ThisReferenceExpression node, final Void ignored) {
        node.setStartLocation(new TextLocation(output.getRow(), output.getColumn()));
        startNode(node);

        final Expression target = node.getTarget();

        if (target != null && !target.isNull()) {
            target.acceptVisitor(this, ignored);
            writeToken(Roles.DOT);
        }

        writeTypeArguments(node.getTypeArguments());
        writeKeyword("this", node.getRole());
        endNode(node);
        return null;
    }

    @Override
    @SuppressWarnings("DuplicatedCode")
    public Void visitSuperReferenceExpression(final SuperReferenceExpression node, final Void ignored) {
        node.setStartLocation(new TextLocation(output.getRow(), output.getColumn()));
        startNode(node);

        final Expression target = node.getTarget();

        if (target != null && !target.isNull()) {
            target.acceptVisitor(this, ignored);
            writeToken(Roles.DOT);
        }

        writeTypeArguments(node.getTypeArguments());
        writeKeyword("super", node.getRole());
        endNode(node);
        return null;
    }

    @Override
    public Void visitClassOfExpression(final ClassOfExpression node, final Void ignored) {
        startNode(node);
        node.getType().acceptVisitor(this, ignored);
        writeToken(Roles.DOT);
        writeKeyword("class", node.getRole());
        endNode(node);
        return null;
    }

    @Override
    public Void visitBlockStatement(final BlockStatement node, final Void ignored) {
        startNode(node);

        final BraceStyle style;
        final AstNode parent = node.getParent();
        final Iterable<AstNode> children = node.getChildren();

        if (parent instanceof ConstructorDeclaration) {
            style = policy.ConstructorBraceStyle;
        }
        else if (parent instanceof MethodDeclaration) {
            style = policy.MethodBraceStyle;
        }
        else if (policy.StatementBraceStyle == BraceStyle.EndOfLine && !any(children)) {
            style = BraceStyle.BannerStyle;
        }
        else {
            style = policy.StatementBraceStyle;
        }

        final boolean removeBraces = embeddedBraceEnforcement(parent) == BraceEnforcement.RemoveBraces;
        final Statement inlineStatement = inlineIfStatement(node);

        if (inlineStatement != null && !removeBraces) {
            writeInlineBlock(inlineStatement);
            endNode(node);
            return null;
        }

        // Braces can only go around a single statement without which the code keeps its meaning.
        if (removeBraces) {
            final Statement soleStatement = soleSimpleStatement(node);

            if (soleStatement != null) {
                writeIndentedStatement(soleStatement);
                endNode(node);
                return null;
            }
        }

        final boolean indentBody = parent instanceof ConstructorDeclaration || parent instanceof MethodDeclaration
                                   ? policy.IndentMethodBody
                                   : policy.IndentBlocks;

        openBrace(style, indentBody);

        for (final AstNode child : children) {
            if (child instanceof Statement || child instanceof TypeDeclaration) {
                child.acceptVisitor(this, null);
            }
        }

        closeBrace(style, indentBody);

        if (!(parent instanceof Expression || parent instanceof DoWhileStatement)) {
            if ((parent.getNextSibling() != null && parent.getNextSibling().getRole() == TryCatchStatement.FINALLY_BLOCK_ROLE) || (node.getRole() == TryCatchStatement.TRY_BLOCK_ROLE && node.getNextSibling() != null && node.getNextSibling().getRole() == TryCatchStatement.FINALLY_BLOCK_ROLE)) {
                if (policy.PlaceFinallyOnNewLine) {
                    newLine();
                } else {
                    space();
                }
            } else if (parent.getNextSibling() instanceof CatchClause || (parent instanceof TryCatchStatement && node.getNextSibling() instanceof CatchClause)) {
                if (policy.PlaceCatchOnNewLine) {
                    newLine();
                } else {
                    space();
                }
            } else if (parent instanceof IfElseStatement && node.getRole() == IfElseStatement.TRUE_ROLE && node != parent.getLastChild()) {
                if (policy.PlaceElseOnNewLine) {
                    newLine();
                } else {
                    space();
                }
            } else {
                newLine();
            }
        }

        endNode(node);

        return null;
    }

    @Override
    public Void visitExpressionStatement(final ExpressionStatement node, final Void ignored) {
        startNode(node);
        node.getExpression().acceptVisitor(this, null);
        semicolon();
        endNode(node);
        return null;
    }

    @Override
    public Void visitBreakStatement(final BreakStatement node, final Void ignored) {
        startNode(node);

        JavaTokenNode yt = node.getYieldToken();

        if (yt.isNull()) {
            yt = node.getBreakToken();
        }

        if (yt.isNull()) {
            writeKeyword("break");
        }
        else {
            yt.acceptVisitor(this, ignored);
        }

        final Expression value = node.getValue();

        if (value.isNull()) {
            final String label = node.getLabel();

            if (!StringUtilities.isNullOrEmpty(label)) {
                writeIdentifier(label, Roles.LABEL);
            }
        }
        else {
            space();
            value.acceptVisitor(this, ignored);
        }

        semicolon();
        endNode(node);
        return null;
    }

    @Override
    public Void visitContinueStatement(final ContinueStatement node, final Void ignored) {
        startNode(node);
        writeKeyword("continue");

        final String label = node.getLabel();

        if (!StringUtilities.isNullOrEmpty(label)) {
            writeIdentifier(label, Roles.LABEL);
        }

        semicolon();
        endNode(node);
        return null;
    }

    @Override
    public Void visitDoWhileStatement(final DoWhileStatement node, final Void ignored) {
        startNode(node);
        writeKeyword(DoWhileStatement.DO_KEYWORD_ROLE);
        writeEmbeddedStatement(node.getEmbeddedStatement());
        if (lastWritten != LastWritten.Whitespace) {
            if (policy.PlaceWhileOnNewLine) {
                newLine();
            }
            else {
                space();
            }
        }
        writeKeyword(DoWhileStatement.WHILE_KEYWORD_ROLE);
        space(policy.SpaceBeforeWhileParentheses);
        leftParenthesis();
        space(policy.SpacesWithinWhileParentheses);
        node.getCondition().acceptVisitor(this, null);
        space(policy.SpacesWithinWhileParentheses);
        rightParenthesis();
        semicolon();
        endNode(node);
        return null;
    }

    @Override
    public Void visitEmptyStatement(final EmptyStatement node, final Void ignored) {
        startNode(node);
        semicolon();
        endNode(node);
        return null;
    }

    @Override
    public Void visitIfElseStatement(final IfElseStatement node, final Void ignored) {
        startNode(node);
        writeKeyword(IfElseStatement.IF_KEYWORD_ROLE);
        space(policy.SpaceBeforeIfParentheses);
        leftParenthesis();
        space(policy.SpacesWithinIfParentheses);
        node.getCondition().acceptVisitor(this, null);
        space(policy.SpacesWithinIfParentheses);
        rightParenthesis();
        writeEmbeddedStatement(node.getTrueStatement());

        final Statement falseStatement = node.getFalseStatement();

        if (!falseStatement.isNull()) {
            writeKeyword(IfElseStatement.ELSE_KEYWORD_ROLE);

            if (falseStatement instanceof IfElseStatement) {
                if (policy.PlaceElseIfOnNewLine) {
                    newLine();
                }
                falseStatement.acceptVisitor(this, ignored);
            }
            else {
                writeEmbeddedStatement(falseStatement);
            }
        }

        endNode(node);
        return null;
    }

    @Override
    public Void visitLabelStatement(final LabelStatement node, final Void ignored) {
        startNode(node);
        writeIdentifier(node.getLabel(), Roles.LABEL);
        writeToken(Roles.COLON);

        boolean foundLabelledStatement = false;

        for (AstNode sibling = node.getNextSibling(); sibling != null; sibling = sibling.getNextSibling()) {
            if (sibling.getRole() == node.getRole()) {
                foundLabelledStatement = true;
            }
        }

        if (!foundLabelledStatement) {
            // introduce an EmptyStatement so that the output becomes syntactically valid
            writeToken(Roles.SEMICOLON);
        }

        newLine();
        endNode(node);
        return null;
    }

    @Override
    public Void visitLabeledStatement(final LabeledStatement node, final Void ignored) {
        final boolean isLoop = AstNode.isLoop(node.getStatement());

        startNode(node);

        if (isLoop) {
            formatter.unindent();
        }

        writeIdentifier(node.getLabel(), Roles.LABEL);
        writeToken(Roles.COLON);

        if (isLoop) {
            formatter.indent();
            newLine();
        }

        node.getStatement().acceptVisitor(this, ignored);
        endNode(node);
        return null;
    }

    @Override
    public Void visitReturnStatement(final ReturnStatement node, final Void ignored) {
        startNode(node);
        writeKeyword(ReturnStatement.RETURN_KEYWORD_ROLE);

        if (!node.getExpression().isNull()) {
            space();
            node.getExpression().acceptVisitor(this, null);
        }

        semicolon();
        endNode(node);
        return null;
    }

    @Override
    public Void visitSwitchStatement(final SwitchStatement node, final Void ignored) {
        startNode(node);
        writeKeyword(SwitchStatement.SWITCH_KEYWORD_ROLE);
        space(policy.SpaceBeforeSwitchParentheses);
        leftParenthesis();
        space(policy.SpacesWithinSwitchParentheses);
        node.getExpression().acceptVisitor(this, ignored);
        space(policy.SpacesWithinSwitchParentheses);
        rightParenthesis();
        openBrace(policy.StatementBraceStyle);

        if (policy.IndentSwitchBody) {
            formatter.indent();
        }

        for (final SwitchSection section : node.getSwitchSections()) {
            section.acceptVisitor(this, ignored);
        }

        if (policy.IndentSwitchBody) {
            formatter.unindent();
        }

        closeBrace(policy.StatementBraceStyle);
        newLine();
        endNode(node);

        return null;
    }

    @Override
    public Void visitSwitchSection(final SwitchSection node, final Void ignored) {
        startNode(node);

        boolean first = true;

        for (final CaseLabel label : node.getCaseLabels()) {
            if (!first) {
                newLine();
            }
            label.acceptVisitor(this, ignored);
            first = false;
        }

        writeSwitchSectionStatements(node.getStatements(), false);
        endNode(node);
        return null;
    }

    @Override
    public Void visitSwitchExpression(final SwitchExpression node, final Void ignored) {
        startNode(node);
        writeKeyword(SwitchStatement.SWITCH_KEYWORD_ROLE);
        space(policy.SpaceBeforeSwitchParentheses);
        leftParenthesis();
        space(policy.SpacesWithinSwitchParentheses);
        node.getGoverningExpression().acceptVisitor(this, ignored);
        space(policy.SpacesWithinSwitchParentheses);
        rightParenthesis();
        openBrace(policy.StatementBraceStyle);

        if (policy.IndentSwitchBody) {
            formatter.indent();
        }

        for (final SwitchExpressionArm section : node.getArms()) {
            section.acceptVisitor(this, ignored);
        }

        if (policy.IndentSwitchBody) {
            formatter.unindent();
        }

        closeBrace(policy.StatementBraceStyle);
        endNode(node);

        return null;
    }

    @Override
    public Void visitSwitchExpressionArm(final SwitchExpressionArm node, final Void ignored) {
        startNode(node);

        final AstNodeCollection<Expression> values = node.getValues();
        final boolean isDefault = values.isEmpty() && node.getPattern() == null;

        writeKeyword(isDefault ? SwitchExpressionArm.DEFAULT_KEYWORD_ROLE
                               : SwitchExpressionArm.CASE_KEYWORD_ROLE);

        if (node.getPattern() != null) {
            space();
            node.getPattern().acceptVisitor(this, ignored);
        }
        else if (!isDefault) {
            final int startColumn = output.getIndentToken().length() * output.indentDepth();
            final int endColumn = output.getColumn();

            String padding = null;
            boolean comma = false;

            for (final Expression value : values) {
                if (comma) {
                    comma(value);
                }

                space();

                if (output.getColumn() - endColumn >= MAX_SWITCH_EXPRESSION_ARM_VALUES_LENGTH) {
                    newLine();
                    if (padding == null) {
                        padding = StringUtilities.repeat(' ', endColumn - startColumn);
                    }
                    output.write(padding);
                }

                value.acceptVisitor(this, ignored);
                comma = true;
            }
        }

        if (node.isDefaultCase() && values.size() == 1 && values.firstOrNullObject() instanceof NullReferenceExpression) {
            writeToken(Roles.COMMA);
            space();
            writeKeyword(SwitchExpressionArm.DEFAULT_KEYWORD_ROLE);
        }

        if (node.isClassicStyle()) {
            writeToken(SwitchExpressionArm.COLON_ROLE);
        }
        else {
            space();
            writeToken(SwitchExpressionArm.ARROW_ROLE);
        }

        space();

        final Statement first;
        final AstNodeCollection<Statement> statements = node.getStatements();

        if (statements.size() == 1 && !((first = statements.firstOrNullObject()) instanceof BlockStatement)) {
            first.acceptVisitor(this, ignored);
        }
        else {
            writeSwitchSectionStatements(statements, true);
        }

        endNode(node);
        return null;
    }

    private void writeSwitchSectionStatements(final AstNodeCollection<Statement> statements, final boolean forceBraces) {
        final boolean isBlock = statements.size() == 1 &&
                                firstOrDefault(statements) instanceof BlockStatement;

        if (forceBraces && !isBlock) {
            openBrace(BraceStyle.EndOfLine);
        }

        if (policy.IndentCaseBody && !isBlock) {
            formatter.indent();
        }

        if (!isBlock) {
            newLine();
        }

        for (final Statement statement : statements) {
            if (policy.IndentCaseBody && !isBlock && !policy.IndentBreakStatements && isPlainBreak(statement)) {
                formatter.unindent();
                statement.acceptVisitor(this, null);
                formatter.indent();
            }
            else {
                statement.acceptVisitor(this, null);
            }
        }

        if (policy.IndentCaseBody && !isBlock) {
            formatter.unindent();
        }

        if (forceBraces && !isBlock) {
            closeBrace(BraceStyle.EndOfLine);
        }
    }

    private static boolean isPlainBreak(final Statement statement) {
        return statement instanceof BreakStatement && ((BreakStatement) statement).getValue().isNull();
    }

    @Override
    public Void visitCaseLabel(final CaseLabel node, final Void ignored) {
        startNode(node);

        if (node.getPattern() != null) {
            writeKeyword(CaseLabel.CASE_KEYWORD_ROLE);
            space();
            node.getPattern().acceptVisitor(this, ignored);
            if (!node.getGuard().isNull()) {
                space();
                writeKeyword(CaseLabel.WHEN_KEYWORD_ROLE);
                space();
                node.getGuard().acceptVisitor(this, ignored);
            }
        }
        else if (node.getExpression().isNull()) {
            writeKeyword(CaseLabel.DEFAULT_KEYWORD_ROLE);
        }
        else {
            writeKeyword(CaseLabel.CASE_KEYWORD_ROLE);
            space();
            node.getExpression().acceptVisitor(this, ignored);
        }

        writeToken(Roles.COLON);
        endNode(node);
        return null;
    }

    @Override
    public Void visitThrowStatement(final ThrowStatement node, final Void ignored) {
        startNode(node);
        writeKeyword(ThrowStatement.THROW_KEYWORD_ROLE);

        if (!node.getExpression().isNull()) {
            space();
            node.getExpression().acceptVisitor(this, ignored);
        }

        semicolon();
        endNode(node);
        return null;
    }

    @Override
    public Void visitCatchClause(final CatchClause node, final Void ignored) {
        startNode(node);
        writeKeyword(CatchClause.CATCH_KEYWORD_ROLE);

        if (!node.getExceptionTypes().isEmpty()) {
            space(policy.SpaceBeforeCatchParentheses);
            leftParenthesis();
            space(policy.SpacesWithinCatchParentheses);

            writeModifiers(node.getVariableModifiers());
            writePipeSeparatedList(node.getExceptionTypes());

            if (!StringUtilities.isNullOrEmpty(node.getVariableName())) {
                space();
                node.getVariableNameToken().acceptVisitor(this, ignored);
            }

            space(policy.SpacesWithinCatchParentheses);
            rightParenthesis();
        }

        node.getBody().acceptVisitor(this, ignored);
        endNode(node);
        return null;
    }

    @Override
    public Void visitAnnotation(final Annotation node, final Void ignored) {
        startNode(node);

        startNode(node.getType());
        formatter.writeIdentifier("@");
        endNode(node.getType());

        node.getType().acceptVisitor(this, ignored);

        final AstNodeCollection<Expression> arguments = node.getArguments();

        if (!arguments.isEmpty()) {
            writeCommaSeparatedListInParenthesis(arguments, false);
        }

        endNode(node);
        return null;
    }

    @Override
    public Void visitNewLine(final NewLineNode node, final Void ignored) {
        formatter.startNode(node);
        formatter.newLine();
        formatter.endNode(node);
        return null;
    }

    @Override
    public Void visitVariableDeclaration(final VariableDeclarationStatement node, final Void ignored) {
        return writeVariableDeclaration(node, true);
    }

    private Void writeVariableDeclaration(final VariableDeclarationStatement node, final boolean semicolon) {
        startNode(node);
        writeModifiers(node.getChildrenByRole(VariableDeclarationStatement.MODIFIER_ROLE));
        node.getType().acceptVisitor(this, null);
        space();
        writeCommaSeparatedList(
            node.getVariables(),
            policy.SpaceBeforeLocalVariableDeclarationComma,
            policy.SpaceAfterLocalVariableDeclarationComma
        );
        if (semicolon) {
            semicolon();
        }
        endNode(node);
        return null;
    }

    @Override
    public Void visitVariableInitializer(final VariableInitializer node, final Void ignored) {
        startNode(node);
        node.getNameToken().acceptVisitor(this, ignored);

        if (!node.getInitializer().isNull()) {
            space(policy.SpaceAroundAssignment);
            writeToken(Roles.ASSIGN);
            space(policy.SpaceAroundAssignment);
            node.getInitializer().acceptVisitor(this, ignored);
        }

        endNode(node);
        return null;
    }

    @Override
    public Void visitText(final TextNode node, final Void ignored) {
        return null;
    }

    @Override
    public Void visitImportDeclaration(final ImportDeclaration node, final Void ignored) {
        startNode(node);

        writeKeyword(ImportDeclaration.IMPORT_KEYWORD_RULE);
        node.getImportIdentifier().acceptVisitor(this, ignored);
        semicolon();
        endNode(node);

        if (!(node.getNextSibling() instanceof ImportDeclaration)) {
            for (int i = 0; i < policy.BlankLinesAfterImports; i++) {
                newLine();
            }
        }

        return null;
    }

    @Override
    public Void visitSimpleType(final SimpleType node, final Void ignored) {
        startNode(node);

        final AstType owner = node.getOwnerType();

        if (!owner.isNull()) {
            owner.acceptVisitor(this, ignored);
            writeToken(Roles.DOT);
        }

        final TypeReference typeReference = node.getUserData(Keys.TYPE_REFERENCE);
        final AstNodeCollection<Annotation> annotations = node.getChildrenByRole(Roles.ANNOTATION);

        if (typeReference != null && typeReference.isPrimitive()) {
            writeTypeAnnotations(annotations);
            writeKeyword(typeReference.getSimpleName());
        }
        else if (annotations.isEmpty()) {
            writeIdentifier(node.getIdentifierToken(), node.getIdentifier());
        }
        else {
            // Type annotations come after the qualifier of the name.
            final String name = node.getIdentifier();
            final int delimiter = name.lastIndexOf('.');

            if (delimiter >= 0) {
                writeIdentifier(name.substring(0, delimiter));
                writeToken(Roles.DOT);
            }

            writeTypeAnnotations(annotations);
            writeIdentifier(node.getIdentifierToken(), name.substring(delimiter + 1));
        }

        if (node.getUserData(Keys.DIAMOND) != null) {
            writeToken(Roles.LEFT_CHEVRON);
            writeToken(Roles.RIGHT_CHEVRON);
        }
        else {
            writeTypeArguments(node.getTypeArguments());
        }

        endNode(node);
        return null;
    }

    @Override
    public Void visitMethodDeclaration(final MethodDeclaration node, final Void ignored) {
        startNode(node);
        formatter.resetLineNumberOffsets(OffsetToLineNumberConverter.NOOP_CONVERTER);
        writeAnnotations(node.getAnnotations(), true);

        final MethodDefinition definition = node.getUserData(Keys.METHOD_DEFINITION);

        if (definition != null && definition.isDefault()) {
            writeKeyword(Roles.DEFAULT_KEYWORD);
        }

        writeModifiers(node.getModifiers());

        if (definition != null && (definition.isSynthetic() || definition.isBridgeMethod())) {
            space(lastWritten != LastWritten.Whitespace);
            formatter.writeComment(
                CommentType.MultiLine,
                definition.isBridgeMethod() ? " bridge " : " synthetic "
            );
            space();
        }

        final LineNumberTableAttribute lineNumberTable = SourceAttribute.find(
            AttributeNames.LineNumberTable,
            definition != null ? definition.getSourceAttributes()
                               : Collections.<SourceAttribute>emptyList()
        );

        if (lineNumberTable != null) {
            formatter.resetLineNumberOffsets(new LineNumberTableConverter(lineNumberTable));
        }

        if (definition == null || !definition.isTypeInitializer()) {
            final AstNodeCollection<TypeParameterDeclaration> typeParameters = node.getTypeParameters();

            if (any(typeParameters)) {
                space();
                writeTypeParameters(typeParameters);
                space();
            }

            node.getReturnType().acceptVisitor(this, ignored);
            space();
            writePrivateImplementationType(node.getPrivateImplementationType());
            node.getNameToken().acceptVisitor(this, ignored);
            space(policy.SpaceBeforeMethodDeclarationParentheses);
            writeCommaSeparatedListInParenthesis(node.getParameters(), methodDeclarationSpacing());
        }

        final AstNodeCollection<AstType> thrownTypes = node.getThrownTypes();

        if (!thrownTypes.isEmpty()) {
            space();
            writeKeyword(MethodDeclaration.THROWS_KEYWORD);
            writeCommaSeparatedList(thrownTypes);
        }

        final Expression defaultValue = node.getDefaultValue();

        if (defaultValue != null && !defaultValue.isNull()) {
            space();
            writeKeyword(MethodDeclaration.DEFAULT_KEYWORD);
            space();
            defaultValue.acceptVisitor(this, ignored);
        }

        final AstNodeCollection<TypeDeclaration> declaredTypes = node.getDeclaredTypes();

        writeMethodBody(declaredTypes, node.getBody());
        endNode(node);
        return null;
    }

    @Override
    public Void visitInitializerBlock(final InstanceInitializer node, final Void ignored) {
        startNode(node);
        writeMethodBody(node.getDeclaredTypes(), node.getBody());
        endNode(node);
        return null;
    }

    @Override
    public Void visitConstructorDeclaration(final ConstructorDeclaration node, final Void ignored) {
        startNode(node);
        writeAnnotations(node.getAnnotations(), true);
        writeModifiers(node.getModifiers());

        final AstNodeCollection<TypeParameterDeclaration> typeParameters = node.getTypeParameters();

        if (any(typeParameters)) {
            space();
            writeTypeParameters(typeParameters);
            space();
        }

        final AstNode parent = node.getParent();
        final TypeDeclaration type = parent instanceof TypeDeclaration ? (TypeDeclaration) parent : null;

        final MethodDefinition constructor = node.getUserData(Keys.METHOD_DEFINITION);
        final TypeDefinition declaringType = constructor.getDeclaringType();

        final LineNumberTableAttribute lineNumberTable = SourceAttribute.find(
            AttributeNames.LineNumberTable,
            constructor != null ? constructor.getSourceAttributes()
                                : Collections.<SourceAttribute>emptyList()
        );

        if (lineNumberTable != null) {
            formatter.resetLineNumberOffsets(new LineNumberTableConverter(lineNumberTable));
        }

        startNode(node.getNameToken());
        writeIdentifier(node.getNameToken(), type != null ? type.getName() : node.getName());
        endNode(node.getNameToken());
        space(policy.SpaceBeforeConstructorDeclarationParentheses);

        if (constructor == null || declaringType == null || !declaringType.isRecord() || !node.getParameters().isEmpty()) {
            writeCommaSeparatedListInParenthesis(node.getParameters(), constructorDeclarationSpacing());
        }

        final AstNodeCollection<AstType> thrownTypes = node.getThrownTypes();

        if (!thrownTypes.isEmpty()) {
            space();
            writeKeyword(MethodDeclaration.THROWS_KEYWORD);
            writeCommaSeparatedList(thrownTypes);
        }

        writeMethodBody(null, node.getBody());
        endNode(node);
        return null;
    }

    @Override
    public Void visitTypeParameterDeclaration(final TypeParameterDeclaration node, final Void ignored) {
        startNode(node);
        writeAnnotations(node.getAnnotations(), false);
        node.getNameToken().acceptVisitor(this, ignored);

        final AstType extendsBound = node.getExtendsBound();

        if (extendsBound != null && !extendsBound.isNull()) {
            writeKeyword(Roles.EXTENDS_KEYWORD);
            extendsBound.acceptVisitor(this, ignored);
        }

        endNode(node);
        return null;
    }

    @Override
    public Void visitParameterDeclaration(final ParameterDeclaration node, final Void ignored) {
        final boolean hasType = !node.getType().isNull();

        startNode(node);
        writeAnnotations(node.getAnnotations(), false);

        if (hasType) {
            writeModifiers(node.getModifiers());
            node.getType().acceptVisitor(this, ignored);

            if (!StringUtilities.isNullOrEmpty(node.getName())) {
                space();
            }
        }

        if (!node.getRecordComponents().isEmpty()) {
            writeToken(Roles.LEFT_PARENTHESIS);
            writeCommaSeparatedList(node.getRecordComponents());
            writeToken(Roles.RIGHT_PARENTHESIS);
        }
        else if (!StringUtilities.isNullOrEmpty(node.getName())) {
            node.getNameToken().acceptVisitor(this, ignored);
        }

        endNode(node);
        return null;
    }

    @Override
    public Void visitFieldDeclaration(final FieldDeclaration node, final Void ignored) {
        startNode(node);
        formatter.resetLineNumberOffsets(OffsetToLineNumberConverter.NOOP_CONVERTER);
        writeAnnotations(node.getAnnotations(), true);
        writeModifiers(node.getModifiers());

        final FieldDefinition field = node.getUserData(Keys.FIELD_DEFINITION);

        if (field != null && field.isSynthetic()) {
            space(lastWritten != LastWritten.Whitespace);
            formatter.writeComment(CommentType.MultiLine, " synthetic ");
            space();
        }

        node.getReturnType().acceptVisitor(this, ignored);
        space();
        writeCommaSeparatedList(
            node.getVariables(),
            policy.SpaceBeforeFieldDeclarationComma,
            policy.SpaceAfterFieldDeclarationComma
        );
        semicolon();
        endNode(node);
        return null;
    }

    @Override
    public Void visitLocalTypeDeclarationStatement(final LocalTypeDeclarationStatement node, final Void data) {
        startNode(node);
        node.getTypeDeclaration().acceptVisitor(this, data);
        endNode(node);
        return data;
    }

    @Override
    public Void visitInlinedBytecode(final InlinedBytecodeExpression node, final Void data) {
        output.writeReference(node.getCode().getName(), node.getCode());

        final AstNodeCollection<Expression> operands = node.getOperands();

        if (!operands.isEmpty()) {
            writeCommaSeparatedListInParenthesis(operands, false);
        }

        return null;
    }

    @Override
    public Void visitBytecodeConstant(final BytecodeConstant node, final Void data) {
        final Object constantValue = node.getConstantValue();

        if (constantValue instanceof AstNode) {
            ((AstNode) constantValue).acceptVisitor(this, data);
        }
        else {
            DecompilerHelpers.writeOperand(output, constantValue);
        }

        return null;
    }

    @Override
    @SuppressWarnings("DuplicatedCode")
    public Void visitTypeDeclaration(final TypeDeclaration node, final Void ignored) {
        final TypeDefinition type = node.getUserData(Keys.TYPE_DEFINITION);
        final TypeDefinition previousType = this.currentType;

        this.currentType = type;

        try {
            startNode(node);

            // A class made up by the decompiler for a lambda has no definition.
            final boolean isTrulyAnonymous = (type == null || type.isAnonymous()) &&
                                             node.getParent() instanceof AnonymousObjectCreationExpression;

            final ClassType classType = node.getClassType();

            if (!isTrulyAnonymous) {
                writeAnnotations(node.getAnnotations(), true);
                writeModifiers(node.getModifiers());

                switch (classType) {
                    case ENUM:
                        writeKeyword(Roles.ENUM_KEYWORD);
                        break;
                    case RECORD:
                        writeKeyword(Roles.RECORD_KEYWORD);
                        break;
                    case INTERFACE:
                        writeKeyword(Roles.INTERFACE_KEYWORD);
                        break;
                    case ANNOTATION:
                        writeKeyword(Roles.ANNOTATION_KEYWORD);
                        break;
                    default:
                        writeKeyword(Roles.CLASS_KEYWORD);
                        break;
                }

                node.getNameToken().acceptVisitor(this, ignored);
                writeTypeParameters(node.getTypeParameters());

                if (classType == ClassType.RECORD) {
                    writeCommaSeparatedListInParenthesis(node.getChildrenByRole(EntityDeclaration.RECORD_COMPONENT),
                                                         policy.SpaceWithinRecordDeclarationParentheses);
                }

                if (!node.getBaseType().isNull()) {
                    space();
                    writeKeyword(Roles.EXTENDS_KEYWORD);
                    space();
                    node.getBaseType().acceptVisitor(this, ignored);
                }

                if (any(node.getInterfaces())) {
                    final Collection<AstType> interfaceTypes;

                    if (classType == ClassType.ANNOTATION) {
                        interfaceTypes = new ArrayList<>();

                        for (final AstType t : node.getInterfaces()) {
                            final TypeReference r = t.getUserData(Keys.TYPE_REFERENCE);

                            if (r != null && CommonTypeReferences.Annotation.isEquivalentTo(r)) {
                                continue;
                            }

                            interfaceTypes.add(t);
                        }
                    }
                    else {
                        interfaceTypes = node.getInterfaces();
                    }

                    if (any(interfaceTypes)) {
                        space();

                        if (classType == ClassType.INTERFACE || classType == ClassType.ANNOTATION) {
                            writeKeyword(Roles.EXTENDS_KEYWORD);
                        }
                        else {
                            writeKeyword(Roles.IMPLEMENTS_KEYWORD);
                        }

                        space();
                        writeCommaSeparatedList(node.getInterfaces());
                    }
                }
            }

            if (any(node.getPermittedSubclasses())) {
                space();
                writeKeyword(Roles.PERMITS_KEYWORD);
                space();
                writeCommaSeparatedList(node.getPermittedSubclasses());
            }

            if (classType == ClassType.RECORD && node.getMembers().isEmpty()) {
                openBrace(BraceStyle.BannerStyle);
                closeBrace(BraceStyle.BannerStyle);
                endNode(node);
                newLine();
                return null;
            }

            final BraceStyle braceStyle;
            final AstNodeCollection<EntityDeclaration> members = node.getMembers();

            switch (classType) {
                case ENUM:
                    braceStyle = policy.EnumBraceStyle;
                    break;
                case RECORD:
                    braceStyle = policy.RecordBraceStyle;
                    break;
                case INTERFACE:
                    braceStyle = policy.InterfaceBraceStyle;
                    break;
                case ANNOTATION:
                    braceStyle = policy.AnnotationBraceStyle;
                    break;
                default:
                    if (type != null && type.isAnonymous()) {
                        braceStyle = members.isEmpty() ? BraceStyle.BannerStyle : policy.AnonymousClassBraceStyle;
                    }
                    else {
                        braceStyle = policy.ClassBraceStyle;
                    }
                    break;
            }

            final boolean indentBody = indentTypeBody(classType);

            openBrace(braceStyle, indentBody);

            writeMembers(members);

            closeBrace(braceStyle, indentBody);

            if (type == null || !type.isAnonymous()) {
                optionalSemicolon();
                newLine();
            }

            endNode(node);
            return null;
        }
        finally {
            this.currentType = previousType;
        }
    }

    private boolean indentTypeBody(final ClassType classType) {
        switch (classType) {
            case ENUM:
                return policy.IndentEnumBody;
            case INTERFACE:
            case ANNOTATION:
                return policy.IndentInterfaceBody;
            default:
                return policy.IndentClassBody;
        }
    }

    private void writeMembers(final AstNodeCollection<EntityDeclaration> members) {
        boolean first = true;
        EntityDeclaration lastMember = null;

        for (final EntityDeclaration member : members) {
            final int blankLines;

            if (first) {
                first = false;
                blankLines = policy.BlankLinesBeforeFirstDeclaration;
            }
            else if (member instanceof TypeDeclaration || lastMember instanceof TypeDeclaration) {
                blankLines = policy.BlankLinesBetweenTypes;
            }
            else if (member instanceof FieldDeclaration && lastMember instanceof FieldDeclaration) {
                blankLines = policy.BlankLinesBetweenFields;
            }
            else {
                blankLines = policy.BlankLinesBetweenMembers;
            }

            for (int i = 0; i < blankLines; i++) {
                formatter.newLine();
            }

            member.acceptVisitor(this, null);
            lastMember = member;
        }
    }

    @Override
    public Void visitModuleDeclaration(final ModuleDeclaration node, final Void ignored) {
        startNode(node);

        final TypeDefinition type = node.getUserData(Keys.TYPE_DEFINITION);
        final ModuleAttribute attribute = SourceAttribute.find(AttributeNames.Module, type.getSourceAttributes());
        final BraceStyle braceStyle = policy.ModuleBraceStyle;

        writeKeyword(Roles.MODULE_KEYWORD);
        node.getNameToken().acceptVisitor(this, ignored);
        openBrace(braceStyle);

        BytecodeLanguage.writeModuleBody(output, attribute, true);

        closeBrace(braceStyle);
        newLine();
        return null;
    }

    @Override
    public Void visitCompilationUnit(final CompilationUnit node, final Void ignored) {
        for (final AstNode child : node.getChildren()) {
            child.acceptVisitor(this, ignored);
        }
        return null;
    }

    @Override
    public Void visitPackageDeclaration(final PackageDeclaration node, final Void ignored) {
        startNode(node);

        for (final com.strobel.decompiler.languages.java.ast.Annotation annotation : node.getAnnotations()) {
            annotation.acceptVisitor(this, ignored);
            newLine();
        }

        writeKeyword(Roles.PACKAGE_KEYWORD);
        writeQualifiedIdentifier(node.getIdentifiers());
        semicolon();
        newLine();

        for (int i = 0; i < policy.BlankLinesAfterPackageDeclaration; i++) {
            newLine();
        }

        endNode(node);

        return null;
    }

    @Override
    public Void visitArraySpecifier(final ArraySpecifier node, final Void ignored) {
        startNode(node);
        writeArraySpecifierAnnotations(node);
        writeToken(Roles.LEFT_BRACKET);

        for (final JavaTokenNode comma : node.getChildrenByRole(Roles.COMMA)) {
            writeSpecialsUpToNode(comma);
            formatter.writeToken(",");
            lastWritten = LastWritten.Other;
        }

        writeToken(Roles.RIGHT_BRACKET);
        endNode(node);
        return null;
    }

    private void writeArraySpecifierAnnotations(final ArraySpecifier specifier) {
        final AstNodeCollection<Annotation> annotations = specifier.getChildrenByRole(Roles.ANNOTATION);

        if (!annotations.isEmpty()) {
            if (lastWritten != LastWritten.Whitespace) {
                space();
            }

            writeTypeAnnotations(annotations);
        }
    }

    /** Whether a type is that of the last parameter of a method which takes a variable number of arguments. */
    private static boolean isVarArgsType(final ComposedType node) {
        if (!(node.getParent() instanceof ParameterDeclaration)) {
            return false;
        }

        final ParameterDefinition parameter = node.getParent().getUserData(Keys.PARAMETER_DEFINITION);

        // The parameters of methods added by transforms have no definition.
        if (parameter == null ||
            parameter.getPosition() != parameter.getMethod().getParameters().size() - 1 ||
            !parameter.getParameterType().isArray() ||
            !(parameter.getMethod() instanceof MethodReference)) {

            return false;
        }

        final MethodDefinition resolvedMethod = ((MethodReference) parameter.getMethod()).resolve();

        return resolvedMethod != null && Flags.testAny(resolvedMethod.getFlags(), Flags.ACC_VARARGS | Flags.VARARGS);
    }

    @Override
    public Void visitComposedType(final ComposedType node, final Void ignored) {
        startNode(node);
        node.getBaseType().acceptVisitor(this, ignored);

        final boolean isVarArgs = isVarArgsType(node);

        final AstNodeCollection<ArraySpecifier> arraySpecifiers = node.getArraySpecifiers();
        final int arraySpecifierCount = arraySpecifiers.size();

        int i = 0;

        space(policy.SpaceBeforeArrayDeclarationBrackets && arraySpecifierCount > (isVarArgs ? 1 : 0));

        for (final ArraySpecifier specifier : arraySpecifiers) {
            if (isVarArgs && ++i == arraySpecifierCount) {
                if (!specifier.getChildrenByRole(Roles.ANNOTATION).isEmpty()) {
                    startNode(specifier);
                    writeArraySpecifierAnnotations(specifier);
                    endNode(specifier);
                }

                writeToken(Roles.VARARGS);
            }
            else {
                specifier.acceptVisitor(this, ignored);
            }
        }

        endNode(node);
        return null;
    }

    @Override
    public Void visitIntersectionType(final IntersectionType node, final Void data) {
        startNode(node);

        final AstType baseType = node.getBaseType();

        boolean needToken = true;

        if (baseType.isNull()) {
            needToken = false;
        }
        else {
            baseType.acceptVisitor(this, data);
        }

        for (final AstType ifType : node.getInterfaces()) {
            if (needToken) {
                space();
                writeToken(IntersectionType.INTERSECTION_TOKEN);
                space();
            }

            ifType.acceptVisitor(this, data);
            needToken = true;
        }

        endNode(node);
        return null;
    }

    @Override
    public Void visitUnionType(final UnionType node, final Void data) {
        startNode(node);

        boolean needToken = false;

        for (final AstType alternative : node.getAlternatives()) {
            if (needToken) {
                space();
                writeToken(UnionType.UNION_TOKEN);
                space();
            }

            alternative.acceptVisitor(this, data);
            needToken = true;
        }

        endNode(node);
        return null;
    }

    @Override
    public Void visitWhileStatement(final WhileStatement node, final Void ignored) {
        startNode(node);
        writeKeyword(WhileStatement.WHILE_KEYWORD_ROLE);
        space(policy.SpaceBeforeWhileParentheses);
        leftParenthesis();
        space(policy.SpacesWithinWhileParentheses);
        node.getCondition().acceptVisitor(this, ignored);
        space(policy.SpacesWithinWhileParentheses);
        rightParenthesis();
        writeEmbeddedStatement(node.getEmbeddedStatement());
        endNode(node);
        return null;
    }

    @Override
    public Void visitPrimitiveExpression(final PrimitiveExpression node, final Void ignored) {
        node.setStartLocation(new TextLocation(output.getRow(), output.getColumn()));
        startNode(node);

        if (!StringUtilities.isNullOrEmpty(node.getLiteralValue())) {
            formatter.writeLiteral(node.getLiteralValue());
        }
        else if (node.getValue() instanceof Double && isShortWidenedFloatInitializer(node)) {
            writePrimitiveValue(((Double) node.getValue()).floatValue());
        }
        else if (node.getValue() instanceof Number) {
            final long longValue = ((Number) node.getValue()).longValue();

            if (longValue != -1L && isBitwiseContext(node.getParent(), node)) {
                formatter.writeLiteral(
                    String.format(
                        node.getValue() instanceof Long ? "0x%1$XL" : "0x%1$X",
                        node.getValue()
                    )
                );
            }
            else {
                writePrimitiveValue(node.getValue());
            }
        }
        else {
            writePrimitiveValue(node.getValue());
        }

        endNode(node);
        return null;
    }

    /** Only shorten in a primitive double initializer: elsewhere a float literal could change promotion or overloads. */
    private static boolean isShortWidenedFloatInitializer(final PrimitiveExpression node) {
        final double value = (Double) node.getValue();
        final float narrowed = (float) value;
        if (!Double.isFinite(value) || value == Math.rint(value) || Double.doubleToRawLongBits(value) != Double.doubleToRawLongBits(narrowed) ||
            Float.toString(narrowed).length() + 1 >= Double.toString(value).length()) {
            return false;
        }
        if (!(node.getParent() instanceof VariableInitializer)) {
            return false;
        }
        final AstNode declaration = node.getParent().getParent();
        final AstType type;
        if (declaration instanceof VariableDeclarationStatement) {
            type = ((VariableDeclarationStatement) declaration).getType();
        }
        else if (declaration instanceof FieldDeclaration) {
            type = ((FieldDeclaration) declaration).getReturnType();
        }
        else {
            return false;
        }
        return type instanceof SimpleType && "double".equals(((SimpleType) type).getIdentifier());
    }

    private boolean isBitwiseContext(AstNode parent, AstNode node) {
        parent = parent != null ? TypeUtilities.skipParenthesesUp(parent) : null;
        node = node != null ? TypeUtilities.skipParenthesesUp(node) : null;

        if (parent instanceof BinaryOperatorExpression ||
            parent instanceof AssignmentExpression) {

            final BinaryOperatorType operator;

            if (parent instanceof BinaryOperatorExpression) {
                operator = ((BinaryOperatorExpression) parent).getOperator();
            }
            else {
                operator = AssignmentExpression.getCorrespondingBinaryOperator(((AssignmentExpression) parent).getOperator());
            }

            if (operator == null) {
                return false;
            }

            switch (operator) {
                case BITWISE_AND:
                case BITWISE_OR:
                case EXCLUSIVE_OR: {
                    return true;
                }

                case EQUALITY:
                case INEQUALITY: {
                    if (node != null) {
                        final BinaryOperatorExpression binary = (BinaryOperatorExpression) parent;
                        final AstNode comparand = node == binary.getLeft() ? binary.getRight() : binary.getLeft();

                        return isBitwiseContext(TypeUtilities.skipParenthesesDown(comparand), null);
                    }
                    break;
                }

                default: {
                    return false;
                }
            }
        }
        else if (parent instanceof UnaryOperatorExpression) {
            return ((UnaryOperatorExpression) parent).getOperator() == UnaryOperatorType.BITWISE_NOT;
        }

        return false;
    }

    void writePrimitiveValue(final Object val) {
        if (val == null) {
            writeKeyword("null");
            return;
        }

        if (val instanceof Boolean) {
            if ((Boolean) val) {
                writeKeyword("true");
            }
            else {
                writeKeyword("false");
            }
            return;
        }

        if (val instanceof String) {
            final String s = val.toString();
            if (canWriteTextBlock(s)) {
                formatter.writeTextBlock(s);
            }
            else {
                formatter.writeTextLiteral(StringUtilities.escape(s, true, settings.isUnicodeOutputEnabled()));
            }
            lastWritten = LastWritten.Other;
        }
        else if (val instanceof Character) {
            formatter.writeTextLiteral(StringUtilities.escape((char) val, true, settings.isUnicodeOutputEnabled()));
            lastWritten = LastWritten.Other;
        }
        else if (val instanceof Float) {
            final float f = (Float) val;
            if (Float.isInfinite(f) || Float.isNaN(f)) {
                writeKeyword("Float");
                writeToken(Roles.DOT);
                if (f == Float.POSITIVE_INFINITY) {
                    writeIdentifier("POSITIVE_INFINITY");
                }
                else if (f == Float.NEGATIVE_INFINITY) {
                    writeIdentifier("NEGATIVE_INFINITY");
                }
                else {
                    writeIdentifier("NaN");
                }
                return;
            }
            formatter.writeLiteral(f + "f");
            lastWritten = LastWritten.Other;
        }
        else if (val instanceof Double) {
            final double d = (Double) val;
            if (Double.isInfinite(d) || Double.isNaN(d)) {
                writeKeyword("Double");
                writeToken(Roles.DOT);
                if (d == Double.POSITIVE_INFINITY) {
                    writeIdentifier("POSITIVE_INFINITY");
                }
                else if (d == Double.NEGATIVE_INFINITY) {
                    writeIdentifier("NEGATIVE_INFINITY");
                }
                else {
                    writeIdentifier("NaN");
                }
                return;
            }

            String number = Double.toString(d);

            if (number.indexOf('.') < 0 && number.indexOf('E') < 0) {
                number += "d";
            }

            formatter.writeLiteral(number);
            lastWritten = LastWritten.KeywordOrIdentifier;
        }
        else if (val instanceof Number) {
            final long longValue = ((Number) val).longValue();

            boolean writeHex = longValue == 0x0000BADBADBADBADL ||
                               longValue == 0xBADC0FFEE0DDF00DL;

            if (!writeHex) {
                final long msb = longValue & 0xFFFFFFFF00000000L;
                final long lsb = longValue & 0x00000000FFFFFFFFL;

                if (msb == 0L) {
                    switch ((int) lsb) {
                        case 0x1BADB002:
                        case 0xABABABAB:
                        case 0xABADBABE:
                        case 0xABADCAFE:
                        case 0xBADDCAFE:
                        case 0xBBADBEEF:
                        case 0xBEEFCACE:
                        case 0xCAFEBABE:
                        case 0xCAFED00D:
                        case 0xCAFEEFAC:
                        case 0xDEADBABE:
                        case 0xDEADBEEF:
                        case 0xDEADC0DE:
                        case 0xDEADF00D:
                        case 0xDEFEC8ED:
                        case 0xFADEDEAD:
                            writeHex = true;
                            break;
                    }
                }
            }

            final String stringValue = writeHex ? String.format("0x%1$X", longValue)
                                                : String.valueOf(val);

            formatter.writeLiteral(val instanceof Long ? stringValue + "L" : stringValue);
            lastWritten = LastWritten.Other;
        }
        else {
            formatter.writeLiteral(String.valueOf(val));
            lastWritten = LastWritten.Other;
        }
    }

    private CompilerTarget currentCompilerTarget() {
        CompilerTarget target = settings.getForcedCompilerTarget();

        if (target != null) {
            return target;
        }

        final TypeDefinition type = currentType;

        target = type != null ? type.getCompilerTarget() : null;

        if (target != null) {
            return target;
        }

        return CompilerTarget.DEFAULT;
    }

    private boolean canWriteTextBlock(final String s) {
        final int minLines = settings.getTextBlockLineMinimum();

        return minLines > 0 &&
               LanguageFeature.TEXT_BLOCKS.isAvailable(currentCompilerTarget(), settings.arePreviewFeaturesEnabled()) &&
               countLines(s, minLines) >= minLines;
    }

    private static int countLines(final String s, final int stopAfter) {
        return countLines(s, 0, s.length(), stopAfter);
    }

    @SuppressWarnings("SameParameterValue")
    private static int countLines(final String s, final int from, final int end, final int stopAfter) {
        int count = 1;
        int index = from;

        while ((index = s.indexOf('\n', index)) > 0) {
            if (index >= end) {
                break;
            }
            if (++count >= stopAfter) {
                return count;
            }
            ++index;
        }

        return count;
    }

    @Override
    public Void visitCastExpression(final CastExpression node, final Void ignored) {
        startNode(node);
        leftParenthesis();
        space(policy.SpacesWithinCastParentheses);
        node.getType().acceptVisitor(this, ignored);
        space(policy.SpacesWithinCastParentheses);
        rightParenthesis();
        space(policy.SpaceAfterTypecast);
        node.getExpression().acceptVisitor(this, ignored);
        endNode(node);
        return null;
    }

    @Override
    public Void visitBinaryOperatorExpression(final BinaryOperatorExpression node, final Void ignored) {
        startNode(node);
        node.getLeft().acceptVisitor(this, ignored);

        final boolean spacePolicy;

        switch (node.getOperator()) {
            case BITWISE_AND:
            case BITWISE_OR:
            case EXCLUSIVE_OR:
                spacePolicy = policy.SpaceAroundBitwiseOperator;
                break;
            case LOGICAL_AND:
            case LOGICAL_OR:
                spacePolicy = policy.SpaceAroundLogicalOperator;
                break;
            case GREATER_THAN:
            case GREATER_THAN_OR_EQUAL:
            case LESS_THAN_OR_EQUAL:
            case LESS_THAN:
                spacePolicy = policy.SpaceAroundRelationalOperator;
                break;
            case EQUALITY:
            case INEQUALITY:
                spacePolicy = policy.SpaceAroundEqualityOperator;
                break;
            case ADD:
            case SUBTRACT:
                spacePolicy = policy.SpaceAroundAdditiveOperator;
                break;
            case MULTIPLY:
            case DIVIDE:
            case MODULUS:
                spacePolicy = policy.SpaceAroundMultiplicativeOperator;
                break;
            case SHIFT_LEFT:
            case SHIFT_RIGHT:
            case UNSIGNED_SHIFT_RIGHT:
                spacePolicy = policy.SpaceAroundShiftOperator;
                break;
            default:
                spacePolicy = true;
        }

        space(spacePolicy);
        writeToken(BinaryOperatorExpression.getOperatorRole(node.getOperator()));
        space(spacePolicy);
        node.getRight().acceptVisitor(this, ignored);
        endNode(node);
        return null;
    }

    @Override
    public Void visitInstanceOfExpression(final InstanceOfExpression node, final Void ignored) {
        startNode(node);

        node.getExpression().acceptVisitor(this, ignored);
        space();
        writeKeyword(InstanceOfExpression.INSTANCE_OF_KEYWORD_ROLE);

        final Identifier identifier = node.getIdentifier();
        final boolean isPattern = identifier != null && !identifier.isNull();

        if (isPattern) {
            writeModifiers(node.getModifiers());
        }

        node.getType().acceptVisitor(this, ignored);

        if (!node.getRecordComponents().isEmpty()) {
            writeToken(Roles.LEFT_PARENTHESIS);
            writeCommaSeparatedList(node.getRecordComponents());
            writeToken(Roles.RIGHT_PARENTHESIS);
        }
        else if (isPattern) {
            identifier.acceptVisitor(this, ignored);
        }

        endNode(node);
        return null;
    }

    @Override
    public Void visitIndexerExpression(final IndexerExpression node, final Void ignored) {
        startNode(node);
        node.getTarget().acceptVisitor(this, ignored);
        space(policy.SpacesBeforeBrackets);
        writeBracketed(node.getArgument());
        endNode(node);
        return null;
    }

    private void writeBracketed(final Expression expression) {
        writeToken(Roles.LEFT_BRACKET);
        space(policy.SpacesWithinBrackets);
        expression.acceptVisitor(this, null);
        space(policy.SpacesWithinBrackets);
        writeToken(Roles.RIGHT_BRACKET);
    }

    @Override
    public Void visitIdentifierExpression(final IdentifierExpression node, final Void ignored) {
        startNode(node);
        writeIdentifier(node.getIdentifierToken(), node.getIdentifier());
        writeTypeArguments(node.getTypeArguments());
        endNode(node);
        return null;
    }

    @Override
    public Void visitUnaryOperatorExpression(final UnaryOperatorExpression node, final Void ignored) {
        startNode(node);

        final UnaryOperatorType operator = node.getOperator();
        final TokenRole symbol = UnaryOperatorExpression.getOperatorRole(operator);

        if (operator != UnaryOperatorType.POST_INCREMENT && operator != UnaryOperatorType.POST_DECREMENT) {
            writeToken(symbol);
        }

        node.getExpression().acceptVisitor(this, ignored);

        if (operator == UnaryOperatorType.POST_INCREMENT || operator == UnaryOperatorType.POST_DECREMENT) {
            writeToken(symbol);
        }

        endNode(node);
        return null;
    }

    @Override
    public Void visitConditionalExpression(final ConditionalExpression node, final Void ignored) {
        startNode(node);
        node.getCondition().acceptVisitor(this, ignored);

        space(policy.SpaceBeforeConditionalOperatorCondition);
        writeToken(ConditionalExpression.QUESTION_MARK_ROLE);
        space(policy.SpaceAfterConditionalOperatorCondition);

        node.getTrueExpression().acceptVisitor(this, ignored);

        space(policy.SpaceBeforeConditionalOperatorSeparator);
        writeToken(ConditionalExpression.COLON_ROLE);
        space(policy.SpaceAfterConditionalOperatorSeparator);

        node.getFalseExpression().acceptVisitor(this, ignored);

        endNode(node);
        return null;
    }

    @Override
    public Void visitArrayInitializerExpression(final ArrayInitializerExpression node, final Void ignored) {
        startNode(node);
        writeInitializerElements(node.getElements());
        endNode(node);
        return null;
    }

    private void writeInitializerElements(final AstNodeCollection<Expression> elements) {
        if (elements.isEmpty()) {
            writeToken(Roles.LEFT_BRACE);
            writeToken(Roles.RIGHT_BRACE);
            return;
        }

        final boolean wrapElements = policy.ArrayInitializerWrapping == Wrapping.WrapAlways;
        final BraceStyle style = arrayInitializerBraceStyle(wrapElements);

        openBrace(style);

        boolean isFirst = true;

        for (final AstNode node : elements) {
            if (isFirst) {
                if (style == BraceStyle.BannerStyle) {
                    space();
                }
                isFirst = false;
            }
            else {
                comma(node, wrapElements);

                if (wrapElements) {
                    newLine();
                }
            }
            node.acceptVisitor(this, null);
        }

        optionalComma();

        if (wrapElements || style != BraceStyle.BannerStyle) {
            newLine();
        }
        else {
            space();
        }

        closeBrace(style);
    }

    private BraceStyle arrayInitializerBraceStyle(final boolean wrapElements) {
        if (policy.ArrayInitializerBraceStyle != BraceStyle.DoNotChange) {
            return policy.ArrayInitializerBraceStyle;
        }

        return wrapElements ? BraceStyle.NextLine : BraceStyle.BannerStyle;
    }

    @Override
    @SuppressWarnings("DuplicatedCode")
    public Void visitObjectCreationExpression(final ObjectCreationExpression node, final Void ignored) {
        startNode(node);

        final Expression target = node.getTarget();

        if (target != null && !target.isNull()) {
            target.acceptVisitor(this, ignored);
            writeToken(Roles.DOT);
        }

        writeKeyword(ObjectCreationExpression.NEW_KEYWORD_ROLE);
        writeConstructorTypeArguments(node);
        node.getType().acceptVisitor(this, ignored);
        space(policy.SpaceBeforeNewParentheses);
        writeCommaSeparatedListInParenthesis(node.getArguments(), newSpacing());
        endNode(node);
        return null;
    }

    @Override
    @SuppressWarnings("DuplicatedCode")
    public Void visitAnonymousObjectCreationExpression(final AnonymousObjectCreationExpression node, final Void ignored) {
        startNode(node);

        final Expression target = node.getTarget();

        if (target != null && !target.isNull()) {
            target.acceptVisitor(this, ignored);
            writeToken(Roles.DOT);
        }

        writeKeyword(ObjectCreationExpression.NEW_KEYWORD_ROLE);
        writeConstructorTypeArguments(node);
        node.getType().acceptVisitor(this, ignored);
        space(policy.SpaceBeforeNewParentheses);
        writeCommaSeparatedListInParenthesis(node.getArguments(), newSpacing());
        node.getTypeDeclaration().acceptVisitor(new JavaOutputVisitor(output, settings), ignored);
        endNode(node);
        return null;
    }

    @Override
    public Void visitWildcardType(final WildcardType node, final Void ignored) {
        startNode(node);
        writeTypeAnnotations(node.getChildrenByRole(Roles.ANNOTATION));
        writeToken(WildcardType.WILDCARD_TOKEN_ROLE);

        final AstNodeCollection<AstType> extendsBounds = node.getExtendsBounds();

        if (!extendsBounds.isEmpty()) {
            space();
            writeKeyword(WildcardType.EXTENDS_KEYWORD_ROLE);
            writePipeSeparatedList(extendsBounds);
        }
        else {
            final AstNodeCollection<AstType> superBounds = node.getSuperBounds();

            if (!superBounds.isEmpty()) {
                space();
                writeKeyword(WildcardType.SUPER_KEYWORD_ROLE);
                writePipeSeparatedList(superBounds);
            }
        }

        endNode(node);
        return null;
    }

    @Override
    public Void visitMethodGroupExpression(final MethodGroupExpression node, final Void ignored) {
        startNode(node);
        node.getTarget().acceptVisitor(this, ignored);
        writeToken(MethodGroupExpression.DOUBLE_COLON_ROLE);
        space(policy.SpaceInNamedArgumentAfterDoubleColon);
        writeTypeArguments(node.getTypeArguments());

        if (isKeyword(node.getMethodName())) {
            writeKeyword(node.getMethodName(), node.getMethodNameToken().getRole());
        }
        else {
            node.getMethodNameToken().acceptVisitor(this, null);
        }

        endNode(node);
        return null;
    }

    @Override
    @SuppressWarnings("DuplicatedCode")
    public Void visitEnumValueDeclaration(final EnumValueDeclaration node, final Void ignored) {
        startNode(node);
        writeAnnotations(node.getAnnotations(), true);
        writeIdentifier(node.getNameToken(), node.getName());

        final AstNodeCollection<Expression> arguments = node.getArguments();

        if (!arguments.isEmpty()) {
            writeCommaSeparatedListInParenthesis(arguments, policy.SpaceWithinEnumDeclarationParentheses);
        }

        final AstNodeCollection<EntityDeclaration> members = node.getMembers();
        final TypeDefinition enumType = node.getUserData(Keys.TYPE_DEFINITION);

        if (enumType != null && enumType.isAnonymous() || !members.isEmpty()) {
            final BraceStyle braceStyle = policy.AnonymousClassBraceStyle;

            openBrace(braceStyle, policy.IndentClassBody);
            writeMembers(node.getMembers());
            closeBrace(braceStyle, policy.IndentClassBody);
        }

        boolean isLast = true;

        for (AstNode next = node.getNextSibling(); next != null; next = next.getNextSibling()) {
            if (next.getRole() == Roles.TYPE_MEMBER) {
                if (next instanceof EnumValueDeclaration) {
                    isLast = false;
                }
                break;
            }
        }

        if (isLast) {
            semicolon();
        }
        else {
            comma(node.getNextSibling());
        }

        endNode(node);
        return null;
    }

    @Override
    public Void visitAssertStatement(final AssertStatement node, final Void ignored) {
        startNode(node);
        writeKeyword(AssertStatement.ASSERT_KEYWORD_ROLE);
        space();
        node.getCondition().acceptVisitor(this, ignored);

        final Expression message = node.getMessage();

        if (message != null && !message.isNull()) {
            space();
            writeToken(Roles.COLON);
            space();
            message.acceptVisitor(this, ignored);
        }

        semicolon();
        endNode(node);
        return null;
    }

    @Override
    public Void visitLambdaExpression(final LambdaExpression node, final Void ignored) {
        startNode(node);

        if (lambdaNeedsParenthesis(node)) {
            writeCommaSeparatedListInParenthesis(node.getParameters(), methodDeclarationSpacing());
        }
        else {
            node.getParameters().firstOrNullObject().acceptVisitor(this, ignored);
        }

        space();
        writeToken(LambdaExpression.ARROW_ROLE);

        if (!(node.getBody() instanceof BlockStatement)) {
            space();
        }

        writeLambdaBody(node, ignored);
        endNode(node);

        return null;
    }

    private void writeLambdaBody(final LambdaExpression node, final Void ignored) {
        final MethodDefinition method = node.getUserData(Keys.LAMBDA_METHOD);

        final LineNumberTableAttribute lineNumberTable = SourceAttribute.find(
            AttributeNames.LineNumberTable,
            method != null ? method.getSourceAttributes()
                           : Collections.<SourceAttribute>emptyList()
        );

        final OffsetToLineNumberConverter enclosing =
            lineNumberTable != null ? formatter.replaceLineNumberOffsets(new LineNumberTableConverter(lineNumberTable))
                                    : null;

        node.getBody().acceptVisitor(this, ignored);

        if (enclosing != null) {
            formatter.replaceLineNumberOffsets(enclosing);
        }
    }

    private static boolean lambdaNeedsParenthesis(final LambdaExpression lambda) {
        return lambda.getParameters().size() != 1 ||
               !lambda.getParameters().firstOrNullObject().getType().isNull();
    }

    @Override
    public Void visitArrayCreationExpression(final ArrayCreationExpression node, final Void ignored) {
        startNode(node);

        boolean needType = true;

        // noinspection RedundantIfStatement
        if (node.getDimensions().isEmpty() &&
            node.getType() != null &&
            !hasAnnotatedDimensions(node) &&
            !node.getType().hasTypeAnnotations() &&
            !isInitializerOfGenericArray(node) &&
            (node.getParent() instanceof ArrayInitializerExpression ||
             node.getParent() instanceof VariableInitializer)) {

            needType = false;
        }

        if (needType) {
            writeKeyword(ArrayCreationExpression.NEW_KEYWORD_ROLE);
            node.getType().acceptVisitor(this, ignored);

            final Iterator<ArraySpecifier> dimensionSpecifiers = node.getDimensionSpecifiers().iterator();

            for (final Expression dimension : node.getDimensions()) {
                if (dimensionSpecifiers.hasNext()) {
                    final ArraySpecifier specifier = dimensionSpecifiers.next();

                    startNode(specifier);
                    writeArraySpecifierAnnotations(specifier);
                    endNode(specifier);
                }

                writeBracketed(dimension);
            }

            for (final ArraySpecifier specifier : node.getAdditionalArraySpecifiers()) {
                specifier.acceptVisitor(this, ignored);
            }

            if (node.getInitializer() != null && !node.getInitializer().isNull()) {
                space();
            }
        }

        node.getInitializer().acceptVisitor(this, ignored);
        endNode(node);
        return null;
    }

    private static boolean hasAnnotatedDimensions(final ArrayCreationExpression node) {
        for (final ArraySpecifier specifier : node.getAdditionalArraySpecifiers()) {
            if (!specifier.getChildrenByRole(Roles.ANNOTATION).isEmpty()) {
                return true;
            }
        }

        return false;
    }

    /** Tells whether the creation initializes a variable whose array type has type arguments, as the shorthand of the initializer would then create a generic array, which is not allowed. */
    private static boolean isInitializerOfGenericArray(final ArrayCreationExpression node) {
        final AstNode declaration = node.getParent() instanceof VariableInitializer ? node.getParent().getParent() : null;
        final AstType declared = declaredTypeOf(declaration);

        return declared != null && hasTypeArguments(declared);
    }

    private static AstType declaredTypeOf(final AstNode declaration) {
        if (declaration instanceof FieldDeclaration) {
            return ((FieldDeclaration) declaration).getReturnType();
        }

        return declaration instanceof VariableDeclarationStatement ? ((VariableDeclarationStatement) declaration).getType() : null;
    }

    private static boolean hasTypeArguments(final AstType type) {
        for (final AstNode node : type.getDescendantsAndSelf()) {
            if (!node.getChildrenByRole(Roles.TYPE_ARGUMENT).isEmpty()) {
                return true;
            }
        }

        return false;
    }

    @Override
    public Void visitAssignmentExpression(final AssignmentExpression node, final Void ignored) {
        startNode(node);
        node.getLeft().acceptVisitor(this, ignored);
        space(policy.SpaceAroundAssignment);
        writeToken(AssignmentExpression.getOperatorRole(node.getOperator()));
        space(policy.SpaceAroundAssignment);
        node.getRight().acceptVisitor(this, ignored);
        endNode(node);
        return null;
    }

    @Override
    public Void visitForStatement(final ForStatement node, final Void ignored) {
        startNode(node);
        writeKeyword(ForStatement.FOR_KEYWORD_ROLE);
        space(policy.SpaceBeforeForParentheses);
        leftParenthesis();
        space(policy.SpacesWithinForParentheses);

        writeCommaSeparatedList(node.getInitializers());
        space(policy.SpaceBeforeForSemicolon);
        writeToken(Roles.SEMICOLON);
        space(policy.SpaceAfterForSemicolon);

        node.getCondition().acceptVisitor(this, ignored);
        space(policy.SpaceBeforeForSemicolon);
        writeToken(Roles.SEMICOLON);

        if (any(node.getIterators())) {
            space(policy.SpaceAfterForSemicolon);
            writeCommaSeparatedList(node.getIterators());
        }

        space(policy.SpacesWithinForParentheses);
        rightParenthesis();
        writeEmbeddedStatement(node.getEmbeddedStatement());
        endNode(node);
        return null;
    }

    @Override
    public Void visitForEachStatement(final ForEachStatement node, final Void ignored) {
        startNode(node);
        writeKeyword(ForEachStatement.FOR_KEYWORD_ROLE);
        space(policy.SpaceBeforeForeachParentheses);
        leftParenthesis();
        space(policy.SpacesWithinForeachParentheses);
        writeModifiers(node.getChildrenByRole(EntityDeclaration.MODIFIER_ROLE));
        node.getVariableType().acceptVisitor(this, ignored);
        space();
        node.getVariableNameToken().acceptVisitor(this, ignored);
        space();
        writeToken(ForEachStatement.COLON_ROLE);
        space();
        node.getInExpression().acceptVisitor(this, ignored);
        space(policy.SpacesWithinForeachParentheses);
        rightParenthesis();
        writeEmbeddedStatement(node.getEmbeddedStatement());
        endNode(node);
        return null;
    }

    @Override
    public Void visitTryCatchStatement(final TryCatchStatement node, final Void ignored) {
        startNode(node);
        writeKeyword(TryCatchStatement.TRY_KEYWORD_ROLE);

        final boolean hasResources = !node.getDeclaredResources().isEmpty() || !node.getExternalResources().isEmpty();
        final List<AstNode> resources = hasResources ? CollectionUtilities.<AstNode>toList(node.getExternalResources()) : Collections.<AstNode>emptyList();

        if (hasResources) {
            resources.addAll(node.getDeclaredResources());
            space(policy.SpaceBeforeUsingParentheses);
            leftParenthesis();
            space(policy.SpacesWithinUsingParentheses);

            for (int i = 0, n = resources.size(); i < n; i++) {
                final AstNode r = resources.get(i);

                if (i != 0) {
                    semicolon();
                    // indent additional resources with 5 spaces, i.e., the length of `try (`.
                    // @formatter:off
                    space(); space(); space(); space(); space();
                    // @formatter:on
                }

                if (r instanceof VariableDeclarationStatement) {
                    writeVariableDeclaration((VariableDeclarationStatement) r, false);
                }
                else {
                    r.acceptVisitor(this, ignored);
                }
            }

            space(policy.SpacesWithinUsingParentheses);
            rightParenthesis();
        }

        node.getTryBlock().acceptVisitor(this, ignored);

        for (final CatchClause catchClause : node.getCatchClauses()) {
            catchClause.acceptVisitor(this, ignored);
        }

        if (!node.getFinallyBlock().isNull()) {
            writeKeyword(TryCatchStatement.FINALLY_KEYWORD_ROLE);
            node.getFinallyBlock().acceptVisitor(this, ignored);
        }

        endNode(node);
        return null;
    }

    @Override
    public Void visitGotoStatement(final GotoStatement node, final Void ignored) {
        startNode(node);
        writeKeyword(GotoStatement.GOTO_KEYWORD_ROLE);
        writeIdentifier(node.getLabel(), Roles.LABEL);
        semicolon();
        endNode(node);
        return null;
    }

    @Override
    public Void visitParenthesizedExpression(final ParenthesizedExpression node, final Void ignored) {
        startNode(node);
        leftParenthesis();
        space(policy.SpacesWithinParentheses);
        node.getExpression().acceptVisitor(this, ignored);
        space(policy.SpacesWithinParentheses);
        rightParenthesis();
        endNode(node);
        return null;
    }

    @Override
    public Void visitSynchronizedStatement(final SynchronizedStatement node, final Void ignored) {
        startNode(node);
        writeKeyword(SynchronizedStatement.SYNCHRONIZED_KEYWORD_ROLE);
        space(policy.SpaceBeforeSynchronizedParentheses);
        leftParenthesis();
        space(policy.SpacesWithinSynchronizedParentheses);
        node.getExpression().acceptVisitor(this, ignored);
        space(policy.SpacesWithinSynchronizedParentheses);
        rightParenthesis();
        writeEmbeddedStatement(node.getEmbeddedStatement());
        endNode(node);
        return null;
    }

    // <editor-fold defaultstate="collapsed" desc="Utility Methods">

    public static String convertCharacter(final char ch) {
        switch (ch) {
            case '\\':
                return "\\\\";
            case '\0':
                return "\u0000";
            case '\b':
                return "\\b";
            case '\f':
                return "\\f";
            case '\n':
                return "\\n";
            case '\r':
                return "\\r";
            case '\t':
                return "\\t";
            case '"':
                return "\\\"";

            default:
                if (ch >= 192 ||
                    Character.isISOControl(ch) ||
                    Character.isSurrogate(ch) ||
                    Character.isWhitespace(ch) && ch != ' ') {

                    return format("\\u%1$04x", (int) ch);
                }
                else {
                    return String.valueOf(ch);
                }
        }
    }

    public static String escapeUnicode(final String s) {
        StringBuilder sb = null;

        for (int i = 0, n = s.length(); i < n; i++) {
            final char ch = s.charAt(i);

            if (ch >= 192 ||
                Character.isISOControl(ch) ||
                Character.isSurrogate(ch) ||
                Character.isWhitespace(ch) && ch != ' ') {

                if (sb == null) {
                    sb = new StringBuilder(Math.max(16, s.length()));

                    if (i > 0) {
                        sb.append(s, 0, i);
                    }
                }

                sb.append(format("\\u%1$04x", (int) ch));
            }
            else {
                if (sb != null) {
                    sb.append(ch);
                }
            }
        }

        return sb != null ? sb.toString() : s;
    }

    // </editor-fold>

    private static final class ParenthesisSpacing {
        private final boolean within;
        private final boolean whenEmpty;
        private final boolean beforeComma;
        private final boolean afterComma;

        private ParenthesisSpacing(
            final boolean within,
            final boolean whenEmpty,
            final boolean beforeComma,
            final boolean afterComma) {

            this.within = within;
            this.whenEmpty = whenEmpty;
            this.beforeComma = beforeComma;
            this.afterComma = afterComma;
        }
    }

    // <editor-fold defaultstate="collapsed" desc="LastWritten Enum">

    enum LastWritten {
        Whitespace,
        Other,
        KeywordOrIdentifier,
        Plus,
        Minus,
        Ampersand,
        QuestionMark,
        Division,
        Operator,
        Delimiter,
        LeftParenthesis
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Keywords">

    private static final String[] KEYWORDS = {
        "abstract",
        "assert",
        "boolean",
        "break",
        "byte",
        "case",
        "catch",
        "char",
        "class",
        "const",
        "continue",
        "default",
        "do",
        "double",
        "else",
        "enum",
        "extends",
        "final",
        "finally",
        "float",
        "for",
        "goto",
        "if",
        "implements",
        "import",
        "instanceof",
        "int",
        "interface",
        "long",
        "native",
        "new",
        "package",
        "private",
        "protected",
        "public",
        "return",
        "short",
        "static",
        "strictfp",
        "super",
        "switch",
        "synchronized",
        "this",
        "throw",
        "throws",
        "transient",
        "try",
        "void",
        "volatile",
        "while"
    };

    public static boolean isKeyword(final String identifier) {
        return ArrayUtilities.contains(KEYWORDS, identifier);
    }

    @SuppressWarnings("UnusedParameters")
    public static boolean isKeyword(final String identifier, final AstNode context) {
        return ArrayUtilities.contains(KEYWORDS, identifier);
    }

    // </editor-fold>
}
