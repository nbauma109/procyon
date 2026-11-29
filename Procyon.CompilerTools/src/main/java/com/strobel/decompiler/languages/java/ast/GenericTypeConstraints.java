/*
 * AstMethodBodyBuilder.java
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

import com.strobel.assembler.metadata.*;
import com.strobel.assembler.metadata.WildcardType;

import java.util.*;

import static com.strobel.core.CollectionUtilities.*;

/** Generic applicability, bound reconciliation and type relations used during source reconstruction. */
final class GenericTypeConstraints {
    private GenericTypeConstraints() {
    }

    /**
     * Returns a type which accepts the values of both types.  An upper-bounded wildcard stands here for a
     * limit: any exact type takes precedence over it.
     */
    static TypeReference commonType(final TypeReference first, final TypeReference second) {
        if (first.isWildcardType() || second.isWildcardType()) {
            if (!first.isWildcardType()) {
                return first;
            }

            if (!second.isWildcardType()) {
                return second;
            }

            return narrowestLimit(first, second);
        }

        if (MetadataHelper.isAssignableFrom(first, second)) {
            return first;
        }

        return MetadataHelper.isAssignableFrom(second, first) ? second
                                                              : MetadataHelper.findCommonSuperType(first, second);
    }

    /** Returns the limit which satisfies both limits. */
    private static TypeReference narrowestLimit(final TypeReference first, final TypeReference second) {
        final TypeReference one = first.getExtendsBound();
        final TypeReference other = second.getExtendsBound();

        final List<TypeReference> limits = new ArrayList<>(typesOf(one));

        for (final TypeReference bound : typesOf(other)) {
            if (!any(limits, limit -> MetadataHelper.isAssignableFrom(bound, limit))) {
                limits.removeIf(limit -> MetadataHelper.isAssignableFrom(limit, bound));
                limits.add(bound);
            }
        }

        if (limits.size() == 1) {
            return WildcardType.makeExtends(limits.get(0));
        }

        return WildcardType.makeExtends(new CompoundTypeReference(null, limits));
    }

    /**
     * Tells whether an overload accepts the types of all the arguments.  Of a parameter declared with a
     * type variable, only the bounds are examined.
     */
    static boolean isApplicable(final MethodReference candidate, final Map<Integer, TypeReference> argumentTypes) {
        return all(
                   argumentTypes.entrySet(),
                   argument -> accepts(candidate.getParameters().get(argument.getKey()).getParameterType(),
                                       argument.getValue())
               ) &&
               bindsConsistently(candidate, argumentTypes);
    }

    /** Tells whether a type variable shared by the parameters of a method stands for a single type. */
    private static boolean bindsConsistently(
        final MethodReference candidate,
        final Map<Integer, TypeReference> argumentTypes) {

        final Map<String, TypeReference> bindings = new HashMap<>();
        final List<Map.Entry<GenericParameter, TypeReference>> wildcards = new ArrayList<>();

        for (final Map.Entry<Integer, TypeReference> argument : argumentTypes.entrySet()) {
            TypeReference parameterType = candidate.getParameters().get(argument.getKey()).getParameterType();
            TypeReference argumentType = argument.getValue();

            final boolean array = parameterType.isArray();

            while (parameterType.isArray() && argumentType.isArray()) {
                parameterType = parameterType.getElementType();
                argumentType = argumentType.getElementType();
            }

            // The elements of an array may be of any subtype of the type for which a variable stands.
            if (array && parameterType.isGenericParameter() && !argumentType.isPrimitive()) {
                wildcards.add(new AbstractMap.SimpleEntry<>((GenericParameter) parameterType, argumentType));
            }

            if (!(parameterType instanceof IGenericInstance)) {
                continue;
            }

            final TypeDefinition definition = parameterType.resolve();
            final TypeReference asParameterType = definition != null
                                                  ? MetadataHelper.asSuper(definition, argumentType)
                                                  : null;

            if (!(asParameterType instanceof IGenericInstance)) {
                continue;
            }

            if (!bind((IGenericInstance) parameterType, (IGenericInstance) asParameterType, bindings, wildcards)) {
                return false;
            }
        }

        final Map<String, TypeReference> inferred = new HashMap<>(bindings);

        // Arguments of a type variable itself tell what it stands for when nothing else does: a type
        // which accepts all of them.
        for (final Map.Entry<Integer, TypeReference> argument : argumentTypes.entrySet()) {
            final TypeReference parameterType = candidate.getParameters().get(argument.getKey()).getParameterType();

            if (parameterType.isGenericParameter() &&
                !argument.getValue().isPrimitive() &&
                !bindings.containsKey(parameterType.getSimpleName())) {

                inferred.merge(parameterType.getSimpleName(), argument.getValue(), GenericTypeConstraints::commonType);
            }
        }

        // Nor does anything else than a lower bound for a variable which only bounds wildcards.
        for (final Map.Entry<GenericParameter, TypeReference> wildcard : wildcards) {
            if (!wildcard.getValue().isWildcardType()) {
                final String name = wildcard.getKey().getSimpleName();

                // Several lower bounds are only satisfied by a supertype of them all.
                if (!bindings.containsKey(name)) {
                    inferred.merge(name, wildcard.getValue(), GenericTypeConstraints::commonType);
                }
            }
        }

        if (!satisfiesBounds(candidate.resolve(), inferred, bindings)) {
            return false;
        }

        // A wildcard only constrains the type for which its variable stands.
        for (final Map.Entry<GenericParameter, TypeReference> wildcard : wildcards) {
            final TypeReference bound = bindings.get(wildcard.getKey().getSimpleName());

            final TypeReference source = wildcard.getValue();

            if (bound != null && bound.isWildcardType()) {
                if (!captureSatisfiesConstraint(bound, source)) {
                    return false;
                }

                continue;
            }

            if (bound == null) {
                // Without an exact type, every lower bound must still be within every upper one.
                if (!source.isWildcardType() && !isWithinUpperBounds(source, wildcard.getKey(), wildcards)) {
                    return false;
                }

                continue;
            }

            if (source.isWildcardType() && source.hasSuperBound()) {
                // Of "? super N", the argument must be a supertype of the type for which N stands.
                final TypeReference argument = source.getSuperBound();

                if (!argument.isWildcardType() && !MetadataHelper.isAssignableFrom(argument, bound)) {
                    return false;
                }
            }
            else {
                // Of "? extends N", the argument must be a subtype of it.
                final TypeReference argument = !source.isWildcardType() ? source
                                                                        : source.hasExtendsBound() ? source.getExtendsBound()
                                                                                                   : null;

                if (argument == null || !MetadataHelper.isAssignableFrom(bound, argument)) {
                    return false;
                }
            }
        }

        return all(
            argumentTypes.entrySet(),
            argument -> {
                final TypeReference parameterType = candidate.getParameters().get(argument.getKey()).getParameterType();
                final TypeReference bound = parameterType.isGenericParameter()
                                            ? bindings.get(parameterType.getSimpleName())
                                            : null;

                // An argument of the type variable itself must also be of the type for which it stands.
                return bound == null || accepts(bound, argument.getValue());
            }
        );
    }

    /** Checks a constraint against the bounds of an invariant wildcard capture. */
    private static boolean captureSatisfiesConstraint(final TypeReference capture, final TypeReference constraint) {
        if (constraint.isWildcardType() && constraint.hasSuperBound()) {
            return MetadataHelper.isAssignableFrom(constraint.getSuperBound(), capture.getExtendsBound());
        }

        final TypeReference lower = boundInDirection(capture, true);
        final TypeReference required = boundInDirection(constraint, false);

        return lower != null && required != null && MetadataHelper.isAssignableFrom(lower, required);
    }

    /** Tells whether a method takes the arguments without boxing or unboxing any, which comes first. */
    static boolean isStrict(final MethodReference method, final Map<Integer, TypeReference> argumentTypes) {
        return all(
            argumentTypes.entrySet(),
            argument -> method.getParameters().get(argument.getKey()).getParameterType().isPrimitive() ==
                        argument.getValue().isPrimitive()
        );
    }

    /**
     * Tells whether an overload accepts whatever the invoked method accepts, in which case the compiler
     * prefers the latter without any cast.
     */
    static boolean isLessSpecific(final MethodReference candidate, final MethodDefinition method) {
        final List<ParameterDefinition> parameters = method.getParameters();

        for (int i = 0, n = parameters.size(); i < n; i++) {
            if (!accepts(candidate.getParameters().get(i).getParameterType(),
                         MetadataHelper.erase(parameters.get(i).getParameterType()))) {

                return false;
            }
        }

        return true;
    }

    /**
     * Tells whether the types for which type variables stand are within their bounds,
     * which may depend on those very types.
     */
    private static boolean satisfiesBounds(
        final MethodDefinition method,
        final Map<String, TypeReference> bindings,
        final Map<String, TypeReference> exact) {

        if (method == null) {
            return true;
        }

        final Map<TypeReference, TypeReference> substitutions = new HashMap<>();

        for (final GenericParameter variable : method.getGenericParameters()) {
            final TypeReference binding = bindings.get(variable.getSimpleName());

            if (binding != null) {
                substitutions.put(variable, binding);
            }
        }

        for (final Map.Entry<TypeReference, TypeReference> substitution : substitutions.entrySet()) {
            final GenericParameter variable = (GenericParameter) substitution.getKey();

            if (!satisfiesUpperBounds(variable, substitution.getValue(), substitutions, exact, new HashSet<TypeReference>())) {
                return false;
            }
        }

        return true;
    }

    private static boolean satisfiesUpperBounds(
        final GenericParameter variable,
        final TypeReference argument,
        final Map<TypeReference, TypeReference> substitutions,
        final Map<String, TypeReference> exact,
        final Set<TypeReference> visited) {

        if (!visited.add(variable) || !variable.hasExtendsBound()) {
            return true;
        }

        for (final TypeReference component : typesOf(variable.getExtendsBound())) {
            if (!satisfiesBoundComponent(component, argument, substitutions, exact, visited)) {
                return false;
            }
        }

        return true;
    }

    private static boolean satisfiesBoundComponent(
        final TypeReference component,
        final TypeReference argument,
        final Map<TypeReference, TypeReference> substitutions,
        final Map<String, TypeReference> exact,
        final Set<TypeReference> visited) {

        if (component.isGenericParameter()) {
            final TypeReference other = exact.get(component.getSimpleName());

            return (other == null || accepts(other, argument)) &&
                   satisfiesUpperBounds((GenericParameter) component, argument, substitutions, exact, visited);
        }

        if (!(component instanceof IGenericInstance)) {
            return argument.isWildcardType()
                   ? captureMaySatisfyBound(argument, component)
                   : accepts(component, argument);
        }

        final TypeReference bound = TypeSubstitutionVisitor.instance().visit(component, substitutions);

        return bound.containsGenericParameters() || accepts(bound, argument);
    }

    /** Rejects incompatible captures without assuming their explicit bounds describe the whole capture. */
    private static boolean captureMaySatisfyBound(
        final TypeReference capture,
        final TypeReference bound) {

        if (capture.hasSuperBound() && !accepts(bound, capture.getSuperBound())) {
            return false;
        }

        return all(
            typesOf(MetadataHelper.getUpperBound(capture)),
            upper -> mayShareSubtype(upper, bound)
        );
    }

    private static boolean mayShareSubtype(final TypeReference first, final TypeReference second) {
        final TypeReference left = MetadataHelper.erase(first);
        final TypeReference right = MetadataHelper.erase(second);

        if (MetadataHelper.isAssignableFrom(left, right) || MetadataHelper.isAssignableFrom(right, left)) {
            return true;
        }

        final TypeDefinition leftDefinition = left.resolve();
        final TypeDefinition rightDefinition = right.resolve();

        // Missing metadata cannot establish that the intersection is impossible.
        if (leftDefinition == null || rightDefinition == null) {
            return true;
        }

        // Unrelated classes cannot have a common subclass, nor can a final class gain an interface.
        return !leftDefinition.isFinal() &&
               !rightDefinition.isFinal() &&
               (leftDefinition.isInterface() || rightDefinition.isInterface());
    }

    /** Tells whether a lower bound of a type variable is a subtype of each of its upper bounds. */
    private static boolean isWithinUpperBounds(
        final TypeReference lower,
        final GenericParameter variable,
        final List<Map.Entry<GenericParameter, TypeReference>> wildcards) {

        return all(
            wildcards,
            wildcard -> {
                final TypeReference upper = wildcard.getValue();

                return !wildcard.getKey().getSimpleName().equals(variable.getSimpleName()) ||
                       !upper.isWildcardType() ||
                       !upper.hasSuperBound() ||
                       upper.getSuperBound().isWildcardType() ||
                       MetadataHelper.isAssignableFrom(upper.getSuperBound(), lower);
            }
        );
    }

    /** Returns the lower or upper bound of a wildcard, or {@code null} if it is unbounded. */
    static TypeReference wildcardBound(final TypeReference wildcard) {
        return wildcard.hasSuperBound() ? wildcard.getSuperBound()
                                        : wildcard.hasExtendsBound() ? wildcard.getExtendsBound() : null;
    }

    /**
     * Records the types for which the type variables of a parameter stand, however deeply they are
     * nested, and tells whether they agree.
     */
    private static boolean bind(
        final IGenericInstance parameter,
        final IGenericInstance argument,
        final Map<String, TypeReference> bindings,
        final List<Map.Entry<GenericParameter, TypeReference>> wildcards) {

        return bind(parameter, argument, bindings, wildcards, BindingDirection.FORWARD);
    }

    private enum BindingDirection {
        FORWARD,
        REVERSE,
        INVARIANT
    }

    private static boolean bind(
        final IGenericInstance parameter,
        final IGenericInstance argument,
        final Map<String, TypeReference> bindings,
        final List<Map.Entry<GenericParameter, TypeReference>> wildcards,
        final BindingDirection direction) {

        if (!bindOwners(parameter, argument, bindings, wildcards, direction)) {
            return false;
        }

        final List<TypeReference> targets = parameter.getTypeArguments();
        final List<TypeReference> sources = argument.getTypeArguments();

        for (int i = 0, n = Math.min(targets.size(), sources.size()); i < n; i++) {
            if (!bindArgument(targets.get(i), sources.get(i), bindings, wildcards, direction)) {
                return false;
            }
        }

        return true;
    }

    private static boolean bindArgument(
        final TypeReference target,
        final TypeReference source,
        final Map<String, TypeReference> bindings,
        final List<Map.Entry<GenericParameter, TypeReference>> wildcards,
        final BindingDirection direction) {

        if (target.isWildcardType() || source.isWildcardType()) {
            return bindWildcardArgument(target, source, bindings, wildcards, direction);
        }

        TypeReference element = target;
        TypeReference argumentElement = source;

        // The elements of an array given as a type argument are bound as exactly as the array.
        while (element.isArray() && argumentElement.isArray()) {
            element = element.getElementType();
            argumentElement = argumentElement.getElementType();
        }

        if (element.isArray()) {
            return false;
        }

        if (element.isGenericParameter()) {
            if (argumentElement.isPrimitive()) {
                return false;
            }

            final TypeReference bound = bindings.putIfAbsent(element.getSimpleName(), argumentElement);
            return bound == null || MetadataHelper.isSameType(bound, argumentElement);
        }

        if (element instanceof IGenericInstance && argumentElement instanceof IGenericInstance) {
            // Nested parameterized arguments are invariant in every binding direction.
            return MetadataHelper.isSameType(MetadataHelper.erase(element), MetadataHelper.erase(argumentElement)) &&
                   bind((IGenericInstance) element, (IGenericInstance) argumentElement, bindings, wildcards, BindingDirection.INVARIANT);
        }

        if (element instanceof IGenericInstance && element.containsGenericParameters()) {
            return false;
        }

        return element.containsGenericParameters() || MetadataHelper.isSameType(element, argumentElement);
    }

    private static boolean bindWildcardArgument(
        final TypeReference target,
        final TypeReference source,
        final Map<String, TypeReference> bindings,
        final List<Map.Entry<GenericParameter, TypeReference>> wildcards,
        final BindingDirection direction) {

        if (direction == BindingDirection.REVERSE) {
            return bindReverseWildcard(target, source, bindings, wildcards);
        }

        if (direction == BindingDirection.INVARIANT) {
            if (!target.isWildcardType() || !source.isWildcardType() ||
                target.hasSuperBound() != source.hasSuperBound()) {

                return false;
            }

            final TypeReference targetBound = wildcardBound(target);
            final TypeReference sourceBound = wildcardBound(source);

            return targetBound == null ? sourceBound == null
                                       : sourceBound != null &&
                                         bindArgument(targetBound, sourceBound, bindings, wildcards, direction);
        }

        if (target.isWildcardType()) {
            return bindWildcard(target, source, bindings, wildcards);
        }

        // A capture can bind a variable, but cannot equal any concrete invariant type.
        return target.isGenericParameter() && bindings.putIfAbsent(target.getSimpleName(), source) == null;
    }

    /** In a lower bound, the projected type must be contained by the actual argument. */
    private static boolean bindReverseWildcard(
        final TypeReference projected,
        final TypeReference actual,
        final Map<String, TypeReference> bindings,
        final List<Map.Entry<GenericParameter, TypeReference>> wildcards) {

        if (!actual.isWildcardType()) {
            return false;
        }

        final TypeReference bound = wildcardBound(actual);

        if (bound == null) {
            return true;
        }

        final boolean lowerBound = actual.hasSuperBound();
        final TypeReference projectedBound = boundInDirection(projected, lowerBound);

        return projectedBound != null &&
               bindBound(projectedBound, bound, !lowerBound, bindings, wildcards);
    }

    /** Binds type arguments of parameterized owners before the member's own arguments. */
    private static boolean bindOwners(
        final IGenericInstance parameter,
        final IGenericInstance argument,
        final Map<String, TypeReference> bindings,
        final List<Map.Entry<GenericParameter, TypeReference>> wildcards,
        final BindingDirection direction) {

        if (!(parameter instanceof TypeReference) || !(argument instanceof TypeReference)) {
            return true;
        }

        final TypeReference targetOwner = ((TypeReference) parameter).getDeclaringType();
        final TypeReference sourceOwner = ((TypeReference) argument).getDeclaringType();

        return !(targetOwner instanceof IGenericInstance && sourceOwner instanceof IGenericInstance) ||
               bind((IGenericInstance) targetOwner, (IGenericInstance) sourceOwner, bindings, wildcards, direction);
    }

    /** Checks containment in the direction of the target wildcard before recording its constraints. */
    private static boolean bindWildcard(
        final TypeReference target,
        final TypeReference source,
        final Map<String, TypeReference> bindings,
        final List<Map.Entry<GenericParameter, TypeReference>> wildcards) {

        final TypeReference bound = wildcardBound(target);

        if (bound == null) {
            return true;
        }

        final boolean lowerBound = target.hasSuperBound();
        final TypeReference passed = boundInDirection(source, lowerBound);

        return passed != null && bindBound(bound, passed, lowerBound, bindings, wildcards);
    }

    private static boolean bindBound(
        final TypeReference bound,
        final TypeReference passed,
        final boolean lowerBound,
        final Map<String, TypeReference> bindings,
        final List<Map.Entry<GenericParameter, TypeReference>> wildcards) {

        if (bound.isArray()) {
            return bindArrayBound(bound, passed, lowerBound, bindings, wildcards);
        }

        if (bound instanceof IGenericInstance) {
            return bindParameterizedBound(bound, passed, lowerBound, bindings, wildcards);
        }

        if (bound.isGenericParameter()) {
            recordWildcardConstraint((GenericParameter) bound, passed, lowerBound, wildcards);
            return true;
        }

        return lowerBound ? MetadataHelper.isAssignableFrom(passed, bound)
                          : MetadataHelper.isAssignableFrom(bound, passed);
    }

    private static TypeReference boundInDirection(final TypeReference source, final boolean lowerBound) {
        if (!source.isWildcardType()) {
            return source;
        }

        if (lowerBound) {
            return source.hasSuperBound() ? source.getSuperBound() : null;
        }

        return source.getExtendsBound();
    }

    /** Checks array covariance without losing the dimensions of either remaining component. */
    private static boolean bindArrayBound(
        final TypeReference bound,
        final TypeReference passed,
        final boolean lowerBound,
        final Map<String, TypeReference> bindings,
        final List<Map.Entry<GenericParameter, TypeReference>> wildcards) {

        TypeReference element = bound;
        TypeReference argument = passed;

        while (element.isArray() && argument.isArray()) {
            element = element.getElementType();
            argument = argument.getElementType();
        }

        if (element.isArray()) {
            // Only a supertype of an array can contain a lower bound with remaining dimensions.
            return lowerBound && MetadataHelper.isAssignableFrom(argument, MetadataHelper.erase(element));
        }

        if (element.isPrimitive() || argument.isPrimitive()) {
            return MetadataHelper.isSameType(element, argument);
        }

        return bindBound(element, argument, lowerBound, bindings, wildcards);
    }

    private static void recordWildcardConstraint(
        final GenericParameter variable,
        final TypeReference passed,
        final boolean lowerBound,
        final List<Map.Entry<GenericParameter, TypeReference>> wildcards) {

        wildcards.add(new AbstractMap.SimpleEntry<>(
            variable,
            lowerBound ? WildcardType.makeSuper(passed) : passed
        ));
    }

    private static boolean bindParameterizedBound(
        final TypeReference bound,
        final TypeReference passed,
        final boolean lowerBound,
        final Map<String, TypeReference> bindings,
        final List<Map.Entry<GenericParameter, TypeReference>> wildcards) {

        if (lowerBound) {
            // The class of the lower bound must be a subtype of the class of the argument.
            if (!MetadataHelper.isAssignableFrom(MetadataHelper.erase(passed), MetadataHelper.erase(bound))) {
                return false;
            }

            final TypeDefinition definition = passed.resolve();
            final TypeReference projected = definition != null ? MetadataHelper.asSuper(definition, bound) : null;

            return !(projected instanceof IGenericInstance && passed instanceof IGenericInstance) ||
                   bind((IGenericInstance) projected, (IGenericInstance) passed, bindings, wildcards,
                        BindingDirection.REVERSE);
        }

        final TypeDefinition definition = bound.resolve();
        final TypeReference projected = definition != null ? MetadataHelper.asSuper(definition, passed) : null;

        return projected != null &&
               (!(projected instanceof IGenericInstance) ||
                bind((IGenericInstance) bound, (IGenericInstance) projected, bindings, wildcards));
    }

    static boolean accepts(final TypeReference parameterType, final TypeReference argumentType) {
        if (parameterType.isGenericParameter()) {
            final TypeReference boxed = argumentType.isPrimitive() ? MetadataHelper.getBoxedTypeOrSelf(argumentType)
                                                                   : argumentType;

            return all(
                typesOf(MetadataHelper.getUpperBound(parameterType)),
                bound -> bound.isGenericParameter() ||
                         (bound.containsGenericParameters()
                          ? MetadataHelper.isAssignableFrom(MetadataHelper.erase(bound), boxed)
                          : accepts(bound, boxed))
            );
        }

        if (parameterType.isPrimitive()) {
            final TypeReference unboxed = MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(argumentType);

            return unboxed.isPrimitive() && MetadataHelper.isAssignableFrom(parameterType, unboxed);
        }

        final TypeReference reference = argumentType.isPrimitive() ? MetadataHelper.getBoxedTypeOrSelf(argumentType)
                                                                   : argumentType;

        if (!MetadataHelper.isAssignableFrom(MetadataHelper.erase(parameterType), reference)) {
            return false;
        }

        if (parameterType.isArray() && reference.isArray() && !parameterType.getElementType().isPrimitive()) {
            return accepts(parameterType.getElementType(), reference.getElementType());
        }

        if (!(parameterType instanceof IGenericInstance)) {
            return true;
        }

        // The type arguments of the argument must be among those of the parameter.
        final TypeDefinition definition = parameterType.resolve();
        final TypeReference asParameterType = definition != null ? MetadataHelper.asSuper(definition, reference) : null;

        return !(asParameterType instanceof IGenericInstance) ||
               containsTypeArguments((IGenericInstance) parameterType, (IGenericInstance) asParameterType);
    }

    /** Tells whether the type arguments of a parameter allow those of an argument to be passed to it. */
    private static boolean containsTypeArguments(final IGenericInstance parameter, final IGenericInstance argument) {
        final List<TypeReference> targets = parameter.getTypeArguments();
        final List<TypeReference> sources = argument.getTypeArguments();

        for (int i = 0, n = Math.min(targets.size(), sources.size()); i < n; i++) {
            final TypeReference target = targets.get(i);

            if (target.isWildcardType() && target.hasSuperBound() && target.getSuperBound().isGenericParameter() &&
                !isSupertypeOfSome(sources.get(i), (GenericParameter) target.getSuperBound())) {

                return false;
            }

            if (target.isWildcardType() && target.hasExtendsBound() && target.getExtendsBound().isGenericParameter()) {
                final TypeReference source = sources.get(i);
                final TypeReference upper = boundInDirection(source, false);

                if (upper == null || !accepts(target.getExtendsBound(), upper)) {
                    return false;
                }
            }

            if (target instanceof IGenericInstance && target.containsGenericParameters() &&
                !sources.get(i).isWildcardType()) {

                // A nested type must be of the same class, with type arguments it allows in turn.
                final TypeReference source = sources.get(i);

                if (!(source instanceof IGenericInstance) ||
                    !MetadataHelper.isSameType(MetadataHelper.erase(target), MetadataHelper.erase(source)) ||
                    !containsTypeArguments((IGenericInstance) target, (IGenericInstance) source)) {

                    return false;
                }
            }

            // Of a type variable only the bounds are checked; other types which depend on one are left
            // to the inference of the compiler.
            if (target.isGenericParameter() ? !sources.get(i).isWildcardType() && !accepts(target, sources.get(i))
                                            : !target.containsGenericParameters() && !contains(target, sources.get(i))) {
                return false;
            }
        }

        return true;
    }

    /**
     * Tells whether a type argument may be a supertype of some type within the bounds of a type
     * variable, as a lower-bounded wildcard requires.
     */
    private static boolean isSupertypeOfSome(final TypeReference source, final GenericParameter variable) {
        final TypeReference lower = !source.isWildcardType() ? source
                                                             : source.hasSuperBound() ? source.getSuperBound() : null;

        return lower != null &&
               all(
                   typesOf(MetadataHelper.getUpperBound(variable)),
                   bound -> bound.isGenericParameter() ||
                            MetadataHelper.isAssignableFrom(MetadataHelper.erase(bound), lower) ||
                            MetadataHelper.isAssignableFrom(lower, MetadataHelper.erase(bound))
               );
    }

    static boolean contains(final TypeReference target, final TypeReference source) {
        if (!target.isWildcardType()) {
            return MetadataHelper.isSameType(target, source);
        }

        if (target.hasSuperBound()) {
            final TypeReference lower = source.isWildcardType() ? source.hasSuperBound() ? source.getSuperBound() : null
                                                                : source;

            return lower != null && MetadataHelper.isAssignableFrom(lower, target.getSuperBound());
        }

        if (!target.hasExtendsBound() || BuiltinTypes.Object.isEquivalentTo(target.getExtendsBound())) {
            return true;
        }

        final TypeReference upper = source.isWildcardType() ? source.hasExtendsBound() ? source.getExtendsBound() : null
                                                            : source;

        return upper != null && MetadataHelper.isAssignableFrom(target.getExtendsBound(), upper);
    }

    /** Tells whether the type given to a generic parameter is also one which the method throws. */
    static boolean isThrown(final GenericParameter parameter, final MethodDefinition method) {
        return any(variableChain(parameter),
                   name -> any(method.getThrownTypes(),
                               type -> type.isGenericParameter() && type.getSimpleName().equals(name)));
    }

    static List<TypeReference> typesOf(final TypeReference bound) {
        if (!(bound instanceof ICompoundType)) {
            return Collections.singletonList(bound);
        }

        final ICompoundType intersection = (ICompoundType) bound;
        final List<TypeReference> types = new ArrayList<>(intersection.getInterfaces());

        if (intersection.getBaseType() != null) {
            types.add(intersection.getBaseType());
        }

        return types;
    }

    static boolean isOverloaded(final MethodReference method) {
        return method == null ||
               method.getDeclaringType().resolve() == null ||
               overloads(method).size() > 1;
    }

    /**
     * Returns the methods, including the given one, which have its name and number of parameters.
     */
    static List<MethodReference> overloads(final MethodReference method) {
        final List<MethodReference> candidates = MetadataHelper.findMethods(
            method.getDeclaringType(),
            MetadataFilters.matchName(method.getName())
        );

        final List<MethodReference> overloads = new ArrayList<>();
        final int parameterCount = method.getParameters().size();

        for (final MethodReference candidate : candidates) {
            if (candidate.getParameters().size() == parameterCount) {
                overloads.add(candidate);
            }
        }

        return overloads;
    }

    /** Returns the names of a type variable and of the type variables which bound it. */
    static List<String> variableChain(final TypeReference variable) {
        final List<String> names = new ArrayList<>();

        TypeReference type = variable;

        while (type.isGenericParameter()) {
            names.add(type.getSimpleName());

            if (!((GenericParameter) type).hasExtendsBound()) {
                break;
            }

            type = ((GenericParameter) type).getExtendsBound();
        }

        return names;
    }

    /** Makes the type given to a variable accept a type which a lower-bounded result requires. */
    static void widenTo(final Map<String, TypeReference> arguments, final String name, final TypeReference lower) {
        final TypeReference current = arguments.get(name);

        if (current == null || current.isWildcardType() || !MetadataHelper.isAssignableFrom(current, lower)) {
            arguments.put(name, current == null || current.isWildcardType() ? lower : commonType(current, lower));
        }
    }

    /** Replaces a type given to a variable which is not within the upper bound a result requires. */
    static void keepWithin(final Map<String, TypeReference> arguments, final String name, final TypeReference upper) {
        final TypeReference current = arguments.get(name);

        if (current == null || current.isWildcardType() || !MetadataHelper.isAssignableFrom(upper, current)) {
            arguments.put(name, upper);
        }
    }

    /**
     * Widens the type given to a class variable which bounds another until it accepts the type given to
     * the latter.
     */
    static Map<String, TypeReference> withinClassBounds(
        final TypeDefinition definition,
        final Map<String, TypeReference> arguments) {

        final Map<String, TypeReference> reconciled = new HashMap<>(arguments);
        final List<GenericParameter> variables = receiverVariables(definition);

        // A bound may change a variable whose own bound was already processed.
        for (int pass = 0; pass < variables.size(); pass++) {
            final Map<String, TypeReference> previous = new HashMap<>(reconciled);

            for (final GenericParameter variable : variables) {
                reconcileClassBound(reconciled, variable);
            }

            if (previous.equals(reconciled)) {
                break;
            }
        }

        return reconciled;
    }

    private static void reconcileClassBound(
        final Map<String, TypeReference> arguments,
        final GenericParameter variable) {

        if (!variable.hasExtendsBound()) {
            return;
        }

        final TypeReference bound = variable.getExtendsBound();
        final TypeReference lower = arguments.get(variable.getSimpleName());

        if (bound.isGenericParameter()) {
            final TypeReference upper = arguments.get(bound.getSimpleName());

            if (lower != null && upper != null) {
                arguments.put(bound.getSimpleName(), commonType(upper, lower));
            }

            return;
        }

        for (final TypeReference component : typesOf(bound)) {
            fixBoundArguments(arguments, component, lower);
        }
    }

    private static void fixBoundArguments(
        final Map<String, TypeReference> arguments,
        final TypeReference bound,
        final TypeReference argument) {

        final TypeDefinition boundType = bound instanceof IGenericInstance ? bound.resolve() : null;

        if (boundType == null || argument == null || argument.isWildcardType()) {
            return;
        }

        final TypeReference viewed = MetadataHelper.asSuper(boundType, argument);

        fixProjectedBoundArguments(arguments, bound, viewed);
    }

    /** Reconciles invariant arguments of matching parameterized types, including their owners. */
    private static void fixProjectedBoundArguments(
        final Map<String, TypeReference> arguments,
        final TypeReference target,
        final TypeReference source) {

        if (!(target instanceof IGenericInstance) || !(source instanceof IGenericInstance)) {
            return;
        }

        final TypeReference targetOwner = target.getDeclaringType();
        final TypeReference sourceOwner = source.getDeclaringType();

        if (targetOwner instanceof IGenericInstance &&
            sourceOwner instanceof IGenericInstance &&
            targetOwner.getInternalName().equals(sourceOwner.getInternalName())) {

            fixProjectedBoundArguments(arguments, targetOwner, sourceOwner);
        }

        final List<TypeReference> targets = ((IGenericInstance) target).getTypeArguments();
        final List<TypeReference> sources = ((IGenericInstance) source).getTypeArguments();

        for (int i = 0, n = Math.min(targets.size(), sources.size()); i < n; i++) {
            fixBoundArgument(arguments, targets.get(i), sources.get(i));
        }
    }

    private static void fixBoundArgument(
        final Map<String, TypeReference> arguments,
        final TypeReference target,
        final TypeReference source) {

        if (source.isWildcardType() || source.isGenericParameter() || source.isPrimitive()) {
            return;
        }

        if (target.isArray() && source.isArray()) {
            fixBoundArgument(arguments, target.getElementType(), source.getElementType());
            return;
        }

        if (target.isWildcardType()) {
            fixWildcardBoundArgument(arguments, target, source);
        }
        else if (target.isGenericParameter()) {
            arguments.put(target.getSimpleName(), source);
        }
        else {
            fixBoundArguments(arguments, target, source);
        }
    }

    private static void fixWildcardBoundArgument(
        final Map<String, TypeReference> arguments,
        final TypeReference wildcard,
        final TypeReference source) {

        TypeReference bound = wildcardBound(wildcard);
        TypeReference actual = source;

        if (bound == null) {
            return;
        }

        while (bound.isArray() && actual.isArray()) {
            bound = bound.getElementType();
            actual = actual.getElementType();
        }

        if (bound.isGenericParameter() && !actual.isPrimitive() && !actual.isGenericParameter()) {
            if (wildcard.hasSuperBound()) {
                keepWithin(arguments, bound.getSimpleName(), actual);
            }
            else {
                widenTo(arguments, bound.getSimpleName(), actual);
            }
        }
        else if (wildcard.hasSuperBound()) {
            fixLowerBoundArguments(arguments, bound, actual);
        }
        else {
            fixBoundArguments(arguments, bound, actual);
        }
    }

    /** Projects a parameterized lower bound onto the supertype that the actual argument names. */
    private static void fixLowerBoundArguments(
        final Map<String, TypeReference> arguments,
        final TypeReference bound,
        final TypeReference actual) {

        if (!(bound instanceof IGenericInstance) || !(actual instanceof IGenericInstance)) {
            return;
        }

        final TypeDefinition definition = actual.resolve();
        final TypeReference projected = definition != null ? MetadataHelper.asSuper(definition, bound) : null;

        fixProjectedBoundArguments(arguments, projected, actual);
    }

    /** Returns the type variables of the class of a method which its own ones do not shadow. */
    static List<GenericParameter> classVariables(final MethodDefinition method) {
        final List<GenericParameter> variables = new ArrayList<>();

        for (final GenericParameter variable : receiverVariables(method.getDeclaringType())) {
            if (!any(method.getGenericParameters(),
                     own -> own.getSimpleName().equals(variable.getSimpleName()))) {

                variables.add(variable);
            }
        }

        return variables;
    }

    /** Collects visible class variables without crossing a static nesting boundary. */
    static List<GenericParameter> receiverVariables(final TypeDefinition definition) {
        final List<GenericParameter> variables = new ArrayList<>();
        final Set<String> names = new HashSet<>();

        for (TypeDefinition current = definition; current != null; current = enclosingClass(current)) {
            for (final GenericParameter variable : current.getGenericParameters()) {
                if (names.add(variable.getSimpleName())) {
                    variables.add(variable);
                }
            }
        }

        return variables;
    }

    static TypeDefinition enclosingClass(final TypeDefinition definition) {
        final TypeReference owner = definition.getDeclaringType();
        return !definition.isStatic() && owner != null ? owner.resolve() : null;
    }
}
