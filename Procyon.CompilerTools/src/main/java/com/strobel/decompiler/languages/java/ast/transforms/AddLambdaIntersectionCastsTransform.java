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
import java.util.List;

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
        final AstType functionalType = astBuilder.convertType(functionalType(node, callSite));

        final AstType[] additionalTypes = new AstType[interfaces.size()];

        for (int i = 0; i < additionalTypes.length; i++) {
            additionalTypes[i] = astBuilder.convertType(additionalType(interfaces.get(i), callSite));
        }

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
     * A generic marker which extends a generic functional interface cannot stay raw, as it would
     * contradict the type arguments of that interface.  Any other marker is best left raw.
     */
    private static TypeReference additionalType(final TypeReference type, final DynamicCallSite callSite) {
        final TypeDefinition definition = type.resolve();
        final TypeReference requested = callSite.getMethodType().getReturnType();
        final TypeDefinition functionalDefinition = requested.resolve();
        final Object signature = callSite.getBootstrapArguments().get(2);

        if (definition == null ||
            !definition.isGenericDefinition() ||
            functionalDefinition == null ||
            !functionalDefinition.isGenericDefinition() ||
            !implementsInterface(definition, requested)) {

            return MetadataHelper.erase(type);
        }

        final MethodReference method = functionMethod(definition, callSite.getMethodName(), signature);

        return method != null ? deriveType(definition, method, (IMethodSignature) signature)
                              : MetadataHelper.erase(type);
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
            TypeReference argument = null;

            for (int i = 0; i < signature.getParameters().size() && argument == null; i++) {
                if (isVariable(method.getParameters().get(i).getParameterType(), variable)) {
                    argument = signature.getParameters().get(i).getParameterType();
                }
            }

            if (argument == null && isVariable(method.getReturnType(), variable)) {
                argument = signature.getReturnType();
            }

            if (argument == null) {
                argument = variable.hasExtendsBound() ? variable.getExtendsBound() : BuiltinTypes.Object;

                // A bound which has type arguments may refer to the variables themselves.
                if (argument instanceof IGenericInstance || argument.isGenericParameter() || argument.isCompoundType()) {
                    return MetadataHelper.erase(definition);
                }
            }

            typeArguments.add(MetadataHelper.erase(argument));
        }

        return definition.makeGenericType(typeArguments);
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
        final int parameterCount = method.getParameters().size();

        // A constructor of an inner class has leading parameters which are not written.
        position += Math.max(0, parameterCount - arguments.size());

        if (position >= parameterCount) {
            return false;
        }

        final TypeReference searched = searchedType(parent, method);

        for (final MethodReference candidate : MetadataHelper.findMethods(searched, MetadataFilters.matchName(method.getName()))) {
            if (candidate.getParameters().size() != parameterCount) {
                continue;
            }

            final TypeReference parameterType = MetadataHelper.erase(candidate.getParameters().get(position).getParameterType());

            if (!implementsInterface(functionalType, parameterType) &&
                interfaces.stream().anyMatch(type -> implementsInterface(type, parameterType))) {

                return true;
            }
        }

        return false;
    }

    /**
     * Returns the type among whose methods the compiler looks for the invoked one.  It may declare
     * more overloads than the class the method is inherited from.
     */
    private TypeReference searchedType(final AstNode invocation, final MethodReference method) {
        final TypeReference declaringType = method.getDeclaringType();

        if (!(invocation instanceof InvocationExpression)) {
            return declaringType;
        }

        final Expression target = ((InvocationExpression) invocation).getTarget();

        if (target instanceof MemberReferenceExpression) {
            final ResolveResult receiver = new JavaResolver(context).apply(((MemberReferenceExpression) target).getTarget());
            final TypeReference type = receiver != null ? receiver.getType() : null;

            return type != null && implementsInterface(type, declaringType) ? MetadataHelper.erase(type) : declaringType;
        }

        // An unqualified method belongs to the innermost enclosing class which has it.
        for (TypeReference type = context.getCurrentType(); type != null; type = type.getDeclaringType()) {
            if (implementsInterface(type, declaringType)) {
                return type;
            }
        }

        return declaringType;
    }
}
