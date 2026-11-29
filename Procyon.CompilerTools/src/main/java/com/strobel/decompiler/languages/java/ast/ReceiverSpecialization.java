/*
 * ReceiverSpecialization.java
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

import com.strobel.assembler.ir.ExceptionHandler;
import com.strobel.assembler.metadata.*;
import com.strobel.assembler.metadata.WildcardType;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.ast.Variable;
import com.strobel.decompiler.semantics.ResolveResult;

import java.util.*;
import java.util.function.Predicate;

import static com.strobel.core.CollectionUtilities.*;
import static com.strobel.decompiler.languages.java.ast.FunctionalInterfaceDescriptors.descriptorOf;
import static com.strobel.decompiler.languages.java.ast.FunctionalInterfaceDescriptors.descriptorsOf;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.accepts;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.classVariables;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.enclosingClass;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.keepWithin;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.receiverVariables;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.typesOf;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.widenTo;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.wildcardBound;
import static com.strobel.decompiler.languages.java.ast.GenericTypeConstraints.withinClassBounds;

/** Reconstructs receiver type arguments from invocation, functional and exception constraints. */
final class ReceiverSpecialization {
    private final AstBuilder _astBuilder;
    private final DecompilerContext _context;
    private final MetadataParser _parser;
    private final Map<Variable, Expression> _widenedValues;
    private final Predicate<GenericParameter> _inScope;

    ReceiverSpecialization(
        final AstBuilder astBuilder,
        final DecompilerContext context,
        final MetadataParser parser,
        final Map<Variable, Expression> widenedValues,
        final Predicate<GenericParameter> inScope) {

        _astBuilder = astBuilder;
        _context = context;
        _parser = parser;
        _widenedValues = widenedValues;
        _inScope = inScope;
    }

    /**
     * Returns the type for which the type variable of a result stands, given the type of that result,
     * which may be an array of it.
     */
    private static TypeReference resultTypeArgument(final TypeReference declared, final TypeReference result) {
        TypeReference variable = declared;
        TypeReference argument = result;

        while (variable.isArray() && argument.isArray()) {
            variable = variable.getElementType();
            argument = argument.getElementType();
        }

        return MetadataHelper.getBoxedTypeOrSelf(argument);
    }

    /**
     * Returns the types for which the type variables of a class stand, as far as the parameters and the
     * result of one of its methods determine them.
     */
    Map<String, TypeReference> receiverTypeArguments(
        final MethodReference method,
        final IMethodSignature implemented,
        final TypeReference functionType) {

        final MethodDefinition definition = method.resolve();
        final Map<String, TypeReference> arguments = new HashMap<>();
        final List<ParameterDefinition> declared = definition.getParameters();
        final List<ParameterDefinition> actual = implemented.getParameters();

        // The implemented signature is erased, unlike the types of the functional interface.
        final MethodDefinition descriptor = functionType != null ? descriptorOf(functionType.resolve()) : null;

        for (int i = 0; i < declared.size() && i < actual.size(); i++) {
            final Map<String, TypeReference> determined = new HashMap<>();

            addTypeArgument(determined, declared.get(i).getParameterType(), actual.get(i).getParameterType());

            if (descriptor != null && i < descriptor.getParameters().size()) {
                final TypeReference actualType = typeArgumentIn(descriptor.getParameters().get(i).getParameterType(),
                                                                descriptor,
                                                                functionType);

                if (actualType != null) {
                    addNestedTypeArguments(determined, declared.get(i).getParameterType(), actualType);
                }
            }

            mergeTypeArguments(arguments, determined);
        }

        // A discarded result says nothing of the type of the variable.
        if (implemented.getReturnType().getSimpleType() == JvmType.Void) {
            return arguments;
        }

        final Map<String, TypeReference> determined = new HashMap<>();

        addTypeArgument(determined, definition.getReturnType(), implemented.getReturnType());

        final TypeReference result = resultOf(functionType);

        if (result != null) {
            addNestedTypeArguments(determined, definition.getReturnType(), result);
        }

        // A result only bounds the variables which the parameters already determine.
        for (final Map.Entry<String, TypeReference> entry : determined.entrySet()) {
            arguments.putIfAbsent(entry.getKey(), entry.getValue());
        }

        // A type argument of the result admits no other type, whatever the parameters would accept.
        if (result != null) {
            addExactTypeArguments(arguments, definition.getReturnType(), result);
        }

        return arguments;
    }

    private void addExactTypeArguments(
        final Map<String, TypeReference> arguments,
        final TypeReference declared,
        final TypeReference actual) {

        if (declared.isArray() && actual.isArray()) {
            addExactTypeArguments(arguments, declared.getElementType(), actual.getElementType());
            return;
        }

        final TypeDefinition definition = declared instanceof IGenericInstance ? declared.resolve() : null;
        final TypeReference viewed = definition != null ? MetadataHelper.asSuper(definition, actual) : null;

        if (!(viewed instanceof IGenericInstance)) {
            return;
        }

        final List<TypeReference> targets = ((IGenericInstance) declared).getTypeArguments();
        final List<TypeReference> sources = ((IGenericInstance) viewed).getTypeArguments();

        for (int i = 0, n = Math.min(targets.size(), sources.size()); i < n; i++) {
            final TypeReference target = targets.get(i);
            final TypeReference source = sources.get(i);

            if (source.isWildcardType()) {
                if (target.isGenericParameter() && source.hasSuperBound() && !isOutOfScope(source.getSuperBound())) {
                    widenTo(arguments, target.getSimpleName(), source.getSuperBound());
                }
                else if (target.isGenericParameter() &&
                         source.hasExtendsBound() &&
                         !isOutOfScope(source.getExtendsBound())) {

                    keepWithin(arguments, target.getSimpleName(), source.getExtendsBound());
                }

                continue;
            }

            if (isOutOfScope(source)) {
                continue;
            }

            if (target.isGenericParameter()) {
                arguments.put(target.getSimpleName(), source);
            }
            else {
                addExactTypeArguments(arguments, target, source);
            }
        }
    }

    /**
     * Adds the exceptions for which thrown variables stand, unless the other types of a variable give it a
     * narrower one, which is thrown just as well.
     */
    static void addThrownTypeArguments(
        final Map<String, TypeReference> arguments,
        final Map<String, TypeReference> thrown) {

        for (final Map.Entry<String, TypeReference> entry : thrown.entrySet()) {
            final TypeReference current = arguments.get(entry.getKey());

            if (current == null || !MetadataHelper.isAssignableFrom(entry.getValue(), current)) {
                arguments.put(entry.getKey(), entry.getValue());
            }
        }
    }

    /**
     * Returns the result type of a functional interface: where several declarations are inherited, the
     * one which all the others accept.
     */
    private TypeReference resultOf(final TypeReference functionType) {
        final List<TypeReference> results = new ArrayList<>();

        for (final MethodDefinition descriptor : descriptorsOf(functionType != null ? functionType.resolve() : null)) {
            final TypeReference result = typeArgumentIn(descriptor.getReturnType(), descriptor, functionType);

            if (result != null) {
                results.add(result);
            }
        }

        final TypeReference narrowest = firstOrDefault(results,
                                                       result -> all(results, other -> accepts(other, result)));

        return narrowest != null ? narrowest : firstOrDefault(results);
    }

    /** Adds type arguments, so that a variable given several accepts all of them. */
    private static void mergeTypeArguments(
        final Map<String, TypeReference> arguments,
        final Map<String, TypeReference> added) {

        for (final Map.Entry<String, TypeReference> entry : added.entrySet()) {
            arguments.merge(entry.getKey(), entry.getValue(), GenericTypeConstraints::commonType);
        }
    }

    private void addNestedTypeArguments(
        final Map<String, TypeReference> arguments,
        final TypeReference declared,
        final TypeReference actual) {

        if (declared.isArray() && actual.isArray()) {
            addNestedTypeArguments(arguments, declared.getElementType(), actual.getElementType());
            return;
        }

        if (!(declared instanceof IGenericInstance)) {
            return;
        }

        // The actual type may inherit its type arguments from a supertype.
        final TypeDefinition definition = declared.resolve();
        final TypeReference viewed = definition != null ? MetadataHelper.asSuper(definition, actual) : null;

        if (!(viewed instanceof IGenericInstance)) {
            return;
        }

        final List<TypeReference> targets = ((IGenericInstance) declared).getTypeArguments();
        final List<TypeReference> sources = ((IGenericInstance) viewed).getTypeArguments();

        for (int i = 0, n = Math.min(targets.size(), sources.size()); i < n; i++) {
            final TypeReference source = sources.get(i);

            TypeReference target = targets.get(i);
            TypeReference element = source;

            // A lower-bounded wildcard only limits how general the type of its variable may be.
            if (target.isWildcardType() && target.hasSuperBound() && target.getSuperBound().isGenericParameter()) {
                final TypeReference limit = !element.isWildcardType()
                                            ? element
                                            : element.hasSuperBound() ? element.getSuperBound() : null;

                if (limit != null && !limit.isWildcardType() && !isOutOfScope(limit)) {
                    arguments.merge(target.getSuperBound().getSimpleName(),
                                    WildcardType.makeExtends(limit),
                                    GenericTypeConstraints::commonType);
                }

                continue;
            }

            // The bounds of matching wildcards tell as much as the types themselves.
            if (element.isWildcardType() && target.isWildcardType() &&
                element.hasSuperBound() == target.hasSuperBound() &&
                wildcardBound(element) != null && wildcardBound(target) != null) {

                element = wildcardBound(element);
                target = wildcardBound(target);
            }
            else if (element.isWildcardType() && target.isGenericParameter() && wildcardBound(element) != null) {
                // The bound of a wildcard is a type which satisfies it.
                element = wildcardBound(element);
            }
            else if (!element.isWildcardType() && target.isWildcardType() && wildcardBound(target) != null) {
                // A type itself is within the bound which it must satisfy.
                target = wildcardBound(target);
            }

            if (element.isWildcardType() || isOutOfScope(element)) {
                continue;
            }

            while (target.isArray() && element.isArray()) {
                target = target.getElementType();
                element = element.getElementType();
            }

            if (target.isGenericParameter()) {
                arguments.merge(target.getSimpleName(), element, GenericTypeConstraints::commonType);
            }
            else {
                addNestedTypeArguments(arguments, target, element);
            }
        }
    }

    private void inferTypeArguments(final Map<String, TypeReference> arguments, final TypeReference declared, final TypeReference actual) {
        addTypeArgument(arguments, declared, actual);
        addNestedTypeArguments(arguments, declared, actual);
    }

    private static void addTypeArgument(
        final Map<String, TypeReference> arguments,
        final TypeReference declared,
        final TypeReference actual) {

        TypeReference variable = declared;

        while (variable.isArray()) {
            variable = variable.getElementType();
        }

        if (variable.isGenericParameter()) {
            arguments.put(variable.getSimpleName(), resultTypeArgument(declared, actual));
        }
    }

    /**
     * Returns the types for which the type variables of a class stand, as far as the arguments of one of
     * its methods determine them.
     */
    Map<String, TypeReference> argumentTypeArguments(
        final MethodReference method,
        final List<Expression> arguments) {

        final MethodDefinition definition = method.resolve();
        final JavaResolver resolver = new JavaResolver(_context);
        final Map<String, TypeReference> typeArguments = new HashMap<>();

        for (int i = 0; i < arguments.size() && i < definition.getParameters().size(); i++) {
            final Expression expression = arguments.get(i);
            final ResolveResult argument = resolver.apply(expression);
            final TypeReference declared = definition.getParameters().get(i).getParameterType();
            final Map<String, TypeReference> determined = new HashMap<>();

            if (argument != null && argument.getType() != null) {
                inferTypeArguments(determined, declared, argument.getType());
            }

            if (AstMethodBodyBuilder.isClassGenericFunction(declared, definition) && AstMethodBodyBuilder.isInlineFunction(expression)) {
                addFunctionTypeArguments(determined, declared, expression);
            }

            mergeTypeArguments(typeArguments, determined);
        }

        return typeArguments;
    }

    /** Recovers functional parameter types from the instantiated lambda descriptor. */
    void addFunctionTypeArguments(
        final Map<String, TypeReference> arguments,
        final TypeReference declared,
        final Expression expression) {

        final DynamicCallSite callSite = expression.getUserData(Keys.DYNAMIC_CALL_SITE);
        final MethodDefinition descriptor = descriptorOf(declared.resolve());

        if (descriptor == null || callSite == null || callSite.getBootstrapArguments().size() < 3 ||
            !(callSite.getBootstrapArguments().get(2) instanceof IMethodSignature)) {

            return;
        }

        final IMethodSignature implemented = (IMethodSignature) callSite.getBootstrapArguments().get(2);
        final MethodReference functionalMethod = MetadataHelper.asMemberOf(descriptor, declared);
        final List<ParameterDefinition> targets = functionalMethod.getParameters();
        final List<ParameterDefinition> sources = implemented.getParameters();
        final Map<String, TypeReference> inferred = new HashMap<>();

        for (int i = 0, n = Math.min(targets.size(), sources.size()); i < n; i++) {
            inferTypeArguments(inferred, targets.get(i).getParameterType(), sources.get(i).getParameterType());
        }

        if (implemented.getReturnType().getSimpleType() != JvmType.Void) {
            inferTypeArguments(inferred, functionalMethod.getReturnType(), implemented.getReturnType());
        }

        inferred.forEach(arguments::putIfAbsent);
    }

    /**
     * Returns the types which the widened arguments of the invocation producing a value had before they
     * were widened.
     */
    List<TypeReference> originalTypes(final Expression value) {
        return originalTypes(value, new HashSet<Variable>());
    }

    private List<TypeReference> originalTypes(final Expression value, final Set<Variable> visited) {
        if (value instanceof CastExpression) {
            return originalTypes(((CastExpression) value).getExpression(), visited);
        }

        if (value instanceof IdentifierExpression) {
            final Variable variable = value.getUserData(Keys.VARIABLE);
            final Expression assigned = variable != null && visited.add(variable) ? _widenedValues.get(variable)
                                                                                  : null;

            return assigned != null ? originalTypes(assigned, visited) : Collections.<TypeReference>emptyList();
        }

        final List<TypeReference> types = new ArrayList<>();

        if (value instanceof InvocationExpression) {
            final JavaResolver resolver = new JavaResolver(_context);

            for (Expression argument : ((InvocationExpression) value).getArguments()) {
                if (argument.getUserData(Keys.SELECTS_OVERLOAD) == null) {
                    continue;
                }

                while (argument instanceof CastExpression) {
                    argument = ((CastExpression) argument).getExpression();
                }

                final ResolveResult resolved = resolver.apply(argument);

                if (resolved != null && resolved.getType() != null) {
                    types.add(resolved.getType());
                }
            }
        }

        return types;
    }

    private static TypeReference originalTypeArgument(
        final TypeDefinition definition,
        final GenericParameter variable,
        final List<TypeReference> origins,
        final TypeReference limit) {

        final int index = definition.getGenericParameters().indexOf(variable);

        for (final TypeReference origin : origins) {
            final TypeReference viewed = MetadataHelper.asSuper(definition, origin);

            if (viewed instanceof IGenericInstance && index >= 0) {
                final TypeReference argument = ((IGenericInstance) viewed).getTypeArguments().get(index);

                if (!argument.isWildcardType() &&
                    !argument.isGenericParameter() &&
                    all(typesOf(limit), bound -> MetadataHelper.isAssignableFrom(bound, argument))) {

                    return argument;
                }
            }
        }

        // An intersection is a constraint, not a legal type argument in Java source.
        return limit.isCompoundType() ? null : limit;
    }

    boolean specializeReceiver(
        final MethodGroupExpression methodGroup,
        final TypeReference declaringType,
        final Map<String, TypeReference> arguments,
        final String required) {

        final Expression target = methodGroup.getTarget();

        target.remove();

        final Expression specialized = specializedReceiver(target, declaringType, arguments, required);

        if (specialized == target) {
            methodGroup.setTarget(target);
            return false;
        }

        methodGroup.setTarget(new ParenthesizedExpression(specialized));
        return true;
    }

    /**
     * Casts a receiver, through its raw type, to its class with the given arguments for its type
     * variables, if the required one is among those which accept theirs.  Any other type argument is left
     * unknown.
     */
    Expression specializedReceiver(
        final Expression receiver,
        final TypeReference declaringType,
        final Map<String, TypeReference> arguments,
        final String required) {

        final TypeDefinition definition = declaringType.resolve();

        if (definition == null) {
            return receiver;
        }

        final Map<String, TypeReference> reconciled = withinClassBounds(definition, arguments);
        final Map<GenericParameter, TypeReference> typeArguments = new HashMap<>();
        final List<TypeReference> origins = originalTypes(receiver);
        boolean specialized = false;

        for (final GenericParameter variable : receiverVariables(definition)) {
            TypeReference typeArgument = reconciled.get(variable.getSimpleName());

            if (typeArgument != null && typeArgument.isWildcardType()) {
                // Only a limit is known: the type seen before the widening may satisfy it, or else the
                // limit itself will do.
                typeArgument = originalTypeArgument(variable.getDeclaringType().resolve(),
                                                    variable,
                                                    origins,
                                                    typeArgument.getExtendsBound());
            }

            if (typeArgument != null && !typeArgument.isPrimitive() && accepts(variable, typeArgument)) {
                typeArguments.put(variable, typeArgument);
                specialized |= variable.getSimpleName().equals(required);
            }
        }

        if (!specialized) {
            return receiver;
        }

        final CastExpression raw = new CastExpression(
            _astBuilder.convertType(MetadataHelper.erase(definition)),
            receiver
        );

        final CastExpression cast = new CastExpression(
            receiverType(definition, typeArguments),
            raw
        );

        raw.putUserData(Keys.RESULT_CAST, true);
        cast.putUserData(Keys.RESULT_CAST, true);
        cast.putUserData(Keys.WIDENED_BOUNDS, receiver.getUserData(Keys.WIDENED_BOUNDS));
        return cast;
    }

    /** Builds the receiver type, including parameterized non-static enclosing classes. */
    AstType receiverType(
        final TypeDefinition definition,
        final Map<GenericParameter, TypeReference> arguments) {

        final List<TypeReference> typeArguments = new ArrayList<>();

        for (final GenericParameter variable : definition.getGenericParameters()) {
            typeArguments.add(arguments.getOrDefault(variable, WildcardType.unbounded()));
        }

        final TypeReference type = typeArguments.isEmpty() ? definition : definition.makeGenericType(typeArguments);
        final AstType converted = _astBuilder.convertType(type);
        final TypeDefinition owner = enclosingClass(definition);

        if (owner != null && !receiverVariables(owner).isEmpty() && converted instanceof SimpleType) {
            final SimpleType nested = (SimpleType) converted;
            nested.setIdentifier(definition.getSimpleName());
            nested.setOwnerType(receiverType(owner, arguments));
        }

        return converted;
    }

    /** Returns the type variables of its class which a method throws. */
    private static List<GenericParameter> thrownClassVariables(final MethodReference method) {
        final MethodDefinition definition = method.resolve();
        final List<GenericParameter> variables = new ArrayList<>();

        if (definition != null) {
            for (final GenericParameter variable : classVariables(definition)) {
                if (any(definition.getThrownTypes(), t -> t.isGenericParameter() &&
                                                          t.getSimpleName().equals(variable.getSimpleName()))) {

                    variables.add(variable);
                }
            }
        }

        return variables;
    }

    /**
     * Returns the exceptions for which the type variables thrown by an invoked method may stand: those
     * caught around the invocation, or else those declared by the method being decompiled.
     */
    Map<String, TypeReference> thrownTypeArguments(final MethodReference method, final int offset) {
        final List<TypeReference> candidates = caughtTypes(offset);
        final List<TypeReference> checked = new ArrayList<>();

        for (final TypeReference caught : candidates) {
            if (!isUnchecked(caught)) {
                checked.add(caught);
            }
        }

        candidates.addAll(_context.getCurrentMethod().getThrownTypes());

        // Nothing needs to be caught or declared for an unchecked exception.
        candidates.add(runtimeException());

        final List<GenericParameter> variables = thrownClassVariables(method);

        return assignExceptions(variables, candidates, checked);
    }

    /**
     * Returns the exceptions of a functional interface for which the type variables thrown by a
     * referenced method may stand.
     */
    Map<String, TypeReference> thrownByDescriptor(
        final MethodReference method,
        final TypeReference functionType) {

        final List<List<TypeReference>> clauses = new ArrayList<>();

        for (final MethodDefinition descriptor : descriptorsOf(functionType != null ? functionType.resolve() : null)) {
            final List<TypeReference> clause = new ArrayList<>();

            for (final TypeReference declared : descriptor.getThrownTypes()) {
                final TypeReference thrown = typeArgumentIn(declared, descriptor, functionType);

                if (thrown != null) {
                    clause.add(thrown);
                }
            }

            clauses.add(clause);
        }

        final List<TypeReference> candidates = new ArrayList<>();

        // Every declaration which the descriptor inherits must allow what it throws.
        for (final List<TypeReference> clause : clauses) {
            for (final TypeReference thrown : clause) {
                if (all(clauses,
                        other -> any(other, allowed -> MetadataHelper.isAssignableFrom(allowed, thrown)))) {

                    candidates.add(thrown);
                }
            }
        }

        candidates.add(runtimeException());

        return assignExceptions(thrownClassVariables(method), candidates);
    }

    private TypeReference runtimeException() {
        return _parser.parseTypeDescriptor("java/lang/RuntimeException");
    }

    /**
     * Gives each variable an exception which it accepts, a different one where possible.  Any of them
     * will do, as a cast through a raw type is not checked.
     */
    private static Map<String, TypeReference> assignExceptions(
        final List<GenericParameter> variables,
        final List<TypeReference> candidates) {

        return assignExceptions(variables, candidates, Collections.<TypeReference>emptyList());
    }

    private static Map<String, TypeReference> assignExceptions(
        final List<GenericParameter> variables,
        final List<TypeReference> candidates,
        final List<TypeReference> checked) {

        final Map<String, TypeReference> assigned = new LinkedHashMap<>();
        final List<TypeReference> uncovered = new ArrayList<>(checked);
        final List<GenericParameter> ordered = new ArrayList<>(variables);

        // Assign the most constrained variables first, so broader variables can cover other handlers.
        if (!checked.isEmpty()) {
            ordered.sort(Comparator.comparingInt(variable -> countAcceptedExceptions(variable, candidates)));
        }

        for (final GenericParameter variable : ordered) {
            TypeReference exception = bestCoveringException(variable, candidates, uncovered);

            if (exception == null) {
                exception = firstOrDefault(
                    candidates,
                    candidate -> accepts(variable, candidate) && !assigned.containsValue(candidate)
                );
            }

            if (exception == null) {
                exception = firstOrDefault(candidates, candidate -> accepts(variable, candidate));
            }

            if (exception != null) {
                assigned.put(variable.getSimpleName(), exception);

                final TypeReference selected = exception;
                uncovered.removeIf(caught -> MetadataHelper.isAssignableFrom(selected, caught));
            }
        }

        return assigned;
    }

    private static int countAcceptedExceptions(
        final GenericParameter variable,
        final List<TypeReference> candidates) {

        int count = 0;

        for (final TypeReference candidate : candidates) {
            if (accepts(variable, candidate)) {
                count++;
            }
        }

        return count;
    }

    private static TypeReference bestCoveringException(
        final GenericParameter variable,
        final List<TypeReference> candidates,
        final List<TypeReference> uncovered) {

        TypeReference best = null;
        int bestCoverage = 0;

        for (final TypeReference candidate : candidates) {
            if (!accepts(variable, candidate)) {
                continue;
            }

            int coverage = 0;

            for (final TypeReference caught : uncovered) {
                if (MetadataHelper.isAssignableFrom(candidate, caught)) {
                    coverage++;
                }
            }

            if (coverage > bestCoverage) {
                best = candidate;
                bestCoverage = coverage;
            }
        }

        return best;
    }

    /**
     * Returns a type thrown by the descriptor of a functional interface as seen from that interface, or
     * {@code null} if it is a type variable without a type argument.
     */
    private TypeReference typeArgumentIn(
        final TypeReference type,
        final MethodDefinition descriptor,
        final TypeReference functionType) {

        if (!type.isGenericParameter() && !type.containsGenericParameters()) {
            return type;
        }

        final TypeReference declaring = MetadataHelper.asSuper(descriptor.getDeclaringType(), functionType);

        if (!(declaring instanceof IGenericInstance)) {
            return null;
        }

        final List<GenericParameter> variables = descriptor.getDeclaringType().getGenericParameters();
        final List<TypeReference> arguments = ((IGenericInstance) declaring).getTypeArguments();

        if (!type.isGenericParameter()) {
            final Map<TypeReference, TypeReference> substitutions = new HashMap<>();

            for (int i = 0; i < variables.size() && i < arguments.size(); i++) {
                substitutions.put(variables.get(i), arguments.get(i));
            }

            return TypeSubstitutionVisitor.instance().visit(type, substitutions);
        }

        for (int i = 0; i < variables.size() && i < arguments.size(); i++) {
            final TypeReference argument = arguments.get(i);

            if (variables.get(i).getSimpleName().equals(type.getSimpleName()) &&
                !argument.isWildcardType() &&
                !isOutOfScope(argument)) {

                return argument;
            }
        }

        return null;
    }

    private boolean isOutOfScope(final TypeReference type) {
        return type.isGenericParameter() && !_inScope.test((GenericParameter) type);
    }

    private static boolean isUnchecked(final TypeReference exception) {
        for (TypeDefinition type = exception.resolve(); type != null; ) {
            final String name = type.getInternalName();

            if ("java/lang/RuntimeException".equals(name) || "java/lang/Error".equals(name)) {
                return true;
            }

            final TypeReference baseType = type.getBaseType();

            type = baseType != null ? baseType.resolve() : null;
        }

        return false;
    }

    /** Returns the types of the handlers around an instruction, innermost first. */
    private List<TypeReference> caughtTypes(final int offset) {
        final MethodBody body = _context.getCurrentMethod().getBody();
        final List<TypeReference> types = new ArrayList<>();

        if (body != null) {
            for (final ExceptionHandler handler : body.getExceptionHandlers()) {
                if (handler.isCatch() &&
                    handler.getTryBlock().getFirstInstruction().getOffset() <= offset &&
                    offset <= handler.getTryBlock().getLastInstruction().getOffset()) {

                    types.add(handler.getCatchType());
                }
            }
        }

        return types;
    }
}
