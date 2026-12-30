/*
 * CollapseImportsTransform.java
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

import com.strobel.annotations.NotNull;
import com.strobel.assembler.metadata.IMetadataResolver;
import com.strobel.assembler.metadata.PackageReference;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.core.StringUtilities;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.DecompilerSettings;
import com.strobel.decompiler.languages.java.ast.*;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class CollapseImportsTransform implements IAstTransform {
    private static final String JAVA_LANG = "java.lang";

    private final DecompilerSettings _settings;

    public CollapseImportsTransform(final DecompilerContext context) {
        _settings = context.getSettings();
    }

    @Override
    public void run(final AstNode root) {
        if (!(root instanceof CompilationUnit)) {
            return;
        }

        final CompilationUnit compilationUnit = (CompilationUnit) root;

        if (_settings.getForceExplicitImports()) {
            removeRedundantImports(compilationUnit);
            return;
        }

        final AstNodeCollection<ImportDeclaration> imports = compilationUnit.getImports();
        final PackageDeclaration packageDeclaration = compilationUnit.getChildByRole(Roles.PACKAGE);
        final String filePackage = packageDeclaration.isNull() ? null : packageDeclaration.getName();

        if (imports.isEmpty()) {
            return;
        }

        final List<ImportDeclaration> typeImports = new ArrayList<>();
        final Set<String> onDemandPackages = new LinkedHashSet<>();

        for (final ImportDeclaration oldImport : imports) {
            final Identifier importedType = oldImport.getImportIdentifier();

            if (!importedType.isNull()) {
                final TypeReference type = oldImport.getUserData(Keys.TYPE_REFERENCE);

                if (type != null) {
                    final String packageName = type.getPackageName();

                    if (!StringUtilities.isNullOrEmpty(packageName) &&
                        !StringUtilities.equals(packageName, JAVA_LANG) &&
                        !StringUtilities.equals(packageName, filePackage)) {

                        onDemandPackages.add(packageName);
                    }

                    typeImports.add(oldImport);
                }
            }
        }

        if (typeImports.isEmpty()) {
            return;
        }

        final IMetadataResolver resolver = resolverOf(compilationUnit);
        final Set<String> newImports = new LinkedHashSet<>();
        final List<ImportDeclaration> removedImports = new ArrayList<>();

        for (final ImportDeclaration typeImport : typeImports) {
            final TypeReference type = typeImport.getUserData(Keys.TYPE_REFERENCE);
            final String packageName = type.getPackageName();

            if (needsSingleTypeImport(resolver, type, filePackage, onDemandPackages)) {
                continue;
            }

            if (onDemandPackages.contains(packageName)) {
                newImports.add(packageName);
            }

            removedImports.add(typeImport);
        }

        final ImportDeclaration lastImport = typeImports.get(typeImports.size() - 1);

        for (final String packageName : newImports) {
            compilationUnit.insertChildAfter(
                lastImport,
                new ImportDeclaration(PackageReference.parse(packageName)),
                CompilationUnit.IMPORT_ROLE
            );
        }

        for (final ImportDeclaration removedImport : removedImports) {
            removedImport.remove();
        }
    }

    /**
     * Tells whether a type keeps an import of its own, as its simple name would otherwise be ambiguous, or
     * would name another type: {@code java.lang} and the other packages which are imported on demand compete
     * on equal terms, and the package of the file wins over them.
     */
    private static boolean needsSingleTypeImport(
        final IMetadataResolver resolver,
        final TypeReference type,
        final String filePackage,
        final Set<String> onDemandPackages) {

        final String packageName = type.getPackageName();
        final String simpleName = type.getSimpleName();

        if (resolver == null ||
            StringUtilities.isNullOrEmpty(packageName) ||
            StringUtilities.equals(packageName, filePackage)) {

            return false;
        }

        if (!StringUtilities.equals(packageName, JAVA_LANG) &&
            (declares(resolver, JAVA_LANG, simpleName) || declares(resolver, filePackage, simpleName))) {

            return true;
        }

        for (final String otherPackage : onDemandPackages) {
            if (!StringUtilities.equals(otherPackage, packageName) && declares(resolver, otherPackage, simpleName)) {
                return true;
            }
        }

        return false;
    }

    private static boolean declares(final IMetadataResolver resolver, final String packageName, final String simpleName) {
        final String internalName = StringUtilities.isNullOrEmpty(packageName)
                                    ? simpleName
                                    : packageName.replace('.', '/') + '/' + simpleName;

        return resolver.lookupType(internalName) != null;
    }

    private static IMetadataResolver resolverOf(final CompilationUnit compilationUnit) {
        for (final TypeDeclaration typeDeclaration : compilationUnit.getTypes()) {
            final TypeDefinition type = typeDeclaration.getUserData(Keys.TYPE_DEFINITION);

            if (type != null) {
                return type.getResolver();
            }
        }

        return null;
    }

    private static boolean isPublic(@NotNull final TypeReference type) {
        if (type instanceof TypeDefinition) {
            return ((TypeDefinition) type).isPublic();
        }

        final TypeDefinition resolvedType = type.resolve();

        return resolvedType == null || resolvedType.isPublic();
    }

    private void removeRedundantImports(final CompilationUnit compilationUnit) {
        final AstNodeCollection<ImportDeclaration> imports = compilationUnit.getImports();
        final PackageDeclaration packageDeclaration = compilationUnit.getChildByRole(Roles.PACKAGE);
        final String filePackage = packageDeclaration.isNull() ? null : packageDeclaration.getName();
        final boolean removeAllImports = _settings.getForceFullyQualifiedReferences();

        for (final ImportDeclaration oldImport : imports) {
            final Identifier importedType = oldImport.getImportIdentifier();

            if (removeAllImports) {
                oldImport.remove();
                continue;
            }

            if (!importedType.isNull()) {
                final TypeReference type = oldImport.getUserData(Keys.TYPE_REFERENCE);

                if (type != null) {
                    final String packageName = type.getPackageName();

                    if (StringUtilities.isNullOrEmpty(packageName) ||
                        StringUtilities.equals(packageName, JAVA_LANG) ||
                        StringUtilities.equals(packageName, filePackage) ||
                        !isPublic(type)) {

                        oldImport.remove();
                    }
                }
            }
        }
    }
}
