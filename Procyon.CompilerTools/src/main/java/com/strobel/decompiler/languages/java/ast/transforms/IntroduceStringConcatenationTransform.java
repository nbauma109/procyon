/*
 * IntroduceStringConcatenationTransform.java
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

import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.assembler.metadata.ParameterDefinition;
import com.strobel.assembler.metadata.JvmType;
import com.strobel.assembler.metadata.CommonTypeReferences;
import com.strobel.assembler.metadata.DynamicCallSite;
import com.strobel.assembler.metadata.MethodReference;
import com.strobel.assembler.metadata.MemberReference;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.core.StringUtilities;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.patterns.INode;
import com.strobel.decompiler.patterns.Match;
import com.strobel.decompiler.patterns.OptionalNode;
import com.strobel.decompiler.patterns.TypedExpression;
import com.strobel.decompiler.semantics.ResolveResult;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.strobel.core.CollectionUtilities.*;

public class IntroduceStringConcatenationTransform extends ContextTrackingVisitor<Void> {
    private static final char ARGUMENT_MARKER = '\u0001';
    private static final char CONSTANT_MARKER = '\u0002';

    private final INode _stringBuilderArgumentPattern;

    public IntroduceStringConcatenationTransform(final DecompilerContext context) {
        super(context);

        _stringBuilderArgumentPattern = new OptionalNode(
            new TypedExpression(
                "firstArgument",
                CommonTypeReferences.String,
                new JavaResolver(context)
            )
        );
    }

    @Override
    public Void visitInlinedBytecode(final InlinedBytecodeExpression node, final Void data) {
        super.visitInlinedBytecode(node, data);

        if (!(node.getParent() instanceof InvocationExpression)) {
            return null;
        }

        final InvocationExpression parent = (InvocationExpression) node.getParent();
        final BytecodeConstant operandConstant = firstOrDefault(ofType(node.getOperands(), BytecodeConstant.class));
        final Object operand = operandConstant != null ? operandConstant.getConstantValue() : null;

        if (!(operand instanceof DynamicCallSite)) {
            return null;
        }

        final DynamicCallSite callSite = (DynamicCallSite) operand;
        final AstNodeCollection<Expression> arguments = parent.getArguments();
        final MethodReference bootstrapMethod = callSite.getBootstrapMethod();

        if ("java/lang/invoke/StringConcatFactory".equals(bootstrapMethod.getDeclaringType().getInternalName())) {
            // The arguments come after this node, and are not visited once the call which holds them is replaced.
            for (final Expression argument : toList(arguments)) {
                argument.acceptVisitor(this, data);
            }

            if ("makeConcat".equals(bootstrapMethod.getName())) {
                handleIndyConcat(parent, callSite, arguments);
            }
            else if ("makeConcatWithConstants".equals(bootstrapMethod.getName())) {
                handleIndyConcatWithConstants(parent, callSite, arguments);
            }
        }

        return null;
    }

    private void handleIndyConcat(final InvocationExpression parent,
                                  final DynamicCallSite callSite,
                                  final AstNodeCollection<Expression> arguments) {
        if (arguments.isEmpty()) {
            return;
        }

        final List<Expression> operands = new ArrayList<>(arguments);

        typeLiterals(operands, callSite.getMethodType().getParameters());
        convertOperands(operands, callSite.getMethodType().getParameters());

        Expression concatenation = null;

        if (needsLeadingString(operands)) {
            concatenation = new PrimitiveExpression(Expression.MYSTERY_OFFSET, "");
        }

        for (int i = 0, n = operands.size(); i < n; i++) {
            final Expression operand = operands.get(i);

            operand.remove();

            concatenation = concatenation != null ? concatenate(concatenation, operand)
                                                  : operand;
        }

        parent.replaceWith(concatenation);
    }

    /** A character constant passed as an int concatenates as a number. */
    private static void numberCharacterLiteral(final PrimitiveExpression literal, final ParameterDefinition parameter) {
        final JvmType taken = parameter.getParameterType().getSimpleType();

        if (literal.getValue() instanceof Character && taken != JvmType.Character && isIntegral(taken)) {
            literal.setValue((int) (Character) literal.getValue());
        }
    }

    /**
     * Writes constants as the call site takes them: the bytecode does not tell a character or a
     * boolean constant from a number, and they do not concatenate alike.
     */
    private static void typeLiterals(final List<Expression> operands, final List<ParameterDefinition> parameters) {
        for (int i = 0, n = Math.min(operands.size(), parameters.size()); i < n; i++) {
            final Expression operand = operands.get(i);

            if (operand instanceof PrimitiveExpression) {
                numberCharacterLiteral((PrimitiveExpression) operand, parameters.get(i));
            }

            if (!(operand instanceof PrimitiveExpression) ||
                !(((PrimitiveExpression) operand).getValue() instanceof Number)) {

                continue;
            }

            final PrimitiveExpression literal = (PrimitiveExpression) operand;
            final int value = ((Number) literal.getValue()).intValue();
            final JvmType type = parameters.get(i).getParameterType().getSimpleType();

            if (type == JvmType.Character) {
                literal.setValue((char) value);
            }
            else if (type == JvmType.Boolean) {
                literal.setValue(value != 0);
            }
        }
    }

    /**
     * Converts the operands which are not literals to the type the call site takes them as: a character
     * passed as an int concatenates as a number, and an int passed as a character as a letter.
     */
    private void convertOperands(final List<Expression> operands, final List<ParameterDefinition> parameters) {
        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

        if (astBuilder == null) {
            return;
        }

        final JavaResolver resolver = new JavaResolver(context);

        for (int i = 0, n = Math.min(operands.size(), parameters.size()); i < n; i++) {
            final Expression operand = operands.get(i);
            final TypeReference conversion = conversionFor(operand, parameters.get(i), resolver);

            if (conversion != null) {
                operand.remove();
                operands.set(i, new CastExpression(astBuilder.convertType(conversion), operand));
            }
        }
    }

    /** The type an operand has to be cast to, or {@code null} when it is a literal or already as the call site takes it. */
    private static TypeReference conversionFor(final Expression operand, final ParameterDefinition parameter, final JavaResolver resolver) {
        final ResolveResult resolved = operand instanceof PrimitiveExpression ? null : resolver.apply(operand);

        if (resolved == null || resolved.getType() == null) {
            return null;
        }

        final JvmType actual = resolved.getType().getSimpleType();
        final JvmType taken = parameter.getParameterType().getSimpleType();

        if (taken == JvmType.Character && actual != JvmType.Character && isIntegral(actual)) {
            return BuiltinTypes.Character;
        }

        if (isIntegral(taken) && taken != JvmType.Character && actual == JvmType.Character) {
            return BuiltinTypes.Integer;
        }

        return null;
    }

    private static boolean isIntegral(final JvmType type) {
        return type == JvmType.Byte || type == JvmType.Short || type == JvmType.Integer || type == JvmType.Character;
    }

    private void handleIndyConcatWithConstants(final InvocationExpression parent,
                                               final DynamicCallSite callSite,
                                               final AstNodeCollection<Expression> arguments) {
        final ArrayDeque<Object> constants = new ArrayDeque<>(callSite.getBootstrapArguments());
        final List<Expression> typedArguments = new ArrayList<>(arguments != null ? arguments : Collections.<Expression>emptyList());

        if (!(constants.peekFirst() instanceof String)) {
            return;
        }

        // The operands concatenate as the call site takes them, as they do without a recipe.
        final List<ParameterDefinition> parameters = callSite.getMethodType().getParameters();

        if (typedArguments.size() == parameters.size()) {
            typeLiterals(typedArguments, parameters);
            convertOperands(typedArguments, parameters);
        }

        final ArrayDeque<Expression> formalArguments = new ArrayDeque<>(typedArguments);

        final List<Expression> operands = new ArrayList<>(Math.max(16, constants.size() + formalArguments.size()));

        final String pattern = (String) constants.removeFirst();

        int i = 0;

        while (i < pattern.length()) {
            final int nextMarker = nextMarker(pattern, i);

            if (nextMarker < 0) {
                if (i < pattern.length()) {
                    operands.add(new PrimitiveExpression(Expression.MYSTERY_OFFSET, pattern.substring(i)));
                }
                break;
            }

            if (nextMarker > i) {
                operands.add(new PrimitiveExpression(Expression.MYSTERY_OFFSET, pattern.substring(i, nextMarker)));
            }

            if (pattern.charAt(nextMarker) == CONSTANT_MARKER) {
                if (constants.isEmpty()) {
                    return;
                }
                operands.add(new PrimitiveExpression(Expression.MYSTERY_OFFSET, constants.removeFirst()));
            }
            else {
                if (formalArguments.isEmpty()) {
                    return;
                }
                operands.add(formalArguments.removeFirst());
            }

            i = nextMarker + 1;
        }

        if (operands.isEmpty() || !constants.isEmpty() || !formalArguments.isEmpty()) {
            return; // FAIL.
        }

        if (needsLeadingString(operands)) {
            operands.add(0, new PrimitiveExpression(Expression.MYSTERY_OFFSET, ""));
        }

        Expression concatenation = operands.get(0);

        concatenation.remove();

        for (int j = 1, n = operands.size(); j < n; j++) {
            final Expression operand = operands.get(j);
            operand.remove();
            concatenation = concatenate(concatenation, operand);
        }

        parent.replaceWith(concatenation);
    }

    /** Simplifies conversions only after deciding how to group the operands of the concatenation. */
    private Expression concatenate(final Expression left, final Expression right) {
        final JavaResolver resolver = new JavaResolver(context);
        final Expression simplifiedRight = withoutValueOf(right, left, false, resolver);
        final Expression simplifiedLeft = withoutValueOf(left, simplifiedRight, true, resolver);
        return new BinaryOperatorExpression(simplifiedLeft, BinaryOperatorType.ADD, simplifiedRight);
    }

    private static Expression withoutValueOf(final Expression operand, final Expression other, final boolean first,
                                             final JavaResolver resolver) {
        final MethodReference method = stringValueOf(operand);
        if (method == null) {
            return operand;
        }
        final Expression argument = ((InvocationExpression) operand).getArguments().firstOrNullObject();
        final ResolveResult actual = resolver.apply(argument);
        final ResolveResult adjacent = resolver.apply(other);
        if (actual == null || actual.getType() == null || adjacent == null || adjacent.getType() == null) {
            return operand;
        }
        // Keep a string operand so that the first plus cannot become numeric addition. Also avoid
        // turning a runtime concatenation into an interned compile-time constant.
        if (!isString(actual.getType()) && !isString(adjacent.getType()) ||
            isConstantOperand(argument, actual, resolver) && isConstantOperand(other, adjacent, resolver)) {
            return operand;
        }
        final TypeReference parameter = method.getParameters().get(0).getParameterType();
        if (!sameStringConversion(parameter, actual.getType(), first)) {
            return operand;
        }
        argument.remove();
        return argument;
    }

    /** The resolver folds primitive arithmetic but not reconstructed string additions. */
    private static boolean isConstantOperand(final Expression expression, final ResolveResult result,
                                             final JavaResolver resolver) {
        if (result != null && result.isCompileTimeConstant()) {
            return true;
        }
        if (!(expression instanceof BinaryOperatorExpression)) {
            return false;
        }
        final BinaryOperatorExpression binary = (BinaryOperatorExpression) expression;
        final Expression left = binary.getLeft();
        final Expression right = binary.getRight();
        return isConstantOperand(left, resolver.apply(left), resolver) &&
               isConstantOperand(right, resolver.apply(right), resolver);
    }

    private static MethodReference stringValueOf(final Expression operand) {
        if (!(operand instanceof InvocationExpression)) {
            return null;
        }
        final InvocationExpression call = (InvocationExpression) operand;
        final MemberReference member = call.getUserData(Keys.MEMBER_REFERENCE);
        if (!(member instanceof MethodReference) || call.getArguments().size() != 1) {
            return null;
        }
        final MethodReference method = (MethodReference) member;
        if (!"valueOf".equals(method.getName()) || !isString(method.getDeclaringType()) || method.getParameters().size() != 1) {
            return null;
        }
        return method;
    }

    private static boolean isString(final TypeReference type) {
        return CommonTypeReferences.String.isEquivalentTo(type);
    }

    /** The char-array overload, unboxing, and widening conversions can change the resulting text.
     * An Object conversion on the left can also call toString before the right operand is evaluated. */
    private static boolean sameStringConversion(final TypeReference parameter, final TypeReference actual, final boolean first) {
        if (CommonTypeReferences.Object.isEquivalentTo(parameter)) {
            return !actual.isPrimitive() && (!first || isString(actual));
        }
        if (!parameter.isPrimitive() || !actual.isPrimitive()) {
            return false;
        }
        final JvmType taken = parameter.getSimpleType();
        final JvmType supplied = actual.getSimpleType();
        return taken == supplied || taken == JvmType.Integer && (supplied == JvmType.Byte || supplied == JvmType.Short);
    }

    /**
     * Tells whether an empty string has to start a concatenation for it to yield a string.  A single
     * operand needs one unless it is a literal: even a {@code String} may be {@code null}.
     */
    private boolean needsLeadingString(final List<Expression> operands) {
        if (operands.size() == 1) {
            final Expression operand = operands.get(0);

            return !(operand instanceof PrimitiveExpression &&
                     ((PrimitiveExpression) operand).getValue() instanceof String);
        }

        return !anyIsString(operands, 0, 2);
    }

    private static int nextMarker(final String pattern, final int start) {
        if (start < 0 || start >= pattern.length()) {
            return -1;
        }

        final int aNext = pattern.indexOf(ARGUMENT_MARKER, start);
        final int cNext = pattern.indexOf(CONSTANT_MARKER, start);

        return aNext < 0 ? cNext
                         : cNext < 0 ? aNext : Math.min(aNext, cNext);
    }

    @Override
    public Void visitObjectCreationExpression(final ObjectCreationExpression node, final Void data) {
        final AstNodeCollection<Expression> arguments = node.getArguments();

        if (arguments.isEmpty() ||
            arguments.hasSingleElement()) {

            final Expression firstArgument;

            if (arguments.hasSingleElement()) {
                final Match m = _stringBuilderArgumentPattern.match(arguments.firstOrNullObject());

                if (!m.success()) {
                    return super.visitObjectCreationExpression(node, data);
                }

                firstArgument = firstOrDefault(m.<Expression>get("firstArgument"));
            }
            else {
                firstArgument = null;
            }

            final TypeReference typeReference = node.getType().toTypeReference();

            if (typeReference != null &&
                isStringBuilder(typeReference)) {

                convertStringBuilderToConcatenation(node, firstArgument);
            }
        }

        return super.visitObjectCreationExpression(node, data);
    }

    private boolean isStringBuilder(final TypeReference typeReference) {
        if (CommonTypeReferences.StringBuilder.isEquivalentTo(typeReference)) {
            return true;
        }

        return context.getCurrentType() != null &&
               context.getCurrentType().getCompilerMajorVersion() < 49 &&
               CommonTypeReferences.StringBuffer.isEquivalentTo(typeReference);
    }

    private void convertStringBuilderToConcatenation(final ObjectCreationExpression node, final Expression firstArgument) {
        if (node.getParent() == null || node.getParent().getParent() == null) {
            return;
        }

        final ArrayList<Expression> operands = new ArrayList<>();

        if (firstArgument != null) {
            operands.add(firstArgument);
        }

        AstNode current;
        AstNode parent;

        for (current = node.getParent(), parent = current.getParent();
             current instanceof MemberReferenceExpression && parent instanceof InvocationExpression && parent.getParent() != null;
             current = parent.getParent(), parent = current.getParent()) {

            final String memberName = ((MemberReferenceExpression) current).getMemberName();
            final AstNodeCollection<Expression> arguments = ((InvocationExpression) parent).getArguments();

            if (StringUtilities.equals(memberName, "append") && arguments.size() == 1) {
                operands.add(arguments.firstOrNullObject());
            }
            else {
                break;
            }
        }

        if (operands.size() > 1 &&
            anyIsString(operands.subList(0, 2)) &&
            current instanceof MemberReferenceExpression &&
            parent instanceof InvocationExpression &&
            !(parent.getParent() instanceof ExpressionStatement) &&
            StringUtilities.equals(((MemberReferenceExpression) current).getMemberName(), "toString") &&
            ((InvocationExpression) parent).getArguments().isEmpty()) {

            for (final Expression operand : operands) {
                operand.remove();
            }

            Expression concatenation = concatenate(operands.get(0), operands.get(1));

            for (int i = 2; i < operands.size(); i++) {
                concatenation = concatenate(concatenation, operands.get(i));
            }

            parent.replaceWith(concatenation);
        }
    }

    private boolean anyIsString(final List<Expression> expressions) {
        return anyIsString(expressions, 0, expressions.size());
    }

    @SuppressWarnings("SameParameterValue")
    private boolean anyIsString(final List<Expression> expressions, final int start, final int end) {
        final JavaResolver resolver = new JavaResolver(context);

        for (int i = start, n = Math.min(expressions.size(), end); i < n; i++) {
            final ResolveResult result = resolver.apply(expressions.get(i));

            if (result != null &&
                result.getType() != null &&
                CommonTypeReferences.String.isEquivalentTo(result.getType())) {

                return true;
            }
        }

        return false;
    }
}
