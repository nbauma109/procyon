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
     * takes everything which is passed for the variable, and has to be within all the bounds of the variable.
     */
    List<AstType> recover(final MethodReference method, final Expression call) {
        final MethodDefinition definition = method != null ? method.resolve() : null;

        if (definition == null) {
            return Collections.emptyList();
        }

        final List<GenericParameter> variables = definition.getGenericParameters();
        final List<TypeReference> inferred = method instanceof IGenericInstance
                                             ? ((IGenericInstance) method).getTypeArguments()
                                             : Collections.<TypeReference>emptyList();
        final List<TypeReference> passed = passedTypes(definition, call);
        final Map<TypeReference, TypeReference> types = new LinkedHashMap<>();

        for (int i = 0; i < variables.size(); i++) {
            final GenericParameter variable = variables.get(i);
            final List<TypeReference> values = passedFor(definition, variable, passed);

            final TypeReference type = candidateType(
                definition,
                variable,
                inferred.size() == variables.size() ? inferred.get(i) : null,
                values
            );

            if (!isWritable(type, definition)) {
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
