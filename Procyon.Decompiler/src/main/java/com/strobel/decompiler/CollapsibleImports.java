/*
 * CollapsibleImports.java
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.decompiler;

import com.strobel.assembler.metadata.IMetadataResolver;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decides whether the single type imports of decompiled code may be replaced by imports of their
 * whole packages without changing what a name means.
 */
final class CollapsibleImports {

    private static final Pattern IMPORT = Pattern.compile("(?m)^\\s*import\\s+(?!static\\s)([^;]+)\\.([^.;*]+);");

    /** The names which may well be those of types. */
    private static final Pattern CAPITALIZED = Pattern.compile("(?<!\\p{javaJavaIdentifierPart})\\p{javaUpperCase}\\p{javaJavaIdentifierPart}*");

    private CollapsibleImports() {
    }

    static boolean areUnambiguous(final String code, final TypeDefinition type) {
        final Map<String, String> imports = new HashMap<>();
        final Set<String> packages = new LinkedHashSet<>();
        final Matcher declaration = IMPORT.matcher(code);

        packages.add("java.lang");

        while (declaration.find()) {
            // An escaped name cannot be looked up.
            if (declaration.group().indexOf('\\') >= 0) {
                return false;
            }

            packages.add(declaration.group(1));
            imports.put(declaration.group(2), declaration.group(1));
        }

        final IMetadataResolver resolver = type.getResolver();
        final String ownPackage = type.getPackageName();

        // A type of the same package would take the place of one imported with its whole package.
        for (final Map.Entry<String, String> imported : imports.entrySet()) {
            if (!imported.getValue().equals(ownPackage) && exists(resolver, ownPackage, imported.getKey())) {
                return false;
            }
        }

        final Set<String> names = new LinkedHashSet<>(imports.keySet());
        final Matcher word = CAPITALIZED.matcher(code);

        while (word.find()) {
            names.add(word.group());
        }

        for (final String name : names) {
            if (isFoundTwice(resolver, packages, name)) {
                return false;
            }
        }

        return true;
    }

    private static boolean isFoundTwice(final IMetadataResolver resolver, final Set<String> packages, final String name) {
        int found = 0;

        for (final String packageName : packages) {
            if (exists(resolver, packageName, name)) {
                found++;
            }
        }

        return found > 1;
    }

    private static boolean exists(final IMetadataResolver resolver, final String packageName, final String name) {
        final String descriptor = packageName.isEmpty() ? name : packageName.replace('.', '/') + '/' + name;
        final TypeReference reference = resolver.lookupType(descriptor);

        return reference != null && reference.resolve() != null;
    }
}
