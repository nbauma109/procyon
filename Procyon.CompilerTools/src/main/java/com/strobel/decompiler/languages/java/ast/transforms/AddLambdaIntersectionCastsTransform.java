/*
 * AddLambdaIntersectionCastsTransform.java
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.*;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.semantics.ResolveResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A call site of {@code LambdaMetafactory.altMetafactory} may ask for interfaces besides the
 * functional one, being {@code Serializable} or markers.  Only an intersection cast on the lambda or
 * method reference keeps them when the code is compiled again.
 */
public class AddLambdaIntersectionCastsTransform extends ContextTrackingVisitor<Void> {
    private static final int FLAGS_INDEX = 3;
    private static final int MARKER_COUNT_INDEX = 4;

    public AddLambdaIntersectionCastsTransform(final DecompilerContext context) {
        super(context);
    }

    @Override
    public Void visitLambdaExpression(final LambdaExpression node, final Void data) {
        super.visitLambdaExpression(node, data);
        addCast(node);
        return null;
    }

    @Override
    public Void visitMethodGroupExpression(final MethodGroupExpression node, final Void data) {
        super.visitMethodGroupExpression(node, data);
        addCast(node);
        return null;
    }

    private void addCast(final Expression node) {
        final DynamicCallSite callSite = node.getUserData(Keys.DYNAMIC_CALL_SITE);

        if (callSite == null || !"altMetafactory".equals(callSite.getBootstrapMethod().getName())) {
            return;
        }

        final TypeReference requested = callSite.getMethodType().getReturnType();
        final TypeReference narrowed = narrowestType(callSite, requested);
        final List<TypeReference> interfaces = additionalInterfaces(callSite, narrowed);
        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

        if (astBuilder == null || interfaces.isEmpty() && narrowed == requested) {
            return;
        }

        final CastExpression existing = castStatingType(node, narrowed);
        final TypeReference inferred = functionalType(node, callSite, narrowed);
        List<TypeReference> additional = additionalTypes(interfaces, inferred);
        final TypeReference function = compatibleFunctionalType(inferred, additional);

        if (function != inferred) {
            additional = additionalTypes(interfaces, function);
        }

        final AstType functionalType = astBuilder.convertType(function);
        final AstType castType;

        if (interfaces.isEmpty()) {
            castType = functionalType.clone();
        }
        else {
            final AstType[] additionalTypes = new AstType[interfaces.size()];

            for (int i = 0; i < additionalTypes.length; i++) {
                additionalTypes[i] = astBuilder.convertType(additional.get(i));
            }

            castType = new IntersectionType(functionalType.clone(), additionalTypes);
        }

        final CastExpression cast;

        if (existing != null) {
            existing.setType(castType);
            cast = existing;
        }
        else {
            cast = node.replaceWith(input -> new CastExpression(castType, (Expression) input));
        }

        keepSelectedOverload(cast, requested, narrowed, function, interfaces, astBuilder);

        // javac can crash when an intersection-cast lambda is the direct operand of instanceof.
        // Widening the operand to Object preserves the runtime test and avoids that compiler bug.
        if (castType instanceof IntersectionType && cast.getParent() instanceof InstanceOfExpression) {
            cast.replaceWith(input -> new CastExpression(astBuilder.convertType(BuiltinTypes.Object), (Expression) input));
        }
    }

    /**
     * Casts to the interface the call site asks for where whatever else the lambda implements would
     * make it fit another overload.
     */
    private void keepSelectedOverload(
        final CastExpression cast,
        final TypeReference requested,
        final TypeReference narrowed,
        final TypeReference function,
        final List<TypeReference> interfaces,
        final AstBuilder astBuilder) {

        final List<TypeReference> additional = new ArrayList<>(interfaces);

        if (narrowed != requested) {
            additional.add(narrowed);
        }

        if (isAmbiguousArgument(cast, requested, additional)) {
            final boolean receiver = cast.getParent() instanceof MemberReferenceExpression &&
                                     ((MemberReferenceExpression) cast.getParent()).getTarget() == cast;

            // What a method is invoked on keeps the type it has, which the function names.
            final AstType selecting = astBuilder.convertType(receiver ? function : selectingType(requested, narrowed, function));

            cast.replaceWith(input -> new CastExpression(selecting, (Expression) input));
        }
    }

    private static List<TypeReference> additionalTypes(final List<TypeReference> interfaces, final TypeReference functionalType) {
        final List<TypeReference> result = new ArrayList<>();

        for (final TypeReference type : interfaces) {
            result.add(additionalType(type, functionalType, interfaces));
        }

        return result;
    }

    /**
     * Returns the type to name for an additional interface.  It is best left raw, unless the functional
     * type, or another interface without variables, fixes an ancestor they share.
     */
    private static TypeReference additionalType(
        final TypeReference type,
        final TypeReference functionalType,
        final List<TypeReference> interfaces) {

        final TypeDefinition definition = type.resolve();

        if (definition == null || !definition.isGenericDefinition()) {
            return MetadataHelper.erase(type);
        }

        final List<TypeReference> fixing = new ArrayList<>();

        fixing.add(functionalType);

        for (final TypeReference other : interfaces) {
            final TypeDefinition resolved = other.resolve();

            if (resolved != null && !resolved.isGenericDefinition()) {
                fixing.add(resolved);
            }
        }

        final Map<String, TypeReference> fixed = variablesFixedBy(definition, fixing);

        if (fixed.isEmpty()) {
            return MetadataHelper.erase(type);
        }

        final List<TypeReference> typeArguments = new ArrayList<>();

        for (final GenericParameter variable : definition.getGenericParameters()) {
            final TypeReference argument = fixed.containsKey(variable.getName()) ? fixed.get(variable.getName())
                                                                                  : unfixedArgument(variable);

            if (argument == null) {
                return MetadataHelper.erase(type);
            }

            typeArguments.add(argument);
        }

        final TypeReference result = definition.makeGenericType(typeArguments);

        return isWithinBounds((IGenericInstance) result, definition) ? result : MetadataHelper.erase(type);
    }

    private static TypeReference compatibleFunctionalType(
        final TypeReference functionalType,
        final List<TypeReference> interfaces) {

        for (final TypeReference additional : interfaces) {
            if (sharesRawGenericAncestor(functionalType, additional)) {
                return MetadataHelper.erase(functionalType);
            }
        }

        return functionalType;
    }

    private static boolean sharesRawGenericAncestor(final TypeReference functionalType, final TypeReference additional) {
        if (MetadataHelper.isRawType(additional)) {
            final TypeReference ancestor = MetadataHelper.asSuper(additional, functionalType);

            if (ancestor != null && !MetadataHelper.isRawType(ancestor)) {
                return true;
            }
        }

        for (final TypeReference parent : MetadataHelper.getInterfaces(additional)) {
            if (sharesRawGenericAncestor(functionalType, parent)) {
                return true;
            }
        }

        return false;
    }

    /** Returns the type the cast which selects an overload names: the interface the call site asks for, with its type arguments. */
    private static TypeReference selectingType(final TypeReference requested, final TypeReference narrowed, final TypeReference function) {
        if (narrowed == requested) {
            return function;
        }

        final TypeDefinition definition = requested.resolve();
        final TypeReference parent = definition != null ? MetadataHelper.asSuper(definition, function) : null;

        return parent != null ? parent : MetadataHelper.erase(requested);
    }

    /**
     * A marker may extend the interface the call site asks for, as newer compilers ask for the parent.
     * The lambda then implements the function of the marker, which is named in its place, so that the
     * two cannot disagree about type arguments.
     */
    private static TypeReference narrowestType(final DynamicCallSite callSite, final TypeReference requested) {
        for (final TypeReference marker : markers(callSite)) {
            if (implementsInterface(marker, requested)) {
                return marker;
            }
        }

        return requested;
    }

    private static List<TypeReference> markers(final DynamicCallSite callSite) {
        final List<Object> arguments = callSite.getBootstrapArguments();
        final List<TypeReference> result = new ArrayList<>();

        if ((flags(callSite) & LambdaToAnonymousClassTransform.FLAG_MARKERS) != 0 &&
            arguments.size() > MARKER_COUNT_INDEX &&
            arguments.get(MARKER_COUNT_INDEX) instanceof Number) {

            final int first = MARKER_COUNT_INDEX + 1;
            final int end = Math.min(arguments.size(), first + ((Number) arguments.get(MARKER_COUNT_INDEX)).intValue());

            for (final Object marker : arguments.subList(first, end)) {
                if (marker instanceof TypeReference) {
                    result.add((TypeReference) marker);
                }
            }
        }

        return result;
    }

    private static int flags(final DynamicCallSite callSite) {
        final List<Object> arguments = callSite.getBootstrapArguments();

        return arguments.size() > FLAGS_INDEX && arguments.get(FLAGS_INDEX) instanceof Number
               ? ((Number) arguments.get(FLAGS_INDEX)).intValue()
               : 0;
    }

    /**
     * Returns the interfaces the object has to implement which the functional interface does not
     * already extend.
     */
    private List<TypeReference> additionalInterfaces(final DynamicCallSite callSite, final TypeReference functionalType) {
        final List<TypeReference> result = new ArrayList<>();

        for (final TypeReference marker : markers(callSite)) {
            if (!implementsInterface(functionalType, marker)) {
                result.add(marker);
            }
        }

        final TypeReference serializable = new MetadataParser(context.getCurrentType()).parseTypeDescriptor("java/io/Serializable");

        if ((flags(callSite) & LambdaToAnonymousClassTransform.FLAG_SERIALIZABLE) != 0 &&
            !implementsInterface(functionalType, serializable) &&
            result.stream().noneMatch(marker -> implementsInterface(marker, serializable))) {

            result.add(serializable);
        }

        return result;
    }

    /**
     * Returns what an unconstrained variable stands for: its bound, or unknown if that cannot be
     * written as a type argument or could refer to the variables.
     */
    private static TypeReference unfixedArgument(final GenericParameter variable) {
        final TypeReference bound = boundOf(variable);

        return bound == null || bound instanceof IGenericInstance || bound.isGenericParameter() || bound.isCompoundType()
               ? com.strobel.assembler.metadata.WildcardType.unbounded()
               : bound;
    }

    private static boolean implementsInterface(final TypeReference type, final TypeReference candidate) {
        return MetadataHelper.isSubType(MetadataHelper.erase(type), MetadataHelper.erase(candidate));
    }

    /**
     * Returns the cast which already states the functional type of an expression, if the intersection
     * can take its place.  A cast which selects an overload has to stay around the intersection.
     */
    private static CastExpression castStatingType(final Expression node, final TypeReference requested) {
        if (!(node.getParent() instanceof CastExpression) || node.getParent().getUserData(Keys.SELECTS_OVERLOAD) != null) {
            return null;
        }

        final CastExpression cast = (CastExpression) node.getParent();
        final TypeReference type = cast.getType().toTypeReference();

        return type != null && isSameErasure(type, requested) ? cast : null;
    }

    /**
     * Returns the functional interface with the type arguments the cast has to state.  Those written
     * around the expression or inferred for it are preferred, as the call site only knows erasures,
     * but they have to agree with the parameters and the result it asks for.
     */
    private TypeReference functionalType(
        final Expression node,
        final DynamicCallSite callSite,
        final TypeReference requested) {

        final TypeDefinition definition = requested.resolve();

        if (definition == null) {
            return statedParameterization(node, requested);
        }

        if (!definition.isGenericDefinition()) {
            return definition;
        }

        final Object instantiated = callSite.getBootstrapArguments().get(2);
        final MethodReference method = functionMethod(definition, callSite);

        if (method == null) {
            return MetadataHelper.erase(definition);
        }

        final IMethodSignature signature = (IMethodSignature) instantiated;

        final List<TypeReference> candidates = statedTypes(node);

        final Map<String, TypeReference> fixed = variablesFixedBy(definition, markers(callSite));

        candidates.add(node.getUserData(Keys.TYPE_REFERENCE));

        for (final TypeReference stated : candidates) {
            final TypeReference candidate = narrowedTo(definition, withoutWildcards(stated));

            if (candidate != null &&
                isWithinBounds((IGenericInstance) candidate, definition) &&
                hasArguments((IGenericInstance) candidate, definition, fixed) &&
                agreesWith(method, candidate, signature)) {

                return candidate;
            }
        }

        return deriveType(definition, method, signature, fixed);
    }

    /**
     * Returns what the variables of an interface have to stand for.  A type which leaves its own
     * variables open tells nothing.
     */
    private static Map<String, TypeReference> variablesFixedBy(final TypeDefinition definition, final List<TypeReference> types) {
        final Map<String, TypeReference> result = new HashMap<>();

        for (final TypeReference type : types) {
            final TypeDefinition resolved = type.resolve();

            if (type instanceof IGenericInstance) {
                unifyAncestors(definition, type, result);
            }
            else if (resolved != null && !resolved.isGenericDefinition()) {
                unifyAncestors(definition, resolved, result);
            }
        }

        return result;
    }

    private static boolean hasArguments(
        final IGenericInstance type,
        final TypeDefinition definition,
        final Map<String, TypeReference> required) {

        final List<TypeReference> typeArguments = type.getTypeArguments();
        final List<GenericParameter> variables = definition.getGenericParameters();

        for (int i = 0; i < variables.size() && i < typeArguments.size(); i++) {
            final TypeReference argument = required.get(variables.get(i).getName());

            if (argument != null && !MetadataHelper.isSameType(argument, typeArguments.get(i))) {
                return false;
            }
        }

        return true;
    }

    private static void unifyAncestors(
        final TypeDefinition definition,
        final TypeReference type,
        final Map<String, TypeReference> variables) {

        for (final TypeReference parent : MetadataHelper.getInterfaces(type)) {
            final TypeDefinition resolved = parent.resolve();

            if (parent instanceof IGenericInstance && resolved != null) {
                final TypeReference inherited = MetadataHelper.asSuper(resolved, definition);

                if (inherited != null) {
                    unify(inherited, parent, variables);
                }
            }

            unifyAncestors(definition, parent, variables);
        }
    }

    /** Collects what the variables in a pattern stand for where it matches a type. */
    private static void unify(final TypeReference pattern, final TypeReference actual, final Map<String, TypeReference> variables) {
        if (pattern.isGenericParameter()) {
            variables.put(pattern.getSimpleName(), actual);
        }
        else if (pattern.isArray() && actual.isArray()) {
            unify(pattern.getElementType(), actual.getElementType(), variables);
        }
        else if (pattern.isWildcardType() && actual.isWildcardType()) {
            unifyBounds(pattern, actual, variables);
        }
        else if (pattern instanceof IGenericInstance && actual instanceof IGenericInstance) {
            final List<TypeReference> patterns = ((IGenericInstance) pattern).getTypeArguments();
            final List<TypeReference> actuals = ((IGenericInstance) actual).getTypeArguments();

            for (int i = 0; i < patterns.size() && i < actuals.size(); i++) {
                unify(patterns.get(i), actuals.get(i), variables);
            }
        }
    }

    private static void unifyBounds(final TypeReference pattern, final TypeReference actual, final Map<String, TypeReference> variables) {
        if (pattern.hasExtendsBound() && actual.hasExtendsBound()) {
            unify(pattern.getExtendsBound(), actual.getExtendsBound(), variables);
        }

        if (pattern.hasSuperBound() && actual.hasSuperBound()) {
            unify(pattern.getSuperBound(), actual.getSuperBound(), variables);
        }
    }

    /**
     * Returns the interface with the type arguments which make it the given one, if that is a parent
     * of it, or else the given type if it is that interface.
     */
    private static TypeReference narrowedTo(final TypeDefinition definition, final TypeReference stated) {
        if (stated == null || isSameErasure(stated, definition)) {
            return stated;
        }

        final TypeDefinition parent = stated.resolve();
        final TypeReference inherited = parent != null && implementsInterface(definition, parent)
                                        ? MetadataHelper.asSuper(parent, definition)
                                        : null;

        if (inherited == null) {
            return null;
        }

        final Map<String, TypeReference> variables = new HashMap<>();

        unify(inherited, stated, variables);

        final List<TypeReference> typeArguments = new ArrayList<>();

        for (final GenericParameter variable : definition.getGenericParameters()) {
            final TypeReference argument = variables.get(variable.getName());

            if (argument == null) {
                return null;
            }

            typeArguments.add(argument);
        }

        return definition.makeGenericType(typeArguments);
    }

    /** Returns what is stated of an interface which cannot be resolved, as it is the only source of its type arguments. */
    private TypeReference statedParameterization(final Expression node, final TypeReference requested) {
        for (final TypeReference stated : statedTypes(node)) {
            if (stated instanceof IGenericInstance && isSameErasure(stated, requested)) {
                return stated;
            }
        }

        return requested;
    }

    /** Returns the types which the casts around an expression and what surrounds them state for it. */
    private List<TypeReference> statedTypes(final Expression node) {
        final List<TypeReference> result = new ArrayList<>();

        Expression current = enclosingChoice(node);

        while (current.getParent() instanceof CastExpression) {
            final CastExpression cast = (CastExpression) current.getParent();

            result.add(cast.getType().toTypeReference());
            current = enclosingChoice(cast);
        }

        final TypeReference assigned = assignedType(current);

        if (assigned != null) {
            result.add(assigned);
        }

        final AstType declared = declaredType(current.getParent());

        if (declared != null) {
            result.add(declared.toTypeReference());
        }

        result.add(passedAsType(current));
        result.addAll(lambdaResultTypes(current));

        return result;
    }

    /** Returns what the lambda which has an expression as its result may be expected to return. */
    private List<TypeReference> lambdaResultTypes(final Expression node) {
        final List<TypeReference> result = new ArrayList<>();
        final LambdaExpression lambda = lambdaReturning(node);
        final DynamicCallSite callSite = lambda != null ? lambda.getUserData(Keys.DYNAMIC_CALL_SITE) : null;

        if (callSite == null) {
            return result;
        }

        final List<TypeReference> targets = statedTypes(lambda);

        targets.add(lambda.getUserData(Keys.TYPE_REFERENCE));

        for (final TypeReference target : targets) {
            final TypeReference returned = returnTypeOf(withoutWildcards(target), callSite);

            if (returned != null) {
                result.add(returned);
            }
        }

        return result;
    }

    private static LambdaExpression lambdaReturning(final Expression node) {
        final AstNode parent = node.getParent();

        if (parent instanceof LambdaExpression) {
            return (LambdaExpression) parent;
        }

        if (parent instanceof ReturnStatement) {
            for (AstNode ancestor = parent.getParent(); ancestor != null; ancestor = ancestor.getParent()) {
                if (ancestor instanceof LambdaExpression) {
                    return (LambdaExpression) ancestor;
                }

                if (ancestor instanceof MethodDeclaration) {
                    break;
                }
            }
        }

        return null;
    }

    private static TypeReference returnTypeOf(final TypeReference functionalType, final DynamicCallSite callSite) {
        final TypeDefinition definition = functionalType != null ? functionalType.resolve() : null;

        if (definition == null) {
            return null;
        }

        final MethodReference method = functionMethod(definition, callSite);
        final MethodReference member = method != null ? MetadataHelper.asMemberOf(method, functionalType) : null;

        return member != null ? member.getReturnType() : null;
    }

    /** Returns the type of the parameter an expression is passed as, if every name in it can be written here. */
    private TypeReference passedAsType(final Expression node) {
        final Argument argument = argumentOf(node);

        if (argument == null) {
            return null;
        }

        MethodReference method = argument.method;

        final TypeReference owner = ownerType(argument.invocation);
        final MethodDefinition definition = method.resolve();

        if (owner != null && definition != null) {
            final TypeReference declaringType = MetadataHelper.asSuper(definition.getDeclaringType(), owner);
            final MethodReference member = declaringType instanceof IGenericInstance
                                           ? MetadataHelper.asMemberOf(definition, declaringType)
                                           : null;

            if (member != null) {
                method = member;
            }
        }

        final TypeReference type = parameterType(method, argument.position, argument.count);

        return type != null && isInScope(type, definition) ? type : null;
    }

    /** Returns the type which is created, or on which a method is invoked, if there is one to see. */
    private TypeReference ownerType(final AstNode invocation) {
        if (invocation instanceof ObjectCreationExpression) {
            return ((ObjectCreationExpression) invocation).getType().toTypeReference();
        }

        final AstNode target = ((InvocationExpression) invocation).getTarget();

        if (!(target instanceof MemberReferenceExpression)) {
            return null;
        }

        return typeOf(((MemberReferenceExpression) target).getTarget());
    }

    /** Tells whether the variables a type mentions are those of the code being written. */
    private boolean isInScope(final TypeReference type, final MethodDefinition invoked) {
        if (type.isWildcardType()) {
            final TypeReference bound = boundOf(type);

            return bound == null || isInScope(bound, invoked);
        }

        if (type.isArray()) {
            return isInScope(type.getElementType(), invoked);
        }

        if (type instanceof IGenericInstance) {
            return ((IGenericInstance) type).getTypeArguments().stream().allMatch(argument -> isInScope(argument, invoked));
        }

        if (!(type instanceof GenericParameter)) {
            return true;
        }

        final IGenericParameterProvider owner = ((GenericParameter) type).getOwner();

        if (owner instanceof IMethodSignature) {
            return owner != invoked && owner == context.getCurrentMethod();
        }

        for (TypeReference current = context.getCurrentType(); current != null; current = current.getDeclaringType()) {
            if (owner instanceof TypeReference && isSameErasure((TypeReference) owner, current)) {
                return true;
            }
        }

        return false;
    }

    /** Returns the bound of a wildcard or of a variable, or Object if a variable has none. */
    private static TypeReference boundOf(final TypeReference type) {
        if (type.hasSuperBound()) {
            return type.getSuperBound();
        }

        if (type.hasExtendsBound()) {
            return type.getExtendsBound();
        }

        return type.isGenericParameter() ? BuiltinTypes.Object : null;
    }

    /**
     * Returns a parameterized type with the bounds of its wildcards in their place, as the cast names
     * the type which is implemented, or null if there is no such type.
     */
    private static TypeReference withoutWildcards(final TypeReference type) {
        if (!(type instanceof IGenericInstance)) {
            return null;
        }

        final List<TypeReference> typeArguments = new ArrayList<>();
        boolean changed = false;

        for (final TypeReference argument : ((IGenericInstance) type).getTypeArguments()) {
            final TypeReference actual = argument.isWildcardType() ? boundOf(argument) : argument;

            if (actual == null) {
                return null;
            }

            changed |= actual != argument;
            typeArguments.add(actual);
        }

        final TypeDefinition definition = type.resolve();

        if (!changed) {
            return type;
        }

        return definition != null ? definition.makeGenericType(typeArguments) : null;
    }

    private static boolean isWithinBounds(final IGenericInstance type, final TypeDefinition definition) {
        return outOfBounds(type.getTypeArguments(), definition).isEmpty();
    }

    /** Returns the positions of the arguments which are not within the bounds of their variables. */
    private static List<Integer> outOfBounds(final List<TypeReference> typeArguments, final TypeDefinition definition) {
        final List<Integer> result = new ArrayList<>();
        final List<GenericParameter> variables = definition.getGenericParameters();

        // Bounds in terms of other variables can only be checked once those are known.
        final Map<TypeReference, TypeReference> substitutions = substitutionsOf(variables, typeArguments);

        for (int i = 0; i < variables.size() && i < typeArguments.size(); i++) {
            if (!isWithin(typeArguments.get(i), variables.get(i), substitutions)) {
                result.add(i);
            }
        }

        return result;
    }

    /** Returns what the variables stand for, or nothing at all if some argument says nothing of it. */
    private static Map<TypeReference, TypeReference> substitutionsOf(
        final List<GenericParameter> variables,
        final List<TypeReference> typeArguments) {

        final Map<TypeReference, TypeReference> result = new HashMap<>();

        for (int i = 0; i < variables.size() && i < typeArguments.size(); i++) {
            final TypeReference known = knownValue(typeArguments.get(i));

            if (known == null) {
                return Collections.emptyMap();
            }

            result.put(variables.get(i), known);
        }

        return result;
    }

    private static boolean isRecursive(final GenericParameter variable) {
        return variable.hasExtendsBound() && isNested(variable.getExtendsBound(), variable);
    }

    /** Returns what an argument tells of the variable, which is the bound of a wildcard. */
    private static TypeReference knownValue(final TypeReference argument) {
        if (!argument.isWildcardType()) {
            return argument;
        }

        return argument.hasExtendsBound() && !MetadataHelper.isSameType(argument.getExtendsBound(), BuiltinTypes.Object)
               ? argument.getExtendsBound()
               : null;
    }

    private static boolean isWithin(
        final TypeReference argument,
        final GenericParameter variable,
        final Map<TypeReference, TypeReference> substitutions) {

        if (argument.isWildcardType() || !variable.hasExtendsBound()) {
            return true;
        }

        final List<TypeReference> bounds = boundsOf(argument);

        if (!boundsOf(variable).stream().allMatch(
            required -> bounds.stream().anyMatch(bound -> implementsInterface(bound, required)))) {

            return false;
        }

        // Type arguments of a bound matter.
        return componentsOf(variable.getExtendsBound()).stream().allMatch(
            component -> !(component instanceof IGenericInstance || component.isGenericParameter()) ||
                         isSubTypeOfBound(argument, component, substitutions)
        );
    }

    /** Tells whether an argument is a parameterized subtype of a bound, with the variables it mentions replaced. */
    private static boolean isSubTypeOfBound(
        final TypeReference argument,
        final TypeReference bound,
        final Map<TypeReference, TypeReference> substitutions) {

        // Without substitutions, a bound in terms of the variables cannot be checked.
        if (mentionsVariable(bound) && substitutions.isEmpty()) {
            return true;
        }

        final TypeReference required = mentionsVariable(bound) ? TypeSubstitutionVisitor.instance().visit(bound, substitutions)
                                                               : bound;

        return !MetadataHelper.isRawType(argument) && MetadataHelper.isSubType(argument, required);
    }

    /** Returns the types a bound is made of, without erasing them. */
    private static List<TypeReference> componentsOf(final TypeReference bound) {
        final List<TypeReference> result = new ArrayList<>();

        if (bound instanceof ICompoundType) {
            final ICompoundType compoundType = (ICompoundType) bound;

            if (compoundType.getBaseType() != null) {
                result.add(compoundType.getBaseType());
            }

            result.addAll(compoundType.getInterfaces());
        }
        else {
            result.add(bound);
        }

        return result;
    }

    private static boolean mentionsVariable(final TypeReference type) {
        if (type.isWildcardType()) {
            final TypeReference bound = boundOf(type);

            return bound != null && mentionsVariable(bound);
        }

        return type.isGenericParameter() ||
               type instanceof IGenericInstance &&
               ((IGenericInstance) type).getTypeArguments().stream().anyMatch(AddLambdaIntersectionCastsTransform::mentionsVariable);
    }

    /**
     * Returns the type of what an expression is assigned to.  A field is seen as a member of the object
     * which has it.
     */
    private TypeReference assignedType(final AstNode node) {
        if (!(node.getParent() instanceof AssignmentExpression) ||
            ((AssignmentExpression) node.getParent()).getRight() != node) {

            return null;
        }

        final Expression left = ((AssignmentExpression) node.getParent()).getLeft();
        final MemberReference member = left.getUserData(Keys.MEMBER_REFERENCE);
        final FieldDefinition field = member instanceof FieldReference ? ((FieldReference) member).resolve() : null;
        final TypeReference type = field != null ? fieldType(field, left) : typeOf(left);

        return type != null && isInScope(type, null) ? type : null;
    }

    private TypeReference fieldType(final FieldDefinition field, final Expression access) {
        final TypeReference owner = access instanceof MemberReferenceExpression
                                    ? typeOf(((MemberReferenceExpression) access).getTarget())
                                    : null;

        if (owner != null) {
            final TypeReference declaringType = MetadataHelper.asSuper(field.getDeclaringType(), owner);

            if (declaringType instanceof IGenericInstance) {
                return MetadataHelper.asMemberOf(field, declaringType).getFieldType();
            }
        }

        return field.getFieldType();
    }

    private TypeReference typeOf(final Expression expression) {
        final ResolveResult result = new JavaResolver(context).apply(expression);

        return result != null ? result.getType() : null;
    }

    /** Returns the type declared for a variable which is initialized, or for a result which is returned. */
    private static AstType declaredType(final AstNode parent) {
        if (parent instanceof VariableInitializer) {
            if (parent.getParent() instanceof VariableDeclarationStatement) {
                return ((VariableDeclarationStatement) parent.getParent()).getType();
            }

            if (parent.getParent() instanceof FieldDeclaration) {
                return ((FieldDeclaration) parent.getParent()).getReturnType();
            }
        }

        if (parent instanceof ReturnStatement) {
            for (AstNode ancestor = parent.getParent();
                 ancestor != null && !(ancestor instanceof LambdaExpression);
                 ancestor = ancestor.getParent()) {

                if (ancestor instanceof MethodDeclaration) {
                    return ((MethodDeclaration) ancestor).getReturnType();
                }
            }
        }

        return null;
    }

    /**
     * Returns the abstract method an interface has for the function of a call site, as seen from the
     * interface.  The erased descriptor of the call site tells it from methods of the same name which
     * redeclare those of Object, or are overloads.
     */
    private static MethodReference functionMethod(final TypeDefinition type, final DynamicCallSite callSite) {
        final Object signature = callSite.getBootstrapArguments().get(2);

        if (!(signature instanceof IMethodSignature)) {
            return null;
        }

        final List<MethodReference> candidates = new ArrayList<>();

        collectFunctionCandidates(
            type,
            callSite.getMethodName(),
            ((IMethodSignature) signature).getParameters().size(),
            callSite.getBootstrapArguments().get(0),
            candidates
        );

        MethodReference result = null;

        // Inherited declarations which override each other leave the narrowest result to implement.
        for (final MethodReference candidate : candidates) {
            if (result == null || returnsNarrower(candidate, result)) {
                result = candidate;
            }
        }

        return result;
    }

    /** Collects the abstract methods of an interface and its parents, as they are seen from the interface. */
    private static void collectFunctionCandidates(
        final TypeReference type,
        final String name,
        final int parameterCount,
        final Object erased,
        final List<MethodReference> result) {

        final TypeDefinition definition = type.resolve();

        if (definition == null) {
            return;
        }

        for (final MethodDefinition method : definition.getDeclaredMethods()) {
            if (method.getName().equals(name) && isFunctionCandidate(method, parameterCount, erased)) {
                final MethodReference member = type instanceof IGenericInstance ? MetadataHelper.asMemberOf(method, type) : method;

                result.add(member != null ? member : method);
            }
        }

        for (final TypeReference parent : MetadataHelper.getInterfaces(type)) {
            collectFunctionCandidates(parent, name, parameterCount, erased, result);
        }
    }

    private static boolean isFunctionCandidate(final MethodReference method, final int parameterCount, final Object erased) {
        final MethodDefinition definition = method.resolve();

        return definition != null &&
               definition.isAbstract() &&
               !definition.isStatic() &&
               method.getParameters().size() == parameterCount &&
               hasDescriptor(method, erased);
    }

    private static boolean returnsNarrower(final MethodReference method, final MethodReference other) {
        final TypeReference type = method.getReturnType();
        final TypeReference otherType = other.getReturnType();

        return !MetadataHelper.isSameType(type, otherType) && MetadataHelper.isAssignableFrom(otherType, type);
    }

    private static boolean hasDescriptor(final MethodReference method, final Object erased) {
        if (!(erased instanceof IMethodSignature)) {
            return true;
        }

        final MethodDefinition definition = method.resolve();
        final List<ParameterDefinition> parameters = definition != null ? definition.getParameters() : method.getParameters();
        final List<ParameterDefinition> others = ((IMethodSignature) erased).getParameters();

        for (int i = 0; i < parameters.size() && i < others.size(); i++) {
            if (!isSameErasure(parameters.get(i).getParameterType(), others.get(i).getParameterType())) {
                return false;
            }
        }

        return true;
    }

    private static boolean agreesWith(final MethodReference method, final TypeReference type, final IMethodSignature signature) {
        final MethodReference member = MetadataHelper.asMemberOf(method, type);

        if (member == null) {
            return false;
        }

        for (int i = 0; i < signature.getParameters().size(); i++) {
            if (!isSameErasure(member.getParameters().get(i).getParameterType(),
                               signature.getParameters().get(i).getParameterType())) {

                return false;
            }
        }

        return isSameErasure(member.getReturnType(), signature.getReturnType());
    }

    /**
     * Reads the type arguments off the types the call site instantiates the function with.  The
     * interface stays raw if there is no telling which argument satisfies one of its bounds.
     */
    private static TypeReference deriveType(
        final TypeDefinition definition,
        final MethodReference method,
        final IMethodSignature signature,
        final Map<String, TypeReference> fixed) {

        final List<TypeReference> typeArguments = new ArrayList<>();
        final Map<TypeReference, TypeReference> known = new HashMap<>();

        for (final GenericParameter variable : definition.getGenericParameters()) {
            TypeReference argument = fixed.get(variable.getName());

            if (argument == null) {
                argument = signatureArgument(variable, method, signature, fixed.isEmpty() ? null : known);
            }

            if (argument == null) {
                return MetadataHelper.erase(definition);
            }

            typeArguments.add(argument);

            if (knownValue(argument) != null) {
                known.put(variable, knownValue(argument));
            }
        }

        final List<Integer> outOfBounds = outOfBounds(typeArguments, definition);

        if (outOfBounds.isEmpty()) {
            return definition.makeGenericType(typeArguments);
        }

        return unknownWhereFixedAllow(definition, typeArguments, outOfBounds, fixed);
    }

    /**
     * Returns the argument the signature of a call site tells for a variable.  If it does not tell it,
     * the markers which fix other arguments rule out leaving the interface raw, so it is what is known
     * of it given the other arguments, if there are any.
     */
    private static TypeReference signatureArgument(
        final GenericParameter variable,
        final MethodReference method,
        final IMethodSignature signature,
        final Map<TypeReference, TypeReference> known) {

        final TypeReference instantiated = typeArgument(variable, method, signature);

        if (instantiated != null) {
            return MetadataHelper.erase(instantiated);
        }

        return known != null ? boundedUnknown(variable, known) : null;
    }

    /**
     * Replaces the arguments which do not fit their bounds with what is known of them, unless the
     * markers fix them.
     */
    private static TypeReference unknownWhereFixedAllow(
        final TypeDefinition definition,
        final List<TypeReference> typeArguments,
        final List<Integer> outOfBounds,
        final Map<String, TypeReference> fixed) {

        final List<GenericParameter> variables = definition.getGenericParameters();
        final Map<TypeReference, TypeReference> substitutions = new HashMap<>();

        for (int i = 0; i < variables.size() && i < typeArguments.size(); i++) {
            if (knownValue(typeArguments.get(i)) != null) {
                substitutions.put(variables.get(i), knownValue(typeArguments.get(i)));
            }
        }

        for (final int position : outOfBounds) {
            final GenericParameter variable = variables.get(position);

            // A bound in terms of its own variable has no argument which stands for what is unknown.
            if (fixed.isEmpty() || fixed.containsKey(variable.getName()) || isRecursive(variable)) {
                return MetadataHelper.erase(definition);
            }
        }

        // A bound may depend on a later argument, so what is known is revisited until it stays as it is.
        boolean changing = true;

        for (int round = 0; round <= variables.size() && changing; round++) {
            changing = repair(variables, typeArguments, outOfBounds, substitutions);
        }

        // Bounds which depend on each other in a circle never settle.
        return changing ? MetadataHelper.erase(definition) : definition.makeGenericType(typeArguments);
    }

    /** Replaces the arguments by what is known of them, and tells whether any of them has changed. */
    private static boolean repair(
        final List<GenericParameter> variables,
        final List<TypeReference> typeArguments,
        final List<Integer> positions,
        final Map<TypeReference, TypeReference> substitutions) {

        boolean changed = false;

        for (final int position : positions) {
            final GenericParameter variable = variables.get(position);
            final TypeReference unknown = boundedUnknown(variable, substitutions);

            changed |= !String.valueOf(unknown).equals(String.valueOf(typeArguments.get(position)));
            typeArguments.set(position, unknown);

            // The arguments which depend on this one are to be seen with what is known of it now.
            final TypeReference known = knownValue(unknown);

            if (known != null) {
                substitutions.put(variable, known);
            }
            else {
                substitutions.remove(variable);
            }
        }

        return changed;
    }

    /** Returns a wildcard which stands for anything within the bound of a variable, given the other variables. */
    private static TypeReference boundedUnknown(final GenericParameter variable, final Map<TypeReference, TypeReference> substitutions) {
        final TypeReference bound = variable.hasExtendsBound() ? variable.getExtendsBound() : null;

        final TypeReference substituted = bound == null || bound.isCompoundType()
                                          ? null
                                          : TypeSubstitutionVisitor.instance().visit(bound, substitutions);

        return substituted == null || substituted.isGenericParameter()
               ? com.strobel.assembler.metadata.WildcardType.unbounded()
               : com.strobel.assembler.metadata.WildcardType.makeExtends(substituted);
    }

    /**
     * Returns what the call site instantiates a variable with, or else its bound.  There is no telling
     * if the function only has the variable among type arguments, which the call site has erased, or
     * if the bound has type arguments, which may refer to the variables themselves.
     */
    private static TypeReference typeArgument(
        final GenericParameter variable,
        final MethodReference method,
        final IMethodSignature signature) {

        for (int i = 0; i < signature.getParameters().size(); i++) {
            if (isVariable(method.getParameters().get(i).getParameterType(), variable)) {
                return signature.getParameters().get(i).getParameterType();
            }
        }

        if (isVariable(method.getReturnType(), variable)) {
            return signature.getReturnType();
        }

        if (isNested(method.getReturnType(), variable) ||
            method.getParameters().stream().anyMatch(parameter -> isNested(parameter.getParameterType(), variable))) {

            return null;
        }

        if (!variable.hasExtendsBound()) {
            return BuiltinTypes.Object;
        }

        final TypeReference bound = variable.getExtendsBound();

        return bound instanceof IGenericInstance || bound.isGenericParameter() || bound.isCompoundType() ? null : bound;
    }

    /** Tells whether a variable occurs within a type, as one of its type arguments or as an element. */
    private static boolean isNested(final TypeReference type, final GenericParameter variable) {
        return !isVariable(type, variable) &&
               TypeSubstitutionVisitor.instance().visit(
                   type,
                   Collections.<TypeReference, TypeReference>singletonMap(variable, BuiltinTypes.Object)
               ) != type;
    }

    /** A variable which a method declares is another one, even if it bears the same name. */
    private static boolean isVariable(final TypeReference type, final GenericParameter variable) {
        return type instanceof GenericParameter &&
               !(((GenericParameter) type).getOwner() instanceof IMethodSignature) &&
               type.getSimpleName().equals(variable.getName());
    }

    private static boolean isSameErasure(final TypeReference first, final TypeReference second) {
        return MetadataHelper.isSameType(MetadataHelper.erase(first), MetadataHelper.erase(second));
    }

    /**
     * Tells whether an argument typed as the intersection would also fit an overload which takes one
     * of the additional interfaces.
     */
    private boolean isAmbiguousArgument(
        final Expression node,
        final TypeReference functionalType,
        final List<TypeReference> interfaces) {

        final Argument argument = argumentOf(node);

        if (argument == null) {
            return isReceiverOfAddedMethods(node, interfaces) ||
                   isArgumentOfEnumConstant(node, functionalType, interfaces) ||
                   isResultOfLambdaPassedToOverloads(node);
        }

        // A cast naming the functional type alone can only keep a method which takes that.
        final MethodDefinition selected = argument.method.resolve();

        if (selected != null && !takes(selected, argument, functionalType, Collections.<TypeReference>emptyList())) {
            return false;
        }

        // A method which returns the type of its argument passes the intersection on to whatever it is used for.
        final TypeReference passed = selected != null ? parameterType(selected, argument.position, argument.count) : null;

        if (passed instanceof GenericParameter && ((GenericParameter) passed).getOwner() instanceof IMethodSignature) {
            return true;
        }

        for (final MethodReference candidate : overloadsOf(argument)) {
            if (takes(candidate, argument, functionalType, interfaces) &&
                !takes(candidate, argument, functionalType, Collections.<TypeReference>emptyList())) {

                return true;
            }
        }

        return false;
    }

    /**
     * Tells whether a method which is invoked on the lambda may also be found among the added
     * interfaces, where it would be chosen in place of the one of the functional type.
     */
    private static boolean isReceiverOfAddedMethods(final Expression node, final List<TypeReference> interfaces) {
        final AstNode parent = node.getParent();

        if (!(parent instanceof MemberReferenceExpression) || ((MemberReferenceExpression) parent).getTarget() != node) {
            return false;
        }

        final String name = ((MemberReferenceExpression) parent).getMemberName();

        return interfaces.stream().anyMatch(type -> !MetadataHelper.findMethods(type, MetadataFilters.matchName(name)).isEmpty());
    }

    /**
     * Tells whether the lambda is an argument of an enum constant, whose constructor is not kept with
     * the declaration, and may fit other constructors with what it is added.
     */
    private boolean isArgumentOfEnumConstant(
        final Expression node,
        final TypeReference functionalType,
        final List<TypeReference> interfaces) {

        final Expression argumentNode = enclosingChoice(node);
        final AstNode parent = argumentNode.getParent();
        // The declaration of a constant with a body is of its own class, whereas the constructors are the enum's.
        final TypeDeclaration declaringEnum = parent instanceof EnumValueDeclaration ? parent.getParent(TypeDeclaration.class) : null;
        final TypeReference enumType = declaringEnum != null ? declaringEnum.getUserData(Keys.TYPE_DEFINITION) : null;
        final TypeDefinition definition = enumType != null ? enumType.resolve() : null;

        if (definition == null) {
            return false;
        }

        int position = 0;

        for (final Expression argument : ((EnumValueDeclaration) parent).getArguments()) {
            if (argument == argumentNode) {
                break;
            }

            ++position;
        }

        // A constructor of an enum also takes the name and the ordinal, which are not written.
        final int hidden = 2;
        final Argument place = new Argument(parent, null, position + hidden, ((EnumValueDeclaration) parent).getArguments().size() + hidden);

        for (final MethodDefinition constructor : definition.getDeclaredMethods()) {
            if (constructor.isConstructor() &&
                takes(constructor, place, functionalType, interfaces) &&
                !takes(constructor, place, functionalType, Collections.<TypeReference>emptyList())) {

                return true;
            }
        }

        return false;
    }

    /**
     * Tells whether the result of a lambda is what makes it fit another overload of the method it is
     * passed to, as the result of the lambda is a possible target of its own.
     */
    private boolean isResultOfLambdaPassedToOverloads(final Expression node) {
        // The lambda may be the result of another lambda, which is what is passed.
        for (LambdaExpression lambda = lambdaReturning(enclosingChoice(node));
             lambda != null;
             lambda = lambdaReturning(enclosingChoice(lambda))) {

            final Argument argument = argumentOf(lambda);

            if (argument != null) {
                return overloadsOf(argument).stream().filter(
                    candidate -> parameterType(candidate, argument.position, argument.count) != null
                ).count() > 1;
            }
        }

        return false;
    }

    /**
     * Returns the methods of the type a method is invoked on which the compiler may choose from, as
     * they are seen from it.  It may declare more overloads than the class the method is inherited from.
     */
    private List<MethodReference> overloadsOf(final Argument argument) {
        final TypeReference receiver = ownerType(argument.invocation);
        final TypeReference declaringType = argument.method.getDeclaringType();
        final TypeReference searched = receiver != null && implementsInterface(receiver, declaringType)
                                       ? MetadataHelper.erase(receiver)
                                       : declaringType;
        final List<MethodReference> result = new ArrayList<>();

        for (final MethodReference found : MetadataHelper.findMethods(searched, MetadataFilters.matchName(argument.method.getName()))) {
            result.add(seenFrom(found, receiver));
        }

        return result;
    }

    /** Tells whether a method would take an argument which is of a functional type and some interfaces. */
    private static boolean takes(
        final MethodReference method,
        final Argument argument,
        final TypeReference functionalType,
        final List<TypeReference> interfaces) {

        final TypeReference parameterType = parameterType(method, argument.position, argument.count);

        if (parameterType == null) {
            return false;
        }

        return boundsOf(parameterType).stream().allMatch(
            bound -> implementsInterface(functionalType, bound) ||
                     interfaces.stream().anyMatch(type -> implementsInterface(type, bound))
        );
    }

    /** Returns every type which an argument has to be, to be passed as the given one. */
    private static List<TypeReference> boundsOf(final TypeReference type) {
        final List<TypeReference> result = new ArrayList<>();

        if (type.isGenericParameter() && type.hasExtendsBound()) {
            result.addAll(boundsOf(type.getExtendsBound()));
        }
        else if (type instanceof ICompoundType) {
            final ICompoundType compoundType = (ICompoundType) type;

            if (compoundType.getBaseType() != null) {
                result.addAll(boundsOf(compoundType.getBaseType()));
            }

            for (final TypeReference bound : compoundType.getInterfaces()) {
                result.addAll(boundsOf(bound));
            }
        }
        else {
            result.add(MetadataHelper.erase(type));
        }

        return result;
    }

    /** The place of an expression among the arguments of an invocation or of an object creation. */
    private static final class Argument {
        final AstNode invocation;
        final MethodReference method;
        final int position;
        final int count;

        Argument(final AstNode invocation, final MethodReference method, final int position, final int count) {
            this.invocation = invocation;
            this.method = method;
            this.position = position;
            this.count = count;
        }
    }

    private static Argument argumentOf(final Expression node) {
        final Expression argumentNode = enclosingChoice(node);
        final AstNode parent = argumentNode.getParent();
        final AstNodeCollection<Expression> arguments;

        if (parent instanceof InvocationExpression) {
            arguments = ((InvocationExpression) parent).getArguments();
        }
        else if (parent instanceof ObjectCreationExpression) {
            arguments = ((ObjectCreationExpression) parent).getArguments();
        }
        else {
            return null;
        }

        final MemberReference invoked = parent.getUserData(Keys.MEMBER_REFERENCE);
        int position = 0;

        for (final Expression argument : arguments) {
            if (argument == argumentNode) {
                break;
            }

            ++position;
        }

        if (!(invoked instanceof MethodReference) || position == arguments.size()) {
            return null;
        }

        final MethodReference method = (MethodReference) invoked;

        final int hidden = hiddenParameters(parent, method, arguments.size());

        return new Argument(parent, method, position + hidden, arguments.size() + hidden);
    }

    /** Returns how many leading parameters of a constructor of an inner class are not written. */
    private static int hiddenParameters(final AstNode parent, final MethodReference method, final int written) {
        if (!(parent instanceof ObjectCreationExpression || method.isConstructor())) {
            return 0;
        }

        if (!isVarArgs(method)) {
            return Math.max(0, method.getParameters().size() - written);
        }

        // The number of arguments written does not tell for variable arguments.
        final TypeDefinition type = method.getDeclaringType().resolve();

        return type != null && type.isInnerClass() && !type.isStatic() && !type.isLocalClass() ? 1 : 0;
    }

    /**
     * Returns the outermost conditional or switch expression an expression is a possible value of, or
     * else the expression.
     */
    private static Expression enclosingChoice(final Expression node) {
        Expression result = node;

        for (Expression choice = choiceOf(result); choice != null; choice = choiceOf(result)) {
            result = choice;
        }

        return result;
    }

    /** Returns the conditional or switch expression which may directly have the value of an expression. */
    private static Expression choiceOf(final Expression node) {
        final AstNode parent = node.getParent();

        if (parent instanceof ConditionalExpression) {
            return ((ConditionalExpression) parent).getCondition() == node ? null : (Expression) parent;
        }

        if (parent instanceof ExpressionStatement && parent.getParent() instanceof SwitchExpressionArm) {
            return (Expression) parent.getParent().getParent();
        }

        if (parent instanceof BreakStatement && !((BreakStatement) parent).getYieldToken().isNull()) {
            for (AstNode ancestor = parent.getParent(); ancestor != null; ancestor = ancestor.getParent()) {
                if (ancestor instanceof SwitchExpression) {
                    return (Expression) ancestor;
                }
            }
        }

        return null;
    }

    /**
     * Returns the type a method would take the argument at some position as, or null if it cannot be
     * invoked with that many arguments.
     */
    private static TypeReference parameterType(final MethodReference method, final int position, final int count) {
        final List<ParameterDefinition> parameters = method.getParameters();

        if (isVarArgs(method)) {
            final int last = parameters.size() - 1;

            if (count < last) {
                return null;
            }

            final TypeReference type = parameters.get(Math.min(position, last)).getParameterType();

            // An expression which is no array can only be one of the variable arguments.
            return position < last ? type : type.getElementType();
        }

        return parameters.size() == count ? parameters.get(position).getParameterType() : null;
    }

    private static boolean isVarArgs(final MethodReference method) {
        final MethodDefinition definition = method.resolve();

        return definition != null && definition.isVarArgs();
    }

    /** Returns a method as it is seen from its receiver, whose type arguments it may be using. */
    private static MethodReference seenFrom(final MethodReference method, final TypeReference receiver) {
        final MethodDefinition definition = method.resolve();
        final TypeReference owner = receiver != null && definition != null
                                    ? MetadataHelper.asSuper(definition.getDeclaringType(), receiver)
                                    : null;
        final MethodReference member = owner instanceof IGenericInstance ? MetadataHelper.asMemberOf(definition, owner) : null;

        return member != null ? member : method;
    }
}
