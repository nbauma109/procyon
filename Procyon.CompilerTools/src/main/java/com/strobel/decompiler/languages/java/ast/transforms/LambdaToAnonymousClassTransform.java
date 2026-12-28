/*
 * LambdaToAnonymousClassTransform.java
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
import com.strobel.core.StringUtilities;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.semantics.ResolveResult;

import static com.strobel.core.CollectionUtilities.any;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;

/**
 * Rewrites lambdas and method references as anonymous classes when the language version being
 * decompiled for has no lambda expressions.  An expression which cannot be written that way,
 * such as a serializable lambda, is left as it is.
 */
public class LambdaToAnonymousClassTransform extends ContextTrackingVisitor<Void> {
    static final int FLAG_SERIALIZABLE = 1;
    static final int FLAG_MARKERS = 2;

    private static final String RECEIVER_NAME = "receiver";
    private static final String PARAMETER_PREFIX = "arg";
    private static final String THROWABLE = "java/lang/Throwable";
    private static final String GET_CLASS = "getClass";
    private static final String EQUALS = "equals";
    private static final String HASH_CODE = "hashCode";

    public LambdaToAnonymousClassTransform(final DecompilerContext context) {
        super(context);
    }

    @Override
    public Void visitLambdaExpression(final LambdaExpression node, final Void data) {
        if (!context.isSupported(LanguageFeature.LAMBDA_EXPRESSIONS)) {
            final AnonymousObjectCreationExpression replacement = rewriteLambda(node);

            if (replacement != null) {
                // Converting the outer expression first gives declared types to its parameters.
                return replacement.acceptVisitor(this, data);
            }
        }

        return super.visitLambdaExpression(node, data);
    }

    @Override
    public Void visitMethodGroupExpression(final MethodGroupExpression node, final Void data) {
        if (!context.isSupported(LanguageFeature.LAMBDA_EXPRESSIONS)) {
            final AnonymousObjectCreationExpression replacement = rewriteMethodGroup(node);

            if (replacement != null) {
                return replacement.acceptVisitor(this, data);
            }
        }

        return super.visitMethodGroupExpression(node, data);
    }

    // <editor-fold defaultstate="collapsed" desc="Functional Interface">

    private static final class Function {
        TypeReference type;
        String name;
        final List<TypeReference> parameterTypes = new ArrayList<>();
        final List<TypeReference> thrownTypes = new ArrayList<>();
        /** The last parameter of the implemented method, if it takes a variable number of arguments. */
        ParameterDefinition variableParameter;
        TypeReference returnType;
        /** The types the implementation expects, which may be more specific than the declared ones. */
        final List<TypeReference> expectedTypes = new ArrayList<>();
    }

    /**
     * Describes the method an anonymous class has to implement in place of an expression.
     *
     * @param code the part of the expression which is to move into the new class
     * @return the description, or null if the expression has to stay as it is
     */
    private Function describe(final Expression node, final AstNode code) {
        final DynamicCallSite callSite = node.getUserData(Keys.DYNAMIC_CALL_SITE);

        if (callSite == null || callSite.getBootstrapArguments().size() < 3 || needsMarkers(callSite)) {
            return null;
        }

        final TypeReference functionType = functionalType(node, callSite);
        final TypeDefinition definition = functionType != null ? functionType.resolve() : null;
        final Object erased = callSite.getBootstrapArguments().get(0);
        final Object instantiated = callSite.getBootstrapArguments().get(2);

        if (definition == null || !definition.isInterface() ||
            !(erased instanceof IMethodSignature) || !(instantiated instanceof IMethodSignature) ||
            hidesNamesOf(code, definition)) {

            return null;
        }

        final TypeReference contextType = contextType(node, definition);
        final List<MethodReference> declarations = abstractMethods(definition, callSite.getMethodName(), (IMethodSignature) erased);
        final MethodReference declaration = findFunctionMethod(declarations, (IMethodSignature) erased);
        final TypeReference initialParameterized = statedInterface(node, contextType, functionType, definition, declaration);
        final TypeReference adjusted = contextType == null
                                       ? adjustParameterizedType(node, initialParameterized, definition, declaration, (IMethodSignature) instantiated)
                                       : initialParameterized;
        // A cast around the expression states what was inferred, not what receives it.
        final Expression received = node.getParent() instanceof CastExpression ? (Expression) node.getParent() : node;
        final TypeReference required = statedByTarget(received, adjusted, definition);
        final TypeReference parameterized = withDeclaredThrows(
            received,
            required != null ? required : statedByCall(received, adjusted, definition),
            definition,
            declaration
        );
        final TypeReference implemented = implementedType(definition, parameterized);
        final MethodReference method = asMemberOf(declaration, implemented);

        if (method == null) {
            return null;
        }

        final Function function = new Function();

        function.type = parameterized != null ? parameterized : definition;
        function.name = callSite.getMethodName();

        for (final ParameterDefinition parameter : method.getParameters()) {
            function.parameterTypes.add(declarable(parameter.getParameterType(), implemented == null));
        }

        function.thrownTypes.addAll(allowedThrownTypes(declarations, method, implemented));

        function.returnType = declarable(method.getReturnType(), implemented == null);
        function.variableParameter = variableParameter(method);

        for (final ParameterDefinition parameter : ((IMethodSignature) instantiated).getParameters()) {
            function.expectedTypes.add(parameter.getParameterType());
        }

        if (function.expectedTypes.size() != function.parameterTypes.size()) {
            return null;
        }

        // The cast which stated the type of the expression is no longer needed.
        if (contextType != null && node.getParent() instanceof CastExpression) {
            node.getParent().replaceWith(detach(node));
        }

        return function;
    }

    /**
     * The type inferred for an expression may be a mere parent of the interface its call site asks
     * for.
     */
    private static TypeReference functionalType(final Expression node, final DynamicCallSite callSite) {
        final TypeReference requested = callSite.getMethodType().getReturnType();
        final TypeReference inferred = node.getUserData(Keys.TYPE_REFERENCE);

        return inferred != null && isSameErasure(inferred, requested) ? inferred : requested;
    }

    /**
     * Returns the type the method of an interface is seen from, or null if the interface can only
     * be implemented as a raw type, being generic and without type arguments.
     */
    private static TypeReference implementedType(final TypeDefinition definition, final TypeReference parameterized) {
        if (parameterized != null) {
            return parameterized;
        }

        return definition.isGenericDefinition() ? null : definition;
    }

    private static ParameterDefinition variableParameter(final MethodReference method) {
        final MethodDefinition definition = method.resolve();

        if (definition == null || !definition.isVarArgs() || definition.getParameters().isEmpty()) {
            return null;
        }

        return definition.getParameters().get(definition.getParameters().size() - 1);
    }

    /**
     * Returns a method as seen from the given type arguments of its interface, if there are any.
     */
    static MethodReference asMemberOf(final MethodReference method, final TypeReference parameterized) {
        if (method == null || parameterized == null) {
            return method;
        }

        final TypeReference owner = MetadataHelper.asSuper(method.getDeclaringType(), parameterized);

        if (owner == null || MetadataHelper.isRawType(owner)) {
            return method;
        }

        return MetadataHelper.asMemberOf(method, owner);
    }

    private static Expression detach(final Expression node) {
        node.remove();
        return node;
    }

    /**
     * Returns the type which a cast or a variable declaration states for an expression, if it is the
     * given interface.  It is more reliable than the type inferred for the expression itself.
     */
    private static TypeReference contextType(final Expression node, final TypeDefinition definition) {
        final AstNode parent = node.getParent();
        final AstType stated;

        if (parent instanceof CastExpression) {
            stated = ((CastExpression) parent).getType();
        }
        else if (parent instanceof VariableInitializer && parent.getParent() instanceof VariableDeclarationStatement) {
            stated = ((VariableDeclarationStatement) parent.getParent()).getType();
        }
        else {
            return null;
        }

        final TypeReference type = stated.toTypeReference();

        return type != null && MetadataHelper.isSameType(MetadataHelper.erase(type), MetadataHelper.erase(definition))
               ? type
               : null;
    }

    private static boolean needsMarkers(final DynamicCallSite callSite) {
        if (!"altMetafactory".equals(callSite.getBootstrapMethod().getName()) || callSite.getBootstrapArguments().size() < 4) {
            return false;
        }

        final Object flags = callSite.getBootstrapArguments().get(3);

        return flags instanceof Number && (((Number) flags).intValue() & (FLAG_SERIALIZABLE | FLAG_MARKERS)) != 0;
    }

    private TypeReference adjustParameterizedType(
        final Expression node,
        final TypeReference parameterized,
        final TypeDefinition definition,
        final MethodReference declaration,
        final IMethodSignature instantiated) {

        if (parameterized == null || declaration == null) {
            return parameterized;
        }

        final TypeReference refined = refineFromContextAndTarget(node, parameterized, definition, declaration, instantiated);
        final MethodReference method = asMemberOf(declaration, refined);
        final TypeReference returnType = method.getReturnType();

        if ((MetadataHelper.isRawType(returnType) || returnType.isGenericDefinition()) &&
            (definition.getGenericParameters().size() > 1 || hasWildcardTarget(node)) &&
            !hasGenericReturnTarget(node, declaration)) {

            return null;
        }

        if (MetadataHelper.isSameType(returnType, BuiltinTypes.Object) &&
            hasGenericReturnTarget(node, declaration)) {

            return null;
        }

        if (!isTypeInScope(refined)) {
            return null;
        }

        final TypeReference result = refineObjectParameters(refined, definition, declaration, instantiated);

        if ((MetadataHelper.isRawType(returnType) || returnType.isGenericDefinition()) &&
            widensParameterErasure(asMemberOf(declaration, result), instantiated)) {

            return null;
        }

        return result;
    }

    /**
     * Returns the interface as the parameter or the field receiving the expression states it, when that says more than
     * what was inferred from the body and differs from it: a {@code Supplier<Lock>} is wanted where the body returns a
     * {@code ReentrantLock}, and type arguments of one generic type cannot stand for those of another.
     */
    private TypeReference statedByTarget(final Expression node, final TypeReference inferred, final TypeDefinition definition) {
        final TypeReference expected = isInferredFromArgument(node) ? null : expectedFunctionalType(node);

        if (!(expected instanceof IGenericInstance) || !(inferred instanceof IGenericInstance) ||
            !isSameErasure(expected, inferred)) {

            return null;
        }

        final List<TypeReference> wanted = ((IGenericInstance) expected).getTypeArguments();
        final List<TypeReference> found = ((IGenericInstance) inferred).getTypeArguments();

        if (wanted.size() != found.size()) {
            return null;
        }

        final List<TypeReference> arguments = new ArrayList<>(wanted.size());

        boolean differs = false;

        for (int i = 0; i < wanted.size(); i++) {
            final TypeReference argument = boundOf(wanted.get(i));

            if (argument == null || !isTypeInScope(argument) ||
                !MetadataHelper.isSameType(found.get(i), BuiltinTypes.Object) &&
                !MetadataHelper.isAssignableFrom(MetadataHelper.erase(argument), MetadataHelper.erase(found.get(i)))) {

                return null;
            }

            differs |= !MetadataHelper.isSameType(argument, found.get(i));
            arguments.add(argument);
        }

        return differs ? definition.makeGenericType(arguments) : null;
    }

    /** Tells whether an argument is of a type which the called generic method takes its type arguments from. */
    private static boolean isInferredFromArgument(final Expression node) {
        final TypeReference declared = declaredParameterType(node);

        return declared != null && mentionsMethodVariable(declared);
    }

    /** Returns the type of the parameter taking an argument, as the called method declares it. */
    private static TypeReference declaredParameterType(final Expression node) {
        final MethodDefinition method = calledMethod(node);

        if (method == null) {
            return null;
        }

        final AstNode parent = node.getParent();
        final int index = argumentIndex(
            parent instanceof InvocationExpression ? ((InvocationExpression) parent).getArguments()
                                                   : ((ObjectCreationExpression) parent).getArguments(),
            node
        );

        return index >= 0 && index < method.getParameters().size()
               ? method.getParameters().get(index).getParameterType()
               : null;
    }

    /** Returns the method or constructor which takes an expression as an argument. */
    private static MethodDefinition calledMethod(final Expression node) {
        final AstNode parent = node.getParent();

        if (!(parent instanceof InvocationExpression) && !(parent instanceof ObjectCreationExpression)) {
            return null;
        }

        final MethodDefinition method = invokedMethod(parent);

        return method != null ? declaredMethod(method) : null;
    }

    /** Returns the definition of what an invocation or a creation calls, where it is known. */
    private static MethodDefinition invokedMethod(final AstNode node) {
        MemberReference member = node.getUserData(Keys.MEMBER_REFERENCE);

        if (member == null && node instanceof InvocationExpression) {
            member = ((InvocationExpression) node).getTarget().getUserData(Keys.MEMBER_REFERENCE);
        }

        return member instanceof MethodReference ? ((MethodReference) member).resolve() : null;
    }

    /**
     * A private constructor called from a nested class is reached through a synthetic one taking one more argument,
     * whose parameters are erased: the constructor it stands for declares them.
     */
    private static MethodDefinition declaredMethod(final MethodDefinition method) {
        if (method == null || !method.isConstructor() || !method.isSynthetic()) {
            return method;
        }

        final int count = method.getParameters().size() - 1;

        for (final MethodDefinition constructor : method.getDeclaringType().getDeclaredMethods()) {
            if (constructor.isConstructor() && !constructor.isSynthetic() && constructor.getParameters().size() == count &&
                takesTheFirstOf(constructor, method)) {

                return constructor;
            }
        }

        return method;
    }

    private static boolean takesTheFirstOf(final MethodDefinition constructor, final MethodDefinition accessor) {
        for (int i = 0; i < constructor.getParameters().size(); i++) {
            final TypeReference own = constructor.getParameters().get(i).getParameterType();
            final TypeReference passed = accessor.getParameters().get(i).getParameterType();

            if (!MetadataHelper.erase(own).getInternalName().equals(MetadataHelper.erase(passed).getInternalName())) {
                return false;
            }
        }

        return true;
    }

    /** Tells whether the called method throws what the argument's interface is given for one of its variables. */
    private static boolean isThrownByCall(final Expression node, final int variable) {
        final TypeReference declared = declaredParameterType(node);

        if (!(declared instanceof IGenericInstance) || variable >= ((IGenericInstance) declared).getTypeArguments().size()) {
            return false;
        }

        final TypeReference given = ((IGenericInstance) declared).getTypeArguments().get(variable);

        return given.isGenericParameter() &&
               any(calledMethod(node).getThrownTypes(), t -> t.getSimpleName().equals(given.getSimpleName()));
    }

    private static boolean mentionsMethodVariable(final TypeReference type) {
        if (type.isGenericParameter()) {
            return ((GenericParameter) type).getOwner() instanceof MethodReference;
        }

        if (type.isWildcardType()) {
            final TypeReference bound = boundOf(type);

            return bound != null && mentionsMethodVariable(bound);
        }

        return type instanceof IGenericInstance &&
               any(((IGenericInstance) type).getTypeArguments(),
                                                     LambdaToAnonymousClassTransform::mentionsMethodVariable);
    }

    /**
     * Whether the parameters of the interface method, as seen from the refined type, have a
     * broader erasure than the instantiated ones, so that only the raw interface keeps the cast.
     */
    private static boolean widensParameterErasure(final MethodReference method, final IMethodSignature instantiated) {
        final List<ParameterDefinition> declared = method.getParameters();
        final List<ParameterDefinition> actual = instantiated.getParameters();

        for (int i = 0; i < declared.size() && i < actual.size(); i++) {
            if (!isSameErasure(declared.get(i).getParameterType(), actual.get(i).getParameterType())) {
                return true;
            }
        }
        return false;
    }

    private TypeReference refineFromContextAndTarget(
        final Expression node,
        final TypeReference parameterized,
        final TypeDefinition definition,
        final MethodReference declaration,
        final IMethodSignature instantiated) {

        final List<TypeReference> typeArgs = new ArrayList<>(((IGenericInstance) parameterized).getTypeArguments());
        final List<GenericParameter> typeParams = definition.getGenericParameters();
        boolean changed = refineFromInvocation(node, typeArgs, typeParams, declaration);

        if (declaration.getReturnType().isGenericParameter()) {
            final int returnIndex = typeParams.indexOf(declaration.getReturnType());
            if (returnIndex >= 0) {
                changed |= refineReturnTypeArg(node, typeArgs, typeParams, returnIndex, declaration, instantiated);
                changed |= refineCollectFinisher(node, typeArgs, typeParams, returnIndex, declaration, instantiated);
            }
        }

        return changed ? definition.makeGenericType(typeArgs) : parameterized;
    }

    private boolean refineReturnTypeArg(
        final Expression node,
        final List<TypeReference> typeArgs,
        final List<GenericParameter> typeParams,
        final int returnIndex,
        final MethodReference declaration,
        final IMethodSignature instantiated) {

        final TypeReference currentReturn = typeArgs.get(returnIndex);
        final TypeReference stated = instantiated.getReturnType();

        if (isWiderThanConstructed(node, stated, currentReturn)) {
            typeArgs.set(returnIndex, stated);
            return true;
        }

        if (!MetadataHelper.isSameType(currentReturn, BuiltinTypes.Object) && !hasWildcardTypeArg(currentReturn)) {
            return false;
        }
        final TypeReference expectedType = boundOfVariable(expectedFunctionalType(node));
        TypeReference targetArg = null;
        if (expectedType instanceof IGenericInstance) {
            final List<TypeReference> targetArgs = ((IGenericInstance) expectedType).getTypeArguments();
            if (returnIndex < targetArgs.size()) {
                targetArg = targetArgs.get(returnIndex);
                if (isContextualReturnFixed(targetArg)) {
                    return false;
                }
            }
        }
        final TypeReference targetReturn = methodGroupReturnType(node, instantiated);
        final TypeReference inferredReturn = targetReturn != null ? targetReturn : lambdaReturnType(node);
        if (isRefinableType(inferredReturn) && isTypeInScope(inferredReturn) &&
            satisfiesLowerBound(targetArg, inferredReturn)) {
            typeArgs.set(returnIndex, inferredReturn);
            return true;
        }
        if (hasGenericReturnTarget(node, declaration) && isRefinableType(instantiated.getReturnType()) &&
            satisfiesLowerBound(targetArg, instantiated.getReturnType())) {
            typeArgs.set(returnIndex, instantiated.getReturnType());
            refineRawObjectParameters(typeArgs, typeParams, declaration, instantiated);
            return true;
        }
        return false;
    }

    /** Returns what a type variable extends, however many variables lead there, or the type itself. */
    private static TypeReference boundOfVariable(final TypeReference type) {
        TypeReference bound = type;

        while (bound instanceof GenericParameter && ((GenericParameter) bound).hasExtendsBound()) {
            bound = ((GenericParameter) bound).getExtendsBound();
        }

        return bound;
    }

    /**
     * A type argument which replaces a {@code ? super X} wildcard has to be a supertype of X.
     */
    static boolean satisfiesLowerBound(final TypeReference targetArg, final TypeReference candidate) {
        return targetArg == null ||
               !targetArg.isWildcardType() ||
               !targetArg.hasSuperBound() ||
               MetadataHelper.isSubType(targetArg.getSuperBound(), candidate);
    }

    static boolean isContextualReturnFixed(final TypeReference expectedRetArg) {
        if (MetadataHelper.isSameType(expectedRetArg, BuiltinTypes.Object) || hasWildcardTypeArg(expectedRetArg)) {
            return true;
        }
        return expectedRetArg.isWildcardType() &&
               expectedRetArg.hasSuperBound() &&
               isContextualReturnFixed(expectedRetArg.getSuperBound());
    }

    private boolean refineCollectFinisher(
        final Expression node,
        final List<TypeReference> typeArgs,
        final List<GenericParameter> typeParams,
        final int returnIndex,
        final MethodReference declaration,
        final IMethodSignature instantiated) {

        if (!hasGenericReturnTarget(node, declaration) ||
            !isRefinableType(instantiated.getReturnType()) ||
            (!MetadataHelper.isRawType(typeArgs.get(returnIndex)) && !hasAnyWildcardTypeArg(typeArgs))) {

            return false;
        }
        final TypeReference enclosingCollectType = enclosingCollectReturnType(node, returnIndex, instantiated.getReturnType());
        if (enclosingCollectType == null || !isTypeInScope(enclosingCollectType)) {
            return false;
        }
        final TypeReference erasedCollect = MetadataHelper.erase(enclosingCollectType);
        typeArgs.set(returnIndex, enclosingCollectType);
        refineFinisherInputArgs(node, typeArgs, typeParams, returnIndex, declaration, enclosingCollectType, erasedCollect);
        return true;
    }

    private void refineFinisherInputArgs(
        final Expression node,
        final List<TypeReference> typeArgs,
        final List<GenericParameter> typeParams,
        final int returnIndex,
        final MethodReference declaration,
        final TypeReference enclosingCollectType,
        final TypeReference erasedCollect) {

        final Reference ref = node instanceof MethodGroupExpression ? referenceOf((MethodGroupExpression) node) : null;
        final MethodReference specialized = ref != null && !ref.isArray && !ref.isConstructor ? specializedTarget(ref) : null;
        final List<ParameterDefinition> declParams = declaration.getParameters();
        for (int i = 0; i < typeArgs.size(); i++) {
            final TypeReference current = typeArgs.get(i);
            if (i != returnIndex && (hasWildcardTypeArg(current) || MetadataHelper.isRawType(current))) {
                final TypeReference refined = refinedFinisherInputArg(
                    ref,
                    specialized,
                    samParamIndexForTypeParam(declParams, typeParams.get(i)),
                    current,
                    enclosingCollectType,
                    erasedCollect
                );
                if (refined != null) {
                    typeArgs.set(i, refined);
                }
            }
        }
    }

    private TypeReference refinedFinisherInputArg(
        final Reference ref,
        final MethodReference specialized,
        final int samParamIndex,
        final TypeReference current,
        final TypeReference enclosingCollectType,
        final TypeReference erasedCollect) {

        if (samParamIndex < 0) {
            return null;
        }
        if (specialized != null && samParamIndex < specialized.getParameters().size()) {
            final TypeReference specParam = specialized.getParameters().get(samParamIndex).getParameterType();
            if (isRefinableType(specParam) && !MetadataHelper.isRawType(specParam) &&
                !hasWildcardTypeArg(specParam) && isTypeInScope(specParam)) {

                return specParam;
            }
        }
        if (ref != null && ref.definition != null &&
            samParamIndex < ref.definition.getParameters().size() &&
            MetadataHelper.isSameType(MetadataHelper.erase(current), erasedCollect) &&
            sharesReturnGenericParam(
                ref.definition.getParameters().get(samParamIndex).getParameterType(),
                ref.definition.getReturnType()
            )) {

            return enclosingCollectType;
        }
        return null;
    }

    static int samParamIndexForTypeParam(final List<ParameterDefinition> declParams, final GenericParameter typeParam) {
        for (int i = 0; i < declParams.size(); i++) {
            if (MetadataHelper.isSameType(declParams.get(i).getParameterType(), typeParam)) {
                return i;
            }
        }
        return -1;
    }

    static boolean sharesReturnGenericParam(final TypeReference paramType, final TypeReference returnType) {
        if (!(returnType instanceof IGenericInstance) || !(paramType instanceof IGenericInstance)) {
            return false;
        }
        for (final TypeReference retArg : ((IGenericInstance) returnType).getTypeArguments()) {
            if (retArg instanceof GenericParameter && containsTypeArg(paramType, (GenericParameter) retArg)) {
                return true;
            }
        }
        return false;
    }

    static boolean containsTypeArg(final TypeReference type, final GenericParameter gp) {
        if (MetadataHelper.isSameType(type, gp)) {
            return true;
        }
        if (type.isWildcardType()) {
            return (type.hasExtendsBound() && containsTypeArg(type.getExtendsBound(), gp)) ||
                   (type.hasSuperBound() && containsTypeArg(type.getSuperBound(), gp));
        }
        if (type instanceof IGenericInstance) {
            for (final TypeReference arg : ((IGenericInstance) type).getTypeArguments()) {
                if (containsTypeArg(arg, gp)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean refineFromInvocation(
        final Expression node,
        final List<TypeReference> typeArgs,
        final List<GenericParameter> typeParams,
        final MethodReference declaration) {

        final TypeReference paramType = invocationArgumentType(node);
        if (!(paramType instanceof IGenericInstance)) {
            return false;
        }
        final int returnIndex = declaration.getReturnType().isGenericParameter()
            ? typeParams.indexOf(declaration.getReturnType())
            : -1;
        final List<TypeReference> targetArgs = ((IGenericInstance) paramType).getTypeArguments();
        boolean changed = false;
        for (int i = 0; i < typeArgs.size() && i < targetArgs.size(); i++) {
            if (MetadataHelper.isSameType(typeArgs.get(i), BuiltinTypes.Object)) {
                final TypeReference unwrapped = declarable(targetArgs.get(i), false);
                if (i == returnIndex && unwrapped != null && unwrapped.isArray() && isObjectReturningLambda(node)) {
                    continue;
                }
                if (isRefinableType(unwrapped) && isTypeInScope(unwrapped)) {
                    typeArgs.set(i, unwrapped);
                    changed = true;
                }
            }
        }
        return changed;
    }

    boolean isObjectReturningLambda(final Expression node) {
        if (!(node instanceof LambdaExpression)) {
            return false;
        }
        final TypeReference ret = lambdaReturnType(node);
        return ret != null && MetadataHelper.isSameType(ret, BuiltinTypes.Object);
    }

    TypeReference expectedFunctionalType(final Expression node) {
        final TypeReference invType = invocationArgumentType(node);
        return invType != null ? invType : expectedTypeFromContext(node);
    }

    private TypeReference expectedTypeFromContext(final AstNode expr) {
        final AstNode parent = expr.getParent();
        if (parent instanceof ReturnStatement) {
            return enclosingMethodReturnType(parent);
        }
        if (parent instanceof CastExpression) {
            return ((CastExpression) parent).getType().toTypeReference();
        }
        if (parent instanceof VariableInitializer) {
            if (parent.getParent() instanceof VariableDeclarationStatement) {
                return ((VariableDeclarationStatement) parent.getParent()).getType().toTypeReference();
            }
            if (parent.getParent() instanceof FieldDeclaration) {
                return ((FieldDeclaration) parent.getParent()).getReturnType().toTypeReference();
            }
        }
        if (parent instanceof AssignmentExpression && ((AssignmentExpression) parent).getRight() == expr) {
            final Object target = ((AssignmentExpression) parent).getLeft().getUserData(Keys.MEMBER_REFERENCE);
            final FieldDefinition field = target instanceof FieldReference ? ((FieldReference) target).resolve() : null;

            // A field says more in its declaration than the reference of the instruction which stores it.
            if (field != null) {
                return field.getFieldType();
            }

            final ResolveResult resolved =
                new JavaResolver(context).apply(((AssignmentExpression) parent).getLeft());
            return resolved != null ? resolved.getType() : null;
        }
        return null;
    }

    private TypeReference enclosingMethodReturnType(final AstNode returnStmt) {
        if (context.getCurrentMethod() != null) {
            return context.getCurrentMethod().getReturnType();
        }
        AstNode ancestor = returnStmt.getParent();
        while (ancestor != null && !(ancestor instanceof MethodDeclaration)) {
            ancestor = ancestor.getParent();
        }
        return ancestor instanceof MethodDeclaration
            ? ((MethodDeclaration) ancestor).getReturnType().toTypeReference()
            : null;
    }

    static TypeReference invocationArgumentType(final Expression node) {
        final AstNode parent = node.getParent();
        final MemberReference resolvedTarget;
        final AstNodeCollection<Expression> args;
        if (parent instanceof InvocationExpression) {
            final InvocationExpression invocation = (InvocationExpression) parent;
            final MemberReference target = invocation.getUserData(Keys.MEMBER_REFERENCE);
            resolvedTarget = target != null ? target : invocation.getTarget().getUserData(Keys.MEMBER_REFERENCE);
            args = invocation.getArguments();
        }
        else if (parent instanceof ObjectCreationExpression) {
            final ObjectCreationExpression creation = (ObjectCreationExpression) parent;
            resolvedTarget = creation.getUserData(Keys.MEMBER_REFERENCE);
            args = creation.getArguments();
        }
        else {
            return null;
        }
        if (!(resolvedTarget instanceof MethodReference)) {
            return null;
        }
        final List<ParameterDefinition> params = ((MethodReference) resolvedTarget).getParameters();
        final int argIndex = argumentIndex(args, node);
        return argIndex >= 0 && argIndex < params.size()
            ? params.get(argIndex).getParameterType()
            : null;
    }

    /** Tells whether what a constructor reference creates is narrower than the result which the call site states for it. */
    private boolean isWiderThanConstructed(final Expression node, final TypeReference stated, final TypeReference constructed) {
        return isConstructorReference(node) &&
               !MetadataHelper.isSameType(stated, BuiltinTypes.Object) &&
               !MetadataHelper.isSameType(constructed, stated) &&
               MetadataHelper.isAssignableFrom(stated, constructed) &&
               isRefinableType(stated) && isTypeInScope(stated);
    }

    private boolean isConstructorReference(final Expression node) {
        final Reference reference = node instanceof MethodGroupExpression ? referenceOf((MethodGroupExpression) node) : null;

        return reference != null && reference.isConstructor;
    }

    private TypeReference methodGroupReturnType(final Expression node, final IMethodSignature instantiated) {
        if (!(node instanceof MethodGroupExpression)) {
            return null;
        }
        final Reference reference = referenceOf((MethodGroupExpression) node);
        if (reference == null || reference.isArray || reference.isConstructor) {
            return null;
        }
        if (reference.isType) {
            return reference.definition != null && reference.definition.isStatic()
                ? substituteMethodGroupReturn(reference.target, reference.definition, instantiated)
                : null;
        }
        return specializedTarget(reference).getReturnType();
    }

    /** The interface which the context or the call site states, with the result of a constructor reference found when the context leaves it open. */
    private TypeReference statedInterface(
        final Expression node,
        final TypeReference contextType,
        final TypeReference functionType,
        final TypeDefinition definition,
        final MethodReference declaration) {

        final TypeReference stated = parameterize(contextType != null ? contextType : functionType, definition);

        if (stated != null || contextType == null) {
            return stated;
        }

        return parameterizeByConstruction(node, contextType, definition, declaration);
    }

    /**
     * The interface of a constructor reference whose result is stated as a wildcard: {@code Function<? super List<String>, ?>} for
     * {@code ArrayList::new} is a Function from List of String to ArrayList of String.
     */
    private TypeReference parameterizeByConstruction(
        final Expression node,
        final TypeReference stated,
        final TypeDefinition definition,
        final MethodReference declaration) {

        if (declaration == null || !(stated instanceof IGenericInstance) || !declaration.getReturnType().isGenericParameter()) {
            return null;
        }

        final List<GenericParameter> typeParams = definition.getGenericParameters();
        final int returnIndex = typeParams.indexOf(declaration.getReturnType());
        final List<TypeReference> arguments = new ArrayList<>();

        for (final TypeReference argument : ((IGenericInstance) stated).getTypeArguments()) {
            arguments.add(argument.isWildcardType() ? boundOf(argument) : argument);
        }

        // Only the result is to be found.
        if (returnIndex < 0 || returnIndex >= arguments.size() || arguments.get(returnIndex) != null) {
            return null;
        }

        final TypeReference constructed = constructedType(node, arguments, typeParams, declaration);

        if (constructed == null) {
            return null;
        }

        arguments.set(returnIndex, constructed);

        return arguments.contains(null) ? null : definition.makeGenericType(arguments);
    }

    /**
     * The type which a reference to the constructor of a generic class creates, when the type arguments of the class follow from the
     * types of the parameters of the function: {@code ArrayList::new} with a List of Attribute creates an ArrayList of Attribute.
     */
    private TypeReference constructedType(
        final Expression node,
        final List<TypeReference> typeArgs,
        final List<GenericParameter> typeParams,
        final MethodReference declaration) {

        final Reference reference = node instanceof MethodGroupExpression ? referenceOf((MethodGroupExpression) node) : null;

        if (reference == null || !reference.isConstructor || reference.isArray || reference.target == null) {
            return null;
        }

        // The reference of the call site only has the erased parameter types of the constructor.
        final MethodDefinition constructor = reference.target.resolve();

        if (constructor == null || !constructor.getDeclaringType().isGenericDefinition() ||
            constructor.getParameters().size() != declaration.getParameters().size()) {

            return null;
        }

        final Map<TypeReference, TypeReference> arguments = new HashMap<>();
        final List<ParameterDefinition> given = declaration.getParameters();

        for (int i = 0; i < given.size(); i++) {
            final int position = typeParams.indexOf(given.get(i).getParameterType());
            final TypeReference known = position >= 0 ? typeArgs.get(position) : null;

            if (known != null && boundOf(known) != null) {
                matchTypeArguments(constructor.getParameters().get(i).getParameterType(), boundOf(known), arguments);
            }
        }

        return instantiate(constructor.getDeclaringType(), arguments);
    }

    /** The class with the type arguments which were found for each of its variables, or null when one is missing or two parameters disagree. */
    private static TypeReference instantiate(final TypeDefinition constructed, final Map<TypeReference, TypeReference> arguments) {
        final List<TypeReference> inferred = new ArrayList<>();

        for (final GenericParameter variable : constructed.getGenericParameters()) {
            final TypeReference argument = arguments.get(variable);

            if (argument == null || argument == BuiltinTypes.Null) {
                return null;
            }

            inferred.add(argument);
        }

        return constructed.makeGenericType(inferred);
    }

    private static TypeReference boundOf(final TypeReference argument) {
        if (!argument.isWildcardType()) {
            return argument;
        }

        if (argument.hasSuperBound()) {
            return argument.getSuperBound();
        }

        return argument.hasExtendsBound() ? argument.getExtendsBound() : null;
    }

    /** Learns what the type variables of a declared parameter stand for from the type of the argument: Collection of E from a List of String. */
    private static void matchTypeArguments(final TypeReference declared, final TypeReference actual, final Map<TypeReference, TypeReference> arguments) {
        if (declared.isGenericParameter()) {
            arguments.merge(declared, actual, (first, second) -> MetadataHelper.isSameType(first, second) ? first : BuiltinTypes.Null);
            return;
        }

        final TypeReference viewed = declared instanceof IGenericInstance ? MetadataHelper.asSuper(declared, actual) : null;

        if (!(viewed instanceof IGenericInstance)) {
            return;
        }

        final List<TypeReference> declaredArguments = ((IGenericInstance) declared).getTypeArguments();
        final List<TypeReference> actualArguments = ((IGenericInstance) viewed).getTypeArguments();

        for (int i = 0; i < declaredArguments.size() && i < actualArguments.size(); i++) {
            final TypeReference variable = boundOf(declaredArguments.get(i));

            if (variable != null) {
                matchTypeArguments(variable, actualArguments.get(i), arguments);
            }
        }
    }

    TypeReference lambdaReturnType(final Expression node) {
        if (!(node instanceof LambdaExpression)) {
            return null;
        }
        AstNode body = ((LambdaExpression) node).getBody();
        if (body instanceof BlockStatement) {
            final AstNodeCollection<Statement> statements = ((BlockStatement) body).getStatements();
            if (statements.size() == 1 && statements.firstOrNullObject() instanceof ReturnStatement) {
                body = ((ReturnStatement) statements.firstOrNullObject()).getExpression();
            }
        }
        if (!(body instanceof Expression)) {
            return null;
        }
        final ResolveResult resolved = new JavaResolver(context).apply(body);
        return resolved != null ? resolved.getType() : null;
    }

    static TypeReference substituteMethodGroupReturn(
        final MethodReference target,
        final MethodDefinition definition,
        final IMethodSignature instantiated) {

        final TypeReference ret = definition.getReturnType();
        if (!(ret instanceof IGenericInstance)) {
            return target.getReturnType();
        }
        final List<ParameterDefinition> declParams = definition.getParameters();
        final java.util.Map<GenericParameter, TypeReference> mapping = new java.util.HashMap<>();
        collectParamMappings(declParams, target.getParameters(), mapping);
        collectParamMappings(declParams, instantiated.getParameters(), mapping);
        if (mapping.isEmpty()) {
            return target.getReturnType();
        }
        final List<TypeReference> args = new ArrayList<>(((IGenericInstance) ret).getTypeArguments());
        boolean changed = false;
        for (int i = 0; i < args.size(); i++) {
            final TypeReference arg = args.get(i);
            if (arg instanceof GenericParameter) {
                for (final java.util.Map.Entry<GenericParameter, TypeReference> entry : mapping.entrySet()) {
                    if (MetadataHelper.isSameType(arg, entry.getKey())) {
                        args.set(i, entry.getValue());
                        changed = true;
                        break;
                    }
                }
            }
        }
        return changed && ret.resolve() != null ? ret.resolve().makeGenericType(args) : target.getReturnType();
    }

    private static void collectParamMappings(
        final List<ParameterDefinition> declParams,
        final List<ParameterDefinition> actualParams,
        final java.util.Map<GenericParameter, TypeReference> mapping) {

        for (int i = 0; i < declParams.size() && i < actualParams.size(); i++) {
            TypeReference declType = declParams.get(i).getParameterType();
            TypeReference actualType = actualParams.get(i).getParameterType();
            while (declType.isArray() && actualType.isArray()) {
                declType = declType.getElementType();
                actualType = actualType.getElementType();
            }
            if (declType instanceof GenericParameter && isRefinableType(actualType)) {
                mapping.putIfAbsent((GenericParameter) declType, actualType);
            }
        }
    }

    static boolean refineRawObjectParameters(
        final List<TypeReference> typeArgs,
        final List<GenericParameter> typeParams,
        final MethodReference declaration,
        final IMethodSignature instantiated) {

        final List<ParameterDefinition> declParams = declaration.getParameters();
        final List<ParameterDefinition> instParams = instantiated.getParameters();
        boolean changed = false;
        for (int i = 0; i < declParams.size() && i < instParams.size(); i++) {
            final TypeReference declParamType = declParams.get(i).getParameterType();
            final TypeReference instParamType = instParams.get(i).getParameterType();
            if (declParamType.isGenericParameter() && isRefinableType(instParamType)) {
                final int index = typeParams.indexOf(declParamType);
                if (index >= 0 && MetadataHelper.isSameType(typeArgs.get(index), BuiltinTypes.Object)) {
                    typeArgs.set(index, instParamType);
                    changed = true;
                }
            }
        }
        return changed;
    }

    private TypeReference enclosingCollectReturnType(final Expression node, final int returnIndex, final TypeReference instReturnType) {
        if (!(node.getParent() instanceof InvocationExpression) ||
            !(node.getParent().getParent() instanceof InvocationExpression)) {

            return null;
        }
        final InvocationExpression innerCall = (InvocationExpression) node.getParent();
        final InvocationExpression collectCall = (InvocationExpression) innerCall.getParent();
        if (!linksCollectReturnType(collectCall, innerCall, node, returnIndex)) {
            return null;
        }
        final TypeReference expected = expectedTypeFromContext(collectCall);
        if (expected instanceof IGenericInstance &&
            MetadataHelper.isSameType(MetadataHelper.erase(expected), MetadataHelper.erase(instReturnType))) {

            return expected;
        }
        return null;
    }

    static boolean linksCollectReturnType(
        final InvocationExpression collectCall,
        final InvocationExpression innerCall,
        final Expression node,
        final int returnIndex) {

        final MethodReference outerMethod = invocationMethod(collectCall);
        final MethodReference innerMethod = invocationMethod(innerCall);
        if (outerMethod == null || innerMethod == null ||
            !outerMethod.getReturnType().isGenericParameter() ||
            !(innerMethod.getReturnType() instanceof IGenericInstance)) {

            return false;
        }
        final int innerArgIndex = argumentIndex(collectCall, innerCall);
        final int nodeArgIndex = argumentIndex(innerCall, node);
        if (innerArgIndex < 0 || innerArgIndex >= outerMethod.getParameters().size() ||
            nodeArgIndex < 0 || nodeArgIndex >= innerMethod.getParameters().size()) {

            return false;
        }
        final TypeReference outerParam = outerMethod.getParameters().get(innerArgIndex).getParameterType();
        final TypeReference innerParam = innerMethod.getParameters().get(nodeArgIndex).getParameterType();
        if (!(outerParam instanceof IGenericInstance) || !(innerParam instanceof IGenericInstance)) {
            return false;
        }
        final List<TypeReference> innerParamArgs = ((IGenericInstance) innerParam).getTypeArguments();
        if (returnIndex < 0 || returnIndex >= innerParamArgs.size()) {
            return false;
        }
        final TypeReference samReturnArg = innerParamArgs.get(returnIndex);
        if (!MetadataHelper.isSameType(MetadataHelper.erase(outerParam), MetadataHelper.erase(innerMethod.getReturnType()))) {
            return false;
        }
        final List<TypeReference> outerArgs = ((IGenericInstance) outerParam).getTypeArguments();
        final List<TypeReference> innerRetArgs = ((IGenericInstance) innerMethod.getReturnType()).getTypeArguments();
        final GenericParameter outerRet = (GenericParameter) outerMethod.getReturnType();
        for (int i = 0; i < outerArgs.size() && i < innerRetArgs.size(); i++) {
            if (MetadataHelper.isSameType(outerArgs.get(i), outerRet) &&
                innerRetArgs.get(i) instanceof GenericParameter &&
                MetadataHelper.isSameType(samReturnArg, innerRetArgs.get(i))) {

                return true;
            }
        }
        return false;
    }

    static boolean hasAnyWildcardTypeArg(final List<TypeReference> typeArgs) {
        for (final TypeReference arg : typeArgs) {
            if (hasWildcardTypeArg(arg)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasWildcardTypeArg(final TypeReference type) {
        return type instanceof IGenericInstance &&
               any(
                   ((IGenericInstance) type).getTypeArguments(),
                   arg -> arg.isWildcardType() || arg instanceof ICapturedType
               );
    }

    static boolean isRefinableType(final TypeReference type) {
        return type != null &&
               !type.isVoid() &&
               !type.isPrimitive() &&
               !type.isWildcardType() &&
               !type.isCompoundType() &&
               !(type instanceof ICapturedType) &&
               type != BuiltinTypes.Null &&
               !MetadataHelper.isSameType(type, BuiltinTypes.Object);
    }

    private static boolean hasWildcardTarget(final Expression node) {
        if (!(node.getParent() instanceof InvocationExpression)) {
            return false;
        }
        final InvocationExpression invocation = (InvocationExpression) node.getParent();
        final MethodReference method = invocationMethod(invocation);
        final int argIndex = argumentIndex(invocation, node);
        final TypeReference paramType = method != null && argIndex >= 0 && argIndex < method.getParameters().size()
            ? method.getParameters().get(argIndex).getParameterType()
            : null;
        return paramType instanceof IGenericInstance &&
               any(((IGenericInstance) paramType).getTypeArguments(), TypeReference::isWildcardType);
    }

    private boolean hasGenericReturnTarget(final Expression node, final MethodReference declaration) {
        if (!(node.getParent() instanceof InvocationExpression)) {
            return false;
        }
        final InvocationExpression invocation = (InvocationExpression) node.getParent();
        final MethodReference method = invocationMethod(invocation);
        final int argIndex = argumentIndex(invocation, node);
        if (method == null || argIndex < 0 || argIndex >= method.getParameters().size()) {
            return false;
        }
        final TypeReference paramType = method.getParameters().get(argIndex).getParameterType();
        if (!(paramType instanceof IGenericInstance)) {
            return false;
        }
        final TypeReference samReturn = asMemberOf(declaration, paramType).getReturnType();
        return samReturn instanceof GenericParameter &&
               isReturnParamConstrained(invocation, method, argIndex, (GenericParameter) samReturn);
    }

    private static MethodReference invocationMethod(final InvocationExpression invocation) {
        final MemberReference target = invocation.getUserData(Keys.MEMBER_REFERENCE);
        final MemberReference resolvedTarget = target != null ? target : invocation.getTarget().getUserData(Keys.MEMBER_REFERENCE);
        if (!(resolvedTarget instanceof MethodReference)) {
            return null;
        }
        final MethodReference methodRef = (MethodReference) resolvedTarget;
        final MethodDefinition resolvedMethod = methodRef.resolve();
        return resolvedMethod != null ? resolvedMethod : methodRef;
    }

    static int argumentIndex(final InvocationExpression invocation, final Expression node) {
        return argumentIndex(invocation.getArguments(), node);
    }

    private static int argumentIndex(final Iterable<Expression> args, final Expression node) {
        int argIndex = 0;
        for (final Expression arg : args) {
            if (arg == node) {
                return argIndex;
            }
            argIndex++;
        }
        return -1;
    }

    boolean isReturnParamConstrained(
        final InvocationExpression invocation,
        final MethodReference method,
        final int argIndex,
        final GenericParameter returnParam) {

        if (!(returnParam.getOwner() instanceof MethodReference) ||
            !MetadataHelper.isSameType(returnParam.getExtendsBound(), BuiltinTypes.Object) ||
            containsGenericParameter(method.getReturnType(), returnParam)) {

            return true;
        }
        final List<ParameterDefinition> params = method.getParameters();
        for (int i = 0; i < params.size(); i++) {
            final TypeReference paramType = params.get(i).getParameterType();
            if (i != argIndex && containsGenericParameter(paramType, returnParam) &&
                !isObjectCompatibleArg(invocation, i, paramType, returnParam)) {

                return true;
            }
        }
        return false;
    }

    private boolean isObjectCompatibleArg(
        final InvocationExpression invocation,
        final int index,
        final TypeReference paramType,
        final GenericParameter returnParam) {

        if (invocation == null || !MetadataHelper.isSameType(paramType, returnParam)) {
            return false;
        }
        int current = 0;
        for (final Expression arg : invocation.getArguments()) {
            if (current == index) {
                final ResolveResult resolved = new JavaResolver(context).apply(arg);
                return resolved != null && MetadataHelper.isSameType(resolved.getType(), BuiltinTypes.Object);
            }
            current++;
        }
        return false;
    }

    static boolean containsGenericParameter(final TypeReference type, final GenericParameter target) {
        if (type == null) {
            return false;
        }
        if (type instanceof GenericParameter) {
            return MetadataHelper.isSameType(type, target);
        }
        if (type.isWildcardType()) {
            return containsGenericParameter(type.getExtendsBound(), target) ||
                   containsGenericParameter(type.getSuperBound(), target);
        }
        if (type.isArray()) {
            return containsGenericParameter(type.getElementType(), target);
        }
        if (type instanceof IGenericInstance) {
            for (final TypeReference arg : ((IGenericInstance) type).getTypeArguments()) {
                if (containsGenericParameter(arg, target)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static TypeReference refineObjectParameters(
        final TypeReference parameterized,
        final TypeDefinition definition,
        final MethodReference declaration,
        final IMethodSignature instantiated) {

        final List<TypeReference> typeArgs = new ArrayList<>(((IGenericInstance) parameterized).getTypeArguments());
        final List<GenericParameter> typeParams = definition.getGenericParameters();
        final List<ParameterDefinition> declParams = declaration.getParameters();
        final List<ParameterDefinition> instParams = instantiated.getParameters();
        boolean changed = false;

        for (int i = 0; i < declParams.size() && i < instParams.size(); i++) {
            final TypeReference declParamType = declParams.get(i).getParameterType();
            final TypeReference instParamType = instParams.get(i).getParameterType();

            if (!declParamType.isGenericParameter() || !isConcreteNonRawType(instParamType)) {
                continue;
            }

            final int index = typeParams.indexOf(declParamType);

            if (index >= 0 && MetadataHelper.isSameType(typeArgs.get(index), BuiltinTypes.Object) &&
                !MetadataHelper.isSameType(instParamType, BuiltinTypes.Object)) {

                typeArgs.set(index, instParamType);
                changed = true;
            }
        }

        return changed ? definition.makeGenericType(typeArgs) : parameterized;
    }

    private static boolean isConcreteNonRawType(final TypeReference type) {
        return !type.isPrimitive() &&
               !type.isGenericDefinition() &&
               !MetadataHelper.isRawType(type);
    }

    /**
     * Returns the interface with type arguments an anonymous class may implement, or null if it has
     * to implement the raw interface.
     */
    private static TypeReference parameterize(final TypeReference type, final TypeDefinition definition) {
        if (!(type instanceof IGenericInstance)) {
            return null;
        }

        final List<TypeReference> arguments = new ArrayList<>();

        for (final TypeReference argument : ((IGenericInstance) type).getTypeArguments()) {
            TypeReference actual = argument;

            if (argument.isWildcardType()) {
                if (argument.hasSuperBound()) {
                    actual = argument.getSuperBound();
                }
                else if (argument.hasExtendsBound()) {
                    actual = argument.getExtendsBound();
                }
                else {
                    return null;
                }
            }

            if (actual.isWildcardType() ||
                actual.isCompoundType() ||
                actual instanceof ICapturedType) {

                return null;
            }

            arguments.add(actual);
        }

        return definition.makeGenericType(arguments);
    }

    static List<MethodReference> abstractMethods(
        final TypeDefinition type,
        final String name,
        final IMethodSignature signature) {

        final List<MethodReference> result = new ArrayList<>();

        collectAbstractMethods(type, name, signature.getParameters().size(), new HashSet<String>(), result);

        return result;
    }

    /**
     * Collects every declaration, as a lookup by signature would pass over all but one of those
     * which several interfaces declare alike.
     */
    private static void collectAbstractMethods(
        final TypeDefinition type,
        final String name,
        final int parameterCount,
        final Set<String> visited,
        final List<MethodReference> result) {

        if (type == null || !visited.add(type.getInternalName())) {
            return;
        }

        for (final MethodDefinition method : type.getDeclaredMethods()) {
            if (method.getName().equals(name) &&
                method.isAbstract() &&
                !method.isStatic() &&
                method.getGenericParameters().isEmpty() &&
                method.getParameters().size() == parameterCount) {

                result.add(method);
            }
        }

        for (final TypeReference parent : MetadataHelper.getInterfaces(type)) {
            collectAbstractMethods(parent.resolve(), name, parameterCount, visited, result);
        }
    }

    /**
     * Chooses the declaration which the anonymous class is to implement: one with the parameters of
     * the call site, if there is one, and among several the one with the narrowest result, which
     * implements them all.
     */
    static MethodReference findFunctionMethod(final List<MethodReference> methods, final IMethodSignature signature) {
        final List<MethodReference> candidates = new ArrayList<>();

        for (final MethodReference method : methods) {
            if (haveSameParameters(method, signature)) {
                candidates.add(method);
            }
        }

        MethodReference result = null;

        for (final MethodReference method : candidates.isEmpty() ? methods : candidates) {
            if (result == null || returnsNarrower(method, result)) {
                result = method;
            }
        }

        return result;
    }

    private static boolean haveSameParameters(final IMethodSignature first, final IMethodSignature second) {
        final List<ParameterDefinition> parameters = first.getParameters();
        final List<ParameterDefinition> others = second.getParameters();

        if (parameters.size() != others.size()) {
            return false;
        }

        for (int i = 0; i < parameters.size(); i++) {
            if (!isSameErasure(parameters.get(i).getParameterType(), others.get(i).getParameterType())) {
                return false;
            }
        }

        return true;
    }

    private static boolean returnsNarrower(final MethodReference method, final MethodReference other) {
        final TypeReference type = MetadataHelper.erase(method.getReturnType());
        final TypeReference otherType = MetadataHelper.erase(other.getReturnType());

        return !MetadataHelper.isSameType(type, otherType) && MetadataHelper.isAssignableFrom(otherType, type);
    }

    /**
     * Returns the exceptions an implementation may declare: those which every declaration of the
     * implemented method allows.
     */
    private static List<TypeReference> allowedThrownTypes(
        final List<MethodReference> declarations,
        final MethodReference implementedMethod,
        final TypeReference implemented) {

        final List<List<TypeReference>> clauses = new ArrayList<>();

        for (final MethodReference declaration : declarations) {
            if (haveSameParameters(asMemberOf(declaration, implemented), implementedMethod)) {
                clauses.add(thrownTypes(declaration, implemented));
            }
        }

        final List<TypeReference> result = new ArrayList<>();

        for (final List<TypeReference> clause : clauses) {
            for (final TypeReference thrown : clause) {
                if (isAllowedByAll(thrown, clauses) && !containsType(result, thrown)) {
                    result.add(thrown);
                }
            }
        }

        return result;
    }

    private static boolean isAllowedByAll(final TypeReference thrown, final List<List<TypeReference>> clauses) {
        for (final List<TypeReference> clause : clauses) {
            boolean isAllowed = false;

            for (final TypeReference allowed : clause) {
                isAllowed |= MetadataHelper.isSameType(allowed, thrown) || MetadataHelper.isAssignableFrom(allowed, thrown);
            }

            if (!isAllowed) {
                return false;
            }
        }

        return true;
    }

    private static boolean containsType(final List<TypeReference> types, final TypeReference type) {
        for (final TypeReference other : types) {
            if (MetadataHelper.isSameType(other, type)) {
                return true;
            }
        }

        return false;
    }

    private static List<TypeReference> thrownTypes(final MethodReference method, final TypeReference implemented) {
        final List<TypeReference> result = new ArrayList<>();
        final MethodDefinition definition = method.resolve();

        if (definition == null) {
            return result;
        }

        final TypeReference owner = implemented != null ? MetadataHelper.asSuper(definition.getDeclaringType(), implemented)
                                                        : null;
        final List<TypeReference> declared = new ArrayList<>(definition.getThrownTypes());

        // The erasure of a type variable may be listed besides the variable itself.
        for (final TypeReference thrown : definition.getThrownTypes()) {
            if (thrown.isGenericParameter()) {
                final TypeReference erasure = MetadataHelper.erase(thrown);

                for (int i = declared.size() - 1; i >= 0; i--) {
                    if (!declared.get(i).isGenericParameter() && MetadataHelper.isSameType(declared.get(i), erasure)) {
                        declared.remove(i);
                    }
                }
            }
        }

        for (final TypeReference thrown : declared) {
            result.add(thrownAs(thrown, definition.getDeclaringType(), owner));
        }

        return result;
    }

    /**
     * Returns a thrown type of an interface method as seen from the type arguments of its interface.
     */
    private static TypeReference thrownAs(final TypeReference thrown, final TypeReference declaringType, final TypeReference owner) {
        if (!thrown.isGenericParameter()) {
            return thrown;
        }

        if (owner instanceof IGenericInstance) {
            final List<GenericParameter> parameters = declaringType.resolve().getGenericParameters();

            for (int i = 0; i < parameters.size(); i++) {
                if (parameters.get(i).getName().equals(thrown.getName())) {
                    return ((IGenericInstance) owner).getTypeArguments().get(i);
                }
            }
        }

        return MetadataHelper.erase(thrown);
    }

    /**
     * Within an anonymous class, the members of its interface come before the variables and the
     * unqualified methods around it.  Code using such a name would change its meaning there.
     */
    private static boolean hidesNamesOf(final AstNode code, final TypeDefinition type) {
        final Set<String> fields = new HashSet<>();
        final Set<String> methods = new HashSet<>();

        collectMemberNames(type, fields, methods);

        final Set<String> own = declaredNames(code);

        for (final AstNode n : code.getDescendantsAndSelf()) {
            final boolean isInvoked = n.getParent() instanceof InvocationExpression && n.getRole() == Roles.TARGET_EXPRESSION;
            final String name = unqualifiedName(n);

            if (name != null &&
                (isInvoked ? methods.contains(name) || Enclosing.isObjectMethod(name)
                           : fields.contains(name) && !own.contains(name))) {

                return true;
            }
        }

        // Within an anonymous class, nothing can name the instance whose member the interface hides.
        return Enclosing.of(code)._isAnonymous && usesHiddenMember(code, fields, methods);
    }

    private static Set<String> declaredNames(final AstNode code) {
        final Set<String> names = new HashSet<>();

        for (final AstNode n : code.getDescendantsAndSelf()) {
            if (n instanceof ParameterDeclaration) {
                names.add(((ParameterDeclaration) n).getName());
            }
            else if (n instanceof VariableInitializer) {
                names.add(((VariableInitializer) n).getName());
            }
        }

        return names;
    }

    private static boolean usesHiddenMember(final AstNode code, final Set<String> fields, final Set<String> methods) {
        for (final AstNode n : code.getDescendantsAndSelf()) {
            if (n instanceof MemberReferenceExpression &&
                ((MemberReferenceExpression) n).getTarget() instanceof ThisReferenceExpression &&
                ((ThisReferenceExpression) ((MemberReferenceExpression) n).getTarget()).getTarget().isNull()) {

                final String name = ((MemberReferenceExpression) n).getMemberName();
                final boolean isInvoked = n.getParent() instanceof InvocationExpression && n.getRole() == Roles.TARGET_EXPRESSION;

                if (isInvoked ? methods.contains(name) : fields.contains(name)) {
                    return true;
                }
            }
        }

        return false;
    }

    private static String unqualifiedName(final AstNode node) {
        if (node instanceof IdentifierExpression) {
            return ((IdentifierExpression) node).getIdentifier();
        }

        if (node instanceof MemberReferenceExpression && ((MemberReferenceExpression) node).getTarget().isNull()) {
            return ((MemberReferenceExpression) node).getMemberName();
        }

        return null;
    }

    private static void collectMemberNames(final TypeDefinition type, final Set<String> fields, final Set<String> methods) {
        if (type == null) {
            return;
        }

        for (final FieldDefinition field : type.getDeclaredFields()) {
            fields.add(field.getName());
        }

        for (final MethodDefinition method : type.getDeclaredMethods()) {
            methods.add(method.getName());
        }

        for (final TypeReference parent : MetadataHelper.getInterfaces(type)) {
            collectMemberNames(parent.resolve(), fields, methods);
        }
    }

    private static TypeReference declarable(final TypeReference type, final boolean raw) {
        if (raw) {
            return MetadataHelper.erase(type);
        }

        if (type.isWildcardType()) {
            return type.hasSuperBound() ? type.getSuperBound() : type.getExtendsBound();
        }

        return type;
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Lambdas">

    private AnonymousObjectCreationExpression rewriteLambda(final LambdaExpression node) {
        final Enclosing enclosing = Enclosing.of(node);
        final DynamicCallSite callSite = node.getUserData(Keys.DYNAMIC_CALL_SITE);

        if (callSite == null || !enclosing.canMove(node.getBody(), callSite.getMethodName())) {
            return null;
        }

        final Function function = describe(node, node.getBody());

        if (function == null || node.getParameters().size() != function.parameterTypes.size()) {
            return null;
        }

        final MethodDeclaration method = declareMethod(function);
        final BlockStatement body = new BlockStatement();

        declareParameters(node, function, method, body);
        makeCapturedVariablesFinal(node);
        enclosing.qualify(node.getBody());
        moveBody(node.getBody(), function, body);
        restoreReturnedTypes(body, function.returnType);
        method.setBody(body);

        return replace(node, function, method);
    }

    /**
     * Declares the parameters of the method implementing a lambda.  Where the interface declares a
     * less specific type than the lambda expects, a local variable with the expected type receives
     * the value.
     */
    private void declareParameters(
        final LambdaExpression node,
        final Function function,
        final MethodDeclaration method,
        final BlockStatement body) {

        final Set<String> usedNames = namesAround(node);
        int i = 0;

        for (final ParameterDeclaration parameter : node.getParameters()) {
            final TypeReference declared = function.parameterTypes.get(i);
            final ParameterDefinition definition = parameter.getUserData(Keys.PARAMETER_DEFINITION);
            final TypeReference expected = definition != null ? definition.getParameterType()
                                                              : function.expectedTypes.get(i);
            final String name = parameter.getName();
            // A variable which is assigned to is not captured anywhere, so it need not be final.
            final boolean isAssigned = isAssigned(node.getBody(), name);

            if (isSameErasure(declared, expected)) {
                method.getParameters().add(declareParameter(name, function, i, !isAssigned));
            }
            else {
                final String argumentName = unusedName(PARAMETER_PREFIX + i, usedNames);
                final VariableDeclarationStatement local = new VariableDeclarationStatement(
                    makeType(expected),
                    name,
                    cast(expected, declared, new IdentifierExpression(Expression.MYSTERY_OFFSET, argumentName))
                );

                if (!isAssigned) {
                    local.addModifier(Flags.Flag.FINAL);
                }

                method.getParameters().add(declareParameter(argumentName, function, i, true));
                body.getStatements().add(local);
            }

            i++;
        }
    }

    /**
     * A lambda body is read as the method javac compiled it to, where the variables around it are unknown: what it
     * returns is erased, and is given back the type which the interface now states.
     */
    private void restoreReturnedTypes(final AstNode node, final TypeReference returnType) {
        if (node instanceof MethodDeclaration || node instanceof LambdaExpression || node instanceof TypeDeclaration) {
            return;
        }

        if (node instanceof ReturnStatement) {
            final Expression value = ((ReturnStatement) node).getExpression();

            if (value instanceof CastExpression) {
                restoreCast((CastExpression) value, returnType);
            }
            else if (value instanceof ObjectCreationExpression) {
                restoreCreation((ObjectCreationExpression) value, returnType, false);
            }
            else if (value instanceof InvocationExpression) {
                restoreArguments((InvocationExpression) value, returnType);
            }

            return;
        }

        for (final AstNode child : node.getChildren()) {
            restoreReturnedTypes(child, returnType);
        }
    }

    private void restoreArguments(final InvocationExpression value, final TypeReference returnType) {
        if (returnType.isArray() && returnType.getElementType().isGenericParameter()) {
            castErasedResult(value, returnType);
            return;
        }

        // The type arguments of a creation may be what tells overloads apart.
        if (isOverloaded(value)) {
            return;
        }

        for (final Expression argument : value.getArguments()) {
            if (argument instanceof ObjectCreationExpression) {
                // The call infers its result from what it is given.
                restoreCreation((ObjectCreationExpression) argument, returnType, true);
            }
        }
    }

    /** Tells whether the call chooses among several methods of its name which take as many arguments. */
    private boolean isOverloaded(final InvocationExpression call) {
        final MethodDefinition method = invokedMethod(call);

        if (method == null) {
            return false;
        }

        // The class which the call names may add to the overloads of the one which declares the method.
        MemberReference member = call.getUserData(Keys.MEMBER_REFERENCE);

        if (member == null) {
            member = call.getTarget().getUserData(Keys.MEMBER_REFERENCE);
        }

        final TypeDefinition named = member.getDeclaringType().resolve();

        // By erased signature, so that a method and the one which it overrides count once.
        final Set<String> signatures = new HashSet<>();

        addSignatures(named != null ? named : method.getDeclaringType(), method, false, signatures);

        return signatures.size() > 1;
    }

    private void addSignatures(
        final TypeDefinition type,
        final MethodDefinition method,
        final boolean inherited,
        final Set<String> signatures) {

        if (type == null) {
            return;
        }

        for (final MethodDefinition other : type.getDeclaredMethods()) {
            if (!other.isSynthetic() && other.getName().equals(method.getName()) &&
                other.getParameters().size() == method.getParameters().size() && isCandidate(other, inherited)) {

                signatures.add(erasedParameters(other));
            }
        }

        final TypeReference base = type.getBaseType();

        addSignatures(base != null ? base.resolve() : null, method, true, signatures);

        for (final TypeReference implemented : type.getExplicitInterfaces()) {
            addSignatures(implemented.resolve(), method, true, signatures);
        }
    }

    /** Tells whether a method can be chosen: it has to be visible here and, from a supertype, inherited. */
    private boolean isCandidate(final MethodDefinition method, final boolean inherited) {
        final TypeDefinition owner = method.getDeclaringType();
        final TypeDefinition current = context.getCurrentType();

        if (method.isPrivate()) {
            return !inherited && current != null && outermost(owner).equals(outermost(current));
        }

        if (inherited && method.isStatic() && owner.isInterface()) {
            return false;
        }

        return method.isPublic() || method.isProtected() ||
               current != null && owner.getPackageName().equals(current.getPackageName());
    }

    private static String outermost(final TypeReference type) {
        TypeReference outer = type;

        while (outer.getDeclaringType() != null) {
            outer = outer.getDeclaringType();
        }

        return outer.getInternalName();
    }

    private static String erasedParameters(final MethodDefinition method) {
        final StringBuilder signature = new StringBuilder();

        for (final ParameterDefinition parameter : method.getParameters()) {
            signature.append(MetadataHelper.erase(parameter.getParameterType()).getInternalName()).append(';');
        }

        return signature.toString();
    }

    private void castErasedResult(final Expression value, final TypeReference returnType) {
        final ResolveResult result = new JavaResolver(context).apply(value);
        final TypeReference actual = result != null ? result.getType() : null;

        if (actual != null && actual.isArray() && !actual.getElementType().isGenericParameter() &&
            isSameErasure(actual, returnType)) {

            final AstType type = makeType(returnType);

            value.replaceWith(input -> new CastExpression(type, (Expression) input));
        }
    }

    private void restoreCast(final CastExpression cast, final TypeReference returnType) {
        final boolean isVariable = returnType.isGenericParameter() ||
                                   returnType.isArray() && returnType.getElementType().isGenericParameter();
        final TypeReference written = cast.getType().toTypeReference();

        if (isVariable && written != null && isSameErasure(written, returnType)) {
            cast.getType().replaceWith(makeType(returnType));
        }
    }

    /** A creation typed with objects, where something else is returned, is left raw. */
    private static void restoreCreation(
        final ObjectCreationExpression creation,
        final TypeReference returnType,
        final boolean anyObject) {

        final AstType type = creation.getType();

        if (!(type instanceof SimpleType) || !(returnType instanceof IGenericInstance)) {
            return;
        }

        final AstNodeCollection<AstType> arguments = ((SimpleType) type).getTypeArguments();

        if (arguments.isEmpty()) {
            return;
        }

        int objects = 0;

        for (final AstType argument : arguments) {
            if (argument instanceof SimpleType && "Object".equals(((SimpleType) argument).getIdentifier())) {
                objects++;
            }
        }

        if (objects == 0 || !anyObject && objects < arguments.size()) {
            return;
        }

        for (final TypeReference wanted : ((IGenericInstance) returnType).getTypeArguments()) {
            if (!wanted.isWildcardType() && !BuiltinTypes.Object.isEquivalentTo(wanted)) {
                arguments.clear();
                return;
            }
        }
    }

    /**
     * The call taking a functional object may fix its type arguments elsewhere: by another argument of the same type
     * variable, or by what receives the result of the call.
     */
    private TypeReference statedByCall(final Expression node, final TypeReference inferred, final TypeDefinition definition) {
        final MethodDefinition method = calledMethod(node);
        final TypeReference declared = declaredParameterType(node);

        if (method == null || !(node.getParent() instanceof InvocationExpression) ||
            !(declared instanceof IGenericInstance) || !(inferred instanceof IGenericInstance)) {

            return inferred;
        }

        final List<TypeReference> wanted = ((IGenericInstance) declared).getTypeArguments();
        final List<TypeReference> arguments = new ArrayList<>(((IGenericInstance) inferred).getTypeArguments());

        boolean changed = false;

        for (int i = 0; i < wanted.size() && i < arguments.size(); i++) {
            final TypeReference variable = boundOf(wanted.get(i));

            if (variable == null || !variable.isGenericParameter()) {
                continue;
            }

            final TypeReference bound = boundByCall((InvocationExpression) node.getParent(), method, variable);
            final TypeReference found = arguments.get(i);

            if (bound != null && isTypeInScope(bound) && !MetadataHelper.isSameType(bound, found) &&
                (BuiltinTypes.Object.isEquivalentTo(found) || isSameErasure(bound, found))) {

                arguments.set(i, bound);
                changed = true;
            }
        }

        return changed ? definition.makeGenericType(arguments) : inferred;
    }

    private TypeReference boundByCall(
        final InvocationExpression call,
        final MethodDefinition method,
        final TypeReference variable) {

        final TypeReference given = boundByArguments(call, method, variable);

        return given != null ? given : boundByReceiver(call, method.getReturnType(), variable);
    }

    private TypeReference boundByArguments(
        final InvocationExpression call,
        final MethodDefinition method,
        final TypeReference variable) {

        final List<ParameterDefinition> parameters = method.getParameters();
        final JavaResolver resolver = new JavaResolver(context);

        TypeReference bound = null;
        int i = 0;

        for (final Expression argument : call.getArguments()) {
            final TypeReference type = i < parameters.size() && isSameVariable(parameters.get(i).getParameterType(), variable)
                                       ? givenType(resolver, argument)
                                       : null;

            i++;

            // Each argument only bounds the variable: the type has to take all of them.
            if (type == null || bound != null && MetadataHelper.isAssignableFrom(bound, type)) {
                continue;
            }

            if (bound != null && !MetadataHelper.isAssignableFrom(type, bound)) {
                return null;
            }

            bound = type;
        }

        return bound;
    }

    /** Returns what an argument says of a type variable: a null literal says nothing, and a primitive is boxed. */
    private static TypeReference givenType(final JavaResolver resolver, final Expression argument) {
        final ResolveResult result = resolver.apply(argument);
        final TypeReference type = result != null ? result.getType() : null;

        if (type == null || type == BuiltinTypes.Null) {
            return null;
        }

        return MetadataHelper.getBoxedTypeOrSelf(type);
    }

    private TypeReference boundByReceiver(
        final InvocationExpression call,
        final TypeReference returnType,
        final TypeReference variable) {

        final TypeReference received = returnType instanceof IGenericInstance ? declaredReceiver(call) : null;

        if (!(received instanceof IGenericInstance) || !isSameErasure(received, returnType)) {
            return null;
        }

        final List<TypeReference> declared = ((IGenericInstance) returnType).getTypeArguments();
        final List<TypeReference> actual = ((IGenericInstance) received).getTypeArguments();

        for (int j = 0; j < declared.size() && j < actual.size(); j++) {
            if (isSameVariable(declared.get(j), variable) && !actual.get(j).isWildcardType()) {
                return actual.get(j);
            }
        }

        return null;
    }

    private static boolean isSameVariable(final TypeReference type, final TypeReference variable) {
        return type.isGenericParameter() && type.getSimpleName().equals(variable.getSimpleName());
    }

    /**
     * A type variable which only a throws clause names is erased from the call site.  javac infers it from what the
     * surrounding method declares, so it is given that, or else no checked exception at all.
     */
    private TypeReference withDeclaredThrows(
        final Expression node,
        final TypeReference parameterized,
        final TypeDefinition definition,
        final MethodReference declaration) {

        final MethodDefinition method = declaration != null ? declaration.resolve() : null;

        if (!(parameterized instanceof IGenericInstance) || method == null) {
            return parameterized;
        }

        final List<TypeReference> arguments = new ArrayList<>(((IGenericInstance) parameterized).getTypeArguments());
        final List<GenericParameter> variables = definition.getGenericParameters();

        boolean changed = false;

        for (int i = 0; i < variables.size() && i < arguments.size(); i++) {
            if (THROWABLE.equals(arguments.get(i).getInternalName()) &&
                isThrown(method, variables.get(i)) && isThrownByCall(node, i) && !isThrowableHandled(node)) {

                arguments.set(i, callbackThrow(node));
                changed = true;
            }
        }

        return changed ? definition.makeGenericType(arguments) : parameterized;
    }

    /**
     * Where the surroundings take any Throwable, the broad type compiles, and a narrower one may leave a catch clause
     * with nothing to catch.
     */
    private static boolean isThrowableHandled(final AstNode node) {
        for (final AstNode child : node.getAncestorsAndSelf()) {
            final AstNode parent = child.getParent();

            if (isExecutable(parent)) {
                return any(declaredThrows((EntityDeclaration) parent),
                           thrown -> THROWABLE.equals(thrown.toTypeReference().getInternalName()));
            }

            // Code of a lambda or of a class answers to nothing around it.
            if (parent instanceof LambdaExpression || parent instanceof TypeDeclaration) {
                return false;
            }

            if (parent instanceof TryCatchStatement && child == ((TryCatchStatement) parent).getTryBlock() &&
                isCaught((TryCatchStatement) parent, MetadataSystem.instance().lookupType(THROWABLE))) {

                return true;
            }
        }

        return false;
    }

    private static boolean isExecutable(final AstNode node) {
        return node instanceof MethodDeclaration || node instanceof ConstructorDeclaration;
    }

    private static AstNodeCollection<AstType> declaredThrows(final EntityDeclaration executable) {
        return executable instanceof MethodDeclaration ? ((MethodDeclaration) executable).getThrownTypes()
                                                       : ((ConstructorDeclaration) executable).getThrownTypes();
    }

    private static boolean isThrown(final MethodDefinition method, final GenericParameter variable) {
        return any(method.getThrownTypes(), t -> t.isGenericParameter() && t.getSimpleName().equals(variable.getName()));
    }

    /**
     * Returns the type which a callback throws: one which covers the checked exceptions of its body, as a catch clause
     * or a throws clause around it expects them.  A body which throws none leaves what the surroundings name.
     */
    private TypeReference callbackThrow(final Expression node) {
        Expression callback = node;

        while (callback instanceof CastExpression) {
            callback = ((CastExpression) callback).getExpression();
        }

        final List<TypeReference> thrown = callback instanceof MethodGroupExpression
                                           ? thrownBy((MethodGroupExpression) callback)
                                           : thrownWithin(callback);

        return thrown.isEmpty() ? surroundingThrow(node) : commonSuperType(thrown);
    }

    private List<TypeReference> thrownBy(final MethodGroupExpression node) {
        final Reference reference = referenceOf(node);
        final List<TypeReference> thrown = new ArrayList<>();

        if (reference != null && reference.definition != null) {
            addChecked(reference.definition.getThrownTypes(), thrown);
        }

        return thrown;
    }

    private List<TypeReference> thrownWithin(final Expression lambda) {
        final List<TypeReference> thrown = new ArrayList<>();

        for (final AstNode n : lambda.getDescendantsAndSelf()) {
            final List<TypeReference> types = new ArrayList<>();

            addChecked(thrownAt(n), types);

            for (final TypeReference type : types) {
                if (escapes(n, lambda, type)) {
                    thrown.add(type);
                }
            }
        }

        return thrown;
    }

    private List<TypeReference> thrownAt(final AstNode node) {
        if (node instanceof ThrowStatement) {
            final ResolveResult result = new JavaResolver(context).apply(((ThrowStatement) node).getExpression());

            return result != null && result.getType() != null ? Collections.singletonList(result.getType())
                                                             : Collections.<TypeReference>emptyList();
        }

        if (!(node instanceof InvocationExpression) && !(node instanceof ObjectCreationExpression)) {
            return Collections.emptyList();
        }

        final MethodDefinition method = invokedMethod(node);

        return method != null ? method.getThrownTypes() : Collections.<TypeReference>emptyList();
    }

    private void addChecked(final List<TypeReference> types, final List<TypeReference> checked) {
        for (final TypeReference type : types) {
            if (isChecked(type) && (!type.isGenericParameter() || isTypeInScope(type))) {
                checked.add(type);
            }
        }
    }

    private static boolean isChecked(final TypeReference type) {
        return !isSubTypeOf(type, "java/lang/RuntimeException") && !isSubTypeOf(type, "java/lang/Error");
    }

    private static boolean isSubTypeOf(final TypeReference type, final String baseName) {
        return MetadataHelper.isSubType(type, MetadataSystem.instance().lookupType(baseName));
    }

    /** Tells whether an exception thrown at a node leaves the body of the lambda. */
    private static boolean escapes(final AstNode node, final AstNode lambda, final TypeReference type) {
        for (AstNode child = node; child != lambda; child = child.getParent()) {
            final AstNode parent = child.getParent();

            if (parent instanceof LambdaExpression && parent != lambda || parent instanceof TypeDeclaration) {
                return false;
            }

            if (parent instanceof TryCatchStatement && child == ((TryCatchStatement) parent).getTryBlock() &&
                isCaught((TryCatchStatement) parent, type)) {

                return false;
            }
        }

        return true;
    }

    private static boolean isCaught(final TryCatchStatement statement, final TypeReference type) {
        for (final CatchClause clause : statement.getCatchClauses()) {
            for (final AstType caught : clause.getExceptionTypes()) {
                if (MetadataHelper.isSubType(type, caught.toTypeReference())) {
                    return true;
                }
            }
        }

        return false;
    }

    private static TypeReference commonSuperType(final List<TypeReference> types) {
        TypeReference common = types.get(0);

        for (final TypeReference type : types) {
            common = MetadataHelper.findCommonSuperType(common, type);
        }

        return common;
    }

    /**
     * Returns a checked exception which a catch clause around the node names, and which something therefore has to
     * throw, or else the one type which the surrounding method throws, or else RuntimeException.
     */
    private static TypeReference surroundingThrow(final AstNode node) {
        for (final AstNode child : node.getAncestorsAndSelf()) {
            final AstNode parent = child.getParent();

            if (isExecutable(parent)) {
                final AstNodeCollection<AstType> thrown = declaredThrows((EntityDeclaration) parent);

                if (thrown.size() == 1) {
                    return thrown.firstOrNullObject().toTypeReference();
                }
            }

            // Nothing beyond the method, or beyond a class declared inside it, takes what is thrown here.
            if (isExecutable(parent) || parent instanceof TypeDeclaration) {
                break;
            }

            if (parent instanceof TryCatchStatement && child == ((TryCatchStatement) parent).getTryBlock()) {
                final TypeReference caught = caughtChecked((TryCatchStatement) parent);

                if (caught != null) {
                    return caught;
                }
            }
        }

        return MetadataSystem.instance().lookupType("java/lang/RuntimeException");
    }

    /** Exception and Throwable are left aside: a clause may name them where nothing checked is thrown. */
    private static TypeReference caughtChecked(final TryCatchStatement statement) {
        for (final CatchClause clause : statement.getCatchClauses()) {
            for (final AstType caught : clause.getExceptionTypes()) {
                final TypeReference type = caught.toTypeReference();
                final String name = type.getInternalName();

                if (isChecked(type) && !"java/lang/Exception".equals(name) && !THROWABLE.equals(name)) {
                    return type;
                }
            }
        }

        return null;
    }

    private static boolean isAssigned(final AstNode node, final String name) {
        if (node instanceof TypeDeclaration) {
            return false;
        }

        if (node instanceof AssignmentExpression && isNamed(((AssignmentExpression) node).getLeft(), name)) {
            return true;
        }

        if (node instanceof UnaryOperatorExpression) {
            final UnaryOperatorType operator = ((UnaryOperatorExpression) node).getOperator();

            if ((operator == UnaryOperatorType.INCREMENT || operator == UnaryOperatorType.DECREMENT ||
                 operator == UnaryOperatorType.POST_INCREMENT || operator == UnaryOperatorType.POST_DECREMENT) &&
                isNamed(((UnaryOperatorExpression) node).getExpression(), name)) {

                return true;
            }
        }

        for (AstNode child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (isAssigned(child, name)) {
                return true;
            }
        }

        return false;
    }

    private static boolean isNamed(final Expression expression, final String name) {
        return expression instanceof IdentifierExpression && name.equals(((IdentifierExpression) expression).getIdentifier());
    }

    private static void moveBody(final AstNode lambdaBody, final Function function, final BlockStatement target) {
        lambdaBody.remove();

        if (!(lambdaBody instanceof BlockStatement)) {
            target.getStatements().add(complete((Expression) lambdaBody, function));
            return;
        }

        final List<Statement> statements = new ArrayList<>();

        for (final Statement statement : ((BlockStatement) lambdaBody).getStatements()) {
            statements.add(statement);
        }

        for (final Statement statement : statements) {
            statement.remove();
            target.getStatements().add(statement);
        }
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Method References">

    private static final class Reference {
        /** The referenced method, or null for the constructor of an array. */
        MethodReference target;
        MethodDefinition definition;
        Expression receiver;
        boolean isType;
        boolean isConstructor;
        boolean isArray;
        /** Whether the receiver of the method is the first parameter of the function. */
        boolean isUnbound;
    }

    private static Reference referenceOf(final MethodGroupExpression node) {
        final MemberReference member = node.getUserData(Keys.MEMBER_REFERENCE);
        final Expression qualifier = node.getTarget();
        final Reference reference = new Reference();

        reference.receiver = qualifier;

        reference.isType = qualifier instanceof TypeReferenceExpression;
        reference.isConstructor = "new".equals(node.getMethodName());
        reference.isArray = reference.isType && reference.isConstructor &&
                            ((TypeReferenceExpression) qualifier).getType() instanceof ComposedType;

        if (reference.isArray) {
            return reference;
        }

        if (!(member instanceof MethodReference)) {
            return null;
        }

        reference.target = (MethodReference) member;
        reference.definition = reference.target.resolve();

        if (reference.definition != null && reference.definition.isSynthetic()) {
            return null;
        }

        reference.isUnbound = reference.isType && !reference.isConstructor &&
                              (reference.definition != null ? !reference.definition.isStatic()
                                                            : invokesInstanceMethod(node.getUserData(Keys.DYNAMIC_CALL_SITE)));

        return reference;
    }

    /** A method which the runtime does not have, such as {@code Optional.stream}, is only described by its handle. */
    private static boolean invokesInstanceMethod(final DynamicCallSite callSite) {
        if (callSite == null || callSite.getBootstrapArguments().size() < 2 ||
            !(callSite.getBootstrapArguments().get(1) instanceof MethodHandle)) {

            return false;
        }

        final MethodHandleType kind = ((MethodHandle) callSite.getBootstrapArguments().get(1)).getHandleType();

        return kind == MethodHandleType.InvokeVirtual || kind == MethodHandleType.InvokeInterface;
    }

    private AnonymousObjectCreationExpression rewriteMethodGroup(final MethodGroupExpression node) {
        final Reference reference = referenceOf(node);

        if (reference == null) {
            return null;
        }

        final Expression qualifier = node.getTarget();
        final Enclosing enclosing = Enclosing.of(node);

        if (!enclosing.canMove(qualifier, node.getMethodName())) {
            return null;
        }

        final Function function = describe(node, qualifier);

        if (function == null || !fits(reference, function.parameterTypes.size())) {
            return null;
        }

        stateReferencedResult(node, reference, function);

        final Set<String> usedNames = namesAround(node);
        final MethodDeclaration method = declareMethod(function);
        final List<String> parameterNames = new ArrayList<>();

        for (int i = 0; i < function.parameterTypes.size(); i++) {
            final String name = unusedName(PARAMETER_PREFIX + i, usedNames);

            parameterNames.add(name);
            method.getParameters().add(declareParameter(name, function, i, true));
        }

        makeCapturedVariablesFinal(node);
        enclosing.qualify(qualifier);

        //
        // The qualifier may have been replaced while qualifying it.
        //
        final Expression receiver = node.getTarget();
        final List<Expression> arguments = arguments(reference, function, parameterNames);
        final List<EntityDeclaration> members = new ArrayList<>();
        final Expression invocation;

        if (reference.isArray) {
            invocation = createArray((TypeReferenceExpression) receiver, arguments.get(0));
        }
        else if (reference.isConstructor) {
            invocation = createObject((TypeReferenceExpression) receiver, reference.target, arguments);
        }
        else {
            final Expression target = invocationTarget(reference, receiver, function, parameterNames, usedNames, members);
            final InvocationExpression call = target.invoke(node.getMethodName(), arguments.toArray(new Expression[0]));

            call.putUserData(Keys.MEMBER_REFERENCE, reference.target);
            call.getTarget().putUserData(Keys.MEMBER_REFERENCE, reference.target);
            invocation = call;
        }

        method.setBody(bodyReturning(invocation, resultType(reference, function), function));
        members.add(method);

        return replace(node, function, members.toArray(new EntityDeclaration[0]));
    }

    /**
     * The call site of {@code Map.Entry::getValue} only says that it returns an object, but the entry which it is
     * invoked on says more, and a generic call taking the reference infers its own result from that.
     */
    private void stateReferencedResult(final Expression node, final Reference reference, final Function function) {
        if (!reference.isType || reference.definition == null || reference.definition.isStatic() ||
            !(function.type instanceof IGenericInstance) || function.parameterTypes.isEmpty() ||
            !(function.parameterTypes.get(0) instanceof IGenericInstance) ||
            !BuiltinTypes.Object.isEquivalentTo(function.returnType) || !isInferredFromArgument(node)) {

            return;
        }

        final MethodReference referenced = MetadataHelper.asMemberOf(reference.definition, function.parameterTypes.get(0));

        if (referenced != null && saysMoreThanObject(referenced.getReturnType())) {
            stateResult(function, referenced.getReturnType());
        }
    }

    private boolean saysMoreThanObject(final TypeReference result) {
        return !result.isPrimitive() && !result.isWildcardType() &&
               !BuiltinTypes.Object.isEquivalentTo(result) && isTypeInScope(result);
    }

    /** Tells whether a parameter has the variable which the method returns: the two can only change together. */
    private static boolean takesItsResult(final MethodDefinition method) {
        final String variable = method.getReturnType().getSimpleName();

        return any(method.getParameters(), p -> mentionsVariable(p.getParameterType(), variable));
    }

    private static boolean mentionsVariable(final TypeReference type, final String name) {
        if (type.isGenericParameter()) {
            return type.getSimpleName().equals(name);
        }

        if (type.isArray()) {
            return mentionsVariable(type.getElementType(), name);
        }

        if (type.isWildcardType()) {
            final TypeReference bound = boundOf(type);

            return bound != null && mentionsVariable(bound, name);
        }

        return type instanceof IGenericInstance &&
               any(((IGenericInstance) type).getTypeArguments(), argument -> mentionsVariable(argument, name));
    }

    /** Gives the variable which the interface method returns, and the method itself, the type of the result. */
    private static void stateResult(final Function function, final TypeReference result) {
        final TypeDefinition definition = function.type.resolve();
        final List<TypeReference> arguments = new ArrayList<>(((IGenericInstance) function.type).getTypeArguments());

        for (final MethodDefinition declared : definition.getDeclaredMethods()) {
            if (declared.isAbstract() && declared.getName().equals(function.name) && !takesItsResult(declared)) {
                for (int i = 0; i < arguments.size(); i++) {
                    if (definition.getGenericParameters().get(i).getName().equals(declared.getReturnType().getSimpleName())) {
                        arguments.set(i, result);
                        function.type = definition.makeGenericType(arguments);
                        function.returnType = result;
                        return;
                    }
                }
            }
        }
    }

    private static boolean fits(final Reference reference, final int parameterCount) {
        if (reference.isArray) {
            return parameterCount == 1;
        }

        return !reference.isUnbound || parameterCount > 0;
    }

    private List<Expression> arguments(
        final Reference reference,
        final Function function,
        final List<String> parameterNames) {

        final List<Expression> arguments = new ArrayList<>();
        final int first = reference.isUnbound ? 1 : 0;

        for (int i = first; i < parameterNames.size(); i++) {
            arguments.add(
                reference.isArray ? new IdentifierExpression(Expression.MYSTERY_OFFSET, parameterNames.get(i))
                                  : argument(function, i, parameterNames.get(i), reference, i - first)
            );
        }

        return arguments;
    }

    private static Expression createArray(final TypeReferenceExpression qualifier, final Expression length) {
        final ArrayCreationExpression array = new ArrayCreationExpression(Expression.MYSTERY_OFFSET);
        AstType elementType = qualifier.getType().clone();
        int rank = 0;

        if (elementType instanceof ComposedType) {
            for (final ArraySpecifier ignored : ((ComposedType) elementType).getArraySpecifiers()) {
                rank++;
            }

            elementType = ((ComposedType) elementType).getBaseType().clone();
        }

        array.setType(elementType);
        array.getDimensions().add(length);

        for (int i = 1; i < rank; i++) {
            array.getAdditionalArraySpecifiers().add(new ArraySpecifier());
        }

        return array;
    }

    private static Expression createObject(
        final TypeReferenceExpression qualifier,
        final MethodReference constructor,
        final List<Expression> arguments) {

        final ObjectCreationExpression creation = new ObjectCreationExpression(
            Expression.MYSTERY_OFFSET,
            qualifier.getType().clone()
        );

        creation.getArguments().addAll(arguments);
        creation.putUserData(Keys.MEMBER_REFERENCE, constructor);

        return creation;
    }

    /**
     * Returns the expression a referenced method is invoked on, adding the members needed to
     * evaluate it as the method reference did.
     */
    private Expression invocationTarget(
        final Reference reference,
        final Expression receiver,
        final Function function,
        final List<String> parameterNames,
        final Set<String> usedNames,
        final List<EntityDeclaration> members) {

        if (reference.isUnbound) {
            final TypeReference declared = function.parameterTypes.get(0);
            final Expression instance = new IdentifierExpression(Expression.MYSTERY_OFFSET, parameterNames.get(0));

            if (MetadataHelper.isAssignableFrom(MetadataHelper.erase(reference.target.getDeclaringType()),
                                                MetadataHelper.erase(declared))) {

                return instance;
            }

            return cast(function.expectedTypes.get(0), declared, instance);
        }

        if (reference.isType) {
            return receiver.clone();
        }

        final Expression target = isStable(receiver) ? receiver.clone()
                                                     : storeReceiver(receiver, reference.target, usedNames, members);

        if (!(receiver instanceof ThisReferenceExpression) && !(receiver instanceof SuperReferenceExpression)) {
            members.add(nullCheck(target.clone()));
        }

        return target;
    }

    private static TypeReference resultType(final Reference reference, final Function function) {
        if (reference.isArray) {
            return function.returnType;
        }

        if (reference.isConstructor) {
            return reference.target.getDeclaringType();
        }

        return reference.target.getReturnType();
    }

    private BlockStatement bodyReturning(
        final Expression invocation,
        final TypeReference returned,
        final Function function) {

        final BlockStatement body = new BlockStatement();

        if (function.returnType.getSimpleType() != JvmType.Void &&
            !returned.isPrimitive() &&
            !function.returnType.isPrimitive() &&
            !MetadataHelper.isAssignableFrom(MetadataHelper.erase(function.returnType), MetadataHelper.erase(returned))) {

            body.getStatements().add(new ReturnStatement(Expression.MYSTERY_OFFSET,
                                                         new CastExpression(makeType(function.returnType), invocation)));
        }
        else {
            body.getStatements().add(complete(invocation, function));
        }

        return body;
    }

    private Expression argument(
        final Function function,
        final int index,
        final String name,
        final Reference reference,
        final int targetIndex) {

        final MethodDefinition definition = reference.definition;
        final MethodReference target = specializedTarget(reference);
        final TypeReference declared = function.parameterTypes.get(index);
        final TypeReference expected = function.expectedTypes.get(index);
        final List<ParameterDefinition> parameters = target.getParameters();
        Expression argument = new IdentifierExpression(Expression.MYSTERY_OFFSET, name);

        if (targetIndex >= parameters.size() ||
            definition != null && definition.isVarArgs() && targetIndex == parameters.size() - 1) {

            return isSameErasure(declared, expected) ? argument : cast(expected, declared, argument);
        }

        final TypeReference wanted = parameters.get(targetIndex).getParameterType();
        final TypeReference resolvedWanted = resolvedParameterType(target, targetIndex);

        // A receiver of `? super T` only takes a T.
        if (wanted.hasSuperBound() && wanted.getSuperBound().isGenericParameter() &&
            BuiltinTypes.Object.isEquivalentTo(declared) && isTypeInScope(wanted.getSuperBound())) {

            return new CastExpression(makeType(wanted.getSuperBound()), argument);
        }

        final GenericParameter genericWanted = genericParameterOf(target, wanted, resolvedWanted);

        if (genericWanted != null) {
            if (shouldCastToGenericParameter(declared, genericWanted)) {
                return new CastExpression(makeType(genericWanted), argument);
            }
            return isSameErasure(declared, expected) ? argument : cast(expected, declared, argument);
        }

        if (isSameErasure(declared, wanted)) {
            return argument;
        }

        if (!isSameErasure(declared, expected)) {
            argument = cast(expected, declared, argument);
        }

        // Spelling out the parameter type selects the same overload as the method reference did.
        if (!isSameErasure(expected, wanted)) {
            argument = new CastExpression(makeType(MetadataHelper.erase(wanted)), argument);
        }

        return argument;
    }

    private MethodReference specializedTarget(final Reference reference) {
        if (!reference.isType && !reference.isConstructor && reference.receiver != null) {
            final ResolveResult resolved =
                new JavaResolver(context).apply(reference.receiver);
            final TypeReference receiverType = resolved != null ? resolved.getType() : null;
            if (receiverType instanceof IGenericInstance) {
                return asMemberOf(reference.definition != null ? reference.definition : reference.target, receiverType);
            }
        }
        return reference.target;
    }

    static GenericParameter genericParameterOf(
        final MethodReference target,
        final TypeReference wanted,
        final TypeReference resolvedWanted) {

        if (wanted instanceof GenericParameter) {
            return (GenericParameter) wanted;
        }
        if (!(target.getDeclaringType() instanceof IGenericInstance) && resolvedWanted instanceof GenericParameter) {
            return (GenericParameter) resolvedWanted;
        }
        return null;
    }

    private boolean shouldCastToGenericParameter(final TypeReference declared, final GenericParameter genericWanted) {
        return !MetadataHelper.isSameType(declared, genericWanted) &&
               genericWanted.getOwner() instanceof TypeReference &&
               isGenericParameterInScope(genericWanted);
    }

    static TypeReference resolvedParameterType(final MethodReference target, final int targetIndex) {
        final MethodDefinition resolved = target.resolve();
        if (resolved != null && targetIndex < resolved.getParameters().size()) {
            return resolved.getParameters().get(targetIndex).getParameterType();
        }
        return null;
    }

    private static boolean isStable(final Expression receiver) {
        return receiver instanceof ThisReferenceExpression ||
               receiver instanceof SuperReferenceExpression ||
               receiver instanceof IdentifierExpression;
    }

    /**
     * Evaluates a receiver once, when the anonymous class is created, as the method reference did.
     */
    private Expression storeReceiver(
        final Expression receiver,
        final MethodReference target,
        final Set<String> usedNames,
        final List<EntityDeclaration> members) {

        final String name = unusedName(RECEIVER_NAME, usedNames);
        final FieldDeclaration field = new FieldDeclaration();

        field.setName(name);
        field.setReturnType(receiverFieldType(receiver, target));
        declareModifier(field, Flags.Flag.PRIVATE);
        declareModifier(field, Flags.Flag.FINAL);
        field.getVariables().add(new VariableInitializer(name, receiver.clone()));
        members.add(field);

        return new IdentifierExpression(Expression.MYSTERY_OFFSET, name);
    }

    private AstType receiverFieldType(final Expression receiver, final MethodReference target) {
        if (receiver instanceof CastExpression) {
            return ((CastExpression) receiver).getType().clone();
        }

        final ResolveResult resolved = new JavaResolver(context).apply(receiver);
        final TypeReference resolvedType = resolved != null ? resolved.getType() : null;

        if (resolvedType instanceof IGenericInstance &&
            MetadataHelper.isAssignableFrom(MetadataHelper.erase(target.getDeclaringType()), MetadataHelper.erase(resolvedType))) {

            final TypeReference declarable = declarable(resolvedType, false);
            if (isTypeInScope(declarable)) {
                return makeType(declarable);
            }
        }

        return makeType(MetadataHelper.erase(target.getDeclaringType()));
    }

    boolean isTypeInScope(final TypeReference type) {
        if (type.isGenericParameter()) {
            return isGenericParameterInScope((GenericParameter) type);
        }
        if (type instanceof IGenericInstance) {
            for (final TypeReference arg : ((IGenericInstance) type).getTypeArguments()) {
                if (!isTypeInScope(arg)) {
                    return false;
                }
            }
        }
        return !type.isWildcardType();
    }

    boolean isGenericParameterInScope(final GenericParameter parameter) {
        final IGenericParameterProvider owner = parameter.getOwner();
        if (owner instanceof MethodReference) {
            return context.getCurrentMethod() != null &&
                   context.getCurrentMethod().equals(((MethodReference) owner).resolve());
        }
        if (owner instanceof TypeReference) {
            if (context.getCurrentMethod() == null ||
                context.getCurrentMethod().isStatic() ||
                declaresGenericParameterNamed(context.getCurrentMethod(), parameter.getName())) {

                return false;
            }
            final TypeReference ownerType = (TypeReference) owner;
            TypeReference current = context.getCurrentType();
            while (current != null) {
                if (MetadataResolver.areEquivalent(current, ownerType)) {
                    return true;
                }
                final TypeDefinition resolved = current.resolve();
                if (resolved == null || resolved.isStatic() || declaresGenericParameterNamed(resolved, parameter.getName())) {
                    return false;
                }
                current = resolved.getDeclaringType();
            }
            return false;
        }
        return false;
    }

    private static boolean declaresGenericParameterNamed(
        final IGenericParameterProvider provider,
        final String name) {

        if (provider == null || name == null) {
            return false;
        }
        for (final GenericParameter gp : provider.getGenericParameters()) {
            if (name.equals(gp.getName())) {
                return true;
            }
        }
        return false;
    }

    private static InstanceInitializer nullCheck(final Expression receiver) {
        final InstanceInitializer initializer = new InstanceInitializer();
        final BlockStatement body = new BlockStatement();

        body.getStatements().add(new ExpressionStatement(receiver.invoke(GET_CLASS)));
        initializer.setBody(body);

        return initializer;
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Building Blocks">

    private MethodDeclaration declareMethod(final Function function) {
        final MethodDeclaration method = new MethodDeclaration();

        method.setName(function.name);
        method.setReturnType(makeType(function.returnType));
        declareModifier(method, Flags.Flag.PUBLIC);

        for (final TypeReference thrown : function.thrownTypes) {
            method.addChild(makeType(thrown), Roles.THROWN_TYPE);
        }

        return method;
    }

    private ParameterDeclaration declareParameter(
        final String name,
        final Function function,
        final int index,
        final boolean isFinal) {

        final ParameterDeclaration parameter = new ParameterDeclaration(name, makeType(function.parameterTypes.get(index)));

        // The definition tells the output that the parameter is written with an ellipsis.
        if (function.variableParameter != null && function.variableParameter.getPosition() == index) {
            parameter.putUserData(Keys.PARAMETER_DEFINITION, function.variableParameter);
        }

        if (isFinal) {
            declareModifier(parameter, Flags.Flag.FINAL);
        }

        return parameter;
    }

    private Expression cast(final TypeReference wanted, final TypeReference actual, final Expression value) {
        if (wanted.isPrimitive() && !actual.isPrimitive()) {
            return new CastExpression(makeType(MetadataHelper.getBoxedTypeOrSelf(wanted)), value);
        }

        return new CastExpression(makeType(wanted), value);
    }

    private static void declareModifier(final AstNode node, final Flags.Flag modifier) {
        node.addChild(new JavaModifierToken(modifier), EntityDeclaration.MODIFIER_ROLE);
    }

    private static Statement complete(final Expression value, final Function function) {
        if (function.returnType.getSimpleType() == JvmType.Void) {
            return new ExpressionStatement(value);
        }

        return new ReturnStatement(Expression.MYSTERY_OFFSET, value);
    }

    private static boolean isSameErasure(final TypeReference first, final TypeReference second) {
        return MetadataHelper.isSameType(MetadataHelper.erase(first), MetadataHelper.erase(second));
    }

    private AnonymousObjectCreationExpression replace(
        final Expression node,
        final Function function,
        final EntityDeclaration... members) {

        final TypeDeclaration declaration = new TypeDeclaration();

        declaration.setClassType(ClassType.CLASS);

        for (final EntityDeclaration member : members) {
            declaration.addChild(member, Roles.TYPE_MEMBER);
        }

        if (members.length == 1 && isWholeFactory(node) && !function.name.equals(EQUALS) &&
            !function.name.equals(HASH_CODE)) {

            declareEquality(declaration);
        }

        final AstType type = makeType(function.type);
        final AnonymousObjectCreationExpression creation = new AnonymousObjectCreationExpression(
            node.getOffset(),
            declaration,
            type
        );

        node.replaceWith(creation);
        leaveMistypedCreationRaw(creation, function);

        if (leavesCallUnchecked(creation, function)) {
            castUncheckedOutcome(creation);
        }
        else if (isBesideCapturedType(creation, function)) {
            final AstType raw = makeType(MetadataHelper.erase(function.type));

            creation.replaceWith(input -> new CastExpression(raw, (Expression) input));
        }

        return creation;
    }

    /** Tells whether a static method without parameters only returns the expression. */
    private static boolean isWholeFactory(final Expression node) {
        AstNode result = node;

        while (result.getParent() instanceof CastExpression) {
            result = result.getParent();
        }

        final AstNode statement = result.getParent();

        if (!(statement instanceof ReturnStatement) || !(statement.getParent() instanceof BlockStatement) ||
            !(statement.getParent().getParent() instanceof MethodDeclaration)) {

            return false;
        }

        final MethodDeclaration method = (MethodDeclaration) statement.getParent().getParent();

        return ((BlockStatement) statement.getParent()).getStatements().size() == 1 &&
               method.getParameters().isEmpty() &&
               any(method.getModifiers(), m -> m.getModifier() == Flags.Flag.STATIC);
    }

    /**
     * A lambda which captures nothing gives the same instance each time, so that two calls of a factory returning one
     * give equal results.  Instances of the anonymous class which replaces it are equal to each other likewise.
     */
    private void declareEquality(final TypeDeclaration declaration) {
        final IdentifierExpression other = new IdentifierExpression(Expression.MYSTERY_OFFSET, "other");

        declaration.addChild(
            equalityMethod(
                EQUALS,
                BuiltinTypes.Boolean,
                new BinaryOperatorExpression(
                    new BinaryOperatorExpression(other, BinaryOperatorType.INEQUALITY, new NullReferenceExpression(Expression.MYSTERY_OFFSET)),
                    BinaryOperatorType.LOGICAL_AND,
                    new BinaryOperatorExpression(
                        other.clone().invoke(GET_CLASS),
                        BinaryOperatorType.EQUALITY,
                        ownClass()
                    )
                ),
                new ParameterDeclaration("other", makeType(BuiltinTypes.Object))
            ),
            Roles.TYPE_MEMBER
        );

        declaration.addChild(equalityMethod(HASH_CODE, BuiltinTypes.Integer, ownClass().invoke(HASH_CODE)), Roles.TYPE_MEMBER);
    }

    private static Expression ownClass() {
        return new ThisReferenceExpression(Expression.MYSTERY_OFFSET).invoke(GET_CLASS);
    }

    private MethodDeclaration equalityMethod(
        final String name,
        final TypeReference returnType,
        final Expression result,
        final ParameterDeclaration... parameters) {

        final MethodDeclaration method = new MethodDeclaration();
        final BlockStatement body = new BlockStatement();

        method.setName(name);
        method.setReturnType(makeType(returnType));
        declareModifier(method, Flags.Flag.PUBLIC);

        for (final ParameterDeclaration parameter : parameters) {
            method.getParameters().add(parameter);
        }

        body.getStatements().add(new ReturnStatement(Expression.MYSTERY_OFFSET, result));
        method.setBody(body);

        return method;
    }

    /**
     * A creation typed with an object where a functional object passed to it says otherwise cannot take it, so it is
     * left raw.
     */
    private static void leaveMistypedCreationRaw(final Expression creation, final Function function) {
        if (!(creation.getParent() instanceof ObjectCreationExpression) || !(function.type instanceof IGenericInstance)) {
            return;
        }

        final ObjectCreationExpression receiver = (ObjectCreationExpression) creation.getParent();
        final AstType type = receiver.getType();
        final TypeReference declared = declaredParameterType(creation);
        final MethodDefinition constructor = calledMethod(creation);

        if (!(type instanceof SimpleType) || !(declared instanceof IGenericInstance) || constructor == null) {
            return;
        }

        final AstNodeCollection<AstType> written = ((SimpleType) type).getTypeArguments();
        final List<GenericParameter> variables = constructor.getDeclaringType().getGenericParameters();
        final List<TypeReference> wanted = ((IGenericInstance) declared).getTypeArguments();
        final List<TypeReference> given = ((IGenericInstance) function.type).getTypeArguments();

        if (written.size() != variables.size()) {
            return;
        }

        for (int i = 0; i < wanted.size() && i < given.size(); i++) {
            int index = 0;

            for (final AstType argument : written) {
                if (isSameVariable(wanted.get(i), variables.get(index++)) && argument instanceof SimpleType &&
                    "Object".equals(((SimpleType) argument).getIdentifier()) &&
                    !BuiltinTypes.Object.isEquivalentTo(given.get(i))) {

                    written.clear();
                    return;
                }
            }
        }
    }

    /**
     * An {@code Iterable<? extends Collection<E>>} beside a function of {@code Collection<E>} holds some other subtype
     * of it, so both only fit a generic method if the function is raw.
     */
    private boolean isBesideCapturedType(final Expression creation, final Function function) {
        if (!(function.type instanceof IGenericInstance) || !isInferredFromArgument(creation) ||
            !(creation.getParent() instanceof InvocationExpression)) {

            return false;
        }

        final List<TypeReference> arguments = ((IGenericInstance) function.type).getTypeArguments();
        final JavaResolver resolver = new JavaResolver(context);

        final InvocationExpression call = (InvocationExpression) creation.getParent();

        for (final Expression argument : call.getArguments()) {
            final ResolveResult result = argument == creation || !sharesVariable(creation, argument) ? null : resolver.apply(argument);

            if (result != null && holdsSubtypeOfAny(result.getType(), arguments)) {
                return true;
            }
        }

        return false;
    }

    /** Tells whether the parameters taking two arguments have a type variable in common, which ties their types. */
    private static boolean sharesVariable(final Expression first, final Expression second) {
        final TypeReference one = declaredParameterType(first);
        final TypeReference other = declaredParameterType(second);

        if (one == null || other == null) {
            return false;
        }

        final MethodDefinition method = calledMethod(first);

        return any(method.getGenericParameters(),
                   v -> mentionsVariable(one, v.getName()) && mentionsVariable(other, v.getName()));
    }

    private static boolean holdsSubtypeOfAny(final TypeReference holder, final List<TypeReference> types) {
        return holder instanceof IGenericInstance &&
               any(((IGenericInstance) holder).getTypeArguments(),
                   given -> given.isWildcardType() && given.hasExtendsBound() &&
                            given.getExtendsBound() instanceof IGenericInstance &&
                            any(types, t -> MetadataHelper.isSameType(t, given.getExtendsBound())));
    }

    /**
     * A raw interface does, and so does a supplier of a raw class where a variable bounded by a parameterized type takes
     * it: a raw LinkedList is only a Collection of the elements by an unchecked conversion.
     */
    private static boolean leavesCallUnchecked(final Expression creation, final Function function) {
        if (function.type.isGenericDefinition()) {
            return true;
        }

        final TypeReference declared = declaredParameterType(creation);

        if (!function.parameterTypes.isEmpty() || !MetadataHelper.isRawType(function.returnType) ||
            !(declared instanceof IGenericInstance)) {

            return false;
        }

        final TypeReference result = boundOf(((IGenericInstance) declared).getTypeArguments().get(0));

        return result instanceof GenericParameter && ((GenericParameter) result).hasExtendsBound() &&
               ((GenericParameter) result).getExtendsBound() instanceof IGenericInstance;
    }

    /**
     * A generic call which takes a raw argument is unchecked, so that javac erases its type, and the type of each call
     * made on its result: a chain which collects a list then only gives an Object.  A cast restores what is declared
     * to receive the outcome.
     */
    private void castUncheckedOutcome(final Expression argument) {
        Expression outcome = argument;

        while (true) {
            final AstNode parent = outcome.getParent();

            if (parent instanceof InvocationExpression && outcome.getRole() == Roles.ARGUMENT) {
                outcome = (Expression) parent;
            }
            else if (parent instanceof MemberReferenceExpression && parent.getParent() instanceof InvocationExpression) {
                outcome = (Expression) parent.getParent();
            }
            else {
                break;
            }
        }

        if (outcome == argument) {
            return;
        }

        final TypeReference declared = declaredReceiver(outcome);

        if (declared != null && !declared.isPrimitive() && isTypeInScope(declared) &&
            !MetadataHelper.isSameType(declared, BuiltinTypes.Object)) {

            final AstType type = makeType(declared);

            outcome.replaceWith(input -> new CastExpression(type, (Expression) input));
        }
    }

    /** Returns the type of the variable, field or method result which directly receives a value, if there is one. */
    private TypeReference declaredReceiver(final Expression value) {
        if (value.getParent() instanceof ReturnStatement) {
            for (AstNode node = value.getParent().getParent(); node != null; node = node.getParent()) {
                if (node instanceof MethodDeclaration) {
                    return ((MethodDeclaration) node).getReturnType().toTypeReference();
                }
            }

            return null;
        }

        return value.getParent() instanceof CastExpression ? null : expectedTypeFromContext(value);
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Scopes">

    private static AstNode outermostMember(final AstNode node) {
        AstNode result = node;

        for (AstNode n = node; n != null && !n.isNull(); n = n.getParent()) {
            if (n instanceof EntityDeclaration && !(n instanceof TypeDeclaration)) {
                result = n;
            }
        }

        return result;
    }

    private static Set<String> namesAround(final AstNode node) {
        final Set<String> names = new HashSet<>();

        for (final AstNode n : outermostMember(node).getDescendantsAndSelf()) {
            if (n instanceof IdentifierExpression) {
                names.add(((IdentifierExpression) n).getIdentifier());
            }
            else if (n instanceof ParameterDeclaration) {
                names.add(((ParameterDeclaration) n).getName());
            }
            else if (n instanceof VariableInitializer) {
                names.add(((VariableInitializer) n).getName());
            }
        }

        return names;
    }

    private static String unusedName(final String wanted, final Set<String> usedNames) {
        String name = wanted;

        for (int i = 1; !usedNames.add(name); i++) {
            name = wanted + "_" + i;
        }

        return name;
    }

    /**
     * Anonymous classes of the old language versions may only capture variables declared final.
     * The captured variables are effectively final already.
     */
    private static void makeCapturedVariablesFinal(final Expression node) {
        final Set<String> own = new HashSet<>();
        final Set<String> used = new HashSet<>();

        for (final AstNode n : node.getDescendantsAndSelf()) {
            if (n instanceof IdentifierExpression) {
                used.add(((IdentifierExpression) n).getIdentifier());
            }
            else if (n instanceof ParameterDeclaration) {
                own.add(((ParameterDeclaration) n).getName());
            }
            else if (n instanceof VariableInitializer) {
                own.add(((VariableInitializer) n).getName());
            }
        }

        used.removeAll(own);

        for (final String name : used) {
            makeDeclarationFinal(node, name);
        }
    }

    private static void makeDeclarationFinal(final AstNode use, final String name) {
        for (AstNode child = use, n = use.getParent(); n != null && !n.isNull(); child = n, n = n.getParent()) {
            if (finalizeDeclaration(n, child, name)) {
                return;
            }
        }
    }

    /**
     * Makes the variable of the given name final if the node, reached from one of its children,
     * declares it.
     *
     * @return whether the node declares the variable
     */
    private static boolean finalizeDeclaration(final AstNode node, final AstNode child, final String name) {
        if (node instanceof BlockStatement || node instanceof ForStatement || node instanceof SwitchSection) {
            return finalizeLocal(child, name);
        }

        if (node instanceof ForEachStatement) {
            return finalizeLoopVariable((ForEachStatement) node, name);
        }

        if (node instanceof CatchClause) {
            return finalizeCaughtVariable((CatchClause) node, name);
        }

        if (node instanceof EntityDeclaration || node instanceof LambdaExpression) {
            return finalizeParameter(node, name);
        }

        return false;
    }

    private static boolean finalizeLocal(final AstNode last, final String name) {
        for (AstNode s = last; s != null; s = s.getPreviousSibling()) {
            if (s instanceof VariableDeclarationStatement && declares((VariableDeclarationStatement) s, name)) {
                final VariableDeclarationStatement declaration = (VariableDeclarationStatement) s;

                if (!declaration.getModifiers().contains(Flags.Flag.FINAL)) {
                    declaration.addModifier(Flags.Flag.FINAL);
                }

                return true;
            }
        }

        return false;
    }

    private static boolean finalizeLoopVariable(final ForEachStatement loop, final String name) {
        if (!name.equals(loop.getVariableName())) {
            return false;
        }

        if (!loop.getVariableModifiers().contains(Flags.Flag.FINAL)) {
            loop.addVariableModifier(Flags.Flag.FINAL);
        }

        return true;
    }

    private static boolean finalizeCaughtVariable(final CatchClause clause, final String name) {
        if (!name.equals(clause.getVariableName())) {
            return false;
        }

        for (final JavaModifierToken modifier : clause.getVariableModifiers()) {
            if (modifier.getModifier() == Flags.Flag.FINAL) {
                return true;
            }
        }

        clause.addVariableModifier(Flags.Flag.FINAL);

        return true;
    }

    private static boolean finalizeParameter(final AstNode owner, final String name) {
        for (final ParameterDeclaration parameter : owner.getChildrenByRole(Roles.PARAMETER)) {
            if (name.equals(parameter.getName())) {
                if (owner instanceof EntityDeclaration && !parameter.hasModifier(Flags.Flag.FINAL)) {
                    declareModifier(parameter, Flags.Flag.FINAL);
                }

                return true;
            }
        }

        return false;
    }

    private static boolean declares(final VariableDeclarationStatement statement, final String name) {
        for (final VariableInitializer variable : statement.getVariables()) {
            if (name.equals(variable.getName())) {
                return true;
            }
        }

        return false;
    }

    /**
     * The type whose instance {@code this} refers to, before code moves into an anonymous class.
     */
    private static final class Enclosing {
        private final TypeDeclaration _type;
        private final boolean _isAnonymous;

        private Enclosing(final TypeDeclaration type) {
            _type = type;
            _isAnonymous = type == null ||
                           type.getParent() instanceof AnonymousObjectCreationExpression ||
                           StringUtilities.isNullOrEmpty(type.getName());
        }

        static Enclosing of(final AstNode node) {
            for (AstNode n = node.getParent(); n != null && !n.isNull(); n = n.getParent()) {
                if (n instanceof TypeDeclaration) {
                    return new Enclosing((TypeDeclaration) n);
                }
            }

            return new Enclosing(null);
        }

        /**
         * Tells whether the references to the current instance can still be written from within an
         * anonymous class.  An anonymous class has no name to qualify them with, so only the members
         * which the new class does not hide can be reached.
         */
        boolean canMove(final AstNode code, final String methodName) {
            if (!_isAnonymous) {
                return true;
            }

            for (final AstNode n : instanceReferences(code)) {
                if (!(n instanceof ThisReferenceExpression) || !(n.getParent() instanceof MemberReferenceExpression)) {
                    return false;
                }

                final String member = ((MemberReferenceExpression) n.getParent()).getMemberName();

                if (methodName.equals(member) || isObjectMethod(member) || namesAround(code).contains(member)) {
                    return false;
                }
            }

            return true;
        }

        void qualify(final AstNode code) {
            for (final AstNode n : instanceReferences(code)) {
                if (_isAnonymous) {
                    final MemberReferenceExpression member = (MemberReferenceExpression) n.getParent();
                    final IdentifierExpression identifier = new IdentifierExpression(member.getOffset(), member.getMemberName());

                    identifier.copyUserDataFrom(member);
                    member.replaceWith(identifier);
                }
                else {
                    final AstType type = new SimpleType(_type.getName());
                    final TypeDefinition definition = _type.getUserData(Keys.TYPE_DEFINITION);

                    if (definition != null) {
                        type.putUserData(Keys.TYPE_REFERENCE, definition);
                    }

                    final TypeReferenceExpression qualifier = new TypeReferenceExpression(Expression.MYSTERY_OFFSET, type);

                    if (n instanceof ThisReferenceExpression) {
                        ((ThisReferenceExpression) n).setTarget(qualifier);
                    }
                    else {
                        ((SuperReferenceExpression) n).setTarget(qualifier);
                    }
                }
            }
        }

        private static List<AstNode> instanceReferences(final AstNode code) {
            final List<AstNode> result = new ArrayList<>();

            collectInstanceReferences(code, result);

            return result;
        }

        private static void collectInstanceReferences(final AstNode node, final List<AstNode> result) {
            if (node instanceof TypeDeclaration) {
                return;
            }

            if (node instanceof ThisReferenceExpression && ((ThisReferenceExpression) node).getTarget().isNull() ||
                node instanceof SuperReferenceExpression && ((SuperReferenceExpression) node).getTarget().isNull()) {

                result.add(node);
                return;
            }

            for (AstNode child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
                collectInstanceReferences(child, result);
            }
        }

        static boolean isObjectMethod(final String name) {
            return EQUALS.equals(name) || HASH_CODE.equals(name) || "toString".equals(name) ||
                   GET_CLASS.equals(name) || "clone".equals(name) || "finalize".equals(name) ||
                   "notify".equals(name) || "notifyAll".equals(name) || "wait".equals(name);
        }
    }

    // </editor-fold>
}
