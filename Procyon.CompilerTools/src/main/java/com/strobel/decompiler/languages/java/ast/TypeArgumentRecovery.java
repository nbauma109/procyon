/*
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 */

package com.strobel.decompiler.languages.java.ast;

import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.assembler.metadata.DynamicCallSite;
import com.strobel.assembler.metadata.GenericParameter;
import com.strobel.assembler.metadata.ICompoundType;
import com.strobel.assembler.metadata.IGenericInstance;
import com.strobel.assembler.metadata.IMethodSignature;
import com.strobel.assembler.metadata.MetadataHelper;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.MethodReference;
import com.strobel.assembler.metadata.ParameterDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.assembler.metadata.TypeSubstitutionVisitor;
import com.strobel.decompiler.ast.Expression;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.strobel.core.CollectionUtilities.all;

/**
 * Finds the type arguments of a generic method or constructor call, which the class file does not record, so that the
 * annotations on them can be written.
 */
final class TypeArgumentRecovery {
    private final AstBuilder _builder;

    TypeArgumentRecovery(final AstBuilder builder) {
        _builder = builder;
    }

    /**
     * Returns all the type arguments of a call, or an empty list if one of them cannot be told.  In order of preference,
     * a type argument is the one which type analysis inferred, the type which the instruction passes where the method
     * declares the variable, or, for a variable which the signature does not mention, its bound.  It is widened until it
     * takes everything which is passed for the variable, and has to be within all the bounds of the variable.  A variable
     * which the expected type of the result names is exactly that one.  All of them have to be accessible to the caller.
     *
     * @param node
     *     The call as it is written, whose arguments may have casts which the instructions do not.
     */
    List<AstType> recover(
        final MethodReference method,
        final Expression call,
        final AstNode node,
        final TypeDefinition caller) {

        final MethodDefinition definition = method != null ? method.resolve() : null;

        if (definition == null) {
            return Collections.emptyList();
        }

        final List<GenericParameter> variables = definition.getGenericParameters();
        final List<TypeReference> inferred = method instanceof IGenericInstance
                                             ? ((IGenericInstance) method).getTypeArguments()
                                             : Collections.<TypeReference>emptyList();
        final List<TypeReference> passed = passedTypes(definition, call);

        applyCasts(passed, node);

        final Map<TypeReference, TypeReference> required = requiredByResult(definition, call);
        final Map<TypeReference, TypeReference> types = new LinkedHashMap<>();

        for (int i = 0; i < variables.size(); i++) {
            final GenericParameter variable = variables.get(i);
            final List<TypeReference> values = passedFor(definition, variable, passed);

            TypeReference type = required.get(variable);

            if (type == null) {
                type = candidateType(definition,
                                     variable,
                                     inferred.size() == variables.size() ? inferred.get(i) : null,
                                     values);
            }

            if (!isWritable(type, definition) || !isAccessible(type, caller)) {
                return Collections.emptyList();
            }

            types.put(variable, type);
        }

        if (!areWithinBounds(types) || !accept(definition, types, passed)) {
            return Collections.emptyList();
        }

        final List<AstType> result = new ArrayList<>();

        for (final TypeReference type : types.values()) {
            result.add(_builder.convertType(type));
        }

        return result;
    }

    /** Returns the type argument of a variable, which may not be one that can be written. */
    private static TypeReference candidateType(
        final MethodDefinition method,
        final GenericParameter variable,
        final TypeReference inferred,
        final List<TypeReference> values) {

        TypeReference type = inferred;

        if (!isWritable(type, method) && !values.isEmpty()) {
            type = values.get(0);
        }

        if (!isWritable(type, method) && !method.getSignature().contains("T" + variable.getName() + ";")) {
            type = MetadataHelper.erase(variable);
        }

        return widen(type, values);
    }

    /**
     * An upcast which is written around an argument gives its type, as far as the compiler is concerned.  Other casts may
     * be provisional ones, which are removed later.
     */
    private static void applyCasts(final List<TypeReference> passed, final AstNode node) {
        final List<com.strobel.decompiler.languages.java.ast.Expression> written = new ArrayList<>();

        for (final com.strobel.decompiler.languages.java.ast.Expression argument :
            node.getChildrenByRole(Roles.ARGUMENT)) {

            written.add(argument);
        }

        // Arguments which are not written, such as an outer instance, come first.
        for (int i = written.size() - 1, j = passed.size() - 1; i >= 0 && j >= 0; i--, j--) {
            if (written.get(i) instanceof CastExpression && passed.get(j) != null) {
                final TypeReference cast = ((CastExpression) written.get(i)).getType().toTypeReference();

                if (cast != null && MetadataHelper.isAssignableFrom(cast, passed.get(j))) {
                    passed.set(j, cast);
                }
            }
        }
    }

    /** Returns the type arguments which the type that the result is used as leaves no choice about. */
    private static Map<TypeReference, TypeReference> requiredByResult(final MethodDefinition method, final Expression call) {
        final Map<TypeReference, TypeReference> required = new LinkedHashMap<>();
        final TypeReference expected = expectedResult(call);
        final TypeDefinition expectedClass = expected instanceof IGenericInstance ? expected.resolve() : null;

        if (expectedClass == null) {
            return required;
        }

        final TypeReference result = MetadataHelper.asSuper(expectedClass, method.getReturnType());

        if (!(result instanceof IGenericInstance)) {
            return required;
        }

        final List<TypeReference> declared = ((IGenericInstance) result).getTypeArguments();
        final List<TypeReference> used = ((IGenericInstance) expected).getTypeArguments();

        for (int i = 0; i < declared.size() && i < used.size(); i++) {
            require(required, method, declared.get(i), used.get(i));
        }

        return required;
    }

    /** Notes the type argument which a variable of the method has to be, if the declared type is one. */
    private static void require(
        final Map<TypeReference, TypeReference> required,
        final MethodDefinition method,
        final TypeReference declared,
        final TypeReference used) {

        for (final GenericParameter variable : method.getGenericParameters()) {
            if (isVariable(declared, variable) && isWritable(used, method)) {
                required.put(variable, used);
            }
        }
    }

    /** Returns the type which the value of a call, or of the function of a method reference, is expected to have. */
    private static TypeReference expectedResult(final Expression call) {
        final TypeReference expected = call.getExpectedType();

        if (!(call.getOperand() instanceof DynamicCallSite)) {
            return expected;
        }

        final TypeReference function = expected != null ? expected : call.getInferredType();
        final TypeDefinition definition = function != null ? function.resolve() : null;
        final MethodDefinition descriptor = definition != null ? FunctionalInterfaceDescriptors.descriptorOf(definition) : null;

        return descriptor != null ? MetadataHelper.asMemberOf(descriptor, function).getReturnType() : null;
    }

    private static boolean isAccessible(final TypeReference type, final TypeDefinition caller) {
        if (type.isArray()) {
            return isAccessible(type.getElementType(), caller);
        }

        if (type.isGenericParameter() || type.isWildcardType()) {
            return true;
        }

        if (type instanceof IGenericInstance &&
            !all(((IGenericInstance) type).getTypeArguments(), argument -> isAccessible(argument, caller))) {

            return false;
        }

        for (TypeDefinition current = type.resolve();
             current != null;
             current = current.getDeclaringType() != null ? current.getDeclaringType().resolve() : null) {

            if (!isVisible(current, caller)) {
                return false;
            }
        }

        return true;
    }

    /** Whether the modifiers of a class let the caller name it. */
    private static boolean isVisible(final TypeDefinition type, final TypeDefinition caller) {
        if (type.isPrivate()) {
            return outermost(type).equals(outermost(caller));
        }

        return type.isPublic() || type.getPackageName().equals(caller.getPackageName());
    }

    private static String outermost(final TypeReference type) {
        TypeReference current = type;

        while (current.getDeclaringType() != null) {
            current = current.getDeclaringType();
        }

        return current.getInternalName();
    }

    private static TypeReference widen(final TypeReference type, final List<TypeReference> values) {
        TypeReference result = type;

        for (final TypeReference value : values) {
            if (result != null && !MetadataHelper.isAssignableFrom(result, value)) {
                result = MetadataHelper.findCommonSuperType(result, value);
            }
        }

        return result;
    }

    private static boolean areWithinBounds(final Map<TypeReference, TypeReference> types) {
        for (final Map.Entry<TypeReference, TypeReference> entry : types.entrySet()) {
            final TypeReference bound = MetadataHelper.getUpperBound(entry.getKey());
            final List<TypeReference> bounds = new ArrayList<>();

            if (bound instanceof ICompoundType) {
                final ICompoundType compound = (ICompoundType) bound;

                if (compound.getBaseType() != null) {
                    bounds.add(compound.getBaseType());
                }

                bounds.addAll(compound.getInterfaces());
            }
            else {
                bounds.add(bound);
            }

            for (final TypeReference each : bounds) {
                if (!MetadataHelper.isSubType(entry.getValue(), TypeSubstitutionVisitor.instance().visit(each, types))) {
                    return false;
                }
            }
        }

        return true;
    }

    /** Whether the parameters of a method, with its type arguments, take what is passed to them. */
    private static boolean accept(
        final MethodDefinition method,
        final Map<TypeReference, TypeReference> types,
        final List<TypeReference> passed) {

        final List<ParameterDefinition> parameters = method.getParameters();

        for (int i = 0; i < passed.size(); i++) {
            final TypeReference declared = parameters.get(i).getParameterType();
            final TypeReference value = passed.get(i);

            if (value != null && declared.containsGenericParameters() &&
                !GenericTypeConstraints.accepts(TypeSubstitutionVisitor.instance().visit(declared, types), value)) {

                return false;
            }
        }

        return true;
    }

    /** Returns the name of a type whose method is called, without type arguments. */
    AstType qualifier(final TypeReference type) {
        final ConvertTypeOptions options = new ConvertTypeOptions();

        options.setIncludeTypeArguments(false);
        options.setIncludeTypeParameterDefinitions(false);
        options.setAllowWildcards(false);
        return _builder.convertType(type, options);
    }

    /**
     * Returns the types which are passed to the parameters of a method, boxed, with {@code null} where one is not known;
     * or an empty list if they cannot be matched with the parameters.
     */
    private static List<TypeReference> passedTypes(final MethodDefinition method, final Expression call) {
        final List<TypeReference> types = new ArrayList<>();

        if (call.getOperand() instanceof DynamicCallSite) {
            // The signature which a method reference is instantiated with ends with that of the method.
            final Object instantiated = ((DynamicCallSite) call.getOperand()).getBootstrapArguments().get(2);

            if (instantiated instanceof IMethodSignature) {
                for (final ParameterDefinition parameter : ((IMethodSignature) instantiated).getParameters()) {
                    types.add(parameter.getParameterType());
                }
            }
        }
        else {
            for (final Expression argument : call.getArguments()) {
                types.add(argument.getInferredType());
            }
        }

        final int receivers = types.size() - method.getParameters().size();

        if (receivers < 0) {
            return Collections.emptyList();
        }

        final List<TypeReference> result = new ArrayList<>();

        for (final TypeReference type : types.subList(receivers, types.size())) {
            result.add(type == null || type == BuiltinTypes.Null ? null : MetadataHelper.getBoxedTypeOrSelf(type));
        }

        return result;
    }

    /** Returns the types which are passed to the parameters declared as a variable. */
    private static List<TypeReference> passedFor(
        final MethodDefinition method,
        final GenericParameter variable,
        final List<TypeReference> passed) {

        final List<TypeReference> types = new ArrayList<>();

        for (int i = 0; i < passed.size(); i++) {
            if (passed.get(i) != null && isVariable(method.getParameters().get(i).getParameterType(), variable)) {
                types.add(passed.get(i));
            }
        }

        return types;
    }

    private static boolean isVariable(final TypeReference type, final GenericParameter variable) {
        return type.isGenericParameter() && type.getSimpleName().equals(variable.getName());
    }

    private static boolean isWritable(final TypeReference type, final MethodDefinition method) {
        if (type == null || type.isPrimitive() || type.isWildcardType() || type.isCompoundType()) {
            return false;
        }

        if (type.isGenericParameter()) {
            // A variable of the method itself has no name at the call.
            return ((GenericParameter) type).getOwner() != method;
        }

        if (type.isArray()) {
            return type.getElementType().isPrimitive() || isWritable(type.getElementType(), method);
        }

        final TypeDefinition definition = type.resolve();

        return definition == null || !definition.isAnonymous();
    }
}
