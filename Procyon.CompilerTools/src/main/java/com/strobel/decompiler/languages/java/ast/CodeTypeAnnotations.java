/*
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 */

package com.strobel.decompiler.languages.java.ast;

import com.strobel.assembler.ir.Instruction;
import com.strobel.assembler.ir.OpCode;
import com.strobel.assembler.ir.attributes.CodeAttribute;
import com.strobel.assembler.ir.attributes.ExceptionTableEntry;
import com.strobel.assembler.ir.attributes.SourceAttribute;
import com.strobel.assembler.metadata.DynamicCallSite;
import com.strobel.assembler.metadata.MethodBody;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.MethodHandle;
import com.strobel.assembler.metadata.MethodReference;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.assembler.metadata.VariableDefinition;
import com.strobel.assembler.metadata.annotations.TypeAnnotation;
import com.strobel.core.CollectionUtilities;
import com.strobel.decompiler.ast.AstCode;
import com.strobel.decompiler.ast.AstKeys;
import com.strobel.decompiler.ast.CatchBlock;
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
 * Puts the type annotations of the code of a method on the types which its instructions, local variables, catch clauses
 * and type arguments name.
 */
final class CodeTypeAnnotations {
    private final TypeAnnotationApplier _applier;
    private final TypeArgumentRecovery _typeArguments;
    private final Map<Variable, Set<TypeAnnotation>> _variableAnnotations = new IdentityHashMap<>();
    private final Set<TypeAnnotation> _placed = new HashSet<>();

    /** The method whose body is being transformed, and its annotations. */
    private MethodDefinition _method;
    private List<TypeAnnotation> _annotations;

    CodeTypeAnnotations(final AstBuilder builder, final MethodDefinition method) {
        _applier = new TypeAnnotationApplier(builder);
        _typeArguments = new TypeArgumentRecovery(builder);
        _method = method;
        _annotations = TypeAnnotationApplier.codeAnnotations(method);
    }

    /**
     * Moves on to the body of another method, such as that of a lambda.
     *
     * @return the method to {@link #leave(MethodDefinition) return to} afterwards.
     */
    MethodDefinition enter(final MethodDefinition method) {
        final MethodDefinition enclosing = _method;

        leave(method);
        return enclosing;
    }

    void leave(final MethodDefinition method) {
        _method = method;
        _annotations = method != null ? TypeAnnotationApplier.codeAnnotations(method)
                                      : Collections.<TypeAnnotation>emptyList();
    }

    /**
     * Older compilers, such as that of Java 8, place the annotations of a cast or of an {@code instanceof} test where the
     * computation of its operand starts, rather than on the instruction. They have to be claimed before the operand is
     * transformed, so that a cast within it does not take them.
     */
    List<TypeAnnotation> claimOperandStart(final Expression byteCode) {
        final AstCode code = byteCode.getCode();

        if (!_annotations.isEmpty() && calledMethod(byteCode) != null) {
            return claimCallStart(byteCode);
        }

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

    /**
     * Compilers also place the annotations of the type arguments of a call where the computation of its operands starts.
     * A call which is the first operand of another one starts there too: the outer call, which javac visits first, takes
     * one annotation of each place, and leaves the others to the nested one.
     */
    private List<TypeAnnotation> claimCallStart(final Expression call) {
        final int start = expressionStart(call);
        final List<TypeAnnotation> claimed = new ArrayList<>();
        final Set<String> places = new HashSet<>();
        final boolean shared = startsWithGenericCall(call, start);

        for (final TypeAnnotation annotation : _annotations) {
            if (annotation.getOffset() == start &&
                isTypeArgumentOf(annotation, call) &&
                (!shared || places.add(place(annotation))) &&
                _placed.add(annotation)) {

                claimed.add(annotation);
            }
        }

        return claimed;
    }

    private static boolean startsWithGenericCall(final Expression call, final int start) {
        for (final Expression argument : call.getArguments()) {
            for (final Expression e : argument.getSelfAndChildrenRecursive(Expression.class)) {
                final MethodReference method = calledMethod(e);
                final MethodDefinition definition = method != null ? method.resolve() : null;

                if (definition != null && definition.hasGenericParameters() && expressionStart(e) == start) {
                    return true;
                }
            }
        }

        return false;
    }

    private static String place(final TypeAnnotation annotation) {
        final StringBuilder place = new StringBuilder().append(annotation.getIndex());

        for (int i = 0; i < annotation.getPathLength(); i++) {
            place.append(' ').append(annotation.getPathKind(i)).append(':').append(annotation.getPathArgument(i));
        }

        return place.toString();
    }

    private static boolean isTypeArgumentTarget(final TypeAnnotation annotation) {
        return annotation.getTargetType() >= TypeAnnotation.CONSTRUCTOR_INVOCATION_TYPE_ARGUMENT &&
               annotation.getTargetType() <= TypeAnnotation.METHOD_REFERENCE_TYPE_ARGUMENT;
    }

    /** Whether an annotation is of a kind which a call may have, and names one of the type arguments of its method. */
    private static boolean isTypeArgumentOf(final TypeAnnotation annotation, final Expression call) {
        if (!isTypeArgumentTarget(annotation)) {
            return false;
        }

        final MethodReference method = calledMethod(call);

        if (annotation.getTargetType() != typeArgumentTarget(method, call.getOperand() instanceof DynamicCallSite)) {
            return false;
        }

        final MethodDefinition definition = method.resolve();

        return definition != null && annotation.getIndex() < definition.getGenericParameters().size();
    }

    private static int typeArgumentTarget(final MethodReference method, final boolean isReference) {
        if (method.isConstructor()) {
            return isReference ? TypeAnnotation.CONSTRUCTOR_REFERENCE_TYPE_ARGUMENT
                               : TypeAnnotation.CONSTRUCTOR_INVOCATION_TYPE_ARGUMENT;
        }

        return isReference ? TypeAnnotation.METHOD_REFERENCE_TYPE_ARGUMENT
                           : TypeAnnotation.METHOD_INVOCATION_TYPE_ARGUMENT;
    }

    /** Returns the method which an instruction invokes or refers to, or {@code null}. */
    private static MethodReference calledMethod(final Expression expression) {
        final Object operand = expression.getOperand();

        switch (expression.getCode()) {
            case InvokeVirtual:
            case InvokeSpecial:
            case InvokeStatic:
            case InvokeInterface:
            case InitObject:
                return (MethodReference) operand;

            case InvokeDynamic: {
                final List<Object> arguments = ((DynamicCallSite) operand).getBootstrapArguments();

                return arguments.size() > 1 && arguments.get(1) instanceof MethodHandle
                       ? ((MethodHandle) arguments.get(1)).getMethod()
                       : null;
            }

            default:
                return null;
        }
    }

    /**
     * Whether an offset is that of the call itself, or that of the cast which checks its result: javac moves the
     * annotations there, as the cast which it adds takes the position of the call.
     */
    private boolean isCallOffset(final Expression call, final int offset) {
        final int instructionOffset = call.getOffset();

        if (offset == instructionOffset) {
            return true;
        }

        final MethodBody body = _method.getBody();
        final Instruction instruction = body != null ? body.getInstructions().tryGetAtOffset(instructionOffset) : null;
        final Instruction next = instruction != null ? instruction.getNext() : null;

        return next != null && next.getOpCode() == OpCode.CHECKCAST && next.getOffset() == offset;
    }

    /** Puts the annotations of an exception table entry on the type which its catch clause names. */
    void annotate(final CatchClause clause, final CatchBlock block) {
        if (_annotations.isEmpty()) {
            return;
        }

        final List<ExceptionTableEntry> entries = exceptionTable(_method);
        final List<AstType> types = caughtTypes(clause);
        final Set<String> applied = new HashSet<>();

        for (final TypeAnnotation annotation : _annotations) {
            final TypeReference catchType = catchType(annotation, entries, block.getHandlerOffset());

            if (catchType == null) {
                continue;
            }

            for (final AstType type : types) {
                final TypeReference caughtType = type.getUserData(Keys.TYPE_REFERENCE);

                // A clause whose try block is split in ranges has several entries.
                if (caughtType != null &&
                    caughtType.getInternalName().equals(catchType.getInternalName()) &&
                    applied.add(caughtType.getInternalName() + " " + place(annotation) + " " +
                                annotation.getAnnotation().getAnnotationType().getInternalName())) {

                    _applier.annotate(type, annotation);
                }
            }
        }
    }

    /**
     * Returns the type caught by the exception table entry which an annotation is on, if that entry leads to the given
     * handler, or {@code null}.
     */
    private static TypeReference catchType(
        final TypeAnnotation annotation,
        final List<ExceptionTableEntry> entries,
        final int handlerOffset) {

        if (annotation.getTargetType() != TypeAnnotation.EXCEPTION_PARAMETER || annotation.getIndex() >= entries.size()) {
            return null;
        }

        final ExceptionTableEntry entry = entries.get(annotation.getIndex());

        return entry.getHandlerOffset() == handlerOffset ? entry.getCatchType() : null;
    }

    /** The types which a catch clause names, those of a multi-catch apart. */
    private static List<AstType> caughtTypes(final CatchClause clause) {
        final List<AstType> types = new ArrayList<>();

        for (final AstType type : clause.getExceptionTypes()) {
            if (type instanceof UnionType) {
                for (final AstType alternative : ((UnionType) type).getAlternatives()) {
                    types.add(alternative);
                }
            }
            else {
                types.add(type);
            }
        }

        return types;
    }

    private static List<ExceptionTableEntry> exceptionTable(final MethodDefinition method) {
        for (final SourceAttribute attribute : method.getSourceAttributes()) {
            if (attribute instanceof CodeAttribute) {
                return ((CodeAttribute) attribute).getExceptionTableEntries();
            }
        }

        return Collections.emptyList();
    }

    /** Puts the annotations of an instruction, and those claimed for it, on the type which its expression names. */
    void annotate(final AstNode node, final Expression byteCode, final List<TypeAnnotation> claimed) {
        for (final TypeAnnotation annotation : claimed) {
            if (isTypeArgumentTarget(annotation)) {
                annotateTypeArgument(node, byteCode, annotation);
            }
            else {
                place(node, annotation);
            }
        }

        if (_annotations.isEmpty()) {
            return;
        }

        annotateTypeArguments(node, byteCode);

        final Integer newOffset = byteCode.getUserData(AstKeys.NEW_OFFSET);
        final int offset = newOffset != null ? newOffset : byteCode.getOffset();

        // The compiler places the annotations of an array creation where the computation of its lengths starts.
        final boolean isArray = node instanceof ArrayCreationExpression;
        final int start = isArray ? arrayCreationStart(byteCode) : offset;

        for (final TypeAnnotation annotation : _annotations) {
            // A creation nested in the lengths of another one is transformed first, and takes them.
            if (!isTypeArgumentTarget(annotation) &&
                annotation.getOffset() >= start &&
                annotation.getOffset() <= offset &&
                (!isArray || _placed.add(annotation))) {

                place(node, annotation);
            }
        }
    }

    /** Puts the annotations of a call which are placed at the instruction itself on its type arguments. */
    private void annotateTypeArguments(final AstNode node, final Expression byteCode) {
        if (calledMethod(byteCode) == null) {
            return;
        }

        for (final TypeAnnotation annotation : _annotations) {
            if (isTypeArgumentOf(annotation, byteCode) &&
                isCallOffset(byteCode, annotation.getOffset()) &&
                _placed.add(annotation)) {

                annotateTypeArgument(node, byteCode, annotation);
            }
        }
    }

    /** Puts an annotation on a type argument of a call, writing out the type arguments if they were left implicit. */
    private void annotateTypeArgument(final AstNode node, final Expression byteCode, final TypeAnnotation annotation) {
        AstNode call = node;

        while (call instanceof CastExpression) {
            call = ((CastExpression) call).getExpression();
        }

        final AstNode holder = typeArgumentHolder(call);

        if (holder == null) {
            return;
        }

        final AstNodeCollection<AstType> typeArguments = holder.getChildrenByRole(Roles.TYPE_ARGUMENT);

        if (typeArguments.isEmpty()) {
            typeArguments.addAll(_typeArguments.recover(calledMethod(byteCode), byteCode, call, _method.getDeclaringType()));
        }

        if (annotation.getIndex() < typeArguments.size()) {
            qualify(call);
            _applier.annotate(CollectionUtilities.get(typeArguments, annotation.getIndex()), annotation);
        }
    }

    /** Returns the node which the type arguments of a call are children of, or {@code null}. */
    private static AstNode typeArgumentHolder(final AstNode call) {
        if (call instanceof ObjectCreationExpression || call instanceof MethodGroupExpression) {
            return call;
        }

        if (!(call instanceof InvocationExpression)) {
            return null;
        }

        final com.strobel.decompiler.languages.java.ast.Expression target = ((InvocationExpression) call).getTarget();

        return target instanceof MemberReferenceExpression ||
               target instanceof ThisReferenceExpression ||
               target instanceof SuperReferenceExpression ? target : null;
    }

    /** A method which type arguments are given to cannot be named on its own. */
    private void qualify(final AstNode call) {
        if (!(call instanceof InvocationExpression) ||
            !(((InvocationExpression) call).getTarget() instanceof MemberReferenceExpression)) {

            return;
        }

        final MemberReferenceExpression target = (MemberReferenceExpression) ((InvocationExpression) call).getTarget();
        final Object method = call.getUserData(Keys.MEMBER_REFERENCE);

        if (target.getTarget().isNull() && method instanceof MethodReference) {
            target.setTarget(new TypeReferenceExpression(
                target.getOffset(),
                _typeArguments.qualifier(((MethodReference) method).getDeclaringType())
            ));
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

        if (original == null || variable.isParameter() || _annotations.isEmpty()) {
            return;
        }

        for (final TypeAnnotation annotation : _annotations) {
            if (annotation.isLocalAccess(original.getSlot(), offset, _method.getBody().getInstructions())) {
                Set<TypeAnnotation> annotations = _variableAnnotations.get(variable);

                if (annotations == null) {
                    annotations = new LinkedHashSet<>();
                    _variableAnnotations.put(variable, annotations);
                }

                annotations.add(annotation);
            }
        }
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
