/*
 * CaseLabel.java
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

import com.strobel.decompiler.patterns.INode;
import com.strobel.decompiler.patterns.Match;
import com.strobel.decompiler.patterns.Role;

public class CaseLabel extends AstNode {
    public static final TokenRole CASE_KEYWORD_ROLE = new TokenRole("case", TokenRole.FLAG_KEYWORD);
    public static final TokenRole DEFAULT_KEYWORD_ROLE = new TokenRole("default", TokenRole.FLAG_KEYWORD);

    public static final TokenRole WHEN_KEYWORD_ROLE = new TokenRole("when", TokenRole.FLAG_KEYWORD);
    public static final Role<Expression> GUARD_ROLE = new Role<>("Guard", Expression.class, Expression.NULL);

    public CaseLabel() {
    }

    public CaseLabel(final Expression value) {
        setExpression(value);
    }

    @Override
    public NodeType getNodeType() {
        return NodeType.UNKNOWN;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Role<? extends CaseLabel> getRole() {
        return (Role<? extends CaseLabel>) super.getRole();
    }

    public final JavaTokenNode getColonToken() {
        return getChildByRole(Roles.COLON);
    }

    public final ParameterDeclaration getPattern() {
        return getChildByRole(Roles.PARAMETER);
    }

    public final void setPattern(final ParameterDeclaration pattern) {
        addChild(pattern, Roles.PARAMETER);
    }

    /** Returns the {@code when} condition of a guarded pattern label, or a null node. */
    public final Expression getGuard() {
        return getChildByRole(GUARD_ROLE);
    }

    public final void setGuard(final Expression guard) {
        setChildByRole(GUARD_ROLE, guard);
    }

    public final Expression getExpression() {
        return getChildByRole(Roles.EXPRESSION);
    }

    public final void setExpression(final Expression value) {
        setChildByRole(Roles.EXPRESSION, value);
    }

    @Override
    public <T, R> R acceptVisitor(final IAstVisitor<? super T, ? extends R> visitor, final T data) {
        return visitor.visitCaseLabel(this, data);
    }

    @Override
    public boolean matches(final INode other, final Match match) {
        return other instanceof CaseLabel &&
               !other.isNull() &&
               getChildrenByRole(Roles.PARAMETER).matches(((CaseLabel) other).getChildrenByRole(Roles.PARAMETER), match) &&
               getExpression().matches(((CaseLabel) other).getExpression(), match) &&
               getGuard().matches(((CaseLabel) other).getGuard(), match);
    }
}
