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
        final List<TypeReference> interfaces = additionalInterfaces(callSite, requested);

        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

        if (interfaces.isEmpty() || astBuilder == null) {
            return;
        }

        final CastExpression existing = castStatingType(node, requested);
        TypeReference function = functionalType(node, callSite);
        final AstType[] additionalTypes = new AstType[interfaces.size()];

        for (int i = 0; i < additionalTypes.length; i++) {
            final TypeReference marker = interfaces.get(i);
            TypeReference type = additionalType(marker, function, callSite);

            // Neither can have type arguments if those of the marker cannot be made to agree.
            if (type == null) {
                function = MetadataHelper.erase(function);
                type = MetadataHelper.erase(marker);
            }

            additionalTypes[i] = astBuilder.convertType(type);
        }

        final AstType functionalType = astBuilder.convertType(function);

        final IntersectionType intersection = new IntersectionType(functionalType, additionalTypes);

        final AstType selectedType = functionalType.clone();
        final CastExpression cast;

        if (existing != null) {
            existing.setType(intersection);
            cast = existing;
        }
        else {
            cast = node.replaceWith(input -> new CastExpression(intersection, (Expression) input));
        }

        if (isAmbiguousArgument(cast, requested, interfaces)) {
            cast.replaceWith(input -> new CastExpression(selectedType, (Expression) input));
        }
    }

    /**
     * Returns the interfaces the object has to implement which the functional interface does not
     * already extend.
     */
    private List<TypeReference> additionalInterfaces(final DynamicCallSite callSite, final TypeReference functionalType) {
        final List<Object> arguments = callSite.getBootstrapArguments();
        final List<TypeReference> result = new ArrayList<>();

        if (arguments.size() <= FLAGS_INDEX || !(arguments.get(FLAGS_INDEX) instanceof Number)) {
            return result;
        }

        final int flags = ((Number) arguments.get(FLAGS_INDEX)).intValue();

        if ((flags & LambdaToAnonymousClassTransform.FLAG_MARKERS) != 0 &&
            arguments.size() > MARKER_COUNT_INDEX &&
            arguments.get(MARKER_COUNT_INDEX) instanceof Number) {

            final int first = MARKER_COUNT_INDEX + 1;
            final int end = Math.min(arguments.size(), first + ((Number) arguments.get(MARKER_COUNT_INDEX)).intValue());

            for (final Object marker : arguments.subList(first, end)) {
                if (marker instanceof TypeReference && !implementsInterface(functionalType, (TypeReference) marker)) {
                    result.add((TypeReference) marker);
                }
            }
        }

        final TypeReference serializable = new MetadataParser(context.getCurrentType()).parseTypeDescriptor("java/io/Serializable");

        if ((flags & LambdaToAnonymousClassTransform.FLAG_SERIALIZABLE) != 0 &&
            !implementsInterface(functionalType, serializable) &&
            result.stream().noneMatch(marker -> implementsInterface(marker, serializable))) {

            result.add(serializable);
        }

        return result;
    }

    /**
     * A generic marker which extends a generic functional interface cannot always stay raw, as it
     * would contradict the type arguments of that interface.  Any other marker is best left raw.
     *
     * @return the type to name in the cast, or null if the marker contradicts the functional type
     */
    private static TypeReference additionalType(
        final TypeReference type,
        final TypeReference functionalType,
        final DynamicCallSite callSite) {

        final TypeDefinition definition = type.resolve();

        if (!(functionalType instanceof IGenericInstance) ||
            definition == null ||
            !implementsInterface(definition, functionalType)) {

            return MetadataHelper.erase(type);
        }

        if (!definition.isGenericDefinition()) {
            return agreeingType(definition, functionalType, Collections.<String, TypeReference>emptyMap());
        }

        final MethodReference method = functionMethod(definition, callSite.getMethodName(), callSite.getBootstrapArguments().get(2));

        if (method == null) {
            return null;
        }

        final Map<String, TypeReference> variables = new HashMap<>();
        final TypeReference inherited = MetadataHelper.asSuper(functionalType.resolve(), definition);

        if (inherited == null || !unify(inherited, functionalType, definition, variables)) {
            return null;
        }

        final List<TypeReference> typeArguments = new ArrayList<>();

        for (final GenericParameter variable : definition.getGenericParameters()) {
            TypeReference argument = variables.get(variable.getName());

            if (argument == null) {
                argument = typeArgument(variable, method, (IMethodSignature) callSite.getBootstrapArguments().get(2));
            }

            if (argument == null) {
                return null;
            }

            typeArguments.add(argument);
        }

        return agreeingType(definition.makeGenericType(typeArguments), functionalType, variables);
    }

    /** Returns the marker if it sees the functional interface with the same type arguments. */
    private static TypeReference agreeingType(
        final TypeReference marker,
        final TypeReference functionalType,
        final Map<String, TypeReference> variables) {

        final TypeReference inherited = MetadataHelper.asSuper(functionalType.resolve(), marker);

        return inherited != null && unify(inherited, functionalType, null, variables) ? marker : null;
    }

    /**
     * Matches a type written in terms of the variables of a marker against the one it has to be, and
     * collects what the variables then stand for.
     */
    private static boolean unify(
        final TypeReference pattern,
        final TypeReference actual,
        final TypeDefinition marker,
        final Map<String, TypeReference> variables) {

        if (marker != null && pattern.isGenericParameter() && isVariableOf(marker, pattern)) {
            final TypeReference previous = variables.put(pattern.getSimpleName(), actual);

            return previous == null || MetadataHelper.isSameType(previous, actual);
        }

        if (!(pattern instanceof IGenericInstance) || !(actual instanceof IGenericInstance)) {
            return MetadataHelper.isSameType(pattern, actual);
        }

        final List<TypeReference> patterns = ((IGenericInstance) pattern).getTypeArguments();
        final List<TypeReference> actuals = ((IGenericInstance) actual).getTypeArguments();

        if (!isSameErasure(pattern, actual) || patterns.size() != actuals.size()) {
            return false;
        }

        for (int i = 0; i < patterns.size(); i++) {
            if (!unify(patterns.get(i), actuals.get(i), marker, variables)) {
                return false;
            }
        }

        return true;
    }

    private static boolean isVariableOf(final TypeDefinition type, final TypeReference variable) {
        for (final GenericParameter parameter : type.getGenericParameters()) {
            if (isVariable(variable, parameter)) {
                return true;
            }
        }

        return false;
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
    private static TypeReference functionalType(final Expression node, final DynamicCallSite callSite) {
        final TypeReference requested = callSite.getMethodType().getReturnType();
        final TypeDefinition definition = requested.resolve();

        if (definition == null) {
            return requested;
        }

        if (!definition.isGenericDefinition()) {
            return definition;
        }

        final Object instantiated = callSite.getBootstrapArguments().get(2);
        final MethodReference method = functionMethod(definition, callSite.getMethodName(), instantiated);

        if (method == null) {
            return MetadataHelper.erase(definition);
        }

        final IMethodSignature signature = (IMethodSignature) instantiated;

        final List<TypeReference> candidates = statedTypes(node);

        candidates.add(node.getUserData(Keys.TYPE_REFERENCE));

        for (final TypeReference candidate : candidates) {
            if (candidate instanceof IGenericInstance &&
                isSameErasure(candidate, requested) &&
                agreesWith(method, candidate, signature)) {

                return candidate;
            }
        }

        return deriveType(definition, method, signature);
    }

    /** Returns the types which the casts around an expression and what surrounds them state for it. */
    private static List<TypeReference> statedTypes(final Expression node) {
        final List<TypeReference> result = new ArrayList<>();

        AstNode current = node;

        while (current.getParent() instanceof CastExpression) {
            current = current.getParent();
            result.add(((CastExpression) current).getType().toTypeReference());
        }

        final AstType declared = declaredType(current.getParent());

        if (declared != null) {
            result.add(declared.toTypeReference());
        }

        return result;
    }

    /** Returns the type declared for a variable which is initialized, or for a result which is returned. */
    private static AstType declaredType(final AstNode parent) {
        if (parent instanceof VariableInitializer) {
            final AstNode declaration = parent.getParent();

            if (declaration instanceof VariableDeclarationStatement) {
                return ((VariableDeclarationStatement) declaration).getType();
            }

            if (declaration instanceof FieldDeclaration) {
                return ((FieldDeclaration) declaration).getReturnType();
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

    private static MethodReference functionMethod(final TypeDefinition type, final String name, final Object signature) {
        if (!(signature instanceof IMethodSignature)) {
            return null;
        }

        final int parameterCount = ((IMethodSignature) signature).getParameters().size();

        for (final MethodReference method : MetadataHelper.findMethods(type, MetadataFilters.matchName(name))) {
            final MethodDefinition definition = method.resolve();

            if (definition != null &&
                definition.isAbstract() &&
                !definition.isStatic() &&
                method.getParameters().size() == parameterCount) {

                // An inherited method is seen with the type arguments its interface is extended with.
                final TypeReference owner = MetadataHelper.asSuper(method.getDeclaringType(), type);

                return owner == null || MetadataHelper.isRawType(owner) ? method
                                                                        : MetadataHelper.asMemberOf(method, owner);
            }
        }

        return null;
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
        final IMethodSignature signature) {

        final List<TypeReference> typeArguments = new ArrayList<>();

        for (final GenericParameter variable : definition.getGenericParameters()) {
            final TypeReference argument = typeArgument(variable, method, signature);

            if (argument == null) {
                return MetadataHelper.erase(definition);
            }

            typeArguments.add(MetadataHelper.erase(argument));
        }

        return definition.makeGenericType(typeArguments);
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
        if (type.isArray()) {
            return mentions(type.getElementType(), variable);
        }

        return type instanceof IGenericInstance &&
               ((IGenericInstance) type).getTypeArguments().stream().anyMatch(argument -> mentions(argument, variable));
    }

    private static boolean mentions(final TypeReference type, final GenericParameter variable) {
        if (type.isWildcardType()) {
            return type.hasSuperBound() ? mentions(type.getSuperBound(), variable)
                                        : type.hasExtendsBound() && mentions(type.getExtendsBound(), variable);
        }

        return isVariable(type, variable) || isNested(type, variable);
    }

    private static boolean isVariable(final TypeReference type, final GenericParameter variable) {
        return type.isGenericParameter() && type.getSimpleName().equals(variable.getName());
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

        final AstNode parent = node.getParent();
        final AstNodeCollection<Expression> arguments;

        if (parent instanceof InvocationExpression) {
            arguments = ((InvocationExpression) parent).getArguments();
        }
        else if (parent instanceof ObjectCreationExpression) {
            arguments = ((ObjectCreationExpression) parent).getArguments();
        }
        else {
            return false;
        }

        final MemberReference invoked = parent.getUserData(Keys.MEMBER_REFERENCE);
        int position = 0;

        for (final Expression argument : arguments) {
            if (argument == node) {
                break;
            }

            ++position;
        }

        if (!(invoked instanceof MethodReference) || position == arguments.size()) {
            return false;
        }

        final MethodReference method = (MethodReference) invoked;

        // A constructor of an inner class has leading parameters which are not written.
        final int hidden = parent instanceof ObjectCreationExpression && !isVarArgs(method)
                           ? Math.max(0, method.getParameters().size() - arguments.size())
                           : 0;

        final TypeReference searched = searchedType(parent, method);

        for (final MethodReference candidate : MetadataHelper.findMethods(searched, MetadataFilters.matchName(method.getName()))) {
            final TypeReference parameterType = parameterType(candidate, position + hidden, arguments.size() + hidden);

            if (parameterType != null &&
                !implementsInterface(functionalType, parameterType) &&
                interfaces.stream().anyMatch(type -> implementsInterface(type, parameterType))) {

                return true;
            }
        }

        return false;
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
            return MetadataHelper.erase(position < last ? type : type.getElementType());
        }

        return parameters.size() == count ? MetadataHelper.erase(parameters.get(position).getParameterType()) : null;
    }

    private static boolean isVarArgs(final MethodReference method) {
        final MethodDefinition definition = method.resolve();

        return definition != null && definition.isVarArgs();
    }

    /**
     * Returns the type among whose methods the compiler looks for the invoked one.  It may declare
     * more overloads than the class the method is inherited from.
     */
    private TypeReference searchedType(final AstNode invocation, final MethodReference method) {
        final TypeReference declaringType = method.getDeclaringType();
        final AstNode target = invocation instanceof InvocationExpression ? ((InvocationExpression) invocation).getTarget()
                                                                          : null;

        if (!(target instanceof MemberReferenceExpression)) {
            return declaringType;
        }

        final ResolveResult receiver = new JavaResolver(context).apply(((MemberReferenceExpression) target).getTarget());
        final TypeReference type = receiver != null ? receiver.getType() : null;

        return type != null && implementsInterface(type, declaringType) ? MetadataHelper.erase(type) : declaringType;
    }
}
