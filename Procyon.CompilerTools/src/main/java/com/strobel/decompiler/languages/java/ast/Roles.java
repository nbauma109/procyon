/*
 * Roles.java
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

import com.strobel.decompiler.patterns.Role;

public final class Roles {
    public static final Role<AstNode> Root = AstNode.ROOT_ROLE;

    ////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
    // Common Roles                                                                                                       //
    ////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
    
    public static final Role<AstType> TYPE = new Role<>("Type", AstType.class, AstType.NULL);
    public static final Role<AstType> BASE_TYPE = new Role<>("BaseType", AstType.class, AstType.NULL);
    public static final Role<AstType> IMPLEMENTED_INTERFACE = new Role<>("ImplementedInterface", AstType.class, AstType.NULL);
    public static final Role<AstType> PERMITTED_SUBCLASSES = new Role<>("PermittedSubclasses", AstType.class, AstType.NULL);
    public static final Role<AstType> TYPE_ARGUMENT = new Role<>("TypeArgument", AstType.class, AstType.NULL);
    public static final Role<AstType> EXTENDS_BOUND = new Role<>("ExtendsBound", AstType.class, AstType.NULL);
    public static final Role<AstType> SUPER_BOUND = new Role<>("SuperBound", AstType.class, AstType.NULL);
    public static final Role<TypeParameterDeclaration> TYPE_PARAMETER = new Role<>("TypeParameter", TypeParameterDeclaration.class);
    public static final Role<Expression> ARGUMENT = new Role<>("Argument", Expression.class, Expression.NULL);
    public static final Role<ParameterDeclaration> PARAMETER = new Role<>("Parameter", ParameterDeclaration.class);
    public static final Role<Expression> EXPRESSION = new Role<>("Expression", Expression.class, Expression.NULL);
    public static final Role<Expression> TARGET_EXPRESSION = new Role<>("Target", Expression.class, Expression.NULL);
    public static final Role<Expression> CONDITION = new Role<>("Condition", Expression.class, Expression.NULL);
    public static final Role<Comment> COMMENT = new Role<>("Comment", Comment.class);
    public static final Role<Identifier> LABEL = new Role<>("Label", Identifier.class, Identifier.NULL);
    public static final Role<Identifier> IDENTIFIER = new Role<>("Identifier", Identifier.class, Identifier.NULL);
    public static final Role<Statement> EMBEDDED_STATEMENT = new Role<>("EmbeddedStatement", Statement.class, Statement.NULL);
    public static final Role<BlockStatement> BODY = new Role<>("Body", BlockStatement.class, BlockStatement.NULL);
    public static final Role<Annotation> ANNOTATION = new Role<>("Annotation", Annotation.class);
    public static final Role<VariableInitializer> VARIABLE = new Role<>("Variable", VariableInitializer.class, VariableInitializer.NULL);
    public static final Role<EntityDeclaration> TYPE_MEMBER = new Role<>("TypeMember", EntityDeclaration.class);
    public static final Role<ModuleDeclaration> MODULE = new Role<>("Module", ModuleDeclaration.class, ModuleDeclaration.NULL);
    public static final Role<TypeDeclaration> TOP_LEVEL_TYPE_ROLE = new Role<>("TopLevelType", TypeDeclaration.class, TypeDeclaration.NULL);
    public static final Role<TypeDeclaration> LOCAL_TYPE_DECLARATION = new Role<>("LocalTypeDeclaration", TypeDeclaration.class, TypeDeclaration.NULL);
    public static final Role<AstType> THROWN_TYPE = new Role<>("ThrownType", AstType.class, AstType.NULL);
    public static final Role<PackageDeclaration> PACKAGE = new Role<>("Package", PackageDeclaration.class, PackageDeclaration.NULL);
    public static final Role<NewLineNode> NEW_LINE = new Role<>("NewLine", NewLineNode.class);
    public static final Role<TextNode> TEXT = new Role<>("Text", TextNode.class);

    ////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
    // COMMON TOKENS                                                                                                      //
    ////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
    
    public static final TokenRole LEFT_PARENTHESIS = new TokenRole("(", TokenRole.FLAG_DELIMITER);
    public static final TokenRole RIGHT_PARENTHESIS = new TokenRole(")", TokenRole.FLAG_DELIMITER);
    public static final TokenRole LEFT_BRACKET = new TokenRole("[", TokenRole.FLAG_DELIMITER);
    public static final TokenRole RIGHT_BRACKET = new TokenRole("]", TokenRole.FLAG_DELIMITER);
    public static final TokenRole LEFT_BRACE = new TokenRole("{", TokenRole.FLAG_DELIMITER);
    public static final TokenRole RIGHT_BRACE = new TokenRole("}", TokenRole.FLAG_DELIMITER);
    public static final TokenRole LEFT_CHEVRON = new TokenRole("<", TokenRole.FLAG_DELIMITER);
    public static final TokenRole RIGHT_CHEVRON = new TokenRole(">", TokenRole.FLAG_DELIMITER);
    public static final TokenRole COMMA = new TokenRole(",", TokenRole.FLAG_DELIMITER);
    public static final TokenRole DOT = new TokenRole(".", TokenRole.FLAG_DELIMITER);
    public static final TokenRole SEMICOLON = new TokenRole(";", TokenRole.FLAG_DELIMITER);
    public static final TokenRole COLON = new TokenRole(":", TokenRole.FLAG_DELIMITER);
    public static final TokenRole DOUBLE_COLON = new TokenRole("::", TokenRole.FLAG_DELIMITER);
    public static final TokenRole ASSIGN = new TokenRole("=", TokenRole.FLAG_OPERATOR);
    public static final TokenRole PIPE = new TokenRole("|", TokenRole.FLAG_OPERATOR);
    public static final TokenRole VARARGS = new TokenRole("...", TokenRole.FLAG_DELIMITER);

    ////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////
    // KEYWORD TOKENS                                                                                                     //
    ////////////////////////////////////////////////////////////////////////////////////////////////////////////////////////

    public static final TokenRole DEFAULT_KEYWORD = new TokenRole("default", TokenRole.FLAG_KEYWORD);
    public static final TokenRole PACKAGE_KEYWORD = new TokenRole("package", TokenRole.FLAG_KEYWORD);
    public static final TokenRole ENUM_KEYWORD = new TokenRole("enum", TokenRole.FLAG_KEYWORD);
    public static final TokenRole RECORD_KEYWORD = new TokenRole("record", TokenRole.FLAG_KEYWORD);
    public static final TokenRole INTERFACE_KEYWORD = new TokenRole("interface", TokenRole.FLAG_KEYWORD);
    public static final TokenRole CLASS_KEYWORD = new TokenRole("class", TokenRole.FLAG_KEYWORD);
    public static final TokenRole MODULE_KEYWORD = new TokenRole("module", TokenRole.FLAG_KEYWORD);
    public static final TokenRole ANNOTATION_KEYWORD = new TokenRole("@interface", TokenRole.FLAG_KEYWORD);
    public static final TokenRole EXTENDS_KEYWORD = new TokenRole("extends", TokenRole.FLAG_KEYWORD);
    public static final TokenRole IMPLEMENTS_KEYWORD = new TokenRole("implements", TokenRole.FLAG_KEYWORD);
    public static final TokenRole PERMITS_KEYWORD = new TokenRole("permits", TokenRole.FLAG_KEYWORD);
}
