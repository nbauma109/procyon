package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.InputTypeLoader;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.DecompilerSettings;
import com.strobel.decompiler.languages.java.ast.*;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.ToolProvider;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Base64;

import static org.junit.Assert.*;

public class EcjRecordSwitchTailTests {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private static final class Fixture {
        final DecompilerContext context;
        final SwitchStatement dispatch;
        final LabeledStatement inner;
        final BlockStatement tail;
        final TryCatchStatement guarded;
        final TypeSwitchLabels labels;

        Fixture(final File original) {
            final MetadataSystem metadata = new MetadataSystem(new InputTypeLoader());
            final TypeDefinition type = metadata.lookupType(new File(original, "Fixture.class").getAbsolutePath()).resolve();
            context = new DecompilerContext(DecompilerSettings.javaDefaults());
            context.setCurrentType(type);
            final AstBuilder builder = new AstBuilder(context);
            builder.addType(type);
            builder.runTransformations(transform -> transform instanceof RewriteTypeSwitchTransform);
            MethodDeclaration method = null;
            for (final AstNode node : builder.getCompilationUnit().getDescendantsAndSelf()) {
                if (node instanceof MethodDeclaration && "describe".equals(((MethodDeclaration) node).getName())) {
                    method = (MethodDeclaration) node;
                    break;
                }
            }
            assertNotNull(method);
            context.setCurrentMethod(method.getUserData(Keys.METHOD_DEFINITION));
            SwitchStatement found = null;
            for (final AstNode node : method.getDescendantsAndSelf()) {
                if (node instanceof SwitchStatement) {
                    found = (SwitchStatement) node;
                    break;
                }
            }
            assertNotNull(found);
            dispatch = found;
            AstNode parent = dispatch.getParent();
            while (!(parent instanceof LabeledStatement)) {
                parent = parent.getParent();
            }
            inner = (LabeledStatement) parent;
            tail = (BlockStatement) inner.getParent();
            guarded = (TryCatchStatement) tail.getStatements().lastOrNullObject();
            labels = TypeSwitchLabels.of(context, dispatch.getExpression());
            assertNotNull(labels);
        }

        EcjRecordSwitchTail match() {
            return EcjRecordSwitchTail.match(context, inner, dispatch, labels);
        }
    }

    private File original() throws Exception {
        Assume.assumeTrue(ToolProvider.getSystemJavaCompiler() != null &&
            ToolProvider.getSystemJavaCompiler().getSourceVersions().stream().anyMatch(v -> v.name().equals("RELEASE_21")));
        final File original = folder.newFolder();
        for (final String name : new String[] { "Fixture", "Fixture$Shape", "Fixture$Circle", "Fixture$Square" }) {
            final String path = "/fixtures/ecj/record-switch/debug/" + name + ".class.b64";
            try (InputStream stream = getClass().getResourceAsStream(path)) {
                assertNotNull(path, stream);
                Files.copy(Base64.getMimeDecoder().wrap(stream), new File(original, name + ".class").toPath());
            }
        }
        return original;
    }

    @Test
    public void rejectsChangedTailControlFlow() throws Exception {
        final File original = original();
        Fixture f = new Fixture(original);
        assertNotNull(f.match());
        f.tail.getStatements().add(new ReturnStatement());
        assertNull(f.match());

        f = new Fixture(original);
        f.guarded.getTryBlock().getStatements().lastOrNullObject().remove();
        assertNull(f.match());

        f = new Fixture(original);
        f.guarded.getCatchClauses().clear();
        assertNull(f.match());

        f = new Fixture(original);
        f.context.setCurrentMethod(null);
        assertNull(f.match());
    }

    @Test
    public void rejectsMissingOrRedirectedDispatchArms() throws Exception {
        final File original = original();
        Fixture f = new Fixture(original);
        f.dispatch.getSwitchSections().lastOrNullObject().remove();
        assertNull(f.match());

        f = new Fixture(original);
        final SwitchSection fallback = f.dispatch.getSwitchSections().lastOrNullObject();
        for (final AstNode node : fallback.getDescendantsAndSelf()) {
            if (node instanceof BreakStatement) {
                ((BreakStatement) node).setLabel("elsewhere");
            }
        }
        assertNull(f.match());

        f = new Fixture(original);
        f.dispatch.getSwitchSections().firstOrNullObject().getStatements().add(new BreakStatement(0, f.inner.getLabel()));
        assertNull(f.match());

        f = new Fixture(original);
        final VariableDeclarationStatement binding = (VariableDeclarationStatement) f.inner.getNextSibling();
        binding.setType(new SimpleType("String"));
        assertNull(f.match());
    }

    @Test
    public void rejectsWidenedExceptionScopeAndRecordUses() throws Exception {
        final File original = original();
        Fixture f = new Fixture(original);
        f.guarded.setFinallyBlock(new BlockStatement(new ReturnStatement()));
        assertNull(f.match());

        f = new Fixture(original);
        final ThrowStatement failure = (ThrowStatement) f.guarded.getTryBlock().getStatements().lastOrNullObject();
        final ObjectCreationExpression creation = (ObjectCreationExpression) failure.getExpression();
        creation.getArguments().firstOrNullObject().replaceWith(new PrimitiveExpression("different"));
        assertNull(f.match());

        f = new Fixture(original);
        f.guarded.getCatchClauses().firstOrNullObject().getBody().getStatements().add(new ReturnStatement());
        assertNull(f.match());

        f = new Fixture(original);
        final VariableDeclarationStatement binding = (VariableDeclarationStatement) f.inner.getNextSibling();
        final String name = binding.getVariables().firstOrNullObject().getName();
        final Statement first = f.guarded.getTryBlock().getStatements().firstOrNullObject();
        f.guarded.getTryBlock().getStatements().insertAfter(first, new ExpressionStatement(
            new InvocationExpression(new IdentifierExpression("use"), new IdentifierExpression(name))));
        assertNull(f.match());

        f = new Fixture(original);
        final Statement declaration = f.guarded.getTryBlock().getStatements().firstOrNullObject();
        f.guarded.getTryBlock().getStatements().insertAfter(declaration, new ContinueStatement(0));
        assertNull(f.match());
    }

    @Test
    public void rejectsChangedDefaultAndAccessor() throws Exception {
        final File original = original();
        Fixture f = new Fixture(original);
        final ThrowStatement failure = (ThrowStatement) f.guarded.getTryBlock().getStatements().lastOrNullObject();
        failure.setExpression(new IdentifierExpression("failure"));
        assertNull(f.match());

        f = new Fixture(original);
        final VariableDeclarationStatement first = (VariableDeclarationStatement) f.guarded.getTryBlock().getStatements().firstOrNullObject();
        first.getVariables().firstOrNullObject().setInitializer(new PrimitiveExpression(1));
        assertNull(f.match());

        f = new Fixture(original);
        f.guarded.getTryBlock().getStatements().firstOrNullObject().replaceWith(new ReturnStatement());
        assertNull(f.match());
    }
}
