/*
 * TransformationPipeline.java
 *
 * Copyright (c) 2013-2022 Mike Strobel and other contributors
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

import com.strobel.core.Predicate;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.AstNode;

import java.util.logging.Level;
import java.util.logging.Logger;

public final class TransformationPipeline {
    private static final Logger LOG = Logger.getLogger(TransformationPipeline.class.getSimpleName());

    @SuppressWarnings("UnusedParameters")
    public static IAstTransform[] createPipeline(final DecompilerContext context) {
        return new IAstTransform[] {
            new RewriteLegacyClassConstantsTransform(context),
            new EnumRewriterTransform(context),
            new EnumSwitchRewriterTransform(context),
            new EclipseEnumSwitchRewriterTransform(context),
            new AssertStatementTransform(context),
            new RemoveImplicitBoxingTransform(context),
            new RemoveRedundantCastsTransform(context),
            new ConvertLoopsTransform(context),
            new BreakTargetRelocation(context),
            new LabelCleanupTransform(context),
            new TryWithResourcesTransform(context),
            new NewTryWithResourcesTransform(context),
            new DeclareVariablesTransform(context),
            new EclipseTryWithResourcesTransform(context),
            new MergeResourceTryStatementsVisitor(context),
            new StringSwitchRewriterTransform(context),
            new EclipseStringSwitchRewriterTransform(context),
            new SimplifyAssignmentsTransform(context),
            new EliminateSyntheticAccessorsTransform(context),
            new LambdaTransform(context),
            new RewriteNewArrayLambdas(context),
            new RewriteRecordClassesTransform(context),
            new RewriteLocalClassesTransform(context),
            new IntroduceOuterClassReferencesTransform(context),
            new RewriteInnerClassConstructorCalls(context),
            new RemoveRedundantInitializersTransform(context),
            new FlattenElseIfStatementsTransform(context),
            new InvertIfStatementsTransform(context),
            new RewriteSwitchExpressionsTransform(context), // invariant: any transforms requiring CFA/DAA must be done by now
            new AssertStatementTransform(context), // (again due to switch expression rewriting)
            new FlattenSwitchBlocksTransform(context),
            new IntroduceInitializersTransform(context),
            new MarkReferencedSyntheticsTransform(context),
            new RemoveRedundantCastsTransform(context), // (again due to inlined synthetic accessors)
            new RewriteBoxingCastsTransform(context),
            new InsertNecessaryConversionsTransform(context),
            new CastThroughRawTypeTransform(context),
            new MethodHandleConstantRewriter(context),
            new IntroduceStringConcatenationTransform(context),
            new RewriteTypeSwitchTransform(context),
            new InvokeDynamicRewriter(context),
            new SimplifyAssignmentsTransform(context), // (again due to inlined synthetic accessors, string concatenation)
            new InlineEscapingAssignmentsTransform(context),
            new VarArgsTransform(context),
            new InferGenericCallTypesTransform(context), // (after the casts, and after arrays of arguments are spread)
            new InsertConstantReferencesTransform(context),
            new SimplifyArithmeticExpressionsTransform(context),
            new AddLambdaIntersectionCastsTransform(context), // (before local classes are placed where used)
            new DeclareLocalClassesTransform(context),
            new IntroducePatternMatchingTransform(context),
            new AddStandardAnnotationsTransform(context),
            new LambdaToAnonymousClassTransform(context),
            new RenameShadowingLambdaParametersTransform(context),
            new RenameShadowedCatchVariablesTransform(context),
            new AddReferenceQualifiersTransform(context),
            new RemoveHiddenMembersTransform(context),
            new RenameHiddenCapturesTransform(context), // (after the synthetic methods of lambdas are gone)
            new RewriteForLegacyTargetTransform(context), // (before imports are collapsed)
            new CollapseImportsTransform(context),
            new RewriteInitForLineStretchTransform(),
            new ReOrderMembersForLineStretchTransform(context)
        };
    }

    public static void runTransformationsUntil(
        final AstNode node,
        final Predicate<IAstTransform> abortCondition,
        final DecompilerContext context) {

        if (node == null) {
            return;
        }

        for (final IAstTransform transform : createPipeline(context)) {
            if (abortCondition != null && abortCondition.test(transform)) {
                return;
            }

            if (LOG.isLoggable(Level.FINE)) {
                LOG.fine("Running Java AST transform: " + transform.getClass().getSimpleName() + "...");
            }

            transform.run(node);
        }
    }
}
