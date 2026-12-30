/*
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 */

package com.strobel.decompiler.languages.java.ast;

import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.VariableDefinition;
import com.strobel.assembler.metadata.annotations.TypeAnnotation;
import com.strobel.decompiler.ast.AstCode;
import com.strobel.decompiler.ast.AstKeys;
import com.strobel.decompiler.ast.Expression;
import com.strobel.decompiler.ast.Variable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Puts the type annotations of the code of a method on the types which its instructions and local variables name.
 */
final class CodeTypeAnnotations {
    private final TypeAnnotationApplier _applier;
    private final Map<Variable, Set<TypeAnnotation>> _variableAnnotations = new IdentityHashMap<>();
    private final Set<TypeAnnotation> _placed = new HashSet<>();

    /** The annotations of the method whose body is being transformed. */
    private List<TypeAnnotation> _annotations;

    CodeTypeAnnotations(final AstBuilder builder, final MethodDefinition method) {
        _applier = new TypeAnnotationApplier(builder);
        _annotations = TypeAnnotationApplier.codeAnnotations(method);
    }

    /**
     * Moves on to the body of another method, such as that of a lambda.
     *
     * @return the annotations to {@link #leave(List) return to} afterwards.
     */
    List<TypeAnnotation> enter(final MethodDefinition method) {
        final List<TypeAnnotation> enclosing = _annotations;

        _annotations = method != null ? TypeAnnotationApplier.codeAnnotations(method)
                                      : Collections.<TypeAnnotation>emptyList();
        return enclosing;
    }

    void leave(final List<TypeAnnotation> enclosing) {
        _annotations = enclosing;
    }

    /**
     * Older compilers, such as that of Java 8, place the annotations of a cast or of an {@code instanceof} test where the
     * computation of its operand starts, rather than on the instruction. They have to be claimed before the operand is
     * transformed, so that a cast within it does not take them.
     */
    List<TypeAnnotation> claimOperandStart(final Expression byteCode) {
        final AstCode code = byteCode.getCode();

        if (_annotations.isEmpty() || code != AstCode.CheckCast && code != AstCode.InstanceOf) {
            return Collections.emptyList();
        }

        final int target = code == AstCode.CheckCast ? TypeAnnotation.CAST : TypeAnnotation.INSTANCEOF;
        final int start = expressionStart(byteCode);
        final List<TypeAnnotation> claimed = new ArrayList<>();

        for (final TypeAnnotation annotation : _annotations) {
            if (annotation.getTargetType() == target &&
                annotation.getIndex() == 0 &&
                annotation.getOffset() == start &&
                start < byteCode.getOffset() &&
                _placed.add(annotation)) {

                claimed.add(annotation);
            }
        }

        return claimed;
    }

    /** Puts the annotations of an instruction, and those claimed for it, on the type which its expression names. */
    void annotate(final AstNode node, final Expression byteCode, final List<TypeAnnotation> claimed) {
        for (final TypeAnnotation annotation : claimed) {
            place(node, annotation);
        }

        if (_annotations.isEmpty()) {
            return;
        }

        final Integer newOffset = byteCode.getUserData(AstKeys.NEW_OFFSET);
        final int offset = newOffset != null ? newOffset : byteCode.getOffset();

        // The compiler places the annotations of an array creation where the computation of its lengths starts.
        final boolean isArray = node instanceof ArrayCreationExpression;
        final int start = isArray ? arrayCreationStart(byteCode) : offset;

        for (final TypeAnnotation annotation : _annotations) {
            // A creation nested in the lengths of another one is transformed first, and takes them.
            if (annotation.getOffset() >= start &&
                annotation.getOffset() <= offset &&
                (!isArray || _placed.add(annotation))) {

                place(node, annotation);
            }
        }
    }

    private void place(final AstNode node, final TypeAnnotation annotation) {
        if (node instanceof ArrayCreationExpression) {
            if (annotation.getTargetType() == TypeAnnotation.NEW) {
                _applier.annotate((ArrayCreationExpression) node, annotation);
            }
            return;
        }

        final AstType type = namedType(node, annotation);

        if (type != null) {
            _applier.annotate(type, annotation);
        }
    }

    /** Returns the type which an expression names and an annotation of its kind may be on, or {@code null}. */
    private static AstType namedType(final AstNode node, final TypeAnnotation annotation) {
        switch (annotation.getTargetType()) {
            case TypeAnnotation.CAST:
                // The index selects the type of an intersection; only the first one has a cast of its own.
                return node instanceof CastExpression && annotation.getIndex() == 0 ? ((CastExpression) node).getType()
                                                                                    : null;

            case TypeAnnotation.INSTANCEOF:
                return node instanceof InstanceOfExpression ? ((InstanceOfExpression) node).getType() : null;

            case TypeAnnotation.NEW:
                return createdType(node);

            case TypeAnnotation.CONSTRUCTOR_REFERENCE:
            case TypeAnnotation.METHOD_REFERENCE:
                return referencedType(node);

            default:
                return null;
        }
    }

    private static AstType createdType(final AstNode node) {
        if (node instanceof ObjectCreationExpression) {
            return ((ObjectCreationExpression) node).getType();
        }

        return node instanceof AnonymousObjectCreationExpression ? ((AnonymousObjectCreationExpression) node).getType()
                                                                 : null;
    }

    private static AstType referencedType(final AstNode node) {
        if (!(node instanceof MethodGroupExpression)) {
            return null;
        }

        final AstNode target = ((MethodGroupExpression) node).getTarget();

        return target instanceof TypeReferenceExpression ? ((TypeReferenceExpression) target).getType() : null;
    }

    private static int arrayCreationStart(final Expression creation) {
        // The length of an initialized array is pushed by an instruction of at most three bytes, which is gone.
        return creation.getCode() == AstCode.InitArray ? creation.getOffset() - 3 : expressionStart(creation);
    }

    /** The offset of the first instruction which computes an expression. */
    private static int expressionStart(final Expression expression) {
        int start = expression.getOffset();

        for (final Expression e : expression.getSelfAndChildrenRecursive(Expression.class)) {
            final Integer newOffset = e.getUserData(AstKeys.NEW_OFFSET);
            final int offset = newOffset != null ? newOffset : e.getOffset();

            if (offset >= 0 && offset < start) {
                start = offset;
            }
        }

        return start;
    }

    /** Notes the annotations of a local variable which an instruction accesses. */
    void collect(final Variable variable, final int offset) {
        final VariableDefinition original = variable.getOriginalVariable();

        if (original == null || variable.isParameter()) {
            return;
        }

        for (final TypeAnnotation annotation : _annotations) {
            if (isLive(annotation, original.getSlot(), offset)) {
                Set<TypeAnnotation> annotations = _variableAnnotations.get(variable);

                if (annotations == null) {
                    annotations = new LinkedHashSet<>();
                    _variableAnnotations.put(variable, annotations);
                }

                annotations.add(annotation);
            }
        }
    }

    /** A variable is live from the instruction after the one which first stores it. */
    private static boolean isLive(final TypeAnnotation annotation, final int slot, final int offset) {
        for (int i = 0; i < annotation.getLocalRangeCount(); i++) {
            final int start = annotation.getLocalStart(i);

            // A store is at most four bytes long.
            if (annotation.getLocalSlot(i) == slot &&
                offset >= start - 4 &&
                offset < start + annotation.getLocalLength(i)) {

                return true;
            }
        }

        return false;
    }

    /** Puts the annotations collected for a variable on the type which it is declared with. */
    void annotateVariable(final AstType type, final Variable variable) {
        final Set<TypeAnnotation> annotations = _variableAnnotations.get(variable);

        if (annotations != null) {
            for (final TypeAnnotation annotation : annotations) {
                _applier.annotate(type, annotation);
            }
        }
    }
}
