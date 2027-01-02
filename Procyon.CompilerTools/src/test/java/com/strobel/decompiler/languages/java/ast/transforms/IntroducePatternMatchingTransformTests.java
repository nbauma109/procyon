package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.assembler.InputTypeLoader;
import com.strobel.assembler.ir.attributes.AttributeNames;
import com.strobel.assembler.ir.attributes.RecordAttribute;
import com.strobel.assembler.ir.attributes.RecordComponentInfo;
import com.strobel.assembler.ir.attributes.SourceAttribute;
import com.strobel.assembler.metadata.CompilerTarget;
import com.strobel.assembler.metadata.MetadataParser;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.Decompiler;
import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.DecompilerSettings;
import com.strobel.decompiler.PlainTextOutput;
import com.strobel.decompiler.ast.Variable;
import com.strobel.decompiler.languages.java.ast.*;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.Assert.*;

public class IntroducePatternMatchingTransformTests {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void preservesEclipsePatternVariableWhoseScopeStartsAtJumpTarget() throws Exception {
        final String name = "DelayedPatternScope";
        final File original = folder.newFolder();
        final File classFile = new File(original, name + ".class");
        try (final InputStream input = getClass().getResourceAsStream("/fixtures/ecj/" + name + ".class.b64")) {
            assertNotNull(input);
            Files.copy(Base64.getMimeDecoder().wrap(input), classFile.toPath());
        }

        final PlainTextOutput output = new PlainTextOutput();
        Decompiler.decompile(classFile.getAbsolutePath(), output, DecompilerSettings.legacyDefaults());
        final String text = output.toString();
        assertFalse(text, text.contains("could not be decompiled"));
        assertTrue(text, text.contains("n.intValue()"));

        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        Assume.assumeTrue(compiler != null && compiler.getSourceVersions().stream().anyMatch(v -> v.name().equals("RELEASE_16")));
        final File recompiled = folder.newFolder();
        final File source = new File(recompiled, name + ".java");
        Files.write(source.toPath(), text.getBytes(StandardCharsets.UTF_8));
        assertEquals(text, 0, compiler.run(null, null, null, "-source", "16", "-target", "16",
                                          "-d", recompiled.getPath(), source.getPath()));

        try (final URLClassLoader first = new URLClassLoader(new URL[] { original.toURI().toURL() }, null);
             final URLClassLoader second = new URLClassLoader(new URL[] { recompiled.toURI().toURL() }, null)) {
            final Object result = first.loadClass(name).getMethod("run").invoke(null);
            assertEquals(-27, result);
            assertEquals(text, result, second.loadClass(name).getMethod("run").invoke(null));
        }
    }

    private static IntroducePatternMatchingTransform transform() {
        final DecompilerContext context = new DecompilerContext();
        context.setCurrentType(MetadataSystem.instance().lookupType("java/lang/String").resolve());
        context.getSettings().setForcedCompilerTarget(CompilerTarget.JDK21);
        context.setCurrentMethod(new MetadataParser().parseMethod(context.getCurrentType(), "substring", "(I)Ljava/lang/String;").resolve());
        return new IntroducePatternMatchingTransform(context);
    }

    private static InstanceOfExpression pattern() {
        final InstanceOfExpression pattern = new InstanceOfExpression(new IdentifierExpression("value"), new SimpleType("String"));
        pattern.setIdentifier(Identifier.create("s"));
        return pattern;
    }

    private static ExpressionStatement assign(final String name, final boolean value) {
        return new ExpressionStatement(new AssignmentExpression(new IdentifierExpression(name), new PrimitiveExpression(value)));
    }

    private static LabeledStatement materialize(final InstanceOfExpression pattern, final Expression condition,
                                                final String falseName, final String breakLabel) {
        final IfElseStatement inner = new IfElseStatement(condition,
            new BlockStatement(assign("flag", true), new BreakStatement(0, breakLabel)));
        final IfElseStatement outer = new IfElseStatement(pattern, new BlockStatement(inner));
        return new LabeledStatement("done", new BlockStatement(outer, assign(falseName, false)));
    }

    private static VariableDeclarationStatement temporary() {
        return new VariableDeclarationStatement(new SimpleType("boolean"), "flag", new PrimitiveExpression(false));
    }

    private static InvocationExpression call(final Expression preceding) {
        return new InvocationExpression(new MemberReferenceExpression(new ThisReferenceExpression(), "accept"),
                                        preceding, new IdentifierExpression("flag"));
    }

    private static IdentifierExpression local() {
        final IdentifierExpression local = new IdentifierExpression("value");
        local.putUserData(Keys.VARIABLE, new Variable());
        return local;
    }

    @Test
    public void inlinesOnlyWhenEvaluationOrderAndUsesPermitIt() {
        final InvocationExpression call = call(local());
        final LabeledStatement label = materialize(pattern(), new IdentifierExpression("condition"), "flag", "done");
        final BlockStatement block = new BlockStatement(temporary(), label, new ExpressionStatement(call));
        transform().run(block);
        assertEquals(1, block.getStatements().size());
        assertTrue(call.getArguments().lastOrNullObject() instanceof BinaryOperatorExpression);
    }

    @Test
    public void retainsAssignmentsForUnsafeInlining() {
        final Expression[] preceding = { new PrimitiveExpression(1), new IdentifierExpression("value") };
        for (final Expression arg : preceding) {
            final LabeledStatement label = materialize(pattern(), new IdentifierExpression("condition"), "flag", "done");
            final InvocationExpression call = call(arg);
            final BlockStatement block = new BlockStatement(temporary(), label, new ExpressionStatement(call));
            transform().run(block);
            assertEquals(3, block.getStatements().size());
            assertTrue(block.getStatements().firstOrNullObject().getNextSibling(BlockStatement.STATEMENT_ROLE) instanceof ExpressionStatement);
        }
    }

    @Test
    public void doesNotMoveMutationOrAValueThatIsReadAgain() {
        final LabeledStatement mutation = materialize(pattern(),
            new UnaryOperatorExpression(UnaryOperatorType.POST_INCREMENT, new IdentifierExpression("count")), "flag", "done");
        final BlockStatement first = new BlockStatement(temporary(), mutation, new ExpressionStatement(call(local())));
        transform().run(first);
        assertEquals(3, first.getStatements().size());

        final LabeledStatement laterRead = materialize(pattern(), new IdentifierExpression("condition"), "flag", "done");
        final BlockStatement second = new BlockStatement(temporary(), laterRead, new ExpressionStatement(call(local())),
                                                         new ReturnStatement(new IdentifierExpression("flag")));
        transform().run(second);
        assertEquals(4, second.getStatements().size());
    }

    @Test
    public void doesNotRewriteMismatchedLabelsOrStores() {
        final LabeledStatement[] labels = {
            materialize(pattern(), new IdentifierExpression("condition"), "other", "done"),
            materialize(pattern(), new IdentifierExpression("condition"), "flag", "outer"),
            new LabeledStatement("done", new BlockStatement(assign("flag", false))),
            new LabeledStatement("done", new BlockStatement(assign("flag", true), assign("flag", false)))
        };
        for (final LabeledStatement label : labels) {
            final BlockStatement block = new BlockStatement(label);
            transform().run(block);
            assertSame(label, block.getStatements().firstOrNullObject());
        }
    }

    @Test
    public void doesNotTurnOrdinaryLoopsIntoRecordPatterns() {
        final InstanceOfExpression nonRecord = new InstanceOfExpression(new IdentifierExpression("value"), new SimpleType("String"));
        nonRecord.getType().putUserData(Keys.TYPE_REFERENCE, MetadataSystem.instance().lookupType("java/lang/String"));
        final Statement[] bodies = {
            new BlockStatement(new IfElseStatement(nonRecord, new BlockStatement(new ReturnStatement())), new ContinueStatement(0)),
            new BlockStatement(new IfElseStatement(pattern(), new BlockStatement(new ReturnStatement())), new ContinueStatement(0)),
            new BlockStatement(new IfElseStatement(new IdentifierExpression("flag"), new BlockStatement(new ReturnStatement())), new ContinueStatement(0)),
            new BlockStatement(new ContinueStatement(0), new ContinueStatement(0)),
            new BlockStatement(new IfElseStatement(pattern(), new BlockStatement()), new BreakStatement(0))
        };
        for (final Statement body : bodies) {
            final WhileStatement loop = new WhileStatement(new PrimitiveExpression(true));
            loop.setEmbeddedStatement(body);
            final BlockStatement block = new BlockStatement(loop);
            transform().run(block);
            assertSame(loop, block.getStatements().firstOrNullObject());
        }
    }

    @Test
    public void leavesMaterializationWithoutMatchingInnerTest() {
        final InstanceOfExpression pattern = pattern();
        final LabeledStatement label = new LabeledStatement("done", new BlockStatement(
            new IfElseStatement(pattern, new BlockStatement(assign("flag", true))), assign("flag", false)));
        final BlockStatement block = new BlockStatement(label);
        transform().run(block);
        assertSame(label, block.getStatements().firstOrNullObject());
    }

    @Test
    public void leavesRecordPatternCandidatesWithoutBytecodeUnchanged() {
        final DecompilerContext context = new DecompilerContext();
        context.setCurrentType(MetadataSystem.instance().lookupType("java/lang/Runnable").resolve());
        context.getSettings().setForcedCompilerTarget(CompilerTarget.JDK21);
        final MethodDefinition abstractMethod = new MetadataParser().parseMethod(context.getCurrentType(), "run", "()V").resolve();
        assertNotNull(abstractMethod);
        assertNull(abstractMethod.getBody());

        for (final MethodDefinition method : new MethodDefinition[] { null, abstractMethod }) {
            context.setCurrentMethod(method);
            final InstanceOfExpression condition = new InstanceOfExpression(new IdentifierExpression("value"), new SimpleType("Pair"));
            final WhileStatement loop = new WhileStatement(new PrimitiveExpression(true));
            loop.setEmbeddedStatement(new BlockStatement(
                new IfElseStatement(condition, new BlockStatement(new ReturnStatement())), new ContinueStatement(0)));
            final BlockStatement block = new BlockStatement(loop);

            new IntroducePatternMatchingTransform(context).run(block);

            assertSame(loop, block.getStatements().firstOrNullObject());
            assertTrue(condition.getRecordComponents().isEmpty());
        }
    }

    @Test
    public void leavesOtherMaterializationShapesUnchanged() {
        final LabeledStatement notABlock = new LabeledStatement("done", new ReturnStatement());
        final LabeledStatement anonymousPattern = materialize(
            new InstanceOfExpression(new IdentifierExpression("value"), new SimpleType("String")),
            new IdentifierExpression("condition"), "flag", "done");
        final LabeledStatement[] labels = {
            notABlock,
            anonymousPattern,
            booleanTest(new IdentifierExpression("plain"), new BlockStatement(), null),
            booleanTest(pattern(), new BlockStatement(), new BlockStatement()),
            booleanTest(pattern(), new ReturnStatement(), null),
            booleanTest(pattern(), new BlockStatement(new ReturnStatement()), null),
            booleanTest(pattern(), new BlockStatement(new ReturnStatement(), new ReturnStatement()), null),
            booleanTest(pattern(), new BlockStatement(new IfElseStatement(new IdentifierExpression("c"), new ReturnStatement())), null),
            booleanTest(pattern(), new BlockStatement(new IfElseStatement(new IdentifierExpression("c"), new BlockStatement(),
                                                                          new BlockStatement())), null),
            booleanTest(pattern(), success(new ReturnStatement(), new BreakStatement(0, "done")), null),
            booleanTest(pattern(), success(new ExpressionStatement(new InvocationExpression(new IdentifierExpression("f"))),
                                           new BreakStatement(0, "done")), null),
            booleanTest(pattern(), success(assign("flag", false), new BreakStatement(0, "done")), null),
            booleanTest(pattern(), success(assign("flag", true), new ReturnStatement()), null),
            booleanTest(pattern(), success(new ExpressionStatement(new AssignmentExpression(
                new IdentifierExpression("flag"), AssignmentOperatorType.BITWISE_OR, new PrimitiveExpression(true))),
                                           new BreakStatement(0, "done")), null)
        };
        for (final LabeledStatement label : labels) {
            final BlockStatement block = new BlockStatement(label);
            transform().run(block);
            assertSame(label, block.getStatements().firstOrNullObject());
        }
    }

    private static BlockStatement success(final Statement first, final Statement second) {
        return new BlockStatement(new IfElseStatement(new IdentifierExpression("c"), new BlockStatement(first, second)));
    }

    private static LabeledStatement booleanTest(final Expression condition, final Statement whenTrue, final Statement whenFalse) {
        final IfElseStatement outer = new IfElseStatement(condition, whenTrue);
        if (whenFalse != null) {
            outer.setFalseStatement(whenFalse);
        }
        return new LabeledStatement("done", new BlockStatement(outer, assign("flag", false)));
    }

    @Test
    public void retainsTemporaryWhenItsDeclarationOrUseDoesNotPermitInlining() {
        final Statement[][] shapes = {
            { new VariableDeclarationStatement(new SimpleType("boolean"), "other", new PrimitiveExpression(false)),
              new ExpressionStatement(call(local())) },
            { new VariableDeclarationStatement(new SimpleType("boolean"), "flag", new PrimitiveExpression(true)),
              new ExpressionStatement(call(local())) },
            { temporary(), new ReturnStatement() },
            { temporary(), assign("unrelated", true) },
            { temporary(), new ExpressionStatement(new InvocationExpression(new IdentifierExpression("accept"),
                                                                            new IdentifierExpression("flag"))) },
            { temporary(), new ExpressionStatement(new InvocationExpression(
                new MemberReferenceExpression(new IdentifierExpression("other"), "accept"), new IdentifierExpression("flag"))) },
            { temporary(), new ExpressionStatement(new InvocationExpression(
                new MemberReferenceExpression(new ThisReferenceExpression(), "accept"), local())) }
        };
        for (final Statement[] shape : shapes) {
            final LabeledStatement label = materialize(pattern(), new IdentifierExpression("condition"), "flag", "done");
            final BlockStatement block = new BlockStatement(shape[0], label, shape[1]);
            transform().run(block);
            assertEquals(3, block.getStatements().size());
        }
    }

    @Test
    public void rebuildsRecordPatternOnlyForTheCompilerShape() throws Exception {
        final TypeDefinition pair = compileRecord();
        final BlockStatement block = new BlockStatement();
        final RecordLoop shape = new RecordLoop(pair);
        block.getStatements().add(shape.loop);

        recordTransform(pair, "destructure").run(block);

        assertSame(shape.test, block.getStatements().firstOrNullObject());
        assertEquals(2, shape.pattern.getRecordComponents().size());
    }

    @Test
    public void rejectsRecordPatternCandidatesWithOtherSyntax() throws Exception {
        final TypeDefinition pair = compileRecord();
        final List<Consumer<RecordLoop>> mutations = java.util.Arrays.asList(
            s -> s.loop.setCondition(new PrimitiveExpression(false)),
            s -> s.test.setFalseStatement(new BlockStatement()),
            s -> s.test.setTrueStatement(new ReturnStatement()),
            s -> s.pattern.setIdentifier(Identifier.create("p")),
            s -> s.pattern.setExpression(new ThisReferenceExpression()),
            s -> s.matched.getStatements().lastOrNullObject().remove(),
            s -> s.matched.getStatements().lastOrNullObject().replaceWith(new ReturnStatement(new PrimitiveExpression(1))),
            s -> s.matched.getStatements().lastOrNullObject().replaceWith(new BreakStatement(0)),
            s -> s.guarded.replaceWith(new BlockStatement()),
            s -> s.guarded.setFinallyBlock(new BlockStatement()),
            s -> s.guarded.getCatchClauses().firstOrNullObject().remove(),
            s -> s.handler.getStatements().add(new ReturnStatement()),
            s -> s.handler.getStatements().firstOrNullObject().replaceWith(new ReturnStatement()),
            s -> s.thrown.setExpression(new IdentifierExpression("e")),
            s -> s.creation.setType(type(s.recordType.getDeclaredMethods().get(0).getReturnType())),
            s -> s.creation.getArguments().lastOrNullObject().remove(),
            s -> s.creation.getArguments().firstOrNullObject().replaceWith(new PrimitiveExpression("message")),
            s -> s.creation.getArguments().lastOrNullObject().replaceWith(new PrimitiveExpression("cause")),
            s -> s.message.getArguments().add(new PrimitiveExpression(1)),
            s -> s.message.setTarget(new IdentifierExpression("describe")),
            s -> ((MemberReferenceExpression) s.message.getTarget()).setMemberName("getMessage"),
            s -> ((MemberReferenceExpression) s.message.getTarget()).setTarget(new IdentifierExpression("other")),
            s -> s.catchClause.setVariableName("other"),
            s -> s.first.replaceWith(new ReturnStatement()),
            s -> s.first.getVariables().add(new VariableInitializer("extra")),
            s -> s.first.setType(type(s.recordType)),
            s -> s.first.getVariables().firstOrNullObject().setInitializer(new PrimitiveExpression(0)),
            s -> s.firstCall.putUserData(Keys.MEMBER_REFERENCE, null),
            s -> s.firstCall.putUserData(Keys.MEMBER_REFERENCE, method(s.recordType, "value")),
            s -> s.firstCall.setTarget(new IdentifierExpression("number")),
            s -> ((MemberReferenceExpression) s.firstCall.getTarget()).setTarget(new IdentifierExpression("other")),
            s -> {
                s.first.remove();
                s.guarded.getTryBlock().getStatements().lastOrNullObject().remove();
            }
        );
        int index = 0;
        for (final Consumer<RecordLoop> mutation : mutations) {
            final RecordLoop shape = new RecordLoop(pair);
            final BlockStatement block = new BlockStatement(shape.loop);
            mutation.accept(shape);
            recordTransform(pair, "destructure").run(block);
            assertSame("mutation " + index, shape.loop, block.getStatements().firstOrNullObject());
            assertTrue("mutation " + index, shape.pattern.getRecordComponents().isEmpty());
            ++index;
        }
    }

    @Test
    public void rejectsRecordPatternCandidatesWithOtherExceptionHandlers() throws Exception {
        final TypeDefinition pair = compileRecord();
        for (final String name : new String[] { "plain", "looping", "separate", "checked", "unrelated", "longer" }) {
            final RecordLoop shape = new RecordLoop(pair);
            final BlockStatement block = new BlockStatement(shape.loop);
            recordTransform(pair, name).run(block);
            assertSame(name, shape.loop, block.getStatements().firstOrNullObject());
        }
    }

    private TypeDefinition compileRecord() throws Exception {
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        Assume.assumeTrue(compiler != null && compiler.getSourceVersions().stream().anyMatch(v -> v.name().equals("RELEASE_21")));
        final File directory = folder.newFolder();
        final File file = new File(directory, "Pair.java");
        Files.write(file.toPath(), ("public record Pair(int number, Object value) {\n" +
            "  static void destructure(Pair p) { if (p instanceof Pair(int n, Object v)) { System.out.print(n); } }\n" +
            "  static void plain(Pair p) { p.number(); }\n" +
            "  static void looping(Pair p) { while (p instanceof Pair(int n, Object v)) { System.out.print(n); } }\n" +
            "  static void separate(Pair p) { try { p.number(); } catch (Throwable t) { System.out.print(1); }\n" +
            "    try { p.value(); } catch (Throwable t) { System.out.print(2); } }\n" +
            "  static void checked(Pair p) { try { p.number(); } catch (Exception t) { System.out.print(1); }\n" +
            "    try { p.value(); } catch (Exception t) { System.out.print(2); } }\n" +
            "  static void unrelated(Pair p) { try { p.hashCode(); } catch (Throwable t) { System.out.print(1); }\n" +
            "    try { p.toString(); } catch (Throwable t) { System.out.print(2); } }\n" +
            "  static void longer(Pair p) { try { p.number(); p.value(); } catch (Throwable t) { System.out.print(1); }\n" +
            "    try { p.value(); } catch (Throwable t) { System.out.print(2); } }\n" +
            "}\n").getBytes(StandardCharsets.UTF_8));
        assertEquals(0, compiler.run(null, null, null, "--release", "21", "-d", directory.getPath(), file.getPath()));
        final TypeReference type = new MetadataSystem(new InputTypeLoader()).lookupType(new File(directory, "Pair.class").getPath());
        assertNotNull(type);
        return type.resolve();
    }

    private static IntroducePatternMatchingTransform recordTransform(final TypeDefinition recordType, final String methodName) {
        final DecompilerContext context = new DecompilerContext();
        context.setCurrentType(recordType);
        context.setCurrentMethod(method(recordType, methodName));
        return new IntroducePatternMatchingTransform(context);
    }

    private static MethodDefinition method(final TypeDefinition recordType, final String name) {
        for (final MethodDefinition method : recordType.getDeclaredMethods()) {
            if (method.getName().equals(name)) {
                return method;
            }
        }
        throw new AssertionError(name);
    }

    private static AstType type(final TypeReference reference) {
        final SimpleType type = new SimpleType(reference.getSimpleName());
        type.putUserData(Keys.TYPE_REFERENCE, reference);
        return type;
    }

    /** The statements which javac's record pattern bytecode decompiles to. */
    private static final class RecordLoop {
        final TypeDefinition recordType;
        final WhileStatement loop = new WhileStatement(new PrimitiveExpression(true));
        final InstanceOfExpression pattern;
        final IfElseStatement test;
        final BlockStatement matched = new BlockStatement();
        final TryCatchStatement guarded = new TryCatchStatement(0);
        final CatchClause catchClause = new CatchClause();
        final BlockStatement handler = new BlockStatement();
        final InvocationExpression message =
            new InvocationExpression(new MemberReferenceExpression(new IdentifierExpression("e"), "toString"));
        final ObjectCreationExpression creation;
        final ThrowStatement thrown;
        VariableDeclarationStatement first;
        InvocationExpression firstCall;

        RecordLoop(final TypeDefinition recordType) {
            this.recordType = recordType;
            pattern = new InstanceOfExpression(new IdentifierExpression("p"), type(recordType));

            final BlockStatement tryBlock = new BlockStatement();
            final RecordAttribute attribute = SourceAttribute.find(AttributeNames.Record, recordType.getSourceAttributes());
            for (final RecordComponentInfo component : attribute.getComponents()) {
                final InvocationExpression accessor = new InvocationExpression(
                    new MemberReferenceExpression(new IdentifierExpression("p"), component.getName()));
                accessor.putUserData(Keys.MEMBER_REFERENCE, method(recordType, component.getName()));
                final VariableDeclarationStatement declaration =
                    new VariableDeclarationStatement(type(component.getType()), component.getName() + "Value", accessor);
                tryBlock.getStatements().add(declaration);
                if (first == null) {
                    first = declaration;
                    firstCall = accessor;
                }
            }
            tryBlock.getStatements().add(new ExpressionStatement(new InvocationExpression(new IdentifierExpression("body"))));

            creation = new ObjectCreationExpression(type(new MetadataParser().parseTypeDescriptor("java/lang/MatchException")));
            creation.getArguments().add(message);
            creation.getArguments().add(new IdentifierExpression("e"));
            thrown = new ThrowStatement(creation);
            handler.getStatements().add(thrown);
            catchClause.setVariableName("e");
            catchClause.setBody(handler);
            guarded.setTryBlock(tryBlock);
            guarded.getCatchClauses().add(catchClause);
            matched.getStatements().add(guarded);
            matched.getStatements().add(new ReturnStatement());
            test = new IfElseStatement(pattern, matched);
            loop.setEmbeddedStatement(new BlockStatement(test, new ContinueStatement(0)));
        }
    }
}
