package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.*;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.semantics.ResolveResult;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.strobel.core.CollectionUtilities.any;
import static com.strobel.core.CollectionUtilities.toList;

/**
 * Lets a call of a static generic method have the type which the code around it needs.
 * <p>
 * Before Java 8, javac types such a call from its arguments alone where it is itself an argument or a branch of a
 * conditional, so {@code take(Collections.emptyList())} gives a {@code List<Object>}: the type arguments have to be
 * written.  From Java 8 on, javac types it from where it stands, and a cast of the result only gets in the way, as
 * it makes javac type the call on its own first.
 */
public class InferGenericCallTypesTransform extends ContextTrackingVisitor<Void> {
    private static final int JAVA_8 = 52;

    private final JavaResolver _resolver;

    public InferGenericCallTypesTransform(final DecompilerContext context) {
        super(context);
        _resolver = new JavaResolver(context);
    }

    @Override
    public Void visitInvocationExpression(final InvocationExpression node, final Void data) {
        super.visitInvocationExpression(node, data);

        final MethodDefinition method = staticGenericMethod(node);
        final TypeDefinition currentType = context.getCurrentType();

        if (method == null || currentType == null) {
            return null;
        }

        removeErasedArgumentCasts(method, node);

        final CastExpression cast = node.getParent() instanceof CastExpression ? (CastExpression) node.getParent() : null;
        final Expression value = cast != null ? cast : node;

        if (currentType.getCompilerMajorVersion() >= JAVA_8) {
            removeCastOfUnconstrainedCall(method, node, cast);
        }
        else {
            writeTypeArguments(method, node, cast, value);
        }

        return null;
    }

    /**
     * The synthetic method of a lambda names only erased types, and so do the casts made for the arguments of the calls
     * in its body.  What the lambda reads has its type arguments again, and a cast would take them away.
     */
    private void removeErasedArgumentCasts(final MethodDefinition method, final InvocationExpression node) {
        final LambdaExpression lambda = enclosingLambda(node);

        if (lambda == null) {
            return;
        }

        final List<ParameterDefinition> parameters = method.getParameters();
        final List<Expression> arguments = toList(node.getArguments());

        // A lambda passed to a call may have nothing to type its parameters by, and then only the casts give the
        // variables of this call a type which those parameters fit.
        if (argumentIndex(lambda) >= 0 && any(arguments, a -> isParameterOf(lambda, a))) {
            return;
        }

        for (int i = 0; i < arguments.size() && i < parameters.size(); i++) {
            final Expression argument = arguments.get(i);

            if (!(argument instanceof CastExpression)) {
                continue;
            }

            Expression value = argument;

            while (value instanceof CastExpression) {
                value = ((CastExpression) value).getExpression();
            }

            if (!(value instanceof IdentifierExpression || value instanceof ThisReferenceExpression)) {
                continue;
            }

            final TypeReference declared = parameters.get(i).getParameterType();
            final TypeDefinition declaredClass = declared.resolve();
            final ResolveResult result = _resolver.apply(value);
            final TypeReference actual = result != null ? result.getType() : null;

            if (!(declared instanceof IGenericInstance) || declaredClass == null || actual == null) {
                continue;
            }

            final TypeReference seen = actual.getInternalName().equals(declaredClass.getInternalName())
                                       ? actual
                                       : MetadataHelper.asSuper(declaredClass, actual);

            if (seen instanceof IGenericInstance &&
                isErasureOf(((CastExpression) argument).getType(), (IGenericInstance) seen, method)) {

                value.remove();
                argument.replaceWith(value);
            }
        }
    }

    private static LambdaExpression enclosingLambda(final AstNode node) {
        for (AstNode parent = node.getParent(); parent != null; parent = parent.getParent()) {
            if (parent instanceof LambdaExpression) {
                return (LambdaExpression) parent;
            }
        }

        return null;
    }

    private static boolean isParameterOf(final LambdaExpression lambda, final Expression value) {
        return value instanceof IdentifierExpression &&
               any(lambda.getParameters(),
                   p -> p.getName().equals(((IdentifierExpression) value).getIdentifier()));
    }

    /**
     * Tells whether the cast only writes what is left of the type arguments of the value once its variables are erased.
     * The type arguments are read as written: the type of the cast itself may only name the class.
     */
    private static boolean isErasureOf(final AstType castType, final IGenericInstance actual, final MethodDefinition method) {
        if (!(castType instanceof SimpleType)) {
            return false;
        }

        final List<AstType> written = toList(((SimpleType) castType).getTypeArguments());
        final List<TypeReference> given = actual.getTypeArguments();

        if (written.size() != given.size()) {
            return false;
        }

        boolean erased = false;

        for (int i = 0; i < written.size(); i++) {
            final TypeReference w = written.get(i).toTypeReference();

            if (w == null) {
                return false;
            }

            if (w.getSimpleName().equals(given.get(i).getSimpleName())) {
                continue;
            }

            if (!BuiltinTypes.Object.isEquivalentTo(w) && !isBoundOfVariable(method, w)) {
                return false;
            }

            erased = true;
        }

        return erased;
    }

    private static boolean isBoundOfVariable(final MethodDefinition method, final TypeReference type) {
        for (final GenericParameter variable : method.getGenericParameters()) {
            if (variable.hasExtendsBound() &&
                variable.getExtendsBound().getSimpleName().equals(type.getSimpleName())) {

                return true;
            }
        }

        return false;
    }

    private static MethodDefinition staticGenericMethod(final InvocationExpression node) {
        final Object member = node.getUserData(Keys.MEMBER_REFERENCE);

        if (!(member instanceof MethodReference)) {
            return null;
        }

        final MethodDefinition method = ((MethodReference) member).resolve();

        return method != null && method.isStatic() && method.isGenericMethod() ? method : null;
    }

    private static void removeCastOfUnconstrainedCall(
        final MethodDefinition method,
        final InvocationExpression node,
        final CastExpression cast) {

        // Only a call without arguments is certain to take its type from where it stands.
        if (cast == null || !method.getParameters().isEmpty() || !isAssigned(cast)) {
            return;
        }

        final TypeReference target = cast.getType().toTypeReference();
        final TypeReference returned = method.getReturnType();

        if (target instanceof IGenericInstance && returned instanceof IGenericInstance &&
            MetadataHelper.isAssignableFrom(MetadataHelper.erase(target), MetadataHelper.erase(returned))) {

            node.remove();
            cast.replaceWith(node);
        }
    }

    private static boolean isAssigned(final Expression value) {
        final AstNode parent = value.getParent();

        return parent instanceof ReturnStatement ||
               parent instanceof VariableInitializer ||
               parent instanceof AssignmentExpression && value.getRole() == AssignmentExpression.RIGHT_ROLE;
    }

    private void writeTypeArguments(
        final MethodDefinition method,
        final InvocationExpression node,
        final CastExpression cast,
        final Expression value) {

        final Expression target = node.getTarget();
        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

        if (astBuilder == null ||
            !(target instanceof MemberReferenceExpression) ||
            !((MemberReferenceExpression) target).getTypeArguments().isEmpty() ||
            ((MemberReferenceExpression) target).getTarget().isNull()) {

            return;
        }

        boolean onItsArguments = false;
        Expression position = value;

        while (position.getParent() instanceof ConditionalExpression &&
               position.getRole() != ConditionalExpression.CONDITION_ROLE) {

            position = (Expression) position.getParent();
            onItsArguments = true;
        }

        final boolean isArgument = argumentIndex(position) >= 0;
        final TypeReference expected = cast != null ? cast.getType().toTypeReference() : expectedType(position);
        final Map<String, TypeReference> needed = expected != null ? bindings(method, expected) : null;

        if (needed == null) {
            return;
        }

        onItsArguments |= isArgument || cast != null;

        final List<Expression> arguments = toList(node.getArguments());
        final List<TypeReference> typeArguments = new ArrayList<>();
        boolean required = false;

        for (final GenericParameter variable : method.getGenericParameters()) {
            final TypeReference type = needed.get(variable.getSimpleName());

            if (type == null) {
                return;
            }

            final List<TypeReference> given = typesGiven(method, variable, arguments);

            if (given == null) {
                return;
            }

            boolean same = !given.isEmpty();

            for (final TypeReference g : given) {
                if (!MetadataHelper.isAssignableFrom(type, g)) {
                    return;
                }

                same &= !hasWildcards(g) && MetadataHelper.isSameType(type, g, true);
            }

            if (!same) {
                // Where the call is assigned, javac does look there for a variable which no argument mentions.
                required |= !given.isEmpty() || onItsArguments && !BuiltinTypes.Object.isEquivalentTo(type);
            }

            typeArguments.add(type);
        }

        if (!required) {
            return;
        }

        for (final TypeReference type : typeArguments) {
            ((MemberReferenceExpression) target).getTypeArguments().add(astBuilder.convertType(type));
        }

        if (cast != null) {
            node.remove();
            cast.replaceWith(node);
        }
    }

    /** Returns what the type variables have to be for the result to have the expected type, where it says. */
    private static Map<String, TypeReference> bindings(final MethodDefinition method, final TypeReference expected) {
        final TypeDefinition expectedDefinition = expected.resolve();

        if (!(expected instanceof IGenericInstance) || expectedDefinition == null) {
            return null;
        }

        final TypeReference returned = MetadataHelper.asSuper(expectedDefinition, method.getReturnType());

        if (!(returned instanceof IGenericInstance)) {
            return null;
        }

        final List<TypeReference> wanted = ((IGenericInstance) expected).getTypeArguments();
        final List<TypeReference> offered = ((IGenericInstance) returned).getTypeArguments();

        if (wanted.size() != offered.size()) {
            return null;
        }

        final Map<String, TypeReference> result = new HashMap<>();

        for (int i = 0; i < wanted.size(); i++) {
            final TypeReference w = wanted.get(i);

            if (offered.get(i).isGenericParameter() && !w.isWildcardType()) {
                result.put(offered.get(i).getSimpleName(), w);
            }
        }

        return result;
    }

    /** Returns the types which the arguments give a type variable, or nothing where one cannot be told. */
    private List<TypeReference> typesGiven(
        final MethodDefinition method,
        final GenericParameter variable,
        final List<Expression> arguments) {

        final List<ParameterDefinition> parameters = method.getParameters();
        final List<TypeReference> result = new ArrayList<>();

        if (parameters.isEmpty()) {
            return result;
        }

        for (int i = 0; i < arguments.size(); i++) {
            final int p = Math.min(i, parameters.size() - 1);
            TypeReference declared = parameters.get(p).getParameterType();
            final ResolveResult argument = _resolver.apply(arguments.get(i));
            TypeReference actual = argument != null ? argument.getType() : null;

            if (method.isVarArgs() && p == parameters.size() - 1 && actual != null && !actual.isArray() && declared.isArray()) {
                declared = declared.getElementType();
            }

            while (declared.isArray() && actual != null && actual.isArray()) {
                declared = declared.getElementType();
                actual = actual.getElementType();
            }

            if (!mentions(declared, variable)) {
                continue;
            }

            if (actual == null) {
                return null;
            }

            if (actual == BuiltinTypes.Null) {
                continue;
            }

            if (declared.isGenericParameter()) {
                result.add(actual.isPrimitive() ? MetadataHelper.getBoxedTypeOrSelf(actual) : actual);
                continue;
            }

            final TypeDefinition declaredDefinition = declared.resolve();
            final TypeReference asDeclared = declaredDefinition != null ? MetadataHelper.asSuper(declaredDefinition, actual) : null;

            if (!(declared instanceof IGenericInstance) || !(asDeclared instanceof IGenericInstance)) {
                return null;
            }

            final List<TypeReference> expected = ((IGenericInstance) declared).getTypeArguments();
            final List<TypeReference> given = ((IGenericInstance) asDeclared).getTypeArguments();

            for (int j = 0; j < expected.size() && j < given.size(); j++) {
                if (mentions(expected.get(j), variable)) {
                    result.add(given.get(j));
                }
            }
        }

        return result;
    }

    private static boolean mentions(final TypeReference type, final GenericParameter variable) {
        if (type.isWildcardType()) {
            return type.hasExtendsBound() && mentions(type.getExtendsBound(), variable) ||
                   type.hasSuperBound() && mentions(type.getSuperBound(), variable);
        }

        if (type.isArray()) {
            return mentions(type.getElementType(), variable);
        }

        if (type.isGenericParameter()) {
            return type.getSimpleName().equals(variable.getSimpleName());
        }

        if (type instanceof IGenericInstance) {
            for (final TypeReference argument : ((IGenericInstance) type).getTypeArguments()) {
                if (mentions(argument, variable)) {
                    return true;
                }
            }
        }

        return false;
    }

    private static boolean hasWildcards(final TypeReference type) {
        if (type.isWildcardType()) {
            return true;
        }

        if (type instanceof IGenericInstance) {
            for (final TypeReference argument : ((IGenericInstance) type).getTypeArguments()) {
                if (argument.isWildcardType()) {
                    return true;
                }
            }
        }

        return false;
    }

    private static int argumentIndex(final Expression value) {
        final AstNode parent = value.getParent();
        final Iterable<Expression> arguments;

        if (parent instanceof InvocationExpression) {
            arguments = ((InvocationExpression) parent).getArguments();
        }
        else if (parent instanceof ObjectCreationExpression) {
            arguments = ((ObjectCreationExpression) parent).getArguments();
        }
        else {
            return -1;
        }

        int index = 0;

        for (final Expression argument : arguments) {
            if (argument == value) {
                return index;
            }
            index++;
        }

        return -1;
    }

    /** Returns the type of the place where a value stands, if it can be told. */
    private TypeReference expectedType(final Expression value) {
        final AstNode parent = value.getParent();

        if (parent instanceof ReturnStatement) {
            for (AstNode node = parent.getParent(); node != null; node = node.getParent()) {
                if (node instanceof LambdaExpression) {
                    return null;
                }

                if (node instanceof MethodDeclaration) {
                    final MethodDefinition method = node.getUserData(Keys.METHOD_DEFINITION);
                    return method != null ? method.getReturnType() : null;
                }
            }
            return null;
        }

        if (parent instanceof VariableInitializer && parent.getParent() instanceof VariableDeclarationStatement) {
            return ((VariableDeclarationStatement) parent.getParent()).getType().toTypeReference();
        }

        if (parent instanceof AssignmentExpression && value.getRole() == AssignmentExpression.RIGHT_ROLE) {
            final Object field = ((AssignmentExpression) parent).getLeft().getUserData(Keys.MEMBER_REFERENCE);
            final FieldDefinition definition = field instanceof FieldReference ? ((FieldReference) field).resolve() : null;

            // The reference to a field only names the raw type.
            if (definition != null) {
                return definition.getFieldType();
            }

            final ResolveResult left = _resolver.apply(((AssignmentExpression) parent).getLeft());
            return left != null ? left.getType() : null;
        }

        return parameterType(value);
    }

    private TypeReference parameterType(final Expression value) {
        final int index = argumentIndex(value);

        if (index < 0) {
            return null;
        }

        final AstNode parent = value.getParent();
        final Object member = parent.getUserData(Keys.MEMBER_REFERENCE);

        if (!(member instanceof MethodReference)) {
            return null;
        }

        MethodReference method = ((MethodReference) member).resolve();

        if (method == null) {
            return null;
        }

        TypeReference receiver = null;

        if (parent instanceof ObjectCreationExpression) {
            receiver = ((ObjectCreationExpression) parent).getType().toTypeReference();
        }
        else {
            final Expression target = ((InvocationExpression) parent).getTarget();

            if (target instanceof MemberReferenceExpression) {
                final ResolveResult result = _resolver.apply(((MemberReferenceExpression) target).getTarget());
                receiver = result != null ? result.getType() : null;
            }
        }

        if (receiver instanceof IGenericInstance) {
            final MethodReference seen = MetadataHelper.asMemberOf(method, receiver);

            if (seen != null) {
                method = seen;
            }
        }

        final List<ParameterDefinition> parameters = method.getParameters();

        return index < parameters.size() ? parameters.get(index).getParameterType() : null;
    }
}
