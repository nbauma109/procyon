/*
 * Keys.java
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

package com.strobel.decompiler.languages.java.ast;

import com.strobel.assembler.metadata.*;
import com.strobel.componentmodel.Key;
import com.strobel.core.ArrayUtilities;
import com.strobel.core.ExceptionUtilities;
import com.strobel.decompiler.ast.Variable;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

public final class Keys {
    /** Marks the type of a creation whose type arguments are left for the compiler to infer. */
    public static final Key<Boolean> DIAMOND = Key.create("Diamond");

    /** Marks a cast which stands for a boxing call. */
    public static final Key<Boolean> BOXING_CAST = Key.create("BoxingCast");

    public static final Key<Variable> VARIABLE = Key.create("Variable");
    public static final Key<VariableDefinition> VARIABLE_DEFINITION = Key.create("VariableDefinition");
    public static final Key<ParameterDefinition> PARAMETER_DEFINITION = Key.create("ParameterDefinition");
    public static final Key<MemberReference> MEMBER_REFERENCE = Key.create("MemberReference");
    public static final Key<PackageReference> PACKAGE_REFERENCE = Key.create("PackageReference");
    public static final Key<FieldDefinition> FIELD_DEFINITION = Key.create("FieldDefinition");
    public static final Key<MethodDefinition> METHOD_DEFINITION = Key.create("MethodDefinition");
    public static final Key<MethodDefinition> LAMBDA_METHOD = Key.create("LambdaMethod");
    public static final Key<TypeDefinition> TYPE_DEFINITION = Key.create("TypeDefinition");
    public static final Key<ModuleReference> MODULE_REFERENCE = Key.create("ModuleReference");
    public static final Key<TypeReference> TYPE_REFERENCE = Key.create("TypeReference");
    public static final Key<TypeReference> ANONYMOUS_BASE_TYPE_REFERENCE = Key.create("AnonymousBaseTypeReference");
    /** Marks a cast without which an invocation would select another method. */
    public static final Key<java.util.List<TypeReference>> WIDENED_BOUNDS = Key.create("WidenedBounds");
    public static final Key<TypeReference> WIDENED_TYPE = Key.create("WidenedType");
    public static final Key<TypeReference> SELECTS_OVERLOAD = Key.create("SelectsOverload");
    /** Marks a cast without which the call it is an argument of would be ambiguous. */
    public static final Key<Boolean> DISAMBIGUATES_CALL = Key.create("DisambiguatesCall");
    /** Marks a cast added to the result of an invocation. */
    public static final Key<Boolean> RESULT_CAST = Key.create("ResultCast");
    /** Marks an invocation whose receiver has other type arguments than those it was inferred with. */
    public static final Key<Boolean> WIDENED_RECEIVER = Key.create("WidenedReceiver");
    public static final Key<DynamicCallSite> DYNAMIC_CALL_SITE = Key.create("DynamicCallSite");
    public static final Key<AstBuilder> AST_BUILDER = Key.create("AstBuilder");
    public static final Key<Object> CONSTANT_VALUE = Key.create("ConstantValue");
    public static final Key<NameVariables> NAME_VARIABLES = Key.create("NameVariables");

    public static final List<Key<?>> ALL_KEYS;

    static {
        final ArrayList<Key<?>> keys = new ArrayList<>();

        try {
            for (final Field field : Keys.class.getDeclaredFields()) {
                if (field.getType() == Key.class) {
                    keys.add((Key<?>) field.get(null));
                }
            }

            ALL_KEYS = ArrayUtilities.<Key<?>>asUnmodifiableList(keys.toArray(new Key[keys.size()]));
        }
        catch (final Throwable t) {
            throw ExceptionUtilities.asRuntimeException(t);
        }
    }
}
