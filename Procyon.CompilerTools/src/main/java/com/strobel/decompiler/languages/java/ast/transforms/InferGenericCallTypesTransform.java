package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.metadata.*;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.languages.java.ast.WildcardType;
import com.strobel.decompiler.semantics.ResolveResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.strobel.core.CollectionUtilities.all;
import static com.strobel.core.CollectionUtilities.any;
import static com.strobel.core.CollectionUtilities.indexOfByIdentity;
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

        if (context.isSupported(LanguageFeature.LAMBDA_EXPRESSIONS)) {
            removeCastsForErasedLambdaParameters(node);
        }
        writeDelegationTypeArguments(node);

        final MethodDefinition method = staticGenericMethod(node);
        final TypeDefinition currentType = context.getCurrentType();

        if (method == null || currentType == null) {
            return null;
        }

        removeErasedArgumentCasts(method, node);

        if (currentType.getCompilerMajorVersion() < JAVA_8) {
            writeTypeArguments(method, node);
        }

        return null;
    }

    /** The chains passed to {@code this(..)} are typed like values assigned to what the constructor declares. */
    private void writeDelegationTypeArguments(final InvocationExpression node) {
        if (!(node.getTarget() instanceof ThisReferenceExpression)) {
            return;
        }

        final MethodDefinition constructor = invokedMethod(node);

        if (constructor == null || constructor.getParameters().size() != node.getArguments().size()) {
            return;
        }

        int i = 0;

        for (final Expression argument : node.getArguments()) {
            writeChainTypeArguments(argument, constructor.getParameters().get(i++).getParameterType());
        }
    }

    /** A member which an anonymous class adds can only be reached through a variable declared with {@code var}. */
    @Override
    public Void visitVariableDeclaration(final VariableDeclarationStatement node, final Void data) {
        super.visitVariableDeclaration(node, data);

        if (node.getVariables().size() != 1) {
            return null;
        }

        final VariableInitializer variable = node.getVariables().firstOrNullObject();

        if (variable.getInitializer() instanceof AnonymousObjectCreationExpression &&
            usesOwnMembers(node.getParent(), variable.getName(), (AnonymousObjectCreationExpression) variable.getInitializer())) {

            if (context.isSupported(LanguageFeature.LOCAL_TYPE_INFERENCE)) {
                node.setType(new SimpleType("var"));
            }
            else {
                declareAsLocalClass(node, variable);
            }
        }

        return null;
    }

    /** Without {@code var}, only a named class gives a variable which reaches the members that the class adds. */
    private static void declareAsLocalClass(final VariableDeclarationStatement node, final VariableInitializer variable) {
        final AnonymousObjectCreationExpression creation = (AnonymousObjectCreationExpression) variable.getInitializer();
        final AstType base = creation.getType();

        // Only a plain object can be declared this way without knowing what the base class takes.
        if (!(base instanceof SimpleType) || !"Object".equals(((SimpleType) base).getIdentifier()) ||
            !creation.getArguments().isEmpty()) {

            return;
        }

        final String wanted = Character.toUpperCase(variable.getName().charAt(0)) + variable.getName().substring(1) + "Type";
        final String name = RenameShadowedCatchVariablesTransform.usedNames(node).contains(wanted)
                            ? RenameShadowedCatchVariablesTransform.unusedNameLike(node, wanted)
                            : wanted;
        final TypeDeclaration declaration = creation.getTypeDeclaration();

        declaration.remove();
        declaration.setName(name);
        // A class cannot be declared where the variable is, as among the initializers of a loop: it goes before
        // the statement of a block which holds the variable.
        AstNode anchor = node;

        while (!(anchor.getParent() instanceof BlockStatement) && !(anchor.getParent() instanceof SwitchSection)) {
            anchor = anchor.getParent();
        }

        anchor.getParent().insertChildBefore(
            anchor,
            new LocalTypeDeclarationStatement(Expression.MYSTERY_OFFSET, declaration),
            anchor.getRole()
        );
        node.setType(new SimpleType(name));
        creation.replaceWith(new ObjectCreationExpression(Expression.MYSTERY_OFFSET, new SimpleType(name)));
    }

    private static boolean usesOwnMembers(
        final AstNode scope,
        final String name,
        final AnonymousObjectCreationExpression creation) {

        final TypeDefinition type = creation.getTypeDeclaration().getUserData(Keys.TYPE_DEFINITION);

        return type != null &&
               any(
                   scope.getDescendantsAndSelf(),
                   node -> node instanceof MemberReferenceExpression && isMemberOf((MemberReferenceExpression) node, name, type)
               );
    }

    private static boolean isMemberOf(final MemberReferenceExpression access, final String name, final TypeDefinition type) {
        if (!(access.getTarget() instanceof IdentifierExpression) ||
            !name.equals(((IdentifierExpression) access.getTarget()).getIdentifier())) {

            return false;
        }

        Object member = access.getUserData(Keys.MEMBER_REFERENCE);

        if (member == null) {
            member = access.getParent().getUserData(Keys.MEMBER_REFERENCE);
        }

        return member instanceof MemberReference &&
               type.getInternalName().equals(((MemberReference) member).getDeclaringType().getInternalName());
    }

    @Override
    public Void visitAssignmentExpression(final AssignmentExpression node, final Void data) {
        super.visitAssignmentExpression(node, data);

        // The type of a field as it is declared, which keeps its type arguments.
        final Object member = node.getLeft().getUserData(Keys.MEMBER_REFERENCE);
        final FieldDefinition field = member instanceof FieldReference ? ((FieldReference) member).resolve() : null;

        if (field != null) {
            writeChainTypeArguments(node.getRight(), field.getFieldType());
        }
        else {
            final ResolveResult left = _resolver.apply(node.getLeft());

            if (left != null) {
                writeChainTypeArguments(node.getRight(), left.getType());
            }
        }

        return null;
    }

    /**
     * Writes {@code Joiner.<Name>builder().add(..).build()} where the chain starts with a generic method which nothing
     * but the type of the whole chain binds: javac does not carry that type back through the receivers of a chain.
     */
    private void writeChainTypeArguments(final Expression value, final TypeReference target) {
        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

        if (astBuilder == null || !(target instanceof IGenericInstance)) {
            return;
        }

        final List<TypeReference> typeArguments = ((IGenericInstance) target).getTypeArguments();

        if (any(typeArguments, TypeReference::isWildcardType)) {
            return;
        }

        final InvocationExpression start = chainStart(value, target.getInternalName());

        if (start != null && startsUnbound(start, typeArguments.size())) {
            final MemberReferenceExpression access = (MemberReferenceExpression) start.getTarget();

            qualify(astBuilder, access, invokedMethod(start), start.getOffset());

            for (final TypeReference typeArgument : typeArguments) {
                access.getTypeArguments().add(astBuilder.convertType(typeArgument));
            }
        }
    }

    /**
     * The static call which a chain of calls building the given class starts with, where each link hands on the variables
     * of its class as they are.  A value which is that call itself is no chain.
     */
    private static InvocationExpression chainStart(final Expression value, final String built) {
        Expression link = value;
        String expected = built;

        while (link instanceof InvocationExpression &&
               ((InvocationExpression) link).getTarget() instanceof MemberReferenceExpression) {

            final MethodDefinition method = invokedMethod((InvocationExpression) link);

            if (method == null || !expected.equals(method.getReturnType().getInternalName())) {
                return null;
            }

            if (method.isStatic()) {
                return link == value ? null : (InvocationExpression) link;
            }

            if (!namesInOrder(method.getReturnType(), method.getDeclaringType().getGenericParameters())) {
                return null;
            }

            expected = method.getDeclaringType().getInternalName();
            link = ((MemberReferenceExpression) ((InvocationExpression) link).getTarget()).getTarget();
        }

        return null;
    }

    /** Tells whether nothing written binds the variables of a static method, which are those of what it returns. */
    private static boolean startsUnbound(final InvocationExpression start, final int variableCount) {
        final MethodDefinition method = invokedMethod(start);

        return method != null && method.getParameters().isEmpty() &&
               ((MemberReferenceExpression) start.getTarget()).getTypeArguments().isEmpty() &&
               method.getGenericParameters().size() == variableCount &&
               namesInOrder(method.getReturnType(), method.getGenericParameters());
    }

    private static MethodDefinition invokedMethod(final InvocationExpression call) {
        final Object member = call.getUserData(Keys.MEMBER_REFERENCE);
        return member instanceof MethodReference ? ((MethodReference) member).resolve() : null;
    }

    private static boolean namesInOrder(final TypeReference type, final List<GenericParameter> variables) {
        if (!(type instanceof IGenericInstance)) {
            return false;
        }

        final List<TypeReference> arguments = ((IGenericInstance) type).getTypeArguments();

        if (arguments.size() != variables.size()) {
            return false;
        }

        for (int i = 0; i < arguments.size(); i++) {
            if (!arguments.get(i).isGenericParameter() ||
                !arguments.get(i).getSimpleName().equals(variables.get(i).getName())) {

                return false;
            }
        }

        return true;
    }

    @Override
    public Void visitObjectCreationExpression(final ObjectCreationExpression node, final Void data) {
        super.visitObjectCreationExpression(node, data);

        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

        // The value of a lambda is what a generic call infers its result from, which a raw type leaves unknown.
        if (astBuilder != null && node.getParent() instanceof LambdaExpression && createsFromObjects(node)) {
            final SimpleType type = (SimpleType) node.getType();

            for (int i = 0, n = node.getArguments().size(); i < n; i++) {
                type.getTypeArguments().add(astBuilder.convertType(BuiltinTypes.Object));
            }
        }

        // Explicit type arguments of a constructor cannot be written along with a diamond.
        if (context.isSupported(LanguageFeature.LAMBDA_EXPRESSIONS) &&
            node.getTypeArguments().isEmpty() &&
            leavesArgumentsToInference(node)) {
            node.getType().putUserData(Keys.DIAMOND, Boolean.TRUE);

            for (final Expression argument : node.getArguments()) {
                removeRawFunctionCast(argument);
            }
        }

        return null;
    }

    /**
     * Tells whether a creation states Object where the compiler knows better: the type arguments of its class are only
     * known from erasure, while a function, a generic call or a raw value passed to it, or the call it is passed to in a
     * lambda, types them.
     */
    private boolean leavesArgumentsToInference(final ObjectCreationExpression node) {
        if (!(node.getType() instanceof SimpleType) || node instanceof AnonymousObjectCreationExpression ||
            !any(((SimpleType) node.getType()).getTypeArguments(),
                 t -> t.toTypeReference() != null && BuiltinTypes.Object.isEquivalentTo(t.toTypeReference()))) {

            return false;
        }

        final AstNode parent = node.getParent();

        if (node.getArguments().isEmpty()) {
            return parent instanceof InvocationExpression && parent.getParent() instanceof LambdaExpression &&
                   isStaticCall((InvocationExpression) parent);
        }

        if (parent instanceof LambdaExpression) {
            return any(node.getArguments(), this::typesVariables);
        }

        return parent instanceof ReturnStatement && any(node.getArguments(), a -> isFunction(withoutCasts(a)));
    }

    private boolean typesVariables(final Expression argument) {
        final Expression value = withoutCasts(argument);

        return isFunction(value) ||
               value instanceof InvocationExpression && isStaticCall((InvocationExpression) value) ||
               isCastThroughRaw(argument);
    }

    /** Tells whether a variable is cast on its way through a raw type, which hides what it says of the class variables. */
    private boolean isCastThroughRaw(final Expression argument) {
        final Expression value = withoutCasts(argument);

        if (!(value instanceof IdentifierExpression)) {
            return false;
        }

        for (Expression current = argument; current != value; current = ((CastExpression) current).getExpression()) {
            if (isRawViewOf(((CastExpression) current).getType(), value)) {
                return true;
            }
        }

        return false;
    }

    /** Tells whether a cast only drops the type arguments of what a variable already is, so that it can go. */
    private boolean isRawViewOf(final AstType type, final Expression value) {
        final TypeReference reference = type.toTypeReference();
        final TypeDefinition definition = reference != null ? reference.resolve() : null;

        if (!(type instanceof SimpleType) || !((SimpleType) type).getTypeArguments().isEmpty() ||
            definition == null || !definition.isGenericType()) {

            return false;
        }

        final ResolveResult result = _resolver.apply(value);

        return result != null && result.getType() != null &&
               MetadataHelper.isSubType(MetadataHelper.erase(result.getType()), MetadataHelper.erase(definition));
    }

    /**
     * The parameters of an implicit lambda are typed by its target, though erasure shows them as objects.  A cast which
     * makes a function accept objects, so that it takes them, then states types which the call cannot infer.
     */
    private static void removeCastsForErasedLambdaParameters(final InvocationExpression node) {
        if (!(node.getParent() instanceof LambdaExpression) || !(node.getParent().getParent() instanceof InvocationExpression) ||
            !isStaticCall(node) || isCalledOnRawValue((InvocationExpression) node.getParent().getParent())) {

            return;
        }

        final LambdaExpression lambda = (LambdaExpression) node.getParent();

        if (!any(node.getArguments(), a -> isParameterOf(lambda, a))) {
            return;
        }

        for (final Expression argument : toList(node.getArguments())) {
            if (argument instanceof CastExpression && acceptsOnlyObjects(((CastExpression) argument).getType()) &&
                withoutCasts(argument) instanceof IdentifierExpression) {

                final Expression value = withoutCasts(argument);

                value.remove();
                argument.replaceWith(value);
            }
        }
    }

    /** The lambdas of a call on a value cast to a raw type take objects. */
    private static boolean isCalledOnRawValue(final InvocationExpression node) {
        if (!(node.getTarget() instanceof MemberReferenceExpression)) {
            return false;
        }

        Expression receiver = ((MemberReferenceExpression) node.getTarget()).getTarget();

        while (receiver instanceof ParenthesizedExpression) {
            receiver = ((ParenthesizedExpression) receiver).getExpression();
        }

        if (!(receiver instanceof CastExpression) || !(((CastExpression) receiver).getType() instanceof SimpleType)) {
            return false;
        }

        return ((SimpleType) ((CastExpression) receiver).getType()).getTypeArguments().isEmpty();
    }

    /** Tells whether each type argument is {@code ? super Object} or {@code ?}, some of them the former. */
    private static boolean acceptsOnlyObjects(final AstType type) {
        if (!(type instanceof SimpleType)) {
            return false;
        }

        boolean objects = false;

        for (final AstType argument : ((SimpleType) type).getTypeArguments()) {
            if (!(argument instanceof WildcardType) || !((WildcardType) argument).getExtendsBounds().isEmpty()) {
                return false;
            }

            for (final AstType bound : ((WildcardType) argument).getSuperBounds()) {
                if (bound.toTypeReference() == null || !BuiltinTypes.Object.isEquivalentTo(bound.toTypeReference())) {
                    return false;
                }

                objects = true;
            }
        }

        return objects;
    }

    private static boolean isStaticCall(final InvocationExpression node) {
        final Object member = node.getUserData(Keys.MEMBER_REFERENCE);
        final MethodDefinition method = member instanceof MethodReference ? ((MethodReference) member).resolve() : null;

        return method != null && method.isStatic() && method.isGenericMethod();
    }

    private static boolean isFunction(final Expression value) {
        return value instanceof LambdaExpression || value instanceof MethodGroupExpression;
    }

    private static Expression withoutCasts(final Expression value) {
        Expression result = value;

        while (result instanceof CastExpression) {
            result = ((CastExpression) result).getExpression();
        }

        return result;
    }

    /** A raw cast of a function would give the variables of the class nothing to be inferred from. */
    private void removeRawFunctionCast(final Expression argument) {
        if (!(argument instanceof CastExpression)) {
            return;
        }

        final AstType type = ((CastExpression) argument).getType();
        final Expression value = withoutCasts(argument);

        if (isCastThroughRaw(argument) ||
            isFunction(value) && type instanceof SimpleType && ((SimpleType) type).getTypeArguments().isEmpty()) {

            value.remove();
            argument.replaceWith(value);
        }
    }

    /** Tells whether a raw creation has one argument per variable of its class, in order, and each of them is an Object. */
    private boolean createsFromObjects(final ObjectCreationExpression node) {
        final Object member = node.getUserData(Keys.MEMBER_REFERENCE);
        final MethodDefinition constructor = member instanceof MethodReference ? ((MethodReference) member).resolve() : null;

        if (constructor == null || !(node.getType() instanceof SimpleType) ||
            !((SimpleType) node.getType()).getTypeArguments().isEmpty()) {

            return false;
        }

        final List<GenericParameter> variables = constructor.getDeclaringType().getGenericParameters();
        final List<ParameterDefinition> parameters = constructor.getParameters();
        final List<Expression> arguments = toList(node.getArguments());

        if (variables.isEmpty() || parameters.size() != variables.size() || arguments.size() != variables.size()) {
            return false;
        }

        for (int i = 0; i < variables.size(); i++) {
            final TypeReference parameterType = parameters.get(i).getParameterType();
            final ResolveResult value = _resolver.apply(arguments.get(i));

            if (!parameterType.isGenericParameter() ||
                !parameterType.getSimpleName().equals(variables.get(i).getName()) ||
                !BuiltinTypes.Object.isEquivalentTo(MetadataHelper.erase(variables.get(i))) ||
                value == null || value.getType() == null ||
                !BuiltinTypes.Object.isEquivalentTo(value.getType())) {

                return false;
            }
        }

        return true;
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

        if (isTypedOnlyByCasts(lambda, arguments)) {
            return;
        }

        for (int i = 0; i < arguments.size() && i < parameters.size(); i++) {
            removeErasedCast(method, arguments.get(i), parameters.get(i).getParameterType());
        }
    }

    /**
     * A lambda passed to a call may have nothing to type its parameters by, and then only the casts give the variables
     * of a call in its body a type which those parameters fit.
     */
    private static boolean isTypedOnlyByCasts(final LambdaExpression lambda, final List<Expression> arguments) {
        Expression passed = lambda;

        while (passed.getParent() instanceof CastExpression || passed.getParent() instanceof ParenthesizedExpression) {
            passed = (Expression) passed.getParent();
        }

        return argumentIndex(passed) >= 0 && any(arguments, a -> isParameterOf(lambda, a));
    }

    private void removeErasedCast(final MethodDefinition method, final Expression argument, final TypeReference declared) {
        if (!(argument instanceof CastExpression)) {
            return;
        }

        Expression value = argument;

        while (value instanceof CastExpression) {
            value = ((CastExpression) value).getExpression();
        }

        if (!(value instanceof IdentifierExpression || value instanceof ThisReferenceExpression)) {
            return;
        }

        final TypeDefinition declaredClass = declared.resolve();
        final ResolveResult result = _resolver.apply(value);
        final TypeReference actual = result != null ? result.getType() : null;

        if (!(declared instanceof IGenericInstance) || declaredClass == null || actual == null) {
            return;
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
        return any(method.getGenericParameters(),
                   v -> v.hasExtendsBound() && v.getExtendsBound().getSimpleName().equals(type.getSimpleName()));
    }

    private static MethodDefinition staticGenericMethod(final InvocationExpression node) {
        final Object member = node.getUserData(Keys.MEMBER_REFERENCE);

        if (!(member instanceof MethodReference)) {
            return null;
        }

        final MethodDefinition method = ((MethodReference) member).resolve();

        return method != null && method.isStatic() && method.isGenericMethod() ? method : null;
    }

    private void writeTypeArguments(final MethodDefinition method, final InvocationExpression node) {

        final Expression target = node.getTarget();
        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

        if (astBuilder == null ||
            !(target instanceof MemberReferenceExpression) ||
            !((MemberReferenceExpression) target).getTypeArguments().isEmpty()) {

            return;
        }

        boolean onItsArguments = false;
        Expression position = node;

        while (position.getParent() instanceof ConditionalExpression &&
               position.getRole() != ConditionalExpression.CONDITION_ROLE) {

            position = (Expression) position.getParent();
            onItsArguments = true;
        }

        onItsArguments |= argumentIndex(position) >= 0;

        final List<TypeReference> typeArguments = typeArgumentsToWrite(method, node, expectedType(position), onItsArguments);

        if (typeArguments.isEmpty()) {
            return;
        }

        final MemberReferenceExpression access = (MemberReferenceExpression) target;

        qualify(astBuilder, access, method, node.getOffset());

        for (final TypeReference type : typeArguments) {
            access.getTypeArguments().add(astBuilder.convertType(type));
        }
    }

    /**
     * A method newer than the runtime, such as {@code List.of()}, does not say what its type variables are.  A cast of
     * its result to type arguments then has to go through the raw type, as its type cannot be cast to them.
     */
    @Override
    public Void visitCastExpression(final CastExpression node, final Void data) {
        super.visitCastExpression(node, data);

        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);
        final Expression value = node.getExpression();

        if (astBuilder != null && value instanceof InvocationExpression &&
            ((InvocationExpression) value).getArguments().isEmpty() && invokedMethod((InvocationExpression) value) == null) {

            castThroughRawType(astBuilder, node, (InvocationExpression) value);
        }

        return null;
    }

    private static void castThroughRawType(final AstBuilder astBuilder, final CastExpression cast, final InvocationExpression call) {
        final Object member = call.getUserData(Keys.MEMBER_REFERENCE);
        final TypeReference castType = cast.getType().toTypeReference();

        if (!(member instanceof MethodReference) || !(call.getTarget() instanceof MemberReferenceExpression) ||
            !(((MemberReferenceExpression) call.getTarget()).getTarget() instanceof TypeReferenceExpression) ||
            !(castType instanceof IGenericInstance) ||
            !any(((IGenericInstance) castType).getTypeArguments(),
                 t -> !t.isWildcardType() && !BuiltinTypes.Object.isEquivalentTo(t)) ||
            !MetadataHelper.isSameType(MetadataHelper.erase(castType),
                                       MetadataHelper.erase(((MethodReference) member).getReturnType()))) {

            return;
        }

        final AstType rawType = astBuilder.convertType(MetadataHelper.erase(castType));

        call.replaceWith(input -> new CastExpression(rawType, call));
    }

    /** Type arguments can only be written on a call which is qualified. */
    private static void qualify(
        final AstBuilder astBuilder,
        final MemberReferenceExpression access,
        final MethodDefinition method,
        final int offset) {

        if (access.getTarget().isNull()) {
            final ConvertTypeOptions options = new ConvertTypeOptions();

            options.setIncludeTypeArguments(false);
            options.setIncludeTypeParameterDefinitions(false);
            access.setTarget(new TypeReferenceExpression(offset, astBuilder.convertType(method.getDeclaringType(), options)));
        }
    }

    /**
     * Returns the type arguments which the call needs for its result to have the expected type, or nothing where it has
     * that type without them or they cannot be told.
     */
    private List<TypeReference> typeArgumentsToWrite(
        final MethodDefinition method,
        final InvocationExpression node,
        final TypeReference expected,
        final boolean onItsArguments) {

        if (expected == null) {
            return Collections.emptyList();
        }

        final Map<String, TypeReference> needed = bindings(method, expected);
        final List<Expression> arguments = toList(node.getArguments());
        final List<TypeReference> typeArguments = new ArrayList<>();
        boolean required = false;

        for (final GenericParameter variable : method.getGenericParameters()) {
            final TypeReference type = needed.get(variable.getSimpleName());
            final List<TypeReference> given = new ArrayList<>();

            if (type == null ||
                !addTypesGiven(method, variable, arguments, given) ||
                !all(given, g -> MetadataHelper.isAssignableFrom(type, g))) {

                return Collections.emptyList();
            }

            if (given.isEmpty()) {
                // Where the call is assigned, javac does look there for a variable which no argument mentions.
                required |= onItsArguments && !BuiltinTypes.Object.isEquivalentTo(type);
            }
            else {
                required |= !all(given, g -> !hasWildcards(g) && MetadataHelper.isSameType(type, g, true));
            }

            typeArguments.add(type);
        }

        return required ? typeArguments : Collections.<TypeReference>emptyList();
    }

    /** Returns what the type variables have to be for the result to have the expected type, where it says. */
    private static Map<String, TypeReference> bindings(final MethodDefinition method, final TypeReference expected) {
        final TypeDefinition expectedDefinition = expected.resolve();

        if (!(expected instanceof IGenericInstance) || expectedDefinition == null) {
            return Collections.emptyMap();
        }

        final TypeReference returned = MetadataHelper.asSuper(expectedDefinition, method.getReturnType());

        if (!(returned instanceof IGenericInstance)) {
            return Collections.emptyMap();
        }

        final List<TypeReference> wanted = ((IGenericInstance) expected).getTypeArguments();
        final List<TypeReference> offered = ((IGenericInstance) returned).getTypeArguments();

        final Map<String, TypeReference> result = new HashMap<>();

        for (int i = 0; i < wanted.size(); i++) {
            final TypeReference w = boundOf(wanted.get(i));

            if (offered.get(i).isGenericParameter() && w != null) {
                result.put(offered.get(i).getSimpleName(), w);
            }
        }

        return result;
    }

    /** Returns a type which fits the type argument: itself, or the bound of a wildcard which has one. */
    private static TypeReference boundOf(final TypeReference argument) {
        if (!argument.isWildcardType()) {
            return argument;
        }

        if (argument.hasSuperBound()) {
            return argument.getSuperBound();
        }

        return argument.hasExtendsBound() && !BuiltinTypes.Object.isEquivalentTo(argument.getExtendsBound())
               ? argument.getExtendsBound()
               : null;
    }

    /** Adds the types which the arguments give a type variable, and tells whether all of them could be told. */
    private boolean addTypesGiven(
        final MethodDefinition method,
        final GenericParameter variable,
        final List<Expression> arguments,
        final List<TypeReference> result) {

        final List<ParameterDefinition> parameters = method.getParameters();

        if (parameters.isEmpty()) {
            return true;
        }

        for (int i = 0; i < arguments.size(); i++) {
            final int p = Math.min(i, parameters.size() - 1);
            final boolean isVarArg = method.isVarArgs() && p == parameters.size() - 1;

            if (!addTypeGiven(variable, parameters.get(p).getParameterType(), isVarArg, arguments.get(i), result)) {
                return false;
            }
        }

        return true;
    }

    private boolean addTypeGiven(
        final GenericParameter variable,
        final TypeReference parameterType,
        final boolean isVarArg,
        final Expression argument,
        final List<TypeReference> result) {

        final ResolveResult resolved = _resolver.apply(argument);

        TypeReference declared = parameterType;
        TypeReference actual = resolved != null ? resolved.getType() : null;

        if (isVarArg && actual != null && !actual.isArray() && declared.isArray()) {
            declared = declared.getElementType();
        }

        while (declared.isArray() && actual != null && actual.isArray()) {
            declared = declared.getElementType();
            actual = actual.getElementType();
        }

        // Where the variable is only part of the type of a parameter, what it is given is left to javac.
        if (!declared.isGenericParameter()) {
            return !declared.containsGenericParameters();
        }

        if (!declared.getSimpleName().equals(variable.getSimpleName())) {
            return true;
        }

        if (actual == null) {
            return false;
        }

        if (actual != BuiltinTypes.Null) {
            result.add(actual.isPrimitive() ? MetadataHelper.getBoxedTypeOrSelf(actual) : actual);
        }

        return true;
    }

    private static boolean hasWildcards(final TypeReference type) {
        return type.isWildcardType() ||
               type instanceof IGenericInstance &&
               any(((IGenericInstance) type).getTypeArguments(), TypeReference::isWildcardType);
    }

    private static int argumentIndex(final Expression value) {
        final AstNode parent = value.getParent();

        if (parent instanceof InvocationExpression) {
            return indexOfByIdentity(((InvocationExpression) parent).getArguments(), value);
        }

        if (parent instanceof ObjectCreationExpression) {
            return indexOfByIdentity(((ObjectCreationExpression) parent).getArguments(), value);
        }

        return -1;
    }

    /** Returns the type of the place where a value stands, if it can be told. */
    private TypeReference expectedType(final Expression value) {
        final AstNode parent = value.getParent();

        if (parent instanceof ReturnStatement) {
            return returnType((ReturnStatement) parent);
        }

        if (parent instanceof VariableInitializer && parent.getParent() instanceof VariableDeclarationStatement) {
            return ((VariableDeclarationStatement) parent.getParent()).getType().toTypeReference();
        }

        if (parent instanceof AssignmentExpression && value.getRole() == AssignmentExpression.RIGHT_ROLE) {
            return assignedType((AssignmentExpression) parent);
        }

        return parameterType(value);
    }

    private static TypeReference returnType(final ReturnStatement statement) {
        for (AstNode node = statement.getParent(); node != null; node = node.getParent()) {
            if (node instanceof MethodDeclaration) {
                final MethodDefinition method = node.getUserData(Keys.METHOD_DEFINITION);
                return method != null ? method.getReturnType() : null;
            }
        }

        return null;
    }

    private TypeReference assignedType(final AssignmentExpression assignment) {
        final Object field = assignment.getLeft().getUserData(Keys.MEMBER_REFERENCE);
        final FieldDefinition definition = field instanceof FieldReference ? ((FieldReference) field).resolve() : null;

        // The reference to a field only names the raw type.
        if (definition != null) {
            return definition.getFieldType();
        }

        final ResolveResult left = _resolver.apply(assignment.getLeft());
        return left != null ? left.getType() : null;
    }

    private TypeReference parameterType(final Expression value) {
        final int index = argumentIndex(value);

        if (index < 0) {
            return null;
        }

        final AstNode parent = value.getParent();
        final Object member = parent.getUserData(Keys.MEMBER_REFERENCE);

        MethodReference method = member instanceof MethodReference ? ((MethodReference) member).resolve() : null;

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
