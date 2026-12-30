/*
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 */

package com.strobel.decompiler.languages.java.ast;

import com.strobel.assembler.metadata.DynamicCallSite;
import com.strobel.assembler.metadata.GenericParameter;
import com.strobel.assembler.metadata.IGenericInstance;
import com.strobel.assembler.metadata.IMethodSignature;
import com.strobel.assembler.metadata.MetadataHelper;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.MethodReference;
import com.strobel.assembler.metadata.ParameterDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.ast.Expression;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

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
     * declares the variable, or, for a variable which the signature does not mention, its bound: any type within the
     * bound compiles to the same code.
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
        final List<AstType> result = new ArrayList<>();

        for (int i = 0; i < variables.size(); i++) {
            final GenericParameter variable = variables.get(i);

            TypeReference type = inferred.size() == variables.size() ? inferred.get(i) : null;

            if (!isWritable(type, definition)) {
                type = passedType(definition, variable, call);
            }

            if (!isWritable(type, definition) && !definition.getSignature().contains("T" + variable.getName() + ";")) {
                type = MetadataHelper.erase(variable);
            }

            if (!isWritable(type, definition)) {
                return Collections.emptyList();
            }

            result.add(_builder.convertType(type));
        }

        return result;
    }

    /** Returns the name of a type whose method is called, without type arguments. */
    AstType qualifier(final TypeReference type) {
        final ConvertTypeOptions options = new ConvertTypeOptions();

        options.setIncludeTypeArguments(false);
        options.setIncludeTypeParameterDefinitions(false);
        options.setAllowWildcards(false);
        return _builder.convertType(type, options);
    }

    private static TypeReference passedType(
        final MethodDefinition method,
        final GenericParameter variable,
        final Expression call) {

        final List<ParameterDefinition> parameters = method.getParameters();

        if (call.getOperand() instanceof DynamicCallSite) {
            // The signature which a method reference is instantiated with ends with that of the method.
            final Object instantiated = ((DynamicCallSite) call.getOperand()).getBootstrapArguments().get(2);

            if (!(instantiated instanceof IMethodSignature)) {
                return null;
            }

            final List<ParameterDefinition> passed = ((IMethodSignature) instantiated).getParameters();
            final int receivers = passed.size() - parameters.size();

            for (int i = 0; i < parameters.size() && receivers >= 0; i++) {
                if (isVariable(parameters.get(i).getParameterType(), variable)) {
                    return passed.get(i + receivers).getParameterType();
                }
            }

            return isVariable(method.getReturnType(), variable) ? ((IMethodSignature) instantiated).getReturnType() : null;
        }

        final List<Expression> arguments = call.getArguments();
        final int receivers = arguments.size() - parameters.size();

        for (int i = 0; i < parameters.size() && receivers >= 0; i++) {
            if (isVariable(parameters.get(i).getParameterType(), variable)) {
                return arguments.get(i + receivers).getInferredType();
            }
        }

        return null;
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
