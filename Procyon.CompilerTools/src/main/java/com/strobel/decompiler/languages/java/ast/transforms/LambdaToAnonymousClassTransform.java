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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Rewrites lambdas and method references as anonymous classes when the language version being
 * decompiled for has no lambda expressions.  An expression which cannot be written that way,
 * such as a serializable lambda, is left as it is.
 */
public class LambdaToAnonymousClassTransform extends ContextTrackingVisitor<Void> {
    private static final int FLAG_SERIALIZABLE = 1;
    private static final int FLAG_MARKERS = 2;

    private static final String RECEIVER_NAME = "receiver";
    private static final String PARAMETER_PREFIX = "arg";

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
        TypeReference returnType;
        /** The types the implementation expects, which may be more specific than the declared ones. */
        final List<TypeReference> expectedTypes = new ArrayList<>();
    }

    private Function describe(final Expression node) {
        final DynamicCallSite callSite = node.getUserData(Keys.DYNAMIC_CALL_SITE);

        if (callSite == null || callSite.getBootstrapArguments().size() < 3 || needsMarkers(callSite)) {
            return null;
        }

        TypeReference functionType = node.getUserData(Keys.TYPE_REFERENCE);

        if (functionType == null) {
            functionType = callSite.getMethodType().getReturnType();
        }

        final TypeDefinition definition = functionType != null ? functionType.resolve() : null;
        final Object erased = callSite.getBootstrapArguments().get(0);
        final Object instantiated = callSite.getBootstrapArguments().get(2);

        if (definition == null || !definition.isInterface() ||
            !(erased instanceof IMethodSignature) || !(instantiated instanceof IMethodSignature)) {

            return null;
        }

        final TypeReference contextType = contextType(node, definition);
        final TypeReference parameterized = parameterize(contextType != null ? contextType : functionType, definition);
        MethodReference method = findFunctionMethod(definition, callSite.getMethodName(), (IMethodSignature) erased);

        if (method == null) {
            return null;
        }

        if (parameterized != null) {
            final TypeReference owner = MetadataHelper.asSuper(method.getDeclaringType(), parameterized);

            if (owner != null && !MetadataHelper.isRawType(owner)) {
                method = MetadataHelper.asMemberOf(method, owner);
            }
        }

        if (method == null) {
            return null;
        }

        final Function function = new Function();

        function.type = parameterized != null ? parameterized : definition;
        function.name = callSite.getMethodName();

        for (final ParameterDefinition parameter : method.getParameters()) {
            function.parameterTypes.add(declarable(parameter.getParameterType(), parameterized == null));
        }

        function.returnType = declarable(method.getReturnType(), parameterized == null);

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

            if (actual.isWildcardType() || actual.isCompoundType() || actual instanceof ICapturedType) {
                return null;
            }

            arguments.add(actual);
        }

        return definition.makeGenericType(arguments);
    }

    private static MethodReference findFunctionMethod(
        final TypeDefinition type,
        final String name,
        final IMethodSignature signature) {

        for (final MethodReference method : MetadataHelper.findMethods(type, MetadataFilters.<MemberReference>matchName(name))) {
            final MethodDefinition definition = method.resolve();

            if (definition != null &&
                definition.isAbstract() &&
                !definition.isStatic() &&
                !definition.isDefault() &&
                definition.getGenericParameters().isEmpty() &&
                definition.getParameters().size() == signature.getParameters().size()) {

                return method;
            }
        }

        return null;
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

        final Function function = describe(node);

        if (function == null || node.getParameters().size() != function.parameterTypes.size()) {
            return null;
        }

        final Set<String> usedNames = namesAround(node);
        final MethodDeclaration method = declareMethod(function);
        final BlockStatement body = new BlockStatement();
        final List<ParameterDeclaration> lambdaParameters = new ArrayList<>();

        for (final ParameterDeclaration parameter : node.getParameters()) {
            lambdaParameters.add(parameter);
        }

        for (int i = 0; i < lambdaParameters.size(); i++) {
            final ParameterDeclaration parameter = lambdaParameters.get(i);
            final TypeReference declared = function.parameterTypes.get(i);
            final ParameterDefinition definition = parameter.getUserData(Keys.PARAMETER_DEFINITION);
            final TypeReference expected = definition != null ? definition.getParameterType()
                                                              : function.expectedTypes.get(i);
            final String name = parameter.getName();

            if (isSameErasure(declared, expected)) {
                method.getParameters().add(declareParameter(name, declared));
            }
            else {
                final String argumentName = unusedName(PARAMETER_PREFIX + i, usedNames);
                final VariableDeclarationStatement local = new VariableDeclarationStatement(
                    makeType(expected),
                    name,
                    cast(expected, declared, new IdentifierExpression(Expression.MYSTERY_OFFSET, argumentName))
                );

                local.addModifier(Flags.Flag.FINAL);
                method.getParameters().add(declareParameter(argumentName, declared));
                body.getStatements().add(local);
            }
        }

        makeCapturedVariablesFinal(node);
        enclosing.qualify(node.getBody());

        final AstNode lambdaBody = node.getBody();

        lambdaBody.remove();

        if (lambdaBody instanceof BlockStatement) {
            final List<Statement> statements = new ArrayList<>();

            for (final Statement statement : ((BlockStatement) lambdaBody).getStatements()) {
                statements.add(statement);
            }

            for (final Statement statement : statements) {
                statement.remove();
                body.getStatements().add(statement);
            }
        }
        else {
            body.getStatements().add(complete((Expression) lambdaBody, function));
        }

        method.setBody(body);

        return replace(node, function, method);
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Method References">

    private AnonymousObjectCreationExpression rewriteMethodGroup(final MethodGroupExpression node) {
        final MemberReference reference = node.getUserData(Keys.MEMBER_REFERENCE);

        final Expression qualifier = node.getTarget();
        final boolean isType = qualifier instanceof TypeReferenceExpression;
        final boolean isConstructor = "new".equals(node.getMethodName());
        final boolean isArray = isType && isConstructor &&
                                ((TypeReferenceExpression) qualifier).getType() instanceof ComposedType;

        if (!isArray && !(reference instanceof MethodReference) || context.isSupported(LanguageFeature.LAMBDA_EXPRESSIONS)) {
            return null;
        }

        final MethodReference target = isArray ? null : (MethodReference) reference;
        final MethodDefinition definition = target != null ? target.resolve() : null;

        if (definition != null && definition.isSynthetic()) {
            return null;
        }

        final boolean isUnbound = isType && !isConstructor && definition != null && !definition.isStatic();
        final Enclosing enclosing = Enclosing.of(node);

        if (!enclosing.canMove(qualifier, node.getMethodName())) {
            return null;
        }

        final Function function = describe(node);

        if (function == null) {
            return null;
        }

        final Set<String> usedNames = namesAround(node);
        final MethodDeclaration method = declareMethod(function);
        final List<Expression> arguments = new ArrayList<>();
        final List<String> parameterNames = new ArrayList<>();

        for (int i = 0; i < function.parameterTypes.size(); i++) {
            final String name = unusedName(PARAMETER_PREFIX + i, usedNames);

            parameterNames.add(name);
            method.getParameters().add(declareParameter(name, function.parameterTypes.get(i)));
        }

        makeCapturedVariablesFinal(node);
        enclosing.qualify(qualifier);

        //
        // The qualifier may have been replaced while qualifying it.
        //
        final Expression receiver = node.getTarget();
        final List<EntityDeclaration> members = new ArrayList<>();
        final int first = isUnbound ? 1 : 0;

        if (isUnbound && parameterNames.isEmpty()) {
            return null;
        }

        for (int i = first; i < parameterNames.size(); i++) {
            arguments.add(isArray ? new IdentifierExpression(Expression.MYSTERY_OFFSET, parameterNames.get(i))
                                  : argument(function, i, parameterNames.get(i), target, definition, i - first));
        }

        final Expression invocation;

        if (isArray) {
            if (arguments.size() != 1) {
                return null;
            }

            final ArrayCreationExpression array = new ArrayCreationExpression(Expression.MYSTERY_OFFSET);
            AstType elementType = ((TypeReferenceExpression) receiver).getType().clone();
            int rank = 0;

            if (elementType instanceof ComposedType) {
                for (final ArraySpecifier ignored : ((ComposedType) elementType).getArraySpecifiers()) {
                    rank++;
                }

                elementType = ((ComposedType) elementType).getBaseType().clone();
            }

            array.setType(elementType);
            array.getDimensions().add(arguments.get(0));

            for (int i = 1; i < rank; i++) {
                array.getAdditionalArraySpecifiers().add(new ArraySpecifier());
            }

            invocation = array;
        }
        else if (isConstructor) {
            final ObjectCreationExpression creation = new ObjectCreationExpression(
                Expression.MYSTERY_OFFSET,
                ((TypeReferenceExpression) receiver).getType().clone()
            );

            creation.getArguments().addAll(arguments);
            creation.putUserData(Keys.MEMBER_REFERENCE, target);
            invocation = creation;
        }
        else {
            final Expression invocationTarget;

            if (isUnbound) {
                final TypeReference declared = function.parameterTypes.get(0);
                Expression instance = new IdentifierExpression(Expression.MYSTERY_OFFSET, parameterNames.get(0));

                if (!MetadataHelper.isAssignableFrom(MetadataHelper.erase(target.getDeclaringType()),
                                                     MetadataHelper.erase(declared))) {

                    instance = cast(function.expectedTypes.get(0), declared, instance);
                }

                invocationTarget = instance;
            }
            else if (isType || isStable(receiver)) {
                invocationTarget = receiver.clone();
            }
            else {
                invocationTarget = storeReceiver(receiver, target, usedNames, members);
            }

            if (!isType && !(receiver instanceof ThisReferenceExpression) && !(receiver instanceof SuperReferenceExpression)) {
                members.add(nullCheck(invocationTarget.clone()));
            }

            final InvocationExpression call = invocationTarget.invoke(node.getMethodName(), arguments.toArray(new Expression[0]));

            call.putUserData(Keys.MEMBER_REFERENCE, target);
            call.getTarget().putUserData(Keys.MEMBER_REFERENCE, target);
            invocation = call;
        }

        final BlockStatement body = new BlockStatement();
        final TypeReference returned = isArray ? function.returnType
                                               : isConstructor ? target.getDeclaringType() : target.getReturnType();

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

        method.setBody(body);
        members.add(method);

        return replace(node, function, members.toArray(new EntityDeclaration[0]));
    }

    private Expression argument(
        final Function function,
        final int index,
        final String name,
        final MethodReference target,
        final MethodDefinition definition,
        final int targetIndex) {

        final TypeReference declared = function.parameterTypes.get(index);
        final TypeReference expected = function.expectedTypes.get(index);
        final List<ParameterDefinition> parameters = target.getParameters();
        Expression argument = new IdentifierExpression(Expression.MYSTERY_OFFSET, name);

        if (targetIndex >= parameters.size() ||
            definition != null && definition.isVarArgs() && targetIndex == parameters.size() - 1) {

            return isSameErasure(declared, expected) ? argument : cast(expected, declared, argument);
        }

        final TypeReference wanted = parameters.get(targetIndex).getParameterType();

        if (wanted.isGenericParameter() || isSameErasure(declared, wanted)) {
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
        final TypeReference type = MetadataHelper.erase(target.getDeclaringType());

        field.setName(name);
        field.setReturnType(makeType(type));
        declareModifier(field, Flags.Flag.PRIVATE);
        declareModifier(field, Flags.Flag.FINAL);
        field.getVariables().add(new VariableInitializer(name, receiver.clone()));
        members.add(field);

        return new IdentifierExpression(Expression.MYSTERY_OFFSET, name);
    }

    private static InstanceInitializer nullCheck(final Expression receiver) {
        final InstanceInitializer initializer = new InstanceInitializer();
        final BlockStatement body = new BlockStatement();

        body.getStatements().add(new ExpressionStatement(receiver.invoke("getClass")));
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

        return method;
    }

    private ParameterDeclaration declareParameter(final String name, final TypeReference type) {
        final ParameterDeclaration parameter = new ParameterDeclaration(name, makeType(type));

        declareModifier(parameter, Flags.Flag.FINAL);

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

        final AstType type = makeType(function.type);
        final AnonymousObjectCreationExpression creation = new AnonymousObjectCreationExpression(
            node.getOffset(),
            declaration,
            type
        );

        node.replaceWith(creation);

        return creation;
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
            if (n instanceof BlockStatement || n instanceof ForStatement || n instanceof SwitchSection) {
                for (AstNode s = child; s != null; s = s.getPreviousSibling()) {
                    if (s instanceof VariableDeclarationStatement && declares((VariableDeclarationStatement) s, name)) {
                        final VariableDeclarationStatement declaration = (VariableDeclarationStatement) s;

                        if (!declaration.getModifiers().contains(Flags.Flag.FINAL)) {
                            declaration.addModifier(Flags.Flag.FINAL);
                        }

                        return;
                    }
                }
            }
            else if (n instanceof ForEachStatement && name.equals(((ForEachStatement) n).getVariableName())) {
                final ForEachStatement loop = (ForEachStatement) n;

                if (!loop.getVariableModifiers().contains(Flags.Flag.FINAL)) {
                    loop.addVariableModifier(Flags.Flag.FINAL);
                }

                return;
            }
            else if (n instanceof CatchClause && name.equals(((CatchClause) n).getVariableName())) {
                final CatchClause clause = (CatchClause) n;

                if (!clause.getVariableModifiers().contains(Flags.Flag.FINAL)) {
                    clause.addVariableModifier(Flags.Flag.FINAL);
                }

                return;
            }
            else if (n instanceof EntityDeclaration || n instanceof LambdaExpression) {
                for (final ParameterDeclaration parameter : n.getChildrenByRole(Roles.PARAMETER)) {
                    if (name.equals(parameter.getName())) {
                        if (n instanceof EntityDeclaration && !parameter.hasModifier(Flags.Flag.FINAL)) {
                            declareModifier(parameter, Flags.Flag.FINAL);
                        }

                        return;
                    }
                }
            }
        }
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

        private static boolean isObjectMethod(final String name) {
            return "equals".equals(name) || "hashCode".equals(name) || "toString".equals(name) ||
                   "getClass".equals(name) || "clone".equals(name) || "finalize".equals(name) ||
                   "notify".equals(name) || "notifyAll".equals(name) || "wait".equals(name);
        }
    }

    // </editor-fold>
}
