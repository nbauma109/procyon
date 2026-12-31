/*
 * AstMethodBodyBuilder.java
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

import com.strobel.assembler.metadata.MetadataHelper;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.strobel.core.CollectionUtilities.any;
import static com.strobel.core.CollectionUtilities.firstOrDefault;

/** Resolves the abstract declarations that define a functional interface's descriptor. */
public final class FunctionalInterfaceDescriptors {
    private FunctionalInterfaceDescriptors() {
    }

    private static boolean isObjectMethod(final MethodDefinition method) {
        final String signature = method.getName() + method.getErasedSignature();

        return "equals(Ljava/lang/Object;)Z".equals(signature) ||
               "hashCode()I".equals(signature) ||
               "toString()Ljava/lang/String;".equals(signature);
    }

    /** Tells whether a lambda or a method reference can be written where the given type is expected. */
    public static boolean isFunctional(final TypeDefinition type) {
        return type != null && type.isInterface() && descriptorOf(type) != null;
    }

    /** Returns the abstract method of a functional interface, which it may inherit. */
    static MethodDefinition descriptorOf(final TypeDefinition type) {
        return firstOrDefault(descriptorsOf(type));
    }

    /**
     * Returns the declarations of the abstract method of a functional interface, of which unrelated
     * parents may each provide one.
     */
    static List<MethodDefinition> descriptorsOf(final TypeDefinition type) {
        final List<MethodDefinition> methods = new ArrayList<>();

        addInterfaceMethods(type, methods, new HashSet<>());

        // Only the declaration of the most derived interface counts, whether abstract or default.
        final List<MethodDefinition> declarations = new ArrayList<>();

        // Whatever abstract methods remain declare the single function, even where their signatures only
        // agree once type arguments are substituted.
        for (final MethodDefinition method : methods) {
            if (method.isAbstract() && !isObjectMethod(method) && !any(methods, other -> overrides(other, method))) {
                declarations.add(method);
            }
        }

        return declarations;
    }

    private static boolean overrides(final MethodDefinition method, final MethodDefinition inherited) {
        final TypeDefinition type = method.getDeclaringType();

        return !type.isEquivalentTo(inherited.getDeclaringType()) &&
               parameterSignature(method).equals(parameterSignature(inherited)) &&
               MetadataHelper.isSubType(MetadataHelper.erase(type),
                                        MetadataHelper.erase(inherited.getDeclaringType()));
    }

    private static void addInterfaceMethods(
        final TypeDefinition type,
        final List<MethodDefinition> methods,
        final Set<String> visited) {

        if (type == null || !visited.add(type.getInternalName())) {
            return;
        }

        methods.addAll(type.getDeclaredMethods());

        for (final TypeReference superInterface : type.getExplicitInterfaces()) {
            addInterfaceMethods(superInterface.resolve(), methods, visited);
        }
    }

    private static String parameterSignature(final MethodDefinition method) {
        final String signature = method.getErasedSignature();

        return method.getName() + signature.substring(0, signature.indexOf(')'));
    }
}
