/*
 * InsertNecessaryConversionsTransform.java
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

package com.strobel.decompiler.languages.java.ast.transforms;

import java.util.List;
import com.strobel.core.ArrayUtilities;
import com.strobel.assembler.metadata.*;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.FieldDefinition;
import com.strobel.assembler.metadata.FieldReference;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.MethodReference;
import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.assembler.metadata.ConversionType;
import com.strobel.assembler.metadata.DynamicCallSite;
import com.strobel.assembler.metadata.IMethodSignature;
import com.strobel.assembler.metadata.JvmType;
import com.strobel.assembler.metadata.MemberReference;
import com.strobel.assembler.metadata.MetadataHelper;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.core.Predicates;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.decompiler.languages.java.utilities.RedundantCastUtility;
import com.strobel.decompiler.languages.java.utilities.TypeUtilities;
import com.strobel.decompiler.patterns.INode;
import com.strobel.decompiler.semantics.ResolveResult;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;
import java.util.Iterator;

import static com.strobel.core.CollectionUtilities.*;

public class InsertNecessaryConversionsTransform extends ContextTrackingVisitor<Void> {
    private static final ConvertTypeOptions NO_IMPORT_OPTIONS;
    private static final INode TRUE_NODE;
    private static final INode FALSE_NODE;

    static {
        NO_IMPORT_OPTIONS = new ConvertTypeOptions();
        NO_IMPORT_OPTIONS.setAddImports(false);

        TRUE_NODE = new PrimitiveExpression(Expression.MYSTERY_OFFSET, true);
        FALSE_NODE = new PrimitiveExpression(Expression.MYSTERY_OFFSET, false);
    }

    private final JavaResolver _resolver;
    private final ArrayDeque<INode> _stack;

    public InsertNecessaryConversionsTransform(final DecompilerContext context) {
        super(context);
        _resolver = new JavaResolver(context);
        _stack = new ArrayDeque<>();
    }

    @Override
    public Void visitCastExpression(final CastExpression node, final Void data) {
        super.visitCastExpression(node, data);

        final Expression operand = node.getExpression();
        final ResolveResult targetResult = _resolver.apply(node.getType());

        if (targetResult == null || targetResult.getType() == null) {
            return null;
        }

        final ResolveResult valueResult = _resolver.apply(operand);

        if (valueResult == null || valueResult.getType() == null) {
            return null;
        }

        final ConversionType conversionType = MetadataHelper.getConversionType(targetResult.getType(), valueResult.getType());

        if (conversionType == ConversionType.NONE) {
            addCastForAssignment(node.getType(), node.getExpression());
        }

        if (RedundantCastUtility.isCastRedundant(_resolver, node) &&
            !RemoveRedundantCastsTransform.isNeededOnResult(_resolver, node) &&
            !RemoveRedundantCastsTransform.decidesBox(_resolver, node)) {
            RedundantCastUtility.removeCast(node);
        }

        return null;
    }

    @Override
    public Void visitMemberReferenceExpression(final MemberReferenceExpression node, final Void data) {
        super.visitMemberReferenceExpression(node, data);

        final MemberReference member = accessedMember(node);

        if (member == null) {
            return null;
        }
        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

        if (astBuilder == null) {
            return null;
        }

        final Expression target = node.getTarget();
        final ResolveResult valueResult = _resolver.apply(target);

        TypeReference declaringType = member.getDeclaringType();

        if (valueResult != null &&
            valueResult.getType() != null) {

            if (target instanceof LambdaExpression || target instanceof MethodGroupExpression) {
                castFunctionTarget(target, adjustDeclaringType(valueResult, declaringType), astBuilder);
                recurse(node);
                return null;
            }

            if (castToCalledInterface(member, valueResult.getType(), target, astBuilder)) {
                return null;
            }

            if (MetadataHelper.isAssignableFrom(declaringType, valueResult.getType())) {
                return null;
            }

            // The type arguments of the member are those its arguments suggest.  The instance already has the member,
            // and cannot be cast to other type arguments of its own supertype.
            if (target instanceof ThisReferenceExpression &&
                MetadataHelper.isSubType(MetadataHelper.erase(valueResult.getType()), MetadataHelper.erase(declaringType))) {

                return null;
            }

            declaringType = adjustDeclaringType(valueResult, declaringType);
        }

        addCastForAssignment(astBuilder.convertType(declaringType, NO_IMPORT_OPTIONS), target);

        return null;
    }

    /** The member an access names, which for a call is stated by the invocation around it. */
    private static MemberReference accessedMember(final MemberReferenceExpression node) {
        final MemberReference member = node.getUserData(Keys.MEMBER_REFERENCE);

        if (member == null && node.getParent() != null && node.getRole() == Roles.TARGET_EXPRESSION) {
            return node.getParent().getUserData(Keys.MEMBER_REFERENCE);
        }

        return member;
    }

    /** A lambda or a method reference has no members until a cast says which interface it is. */
    private static void castFunctionTarget(final Expression target, final TypeReference type, final AstBuilder astBuilder) {
        target.replaceWith(input -> new CastExpression(astBuilder.convertType(type), target));
    }

    private static boolean castToCalledInterface(
        final MemberReference member,
        final TypeReference receiverType,
        final Expression target,
        final AstBuilder astBuilder) {

        final TypeReference through = matchesUnrelatedInterfaces(member, receiverType)
                                      ? MetadataHelper.asSuper(member.getDeclaringType(), receiverType)
                                      : null;

        if (through == null) {
            return false;
        }

        final AstType castType = astBuilder.convertType(through, NO_IMPORT_OPTIONS);

        target.replaceWith(input -> new CastExpression(castType, target));
        return true;
    }

    /**
     * Tells whether a call of an interface method would also match the method of an unrelated interface on its receiver:
     * {@code distance(V)} of both a vector and a point. The call was made through one of them, which only a cast says.
     */
    private static boolean matchesUnrelatedInterfaces(final MemberReference member, final TypeReference receiverType) {
        final MethodDefinition method = member instanceof MethodReference ? ((MethodReference) member).resolve() : null;

        if (method == null || !method.getDeclaringType().isInterface() || !takesVariables(method)) {
            return false;
        }

        final Deque<TypeReference> pending = new ArrayDeque<>();
        final Set<String> seen = new HashSet<>();
        boolean unrelated = false;

        pending.add(receiverType.isGenericParameter() ? MetadataHelper.getUpperBound(receiverType) : receiverType);

        while (!pending.isEmpty()) {
            final TypeDefinition type = pending.remove().resolve();

            if (type == null || !seen.add(type.getInternalName())) {
                continue;
            }

            if (declaresAlike(type, method)) {
                // A class which declares the method itself leaves nothing to choose.
                if (!type.isInterface()) {
                    return false;
                }

                unrelated |= !MetadataHelper.isSubType(method.getDeclaringType(), MetadataHelper.erase(type)) &&
                             !MetadataHelper.isSubType(type, MetadataHelper.erase(method.getDeclaringType()));
            }

            addSupertypes(pending, type);
        }

        return unrelated;
    }

    private static void addSupertypes(final Deque<TypeReference> pending, final TypeDefinition type) {
        if (type.getBaseType() != null) {
            pending.add(type.getBaseType());
        }

        pending.addAll(type.getExplicitInterfaces());
    }

    private static boolean takesVariables(final MethodDefinition method) {
        return !method.getParameters().isEmpty() &&
               all(method.getParameters(), p -> p.getParameterType().isGenericParameter());
    }

    private static boolean declaresAlike(final TypeDefinition type, final MethodDefinition method) {
        return any(
            type.getDeclaredMethods(),
            m -> !m.isSynthetic() && !m.isStatic() && m.getName().equals(method.getName()) &&
                 m.getParameters().size() == method.getParameters().size() && takesVariables(m)
        );
    }

    private static TypeReference adjustDeclaringType(final ResolveResult valueResult, final TypeReference declaringType) {
        if (valueResult.getType().isGenericType() &&
            (declaringType.isGenericType() ||
             MetadataHelper.isRawType(declaringType))) {

            final TypeReference asSuper = MetadataHelper.asSuper(declaringType, valueResult.getType());

            if (asSuper != null) {
                return asSuper;
            }
        }
        return declaringType;
    }

    @Override
    public Void visitAssignmentExpression(final AssignmentExpression node, final Void data) {
        super.visitAssignmentExpression(node, data);

        // A compound assignment casts its result itself, and a cast on a number which is its operand would change what
        // it computes: gap /= 1.3 is not gap /= (int) 1.3.
        if (node.getOperator() != AssignmentOperatorType.ASSIGN && isNumber(node.getRight())) {
            return null;
        }

        final TypeReference fieldType = declaredTargetType(node.getLeft());
        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

        if (fieldType != null && astBuilder != null) {
            addCastForAssignment(astBuilder.convertType(fieldType, NO_IMPORT_OPTIONS), node.getRight());
        }
        else {
            addCastForAssignment(node.getLeft(), node.getRight());
        }

        return null;
    }

    private boolean isNumber(final Expression e) {
        final ResolveResult result = _resolver.apply(e);

        return result != null && result.getType() != null && result.getType().getSimpleType().isNumeric() &&
               result.getType().getSimpleType() != JvmType.Boolean;
    }

    @Override
    public Void visitVariableDeclaration(final VariableDeclarationStatement node, final Void data) {
        super.visitVariableDeclaration(node, data);

        for (final VariableInitializer initializer : node.getVariables()) {
            addCastForAssignment(node, initializer.getInitializer());
        }

        return null;
    }

    /** A field of a variable type in a local class may be initialized with a value which only a cast gives it. */
    @Override
    public Void visitFieldDeclaration(final FieldDeclaration node, final Void data) {
        super.visitFieldDeclaration(node, data);

        final ResolveResult declared = _resolver.apply(node.getReturnType());

        if (declared != null && declared.getType() != null && declared.getType().isGenericParameter()) {
            for (final VariableInitializer variable : node.getVariables()) {
                addCastForAssignment(node.getReturnType(), variable.getInitializer());
            }
        }

        return null;
    }

    @Override
    public Void visitReturnStatement(final ReturnStatement node, final Void data) {
        super.visitReturnStatement(node, data);

        final AstNode function = firstOrDefault(
            node.getAncestors(),
            Predicates.or(
                Predicates.<AstNode>instanceOf(MethodDeclaration.class),
                Predicates.<AstNode>instanceOf(LambdaExpression.class)
            )
        );

        if (function == null) {
            return null;
        }

        final AstType left;

        if (function instanceof MethodDeclaration) {
            left = ((MethodDeclaration) function).getReturnType();
        }
        else {
            final TypeReference expectedType = TypeUtilities.getExpectedTypeByParent(_resolver, (Expression) function);

            if (expectedType == null) {
                return null;
            }

            final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

            if (astBuilder == null) {
                return null;
            }

            final IMethodSignature method = TypeUtilities.getLambdaSignature((LambdaExpression) function);

            if (method == null) {
                return null;
            }

            left = astBuilder.convertType(method.getReturnType(), NO_IMPORT_OPTIONS);
        }

        final Expression right = node.getExpression();

        if (!castErasedArrayResult(left, right)) {
            addCastForAssignment(left, right);
        }

        return null;
    }

    /**
     * {@code toArray} returns what it is given: an {@code Object[]}, or any array on a raw receiver, which javac does
     * not take for the generic array returned here.
     */
    private boolean castErasedArrayResult(final AstType left, final Expression right) {
        final TypeReference wanted = left.toTypeReference();

        if (wanted == null || !wanted.isArray() || !wanted.getElementType().isGenericParameter() ||
            !(right instanceof InvocationExpression)) {

            return false;
        }

        final InvocationExpression invocation = (InvocationExpression) right;
        final Expression target = invocation.getTarget();

        if (!(target instanceof MemberReferenceExpression) ||
            !"toArray".equals(((MemberReferenceExpression) target).getMemberName()) ||
            invocation.getArguments().size() != 1) {

            return false;
        }

        final ResolveResult argument = _resolver.apply(invocation.getArguments().firstOrNullObject());
        final ResolveResult receiver = _resolver.apply(((MemberReferenceExpression) target).getTarget());
        final TypeReference given = argument != null ? argument.getType() : null;

        final boolean isErased = given != null && given.isArray() && !given.getElementType().isGenericParameter() ||
                                 receiver != null && receiver.getType() != null &&
                                 MetadataHelper.isRawType(receiver.getType());

        if (isErased) {
            right.replaceWith(e -> new CastExpression(left.clone(), right));
        }

        return isErased;
    }

    @Override
    public Void visitForEachStatement(final ForEachStatement node, final Void data) {
        super.visitForEachStatement(node, data);

        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);
        final Expression source = node.getInExpression();
        final TypeReference element = node.getVariableType().toTypeReference();

        // What a raw receiver holds is iterated as objects.
        if (astBuilder != null && source instanceof MemberReferenceExpression && element != null &&
            (element.isGenericParameter() || element instanceof IGenericInstance) &&
            ((MemberReferenceExpression) source).getTarget() instanceof CastExpression &&
            isWrittenRaw(((CastExpression) ((MemberReferenceExpression) source).getTarget()).getType())) {

            final AstType iterable = new SimpleType("Iterable");

            ((SimpleType) iterable).getTypeArguments().add(node.getVariableType().clone());
            source.replaceWith(e -> new CastExpression(iterable, source));
        }

        return null;
    }

    @Override
    public Void visitArrayInitializerExpression(final ArrayInitializerExpression node, final Void data) {
        super.visitArrayInitializerExpression(node, data);

        final ArrayCreationExpression creation = firstOrDefault(ofType(node.getAncestors(), ArrayCreationExpression.class));

        if (creation == null || !creation.getAdditionalArraySpecifiers().hasSingleElement()) {
            return null;
        }

        for (final Expression element : node.getElements()) {
            addCastForAssignment(creation.getType(), element);
        }

        return null;
    }

        /**
     * Returns what javac takes a member of a type variable to be where it is read through a cast to a raw type: the
     * erasure of the variable.  Returns nothing for any other value.
     */
    private TypeReference erasedThroughRawReceiver(final Expression value) {
        final boolean invoked = value instanceof InvocationExpression;
        final Expression access = invoked ? ((InvocationExpression) value).getTarget() : value;

        if (!(access instanceof MemberReferenceExpression)) {
            return null;
        }

        final Expression receiver = ((MemberReferenceExpression) access).getTarget();

        if (!(receiver instanceof CastExpression) || !isWrittenRaw(((CastExpression) receiver).getType())) {
            return null;
        }

        final TypeReference declared = declaredType((invoked ? value : access).getUserData(Keys.MEMBER_REFERENCE));

        return declared != null && declared.isGenericParameter() ? MetadataHelper.erase(declared) : null;
    }

    /** The type of an assignment target where its declaration says more than the value stored there is typed with. */
    private TypeReference declaredTargetType(final Expression left) {
        if (left instanceof IndexerExpression) {
            final TypeReference array = genericArrayParameterType(((IndexerExpression) left).getTarget());
            return array != null ? array.getElementType() : null;
        }

        final TypeReference array = genericArrayParameterType(left);

        return array != null ? array : fieldTypeSeenThroughReceiver(left);
    }

    /** The declared type of a parameter which is an array of a variable, which a value stored in it may hide. */
    private static TypeReference genericArrayParameterType(final Expression value) {
        final com.strobel.decompiler.ast.Variable variable = value.getUserData(Keys.VARIABLE);

        if (!(value instanceof IdentifierExpression) || variable == null || !variable.isParameter()) {
            return null;
        }

        final ParameterDefinition parameter = variable.getOriginalParameter();
        final TypeReference type = parameter != null ? parameter.getParameterType() : null;

        return type != null && type.isArray() && type.getElementType().isGenericParameter() ? type : null;
    }

    /**
     * The type of a field naming variables of its class, as its parameterized receiver states it: a field declared
     * {@code Pair<V, K>} on a {@code Pair<V, K>} holds a {@code Pair<K, V>}.  Each variable is replaced once, as the
     * arguments of the receiver may name the same variables in another order.
     */
    private TypeReference fieldTypeSeenThroughReceiver(final Expression left) {
        if (!(left instanceof MemberReferenceExpression)) {
            return null;
        }

        final Object member = left.getUserData(Keys.MEMBER_REFERENCE);
        final FieldDefinition field = member instanceof FieldReference ? ((FieldReference) member).resolve() : null;

        if (field == null || field.isStatic() || !(field.getFieldType() instanceof IGenericInstance)) {
            return null;
        }

        final ResolveResult receiver = _resolver.apply(((MemberReferenceExpression) left).getTarget());
        final TypeReference receiverType = receiver != null ? receiver.getType() : null;

        if (receiverType != null && !field.getDeclaringType().getInternalName().equals(receiverType.getInternalName())) {
            // Elsewhere than on this, a type given without arguments is raw and says nothing.
            return receiverType instanceof IGenericInstance ||
                   ((MemberReferenceExpression) left).getTarget() instanceof ThisReferenceExpression
                   ? inheritedFieldType(field, receiverType)
                   : null;
        }

        return receiverType instanceof IGenericInstance
               ? reorderedFieldType(field, (IGenericInstance) receiverType)
               : null;
    }

    /** The type of a field whose arguments are variables of its class, as those of the receiver replace them. */
    private static TypeReference reorderedFieldType(final FieldDefinition field, final IGenericInstance receiverType) {
        final List<GenericParameter> variables = field.getDeclaringType().getGenericParameters();
        final List<TypeReference> bindings = receiverType.getTypeArguments();
        final List<TypeReference> declared = ((IGenericInstance) field.getFieldType()).getTypeArguments();

        // A nested class of a generic class is generic without arguments of its own.
        if (declared.isEmpty() || variables.size() != bindings.size()) {
            return null;
        }

        final TypeReference[] seen = new TypeReference[declared.size()];

        for (int i = 0; i < seen.length; i++) {
            final TypeReference argument = declared.get(i);
            final int index = argument.isGenericParameter() ? indexOfVariable(variables, argument) : -1;

            if (index < 0) {
                return null;
            }

            seen[i] = bindings.get(index);
        }

        final TypeDefinition fieldClass = field.getFieldType().resolve();

        return fieldClass != null ? fieldClass.makeGenericType(seen) : null;
    }

    /** The type of an inherited field, with the arguments which a subclass gives for the variables it names. */
    private static TypeReference inheritedFieldType(final FieldDefinition field, final TypeReference receiverType) {
        final TypeReference declaring = MetadataHelper.asSuper(field.getDeclaringType(), receiverType);

        return declaring instanceof IGenericInstance && !isOwnParameters((IGenericInstance) declaring) && field.getFieldType().containsGenericParameters()
               ? TypeSubstitutionVisitor.instance().visit(
                   field.getFieldType(),
                   MetadataHelper.getGenericSubTypeMappings(field.getDeclaringType(), declaring)
               )
               : null;
    }

    /** Tells whether a supertype is given the variables of the same names, which leaves its members as declared. */
    private static boolean isOwnParameters(final IGenericInstance supertype) {
        final List<TypeReference> arguments = supertype.getTypeArguments();
        final List<GenericParameter> parameters = ((TypeReference) supertype).resolve().getGenericParameters();

        for (int i = 0; i < arguments.size(); i++) {
            if (!arguments.get(i).isGenericParameter() ||
                !arguments.get(i).getSimpleName().equals(parameters.get(i).getName())) {

                return false;
            }
        }

        return true;
    }

    private static int indexOfVariable(final List<GenericParameter> variables, final TypeReference variable) {
        for (int i = 0; i < variables.size(); i++) {
            if (variables.get(i).getName().equals(variable.getSimpleName())) {
                return i;
            }
        }

        return -1;
    }

    /** The type which the declaration of an instance method or field states for its value. */
    private static TypeReference declaredType(final Object member) {

        if (member instanceof MethodReference) {
            final MethodDefinition method = ((MethodReference) member).resolve();
            return method != null && !method.isStatic() ? method.getReturnType() : null;
        }

        if (member instanceof FieldReference) {
            final FieldDefinition field = ((FieldReference) member).resolve();
            return field != null && !field.isStatic() ? field.getFieldType() : null;
        }

        return null;
    }

    @Override
    public Void visitLambdaExpression(final LambdaExpression node, final Void data) {
        super.visitLambdaExpression(node, data);
        stateInterfaceWherePassedRaw(node);
        return null;
    }

    @Override
    public Void visitMethodGroupExpression(final MethodGroupExpression node, final Void data) {
        super.visitMethodGroupExpression(node, data);
        stateInterfaceWherePassedRaw(node);
        return null;
    }

    private void stateInterfaceWherePassedRaw(final Expression node) {
        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);
        if (astBuilder == null) {
            return;
        }

        TypeReference required = isPassedRaw(node) ? requiredInterface(node) : null;

        if (required == null && lacksFunctionalTarget(node)) {
            required = interfaceOf(node);
        }

        if (required != null) {
            final AstType castType = astBuilder.convertType(required);

            node.replaceWith(function -> new CastExpression(castType, node));
        }
    }

    /**
     * Tells whether a function is used where no functional interface is expected of it, as happens once the local which
     * held it is inlined there.
     */
    private boolean lacksFunctionalTarget(final Expression function) {
        Expression value = function;

        while (value.getParent() instanceof ParenthesizedExpression || value.getParent() instanceof ConditionalExpression) {
            value = (Expression) value.getParent();
        }

        final AstNode parent = value.getParent();

        if (parent instanceof BinaryOperatorExpression || parent instanceof InstanceOfExpression ||
            parent instanceof SynchronizedStatement) {

            return true;
        }

        final TypeReference target = targetTypeOf(value);

        if (target == null) {
            return false;
        }

        return !mayTakeFunction(target);
    }

    private static boolean mayTakeFunction(final TypeReference type) {
        if (type.isGenericParameter() || type.isWildcardType()) {
            return true;
        }

        if (type.isArray()) {
            return false;
        }

        final TypeDefinition definition = type.resolve();

        return definition == null || FunctionalInterfaceDescriptors.isFunctional(definition);
    }

    /** Returns the type which the place of a value expects of it, or {@code null} if it is unknown. */
    private TypeReference targetTypeOf(final Expression value) {
        final AstNode parent = value.getParent();

        if (parent instanceof CastExpression) {
            return ((CastExpression) parent).getType().toTypeReference();
        }

        if (parent instanceof InvocationExpression || parent instanceof ObjectCreationExpression) {
            return parameterTypeOf((Expression) parent, value);
        }

        if (parent instanceof AssignmentExpression) {
            return assignedTypeOf((AssignmentExpression) parent, value);
        }

        if (parent instanceof VariableInitializer) {
            return initializedTypeOf(parent.getParent());
        }

        if (parent instanceof ArrayInitializerExpression) {
            return elementTypeOf((ArrayInitializerExpression) parent);
        }

        return parent instanceof ReturnStatement || parent instanceof LambdaExpression ? returnTypeOf(value) : null;
    }

    private TypeReference assignedTypeOf(final AssignmentExpression assignment, final Expression value) {
        final Expression left = assignment.getLeft();

        if (left == value) {
            return null;
        }

        final TypeReference declared = declaredTargetType(left);
        final ResolveResult result = declared == null ? _resolver.apply(left) : null;

        return result != null ? result.getType() : declared;
    }

    private static TypeReference initializedTypeOf(final AstNode declaration) {
        if (declaration instanceof VariableDeclarationStatement) {
            return ((VariableDeclarationStatement) declaration).getType().toTypeReference();
        }

        return declaration instanceof FieldDeclaration
               ? ((FieldDeclaration) declaration).getReturnType().toTypeReference()
               : null;
    }

    private static TypeReference elementTypeOf(final ArrayInitializerExpression initializer) {
        final ArrayCreationExpression creation = firstOrDefault(ofType(initializer.getAncestors(), ArrayCreationExpression.class));

        return creation != null && creation.getAdditionalArraySpecifiers().hasSingleElement()
               ? creation.getType().toTypeReference()
               : null;
    }

    private static TypeReference returnTypeOf(final Expression value) {
        final AstNode function = firstOrDefault(
            value.getAncestors(),
            Predicates.or(
                Predicates.<AstNode>instanceOf(MethodDeclaration.class),
                Predicates.<AstNode>instanceOf(LambdaExpression.class)
            )
        );

        if (function instanceof MethodDeclaration) {
            return ((MethodDeclaration) function).getReturnType().toTypeReference();
        }

        final DynamicCallSite callSite = function != null ? function.getUserData(Keys.DYNAMIC_CALL_SITE) : null;

        return callSite != null
               ? ((IMethodSignature) callSite.getBootstrapArguments().get(2)).getReturnType()
               : null;
    }

    /**
     * Returns the type of the parameter an argument is passed to, as the receiver of the call states it.  A constructor
     * may take more parameters than are written, such as the outer instance, so the argument may belong to any of as
     * many parameters from its position on: one which takes a function is then preferred.
     */
    private TypeReference parameterTypeOf(final Expression call, final Expression argument) {
        final Object member = call.getUserData(Keys.MEMBER_REFERENCE);
        final MethodDefinition method = member instanceof MethodReference ? ((MethodReference) member).resolve() : null;

        if (method == null) {
            return null;
        }

        final boolean isCreation = call instanceof ObjectCreationExpression;
        final Iterable<Expression> arguments = isCreation ? ((ObjectCreationExpression) call).getArguments()
                                                          : ((InvocationExpression) call).getArguments();

        int index = -1;
        int count = 0;

        for (final Expression other : arguments) {
            if (other == argument) {
                index = count;
            }
            ++count;
        }

        final List<ParameterDefinition> parameters = method.getParameters();

        if (index < 0 || index >= parameters.size()) {
            return null;
        }

        final Expression receiver = receiverOf(call);
        final ResolveResult result = receiver != null ? _resolver.apply(receiver) : null;
        final TypeReference owner = result != null ? result.getType() : null;
        final int last = Math.min(parameters.size() - 1, index + Math.max(0, parameters.size() - count));

        TypeReference type = seenThrough(method, owner, index);

        for (int i = index + 1; i <= last && !mayTakeFunction(type); i++) {
            type = seenThrough(method, owner, i);
        }

        return type;
    }

    private static TypeReference seenThrough(final MethodDefinition method, final TypeReference owner, final int index) {
        final TypeReference declared = method.getParameters().get(index).getParameterType();

        if (owner != null && MetadataHelper.isRawType(owner)) {
            return MetadataHelper.erase(declared);
        }

        final MethodReference seen = LambdaToAnonymousClassTransform.asMemberOf(method, owner);

        return seen != null ? seen.getParameters().get(index).getParameterType() : declared;
    }

    /** Returns the expression whose type states the type arguments a called method is seen with, or {@code null}. */
    private static Expression receiverOf(final Expression call) {
        if (call instanceof ObjectCreationExpression) {
            return call;
        }

        final Expression target = ((InvocationExpression) call).getTarget();

        return target instanceof MemberReferenceExpression ? ((MemberReferenceExpression) target).getTarget() : null;
    }

    /** Returns the interface which a lambda or a method reference implements, with its type arguments where known. */
    private static TypeReference interfaceOf(final Expression function) {
        final DynamicCallSite callSite = function.getUserData(Keys.DYNAMIC_CALL_SITE);

        if (callSite == null) {
            return function.getUserData(Keys.TYPE_REFERENCE);
        }

        final TypeReference parameterized = parameterizedInterface(callSite);

        return parameterized != null ? parameterized
                                     : MetadataHelper.erase(callSite.getMethodType().getReturnType());
    }

    /** Tells whether a function is stated to be of a raw interface, by its variable or by the receiver it is passed to. */
    private boolean isPassedRaw(final Expression function) {
        final AstNode parent = function.getParent();

        if (parent instanceof VariableInitializer && parent.getParent() instanceof VariableDeclarationStatement) {
            return isWrittenRaw(((VariableDeclarationStatement) parent.getParent()).getType());
        }

        if (!(parent instanceof InvocationExpression)) {
            return false;
        }

        final Expression target = ((InvocationExpression) parent).getTarget();

        return target instanceof MemberReferenceExpression &&
               isRawValue(((MemberReferenceExpression) target).getTarget()) ||
               function instanceof MethodGroupExpression && startsChain((InvocationExpression) parent);
    }

    /**
     * Tells whether a call of a static generic method is the receiver of another: nothing but its arguments then binds
     * its variables, which a method reference does not do, as in {@code comparingInt(map::get).reversed()}.
     */
    private static boolean startsChain(final InvocationExpression call) {
        final Object member = call.getUserData(Keys.MEMBER_REFERENCE);
        final MethodDefinition method = member instanceof MethodReference ? ((MethodReference) member).resolve() : null;

        return method != null && method.isStatic() && method.isGenericMethod() &&
               call.getParent() instanceof MemberReferenceExpression &&
               call.getParent().getParent() instanceof InvocationExpression;
    }

    /** Tells whether a variable is raw, or a value is what calls on such a variable hand on. */
    private boolean isRawValue(final Expression value) {
        if (value instanceof InvocationExpression) {
            final Expression target = ((InvocationExpression) value).getTarget();

            if (!(target instanceof MemberReferenceExpression) ||
                !isRawValue(((MemberReferenceExpression) target).getTarget())) {

                return false;
            }
        }
        else if (!(value instanceof IdentifierExpression)) {
            return false;
        }

        final ResolveResult result = _resolver.apply(value);
        final TypeReference type = result != null ? result.getType() : null;

        return type != null && (type.isGenericDefinition() || MetadataHelper.isRawType(type));
    }

    /**
     * Returns the parameterization of its interface which a lambda needs for its parameters to have the types its body
     * uses them as, or {@code null} if the raw interface gives them those types.
     */
    private static TypeReference requiredInterface(final Expression function) {
        final DynamicCallSite callSite = function.getUserData(Keys.DYNAMIC_CALL_SITE);

        if (callSite == null) {
            return null;
        }

        // A lambda comes from a metafactory, whose first and third arguments are the signatures of its interface.
        final IMethodSignature erased = (IMethodSignature) callSite.getBootstrapArguments().get(0);
        final IMethodSignature instantiated = (IMethodSignature) callSite.getBootstrapArguments().get(2);

        return narrows(erased, instantiated) ? parameterizedInterface(callSite) : null;
    }

    private static TypeReference parameterizedInterface(final DynamicCallSite callSite) {
        // A lambda comes from a metafactory, whose first and third arguments are the signatures of its interface.
        final IMethodSignature erased = (IMethodSignature) callSite.getBootstrapArguments().get(0);
        final IMethodSignature instantiated = (IMethodSignature) callSite.getBootstrapArguments().get(2);
        final TypeDefinition definition = callSite.getMethodType().getReturnType().resolve();

        if (definition == null || !definition.isGenericDefinition()) {
            return null;
        }

        // The method may be inherited, and is then seen with the variables which the interface gives its parent.
        final MethodReference method = LambdaToAnonymousClassTransform.asMemberOf(
            LambdaToAnonymousClassTransform.findFunctionMethod(
                LambdaToAnonymousClassTransform.abstractMethods(definition, callSite.getMethodName(), erased),
                erased
            ),
            definition
        );

        return method != null ? parameterize(definition, method, instantiated) : null;
    }

    private static boolean narrows(final IMethodSignature erased, final IMethodSignature instantiated) {
        final List<ParameterDefinition> from = erased.getParameters();
        final List<ParameterDefinition> to = instantiated.getParameters();

        for (int i = 0; i < from.size(); i++) {
            if (!MetadataHelper.isSameType(from.get(i).getParameterType(), to.get(i).getParameterType())) {
                return true;
            }
        }

        return false;
    }

    private static TypeReference parameterize(
        final TypeDefinition definition,
        final MethodReference method,
        final IMethodSignature instantiated) {

        final List<GenericParameter> variables = definition.getGenericParameters();
        final TypeReference[] arguments = new TypeReference[variables.size()];
        final List<ParameterDefinition> declared = method.getParameters();
        final List<ParameterDefinition> actual = instantiated.getParameters();

        for (int i = 0; i < declared.size(); i++) {
            bind(arguments, variables, declared.get(i).getParameterType(), actual.get(i).getParameterType());
        }

        bind(arguments, variables, method.getReturnType(), instantiated.getReturnType());

        return ArrayUtilities.contains(arguments, null) ? null : definition.makeGenericType(arguments);
    }

    private static void bind(
        final TypeReference[] arguments,
        final List<GenericParameter> variables,
        final TypeReference declared,
        final TypeReference actual) {

        final int index = variables.indexOf(declared);

        if (index >= 0) {
            arguments[index] = actual;
        }
    }

    private static boolean isWrittenRaw(final AstType type) {
        if (!(type instanceof SimpleType) || !((SimpleType) type).getTypeArguments().isEmpty()) {
            return false;
        }

        final TypeReference reference = type.toTypeReference();
        final TypeDefinition definition = reference != null ? reference.resolve() : null;

        return definition != null && definition.isGenericType();
    }

private boolean addCastForAssignment(final AstNode left, final Expression right) {
        final ResolveResult targetResult = _resolver.apply(left);

        if (targetResult == null || targetResult.getType() == null) {
            return false;
        }

        final ResolveResult valueResult = _resolver.apply(right);

        if (valueResult == null || valueResult.getType() == null) {
            return false;
        }

        if (isUnnameableInStaticContext(targetResult.getType())) {
            return false;
        }

        if (castToArrayOfVariable(targetResult.getType(), right) ||
            castToOtherVariable(targetResult.getType(), valueResult.getType(), right)) {

            return true;
        }

        final TypeReference unboxedTargetType = MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(targetResult.getType());
        final TypeReference erasedType = erasedThroughRawReceiver(right);
        final TypeReference valueType = erasedType != null ? erasedType
                                                           : takenType(targetResult.getType(), right, valueResult.getType());

        if (right instanceof PrimitiveExpression &&
            TypeUtilities.isValidPrimitiveLiteralAssignment(unboxedTargetType, ((PrimitiveExpression) right).getValue())) {

            return false;
        }

        final ConversionType conversionType = MetadataHelper.getConversionType(targetResult.getType(), valueType);

        AstNode replacement = null;

        if (choosesFunction(right) && branchesFit(MetadataHelper.erase(targetResult.getType()), (ConditionalExpression) right)) {

            return false;
        }

        if (conversionType == ConversionType.EXPLICIT || conversionType == ConversionType.EXPLICIT_TO_UNBOXED) {
            final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

            if (astBuilder == null) {
                return false;
            }

            final ConvertTypeOptions convertTypeOptions = new ConvertTypeOptions();

            convertTypeOptions.setAllowWildcards(false);

            // A primitive becomes a wrapper of another type by widening to the primitive: (long) 3 is boxed, (Long) 3 is not allowed.
            final boolean widensBeforeBoxing = valueType.isPrimitive() && unboxedTargetType.isPrimitive();
            final AstType castToType = astBuilder.convertType(widensBeforeBoxing ? unboxedTargetType : targetResult.getType(), convertTypeOptions);

            replacement = right.replaceWith(
                e -> new CastExpression(castToType, right)
            );
        }
        else if (conversionType == ConversionType.NONE) {
            if (valueType.getSimpleType() == JvmType.Boolean &&
                targetResult.getType().getSimpleType() != JvmType.Boolean &&
                targetResult.getType().getSimpleType().isNumeric()) {

                replacement = convertBooleanToNumeric(right);

                if (targetResult.getType().getSimpleType().bitWidth() < 32) {
                    final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

                    if (astBuilder != null) {
                        replacement = replacement.replaceWith(
                            input -> new CastExpression(astBuilder.convertType(targetResult.getType()), (Expression) input)
                        );
                    }
                }
            }
            else if (targetResult.getType().getSimpleType() == JvmType.Boolean &&
                     valueType.getSimpleType() != JvmType.Boolean &&
                     valueType.getSimpleType().isNumeric()) {

                replacement = convertNumericToBoolean(right, valueType);
            }
            else {
                final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

                if (astBuilder != null) {
                    replacement = right.replaceWith(
                        input -> new CastExpression(astBuilder.convertType(BuiltinTypes.Object), right)
                    );
                }
            }
        }

        if (replacement != null) {
            recurse(replacement);
            return true;
        }

        return false;
    }

    /** Tells whether a type is a variable of the class, which a static method cannot name. */
    private boolean isUnnameableInStaticContext(final TypeReference type) {
        final MethodDefinition method = context.getCurrentMethod();

        // A lambda body is static without the code it came from being so.
        return method != null && method.isStatic() && !method.getName().startsWith("lambda$") && type.isGenericParameter() &&
               type instanceof GenericParameter && ((GenericParameter) type).getOwner() instanceof TypeReference;
    }

    /**
     * Writes {@code (T[]) value} where only the erasure of the array is cast to: ECJ checks the class of the array, and
     * the cast to the variable is what lets it be assigned.
     */
    private boolean castToArrayOfVariable(final TypeReference targetType, final Expression value) {
        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

        if (astBuilder == null || !(value instanceof CastExpression) ||
            !targetType.isArray() || !targetType.getElementType().isGenericParameter()) {

            return false;
        }

        final CastExpression cast = (CastExpression) value;
        final TypeReference castType = cast.getType().toTypeReference();

        if (castType == null || !castType.isArray() ||
            !MetadataHelper.isSameType(castType, MetadataHelper.erase(targetType))) {

            return false;
        }

        cast.setType(astBuilder.convertType(targetType));
        return true;
    }

    /** Writes {@code (T) value} for a value of another variable, which ECJ passes on without any check. */
    private boolean castToOtherVariable(final TypeReference targetType, final TypeReference valueType, final Expression value) {
        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

        if (astBuilder == null || !targetType.isGenericParameter() || !valueType.isGenericParameter() ||
            targetType.getSimpleName().equals(valueType.getSimpleName()) ||
            MetadataHelper.isAssignableFrom(targetType, valueType)) {

            return false;
        }

        value.replaceWith(e -> new CastExpression(astBuilder.convertType(targetType), value));
        return true;
    }

    private static boolean choosesFunction(final Expression value) {
        if (!(value instanceof ConditionalExpression)) {
            return false;
        }

        final ConditionalExpression conditional = (ConditionalExpression) value;

        return isFunction(conditional.getTrueExpression()) || isFunction(conditional.getFalseExpression());
    }

    /** Tells whether what a conditional chooses besides functions can be assigned to the target as it is. */
    private boolean branchesFit(final TypeReference target, final ConditionalExpression conditional) {
        return branchFits(target, conditional.getTrueExpression()) && branchFits(target, conditional.getFalseExpression());
    }

    private boolean branchFits(final TypeReference target, final Expression branch) {
        if (branch instanceof ConditionalExpression) {
            return branchesFit(target, (ConditionalExpression) branch);
        }

        if (isFunction(branch)) {
            return true;
        }

        final ResolveResult result = _resolver.apply(branch);

        return result != null && result.getType() != null &&
               MetadataHelper.isAssignableFrom(target, MetadataHelper.erase(result.getType()));
    }

    private static boolean isFunction(final Expression value) {
        return value instanceof LambdaExpression || value instanceof MethodGroupExpression || choosesFunction(value);
    }

    private TypeReference takenType(final TypeReference targetType, final Expression value, final TypeReference valueType) {
        if (isCapturedFromBelow(targetType, value)) {
            return BuiltinTypes.Object;
        }

        final TypeReference passedType = typeOfInferringArgument(targetType, value);

        return passedType != null ? passedType : valueType;
    }

    /**
     * A method which returns what its own type variable is bound to by an argument, such as
     * {@code Objects.requireNonNull}, gives back the type of that argument: where a type variable of the
     * caller is expected, javac cannot infer it from the target, and the cast which the bytecode does not
     * show is needed.  Returns the type of such an argument, or {@code null}.
     */
    private TypeReference typeOfInferringArgument(final TypeReference targetType, final Expression value) {
        if (!targetType.isGenericParameter() || !(value instanceof InvocationExpression)) {
            return null;
        }

        final MethodDefinition method = definitionOf((InvocationExpression) value);

        if (method == null || !isOwnVariable(method, method.getReturnType())) {
            return null;
        }

        final Iterator<ParameterDefinition> parameters = method.getParameters().iterator();

        for (final Expression argument : ((InvocationExpression) value).getArguments()) {
            if (!parameters.hasNext()) {
                break;
            }

            if (method.getReturnType().getSimpleName().equals(parameters.next().getParameterType().getSimpleName())) {
                final TypeReference type = unassignableType(targetType, argument);

                if (type != null) {
                    return type;
                }
            }
        }

        return null;
    }

    /** The type of a value which the target does not take, unless javac would type it to suit the target. */
    private TypeReference unassignableType(final TypeReference targetType, final Expression value) {
        if (value instanceof InvocationExpression || value instanceof NullReferenceExpression) {
            return null;
        }

        final ResolveResult result = _resolver.apply(value);
        final TypeReference type = result != null ? result.getType() : null;

        return type != null && !MetadataHelper.isAssignableFrom(targetType, type) ? type : null;
    }

    /**
     * What a receiver such as {@code Constructor<? super T>} returns by its variable is a capture to javac,
     * which is no {@code T}, although it is bounded by it.
     */
    private boolean isCapturedFromBelow(final TypeReference targetType, final Expression value) {
        if (!targetType.isGenericParameter() || !(value instanceof InvocationExpression)) {
            return false;
        }

        final MethodDefinition method = definitionOf((InvocationExpression) value);
        final Expression target = ((InvocationExpression) value).getTarget();

        if (method == null || !method.getReturnType().isGenericParameter() ||
            !(target instanceof MemberReferenceExpression) || ((MemberReferenceExpression) target).getTarget().isNull()) {

            return false;
        }

        final ResolveResult receiver = _resolver.apply(((MemberReferenceExpression) target).getTarget());
        final TypeReference type = receiver != null ? receiver.getType() : null;

        if (!(type instanceof IGenericInstance) ||
            !type.getInternalName().equals(method.getDeclaringType().getInternalName())) {

            return false;
        }

        final List<GenericParameter> variables = method.getDeclaringType().getGenericParameters();
        final List<TypeReference> arguments = ((IGenericInstance) type).getTypeArguments();

        for (int i = 0; i < Math.min(variables.size(), arguments.size()); i++) {
            if (variables.get(i).getName().equals(method.getReturnType().getSimpleName())) {
                return arguments.get(i).isWildcardType() && arguments.get(i).hasSuperBound();
            }
        }

        return false;
    }

    private static MethodDefinition definitionOf(final InvocationExpression invocation) {
        final Object member = invocation.getUserData(Keys.MEMBER_REFERENCE);
        return member instanceof MethodReference ? ((MethodReference) member).resolve() : null;
    }

    private static boolean isOwnVariable(final MethodDefinition method, final TypeReference type) {
        return type.isGenericParameter() &&
               any(method.getGenericParameters(), p -> p.getName().equals(type.getSimpleName()));
    }

    /**
     * Names the unchecked exception which a method throws as a type variable that no argument fixes.  javac
     * infers it by itself only from Java 8 on: before, the variable is bound to {@code Throwable}, and the call
     * is reported to leave that unhandled.
     */
    @Override
    public Void visitInvocationExpression(final InvocationExpression node, final Void data) {
        super.visitInvocationExpression(node, data);

        final MethodDefinition method = definitionOf(node);

        if (method == null) {
            return null;
        }

        castUnrecordedArguments(node, method);

        if (!(node.getTarget() instanceof MemberReferenceExpression)) {
            return null;
        }

        rawWildcardReceiver(node, method, (MemberReferenceExpression) node.getTarget());
        rawWildcardCasts(node, method);

        if (method.getGenericParameters().size() != 1) {
            return null;
        }

        final GenericParameter variable = method.getGenericParameters().get(0);
        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);
        final MemberReferenceExpression target = (MemberReferenceExpression) node.getTarget();
        final String bound = MetadataHelper.erase(variable).getInternalName();

        if (astBuilder == null || !target.getTypeArguments().isEmpty() || !isThrownOnly(method, variable.getName()) ||
            !("java/lang/Throwable".equals(bound) || "java/lang/Exception".equals(bound)) ||
            target.getTarget().isNull() && !method.isStatic()) {

            return null;
        }

        if (target.getTarget().isNull()) {
            final ConvertTypeOptions options = new ConvertTypeOptions();

            options.setIncludeTypeArguments(false);
            options.setIncludeTypeParameterDefinitions(false);
            target.setTarget(new TypeReferenceExpression(node.getOffset(), astBuilder.convertType(method.getDeclaringType(), options)));
        }

        final ConvertTypeOptions options = new ConvertTypeOptions();

        options.setAllowWildcards(false);
        final MetadataParser parser = new MetadataParser(context.getCurrentType().getResolver());

        target.getTypeArguments().add(astBuilder.convertType(parser.parseTypeDescriptor("java/lang/RuntimeException"), options));

        return null;
    }

    /**
     * Adds casts which erasure left no trace of in the bytecode, to arguments javac would not take for what the
     * called method declares.
     */
    private void castUnrecordedArguments(final InvocationExpression node, final MethodDefinition method) {
        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

        if (astBuilder == null) {
            return;
        }

        final Iterator<ParameterDefinition> parameters = method.getParameters().iterator();

        for (final Expression argument : toList(node.getArguments())) {
            if (!parameters.hasNext()) {
                break;
            }

            castUnrecordedArgument(node, method, argument, parameters.next().getParameterType(), astBuilder);
        }
    }

    private void castUnrecordedArgument(
        final InvocationExpression node,
        final MethodDefinition method,
        final Expression argument,
        final TypeReference declared,
        final AstBuilder astBuilder) {

        final ResolveResult result = _resolver.apply(argument);
        final TypeReference actual = result != null ? result.getType() : null;
        final TypeReference wanted = actual != null ? unrecordedType(node, method, argument, declared, actual) : null;

        if (wanted != null) {
            final ConvertTypeOptions options = new ConvertTypeOptions();

            options.setIncludeTypeArguments(false);
            options.setIncludeTypeParameterDefinitions(false);

            final AstType type = astBuilder.convertType(wanted, options);

            argument.replaceWith(e -> new CastExpression(type, argument));
        }
    }

    private TypeReference unrecordedType(
        final InvocationExpression node,
        final MethodDefinition method,
        final Expression argument,
        final TypeReference declared,
        final TypeReference actual) {

        if (argument instanceof ClassOfExpression && isBoundedFromBelow(method, declared)) {
            return MetadataHelper.erase(declared);
        }

        return method.isConstructor() ? rawTypeFor(declared, actual)
                                      : variableFor(node, method, declared, actual);
    }

    /**
     * Tells whether a class literal of a generic class is passed for a {@code Class<C>} where another parameter takes a
     * {@code ? super C}: the raw class is then not the C which the other argument allows.
     */
    private static boolean isBoundedFromBelow(final MethodDefinition method, final TypeReference declared) {
        if (!(declared instanceof IGenericInstance)) {
            return false;
        }

        final TypeReference variable = ((IGenericInstance) declared).getTypeArguments().get(0);

        if (!variable.isGenericParameter() || !((GenericParameter) variable).hasExtendsBound() ||
            !(((GenericParameter) variable).getExtendsBound() instanceof IGenericInstance)) {

            return false;
        }

        return any(method.getParameters(), p -> p.getParameterType() instanceof IGenericInstance &&
                                                any(((IGenericInstance) p.getParameterType()).getTypeArguments(),
                                                    t -> t.isWildcardType() && t.hasSuperBound() &&
                                                         variable.getSimpleName().equals(t.getSuperBound().getSimpleName())));
    }

    /** A constructor chained to, taking a {@code Collection<E>}, only takes a {@code List<? extends E>} as a raw one. */
    private static TypeReference rawTypeFor(final TypeReference declared, final TypeReference actual) {
        if (!(declared instanceof IGenericInstance) || !(actual instanceof IGenericInstance) ||
            !declared.containsGenericParameters() ||
            any(((IGenericInstance) declared).getTypeArguments(), TypeReference::isWildcardType) ||
            !any(((IGenericInstance) actual).getTypeArguments(), TypeReference::isWildcardType)) {

            return null;
        }

        return MetadataHelper.erase(declared);
    }

    /**
     * An Object is not taken for a variable which has a bound, such as {@code T extends Comparable<T>}, nor by a method
     * of a receiver which binds the variable from below, such as {@code Function<? super K, V>}.
     */
    private TypeReference variableFor(
        final InvocationExpression node,
        final MethodDefinition method,
        final TypeReference declared,
        final TypeReference actual) {

        if (!declared.isGenericParameter() || !BuiltinTypes.Object.isEquivalentTo(actual)) {
            return null;
        }

        final GenericParameter variable = (GenericParameter) declared;

        if (variable.getOwner() instanceof MethodReference) {
            final TypeReference bound = MetadataHelper.erase(variable);

            return BuiltinTypes.Object.isEquivalentTo(bound) ? null : bound;
        }

        if (!(node.getTarget() instanceof MemberReferenceExpression)) {
            return null;
        }

        final ResolveResult receiver = _resolver.apply(((MemberReferenceExpression) node.getTarget()).getTarget());
        final TypeReference type = receiver != null ? receiver.getType() : null;

        if (!(type instanceof IGenericInstance)) {
            return null;
        }

        final int index = indexOfVariable(method.getDeclaringType().getGenericParameters(), variable);
        final List<TypeReference> arguments = ((IGenericInstance) type).getTypeArguments();

        if (index < 0 || index >= arguments.size() || !arguments.get(index).isWildcardType() ||
            !arguments.get(index).hasSuperBound()) {

            return null;
        }

        final TypeReference bound = arguments.get(index).getSuperBound();

        return bound.isGenericParameter() ? bound : null;
    }

    /**
     * javac takes nothing for what a receiver such as {@code Adapter<?>} declares by its variable, so the
     * value can only be passed to the raw type.  The bytecode does not show the cast which did so.
     */
    private void rawWildcardReceiver(
        final InvocationExpression node,
        final MethodDefinition method,
        final MemberReferenceExpression target) {

        final Expression receiver = target.getTarget();
        final ResolveResult result = receiver.isNull() ? null : _resolver.apply(receiver);
        final TypeReference type = result != null ? result.getType() : null;
        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

        if (astBuilder == null || !(type instanceof IGenericInstance) || method.isStatic() ||
            !type.getInternalName().equals(method.getDeclaringType().getInternalName()) ||
            !passesValueToWildcard(node, method, ((IGenericInstance) type).getTypeArguments())) {

            return;
        }

        final ConvertTypeOptions options = new ConvertTypeOptions();

        options.setIncludeTypeArguments(false);
        options.setIncludeTypeParameterDefinitions(false);

        final AstType rawType = astBuilder.convertType(method.getDeclaringType(), options);

        receiver.replaceWith(e -> new CastExpression(rawType, receiver));
    }

    private static boolean passesValueToWildcard(
        final InvocationExpression node,
        final MethodDefinition method,
        final List<TypeReference> typeArguments) {

        final List<GenericParameter> variables = method.getDeclaringType().getGenericParameters();
        final Iterator<ParameterDefinition> parameters = method.getParameters().iterator();

        for (final Expression argument : node.getArguments()) {
            final TypeReference declared = parameters.hasNext() ? parameters.next().getParameterType() : null;

            if (!(argument instanceof NullReferenceExpression) && isClassVariable(declared) &&
                isUnboundedBelow(declared.getSimpleName(), variables, typeArguments)) {

                return true;
            }
        }

        return false;
    }

    /** A variable of the method is inferred, even where it is named like one of the class. */
    private static boolean isClassVariable(final TypeReference type) {
        return type != null && type.isGenericParameter() &&
               !(((GenericParameter) type).getOwner() instanceof MethodReference);
    }

    /** Tells whether the variable stands for a wildcard which has no bound from below to take a value. */
    private static boolean isUnboundedBelow(
        final String variable,
        final List<GenericParameter> variables,
        final List<TypeReference> typeArguments) {

        for (int i = 0; i < Math.min(variables.size(), typeArguments.size()); i++) {
            final TypeReference typeArgument = typeArguments.get(i);

            if (variables.get(i).getName().equals(variable) &&
                typeArgument.isWildcardType() && !typeArgument.hasSuperBound()) {

                return true;
            }
        }

        return false;
    }

    /**
     * A cast to {@code Adapter<?>} captures a type of its own, which cannot agree with what another argument
     * states for the same variable of the method: javac needs the raw type.
     */
    private void rawWildcardCasts(final InvocationExpression node, final MethodDefinition method) {
        final Iterator<ParameterDefinition> parameters = method.getParameters().iterator();

        for (final Expression argument : node.getArguments()) {
            if (!parameters.hasNext()) {
                break;
            }

            final ParameterDefinition parameter = parameters.next();

            if (argument instanceof CastExpression && isWrittenUnbounded(((CastExpression) argument).getType()) &&
                sharesVariable(method, parameter)) {

                ((SimpleType) ((CastExpression) argument).getType()).getTypeArguments().clear();
            }
        }
    }

    private static boolean isWrittenUnbounded(final AstType type) {
        if (!(type instanceof SimpleType) || ((SimpleType) type).getTypeArguments().isEmpty()) {
            return false;
        }

        for (final AstType argument : ((SimpleType) type).getTypeArguments()) {
            if (!(argument instanceof com.strobel.decompiler.languages.java.ast.WildcardType) || argument.getFirstChild() instanceof AstType) {
                return false;
            }
        }

        return true;
    }

    private static boolean sharesVariable(final MethodDefinition method, final ParameterDefinition parameter) {
        for (final GenericParameter variable : method.getGenericParameters()) {
            final String use = "T" + variable.getName() + ";";

            if (parameter.getParameterType().getSignature().contains(use) &&
                any(method.getParameters(), p -> p != parameter && p.getParameterType().getSignature().contains(use))) {

                return true;
            }
        }

        return false;
    }

    /**
     * Writes a creation raw where an argument of its type would be outside the bounds which the class
     * declares, as with {@code new EnumAdapter<T>(...)} where {@code T} is not known to be an enum.
     */
    @Override
    public Void visitObjectCreationExpression(final ObjectCreationExpression node, final Void data) {
        super.visitObjectCreationExpression(node, data);

        if (!(node.getType() instanceof SimpleType)) {
            return null;
        }

        final SimpleType written = (SimpleType) node.getType();
        final TypeReference type = written.toTypeReference();
        final TypeDefinition definition = type != null ? type.resolve() : null;

        if (definition == null || !(type instanceof IGenericInstance)) {
            return null;
        }

        if (!exceedsBounds(definition.getGenericParameters(), ((IGenericInstance) type).getTypeArguments())) {
            rawWildcardArguments(node);
            return null;
        }

        written.getTypeArguments().clear();

        for (final Expression argument : node.getArguments()) {
            if (argument instanceof CastExpression && ((CastExpression) argument).getType() instanceof SimpleType) {
                ((SimpleType) ((CastExpression) argument).getType()).getTypeArguments().clear();
            }
        }

        return null;
    }

    /**
     * A value typed with a wildcard is no instance of what the named type arguments make of its parameter,
     * so it is passed to the raw type.
     */
    private void rawWildcardArguments(final ObjectCreationExpression node) {
        final Object member = node.getUserData(Keys.MEMBER_REFERENCE);
        final AstBuilder astBuilder = context.getUserData(Keys.AST_BUILDER);

        if (astBuilder == null || !(member instanceof MethodReference)) {
            return;
        }

        final MethodDefinition constructor = ((MethodReference) member).resolve();

        if (constructor == null) {
            return;
        }

        final Iterator<ParameterDefinition> parameters = constructor.getParameters().iterator();

        for (final Expression argument : node.getArguments()) {
            if (!parameters.hasNext()) {
                break;
            }

            final TypeReference declared = parameters.next().getParameterType();
            final ResolveResult result = _resolver.apply(argument);
            final TypeReference actual = result != null ? result.getType() : null;

            // Only a variable or field holds its type: javac infers that of a call or function from the parameter.
            if (isStored(argument) && declared instanceof IGenericInstance && declared.containsGenericParameters() &&
                actual instanceof IGenericInstance &&
                any(((IGenericInstance) actual).getTypeArguments(), TypeReference::isWildcardType)) {

                final ConvertTypeOptions options = new ConvertTypeOptions();

                options.setIncludeTypeArguments(false);
                options.setIncludeTypeParameterDefinitions(false);

                final AstType rawType = astBuilder.convertType(actual, options);

                argument.replaceWith(e -> new CastExpression(rawType, argument));
            }
        }
    }

    private static boolean isStored(final Expression value) {
        Expression current = value;

        while (current instanceof CastExpression || current instanceof ParenthesizedExpression) {
            current = current instanceof CastExpression ? ((CastExpression) current).getExpression()
                                                        : ((ParenthesizedExpression) current).getExpression();
        }

        return current instanceof IdentifierExpression || current instanceof MemberReferenceExpression;
    }

    private static boolean exceedsBounds(final List<GenericParameter> variables, final List<TypeReference> arguments) {
        for (int i = 0; i < Math.min(variables.size(), arguments.size()); i++) {
            final TypeReference argument = arguments.get(i);

            if (argument.isGenericParameter() &&
                !MetadataHelper.isAssignableFrom(MetadataHelper.erase(variables.get(i)), MetadataHelper.erase(argument))) {

                return true;
            }
        }

        return false;
    }

    private static boolean isThrownOnly(final MethodDefinition method, final String variable) {
        final String use = "T" + variable + ";";

        return any(method.getThrownTypes(), t -> t.isGenericParameter() && t.getSimpleName().equals(variable)) &&
               !method.getReturnType().getSignature().contains(use) &&
               !any(method.getParameters(), p -> p.getParameterType().getSignature().contains(use));
    }

    @Override
    public Void visitUnaryOperatorExpression(final UnaryOperatorExpression node, final Void data) {
        super.visitUnaryOperatorExpression(node, data);

        switch (node.getOperator()) {
            case NOT: {
                final Expression operand = node.getExpression();
                final ResolveResult result = _resolver.apply(operand);

                if (result != null &&
                    result.getType() != null &&
                    !TypeUtilities.isBoolean(result.getType()) &&
                    MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(result.getType()).getSimpleType().isNumeric()) {

                    final TypeReference comparandType = MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(result.getType());

                    operand.replaceWith(
                        input -> new BinaryOperatorExpression(
                            operand,
                            BinaryOperatorType.INEQUALITY,
                            new PrimitiveExpression(Expression.MYSTERY_OFFSET, JavaPrimitiveCast.cast(comparandType.getSimpleType(), 0))
                        )
                    );
                }

                break;
            }
        }

        return null;
    }

    @Override
    public Void visitBinaryOperatorExpression(final BinaryOperatorExpression node, final Void data) {
        super.visitBinaryOperatorExpression(node, data);

        switch (node.getOperator()) {
            case EQUALITY:
            case INEQUALITY:
            case GREATER_THAN:
            case GREATER_THAN_OR_EQUAL:
            case LESS_THAN:
            case LESS_THAN_OR_EQUAL:
            case ADD:
            case SUBTRACT:
            case MULTIPLY:
            case DIVIDE:
            case MODULUS:
            case SHIFT_LEFT:
            case SHIFT_RIGHT:
            case UNSIGNED_SHIFT_RIGHT: {
                final Expression left = node.getLeft();
                final Expression right = node.getRight();

                final ResolveResult leftResult = _resolver.apply(left);
                final ResolveResult rightResult = _resolver.apply(right);

                if (leftResult != null &&
                    rightResult != null &&
                    TypeUtilities.isBoolean(leftResult.getType()) ^ TypeUtilities.isBoolean(rightResult.getType())) {

                    if (TypeUtilities.isArithmetic(rightResult.getType())) {
                        convertBooleanToNumeric(left);
                    }
                    else if (TypeUtilities.isArithmetic(leftResult.getType())) {
                        convertBooleanToNumeric(right);
                    }
                }

                break;
            }

            case LOGICAL_AND:
            case LOGICAL_OR: {
                // The bytecode computes booleans as integers, and a combination of them may only be known as one.
                for (final Expression operand : new Expression[] { node.getLeft(), node.getRight() }) {
                    final ResolveResult result = _resolver.apply(operand);

                    if (result != null && result.getType() != null && TypeUtilities.isArithmetic(result.getType())) {
                        convertNumericToBoolean(operand, result.getType());
                    }
                }

                break;
            }

            case BITWISE_AND:
            case BITWISE_OR:
            case EXCLUSIVE_OR:
                final Expression left = node.getLeft();
                final Expression right = node.getRight();

                final ResolveResult leftResult = _resolver.apply(left);
                final ResolveResult rightResult = _resolver.apply(right);

                if (leftResult != null &&
                    leftResult.getType() != null &&
                    rightResult != null &&
                    rightResult.getType() != null &&
                    TypeUtilities.isBoolean(leftResult.getType()) ^ TypeUtilities.isBoolean(rightResult.getType())) {

                    if (TypeUtilities.isBoolean(leftResult.getType()) &&
                        TypeUtilities.isArithmetic(rightResult.getType())) {

                        final TypeReference comparandType = MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(rightResult.getType());

                        if (TRUE_NODE.matches(left)) {
                            ((PrimitiveExpression) left).setValue(JavaPrimitiveCast.cast(comparandType.getSimpleType(), 1));
                        }
                        else if (FALSE_NODE.matches(left)) {
                            ((PrimitiveExpression) left).setValue(JavaPrimitiveCast.cast(comparandType.getSimpleType(), 0));
                        }
                        else {
                            convertBooleanToNumeric(left);
                        }
                    }
                    else if (TypeUtilities.isArithmetic(leftResult.getType())) {
                        final TypeReference comparandType = MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(leftResult.getType());

                        if (TRUE_NODE.matches(right)) {
                            ((PrimitiveExpression) right).setValue(JavaPrimitiveCast.cast(comparandType.getSimpleType(), 1));
                        }
                        else if (FALSE_NODE.matches(right)) {
                            ((PrimitiveExpression) right).setValue(JavaPrimitiveCast.cast(comparandType.getSimpleType(), 0));
                        }
                        else {
                            convertBooleanToNumeric(right);
                        }
                    }
                }
                else {
                    final TypeReference expectedType = TypeUtilities.getExpectedTypeByParent(_resolver, node);

                    if (expectedType != null && TypeUtilities.isBoolean(expectedType)) {
                        final ResolveResult result = _resolver.apply(node);

                        if (result != null &&
                            result.getType() != null &&
                            TypeUtilities.isArithmetic(result.getType())) {

                            convertNumericToBoolean(node, result.getType());
                        }
                    }
                }

                break;
        }

        return null;
    }

    @Override
    public Void visitIfElseStatement(final IfElseStatement node, final Void data) {
        super.visitIfElseStatement(node, data);

        final Expression condition = node.getCondition();
        final ResolveResult conditionResult = _resolver.apply(condition);

        if (conditionResult != null &&
            TypeUtilities.isArithmetic(conditionResult.getType())) {

            convertNumericToBoolean(condition, conditionResult.getType());
        }

        return null;
    }

    @Override
    public Void visitConditionalExpression(final ConditionalExpression node, final Void data) {
        super.visitConditionalExpression(node, data);

        final Expression condition = node.getCondition();
        final ResolveResult conditionResult = _resolver.apply(condition);

        if (conditionResult != null &&
            TypeUtilities.isArithmetic(conditionResult.getType())) {

            convertNumericToBoolean(condition, conditionResult.getType());
        }

        final ResolveResult trueResult = _resolver.apply(node.getTrueExpression());
        final ResolveResult falseResult = _resolver.apply(node.getFalseExpression());
        final TypeReference trueType = trueResult != null ? trueResult.getType() : null;
        final TypeReference falseType = falseResult != null ? falseResult.getType() : null;

        if (trueType != null && falseType != null &&
            trueType.isPrimitive() && falseType.isPrimitive()) {

            convertBooleanBranch(node.getTrueExpression(), trueType, falseType);
            convertBooleanBranch(node.getFalseExpression(), falseType, trueType);
        }

        return null;
    }

    private void convertBooleanBranch(final Expression branch, final TypeReference branchType, final TypeReference otherType) {
        if (TypeUtilities.isBoolean(branchType) && TypeUtilities.isArithmetic(otherType)) {
            convertBooleanToNumeric(branch);
        }
    }

    private Expression convertNumericToBoolean(final Expression node, final TypeReference type) {
        return node.replaceWith(
            input -> new BinaryOperatorExpression(
                node,
                BinaryOperatorType.INEQUALITY,
                new PrimitiveExpression(
                    Expression.MYSTERY_OFFSET,
                    JavaPrimitiveCast.cast(
                        MetadataHelper.getUnderlyingPrimitiveTypeOrSelf(type)
                                      .getSimpleType(),
                        0
                    )
                )
            )
        );
    }

    private Expression convertBooleanToNumeric(final Expression operand) {
        final boolean invert;

        Expression e = operand;

        if (e instanceof UnaryOperatorExpression &&
            ((UnaryOperatorExpression) e).getOperator() == UnaryOperatorType.NOT) {

            final Expression inner = ((UnaryOperatorExpression) e).getExpression();

            inner.remove();
            e.replaceWith(inner);
            e = inner;
            invert = true;
        }
        else {
            invert = false;
        }

        return e.replaceWith(
            input -> new ConditionalExpression(
                (Expression) input,
                new PrimitiveExpression(Expression.MYSTERY_OFFSET, invert ? 0 : 1),
                new PrimitiveExpression(Expression.MYSTERY_OFFSET, invert ? 1 : 0)
            )
        );
    }

    private void recurse(final AstNode replacement) {
        final AstNode parent = replacement.getParent();
        final AstNode toRecurse = parent != null ? parent : replacement;

        if (_stack.contains(toRecurse)) {
            return;
        }

        _stack.addFirst(toRecurse);

        try {
            toRecurse.acceptVisitor(this, null);
        }
        finally {
            _stack.removeFirst();
        }
    }
}
