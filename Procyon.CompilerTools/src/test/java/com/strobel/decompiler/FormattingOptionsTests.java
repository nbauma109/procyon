package com.strobel.decompiler;

import com.strobel.decompiler.languages.java.BraceEnforcement;
import com.strobel.decompiler.languages.java.BraceStyle;
import com.strobel.decompiler.languages.java.JavaFormattingOptions;
import com.strobel.decompiler.languages.java.JavaOutputVisitor;
import com.strobel.decompiler.languages.java.Wrapping;
import com.strobel.decompiler.languages.java.ast.*;
import com.strobel.io.PathHelper;
import org.junit.Test;

import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.BufferedReader;
import java.net.URISyntaxException;
import java.util.List;
import java.util.function.BinaryOperator;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.Assert.*;

@SuppressWarnings({ "UnusedDeclaration", "FieldMayBeFinal" })
public class FormattingOptionsTests extends DecompilerTest {
    private static class Calls {
        static int[] values = { 1, 2, 3 };

        Calls(final int a, final int b) {
            System.out.println(a + b);
        }

        Calls() {
            this(1, 2);
        }

        int max(final int left, final int right) {
            return Math.max(left, right);
        }

        void idle() {
            Thread.yield();
        }

        Object make() {
            return new Calls(3, 4);
        }

        Object empty() {
            return new Calls();
        }

        Object anonymous() {
            return new Object() {
                @Override
                public String toString() {
                    return "";
                }
            };
        }

        int at(final int[] data, final int i) {
            return data[i];
        }

        int[] allocate(final int n) {
            return new int[n];
        }

        Supplier<String> reference(final Object o) {
            return o::toString;
        }

        BinaryOperator<Integer> lambda() {
            return (x, y) -> x - y;
        }

        void read(final String path) throws IOException {
            try (final FileReader r = new FileReader(path);
                 final BufferedReader b = new BufferedReader(r)) {
                System.out.println(b.readLine());
            }
        }
    }

    private static class Flow {
        void loop(final int n) {
            for (int i = 0; i < n; ++i) {
                System.out.println(i);
            }
        }

        void each(final List<String> items) {
            for (final String item : items) {
                System.out.println(item);
            }
        }

        void repeat(int n) {
            do {
                System.out.println(--n);
            }
            while (n > 0);
        }

        void guard(final int n) {
            if (n > 0) {
                return;
            }
            System.out.println(n);
        }

        void chain(final int n) {
            if (n > 0) {
                System.out.println(1);
            }
            else if (n < -5) {
                System.out.println(2);
            }
            else {
                System.out.println(3);
            }
        }

        void pick(final int n) {
            switch (n) {
                case 1:
                    System.out.println(1);
                    break;
                case 2:
                    System.out.println(2);
                    break;
                default:
                    System.out.println(3);
            }
        }
    }

    private static class Members {
        int first;
        int second;

        void run() {
            // Empty on purpose: only the layout around it is tested.
        }

        static class Nested {
        }
    }

    private interface Shape {
        int sides();
    }

    private enum Color {
        RED,
        GREEN
    }

    private enum Operation {
        NEGATE(-1) {
            @Override
            int apply(final int value) {
                return -value;
            }
        },
        KEEP(1);

        final int sign;

        Operation(final int sign) {
            this.sign = sign;
        }

        int apply(final int value) {
            return value;
        }
    }

    private static class Initialized {
        Object list = new java.util.ArrayList<String>() {
            {
                add("a");
            }
        };

        void many(final String... values) {
            // Empty on purpose: only the signature is tested.
        }

        void grid(final int[]... values) {
            // Empty on purpose: only the signature is tested.
        }

        void collect(final boolean add, final java.util.List<Object> items) {
            if (add) {
                items.add(new Object() {
                });
            }
        }
    }

    // <editor-fold defaultstate="collapsed" desc="Defaults">

    @Test
    public void testDefaultOptionsMatchUnsetOptions() {
        for (final Class<?> type : new Class<?>[] { Calls.class, Flow.class, Members.class, Shape.class, Color.class, Operation.class, Initialized.class }) {
            assertEquals(decompile(type, (JavaFormattingOptions) null), decompile(type, JavaFormattingOptions.createDefault()));
        }
    }

    @Test
    public void testCreateDefaultLayoutIsUnchanged() {
        assertContains(
            decompile(Members.class, JavaFormattingOptions.createDefault()),
            "private static class Members\n" +
            "{\n" +
            "    int first;\n" +
            "    int second;\n" +
            "    \n" +
            "    static class Nested\n" +
            "    {\n" +
            "    }\n" +
            "    \n" +
            "    void run() {\n" +
            "    }\n" +
            "}\n"
        );

        final String calls = decompile(Calls.class, JavaFormattingOptions.createDefault());

        assertContains(calls, "static int[] values = { 1, 2, 3 };\n");
        assertContains(calls, "this(1, 2);");
        assertContains(calls, "return new Calls(3, 4);");
        assertContains(calls, "return new Calls();");
        assertContains(calls, "return data[i];");
        assertContains(calls, "return new int[n];");
        assertContains(calls, "return o::toString;");
        assertContains(calls, "try (final FileReader");
        assertContains(calls, "import java.io.*;\n");
        assertContains(calls, "\n\nprivate static class Calls");
    }

    @Test
    public void testBareOptionsLayoutIsUnchanged() {
        assertContains(
            decompile(Members.class, new JavaFormattingOptions()),
            "private static class Members {\n" +
            "    int first;\n" +
            "    int second;\n" +
            "    static class Nested {\n" +
            "    }\n" +
            "    void run() {\n" +
            "    }\n" +
            "}\n"
        );

        final String calls = decompile(Calls.class, new JavaFormattingOptions());

        assertContains(calls, "this(1,2);");
        assertContains(calls, "return new Calls(3,4);");
        assertContains(calls, "return data[i];");
        assertContains(calls, "return o::toString;");
        assertContains(calls, "try (final FileReader");
        assertContains(calls, "\n\nprivate static class Calls");
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Indentation">

    @Test
    public void testIndentClassBody() {
        assertOption(Members.class, o -> o.IndentClassBody = false, "\n    int first;\n", "\nint first;\n");
    }

    @Test
    public void testIndentInterfaceBody() {
        assertOption(Shape.class, o -> o.IndentInterfaceBody = false, "\n    int sides();", "\nint sides();");
    }

    @Test
    public void testIndentEnumBody() {
        assertOption(Color.class, o -> o.IndentEnumBody = false, "\n    RED", "\nRED");
    }

    @Test
    public void testIndentEnumConstantBody() {
        assertOption(Operation.class, o -> o.IndentClassBody = false, "\n        @Override", "\n    @Override");
    }

    @Test
    public void testIndentMethodBodyAppliesToInitializerBlocks() {
        assertOption(Initialized.class, o -> o.IndentMethodBody = false, "\n            this.add(\"a\");", "\n        this.add(\"a\");");
    }

    @Test
    public void testIndentMethodBody() {
        assertOption(
            Calls.class,
            o -> o.IndentMethodBody = false,
            "void idle() {\n        Thread.yield();\n    }",
            "void idle() {\n    Thread.yield();\n    }"
        );
    }

    @Test
    public void testIndentMethodBodyOfDirectlyVisitedBlock() {
        final MethodDeclaration method = new MethodDeclaration();

        method.setBody(new BlockStatement(call("run")));

        final JavaFormattingOptions options = with(o -> o.IndentMethodBody = false);

        assertContains(print(method.getBody(), JavaFormattingOptions.createDefault()), "\n    run();");
        assertContains(print(method.getBody(), options), "\nrun();");

        final ConstructorDeclaration constructor = new ConstructorDeclaration();

        constructor.setBody(new BlockStatement(call("run")));

        assertContains(print(constructor.getBody(), options), "\nrun();");
    }

    @Test
    public void testIndentBlocks() {
        assertOption(
            Flow.class,
            o -> o.IndentBlocks = false,
            "if (n > 0) {\n            return;\n        }",
            "if (n > 0) {\n        return;\n        }"
        );
    }

    @Test
    public void testIndentBreakStatementsKeepsOtherStatements() {
        final SwitchSection section = new SwitchSection();
        final BreakStatement valuedBreak = new BreakStatement(Expression.MYSTERY_OFFSET);

        valuedBreak.setValue(new IdentifierExpression("v"));
        section.getCaseLabels().add(new CaseLabel());
        section.getStatements().add(valuedBreak);

        final SwitchStatement statement = new SwitchStatement(new IdentifierExpression("a"));

        statement.getSwitchSections().add(section);

        final JavaFormattingOptions options = JavaFormattingOptions.createDefault();
        final String expected = print(statement.clone(), options);

        options.IndentBreakStatements = false;

        assertEquals(expected, print(statement.clone(), options));

        valuedBreak.getValue().remove();
        options.IndentCaseBody = false;

        final String flat = print(statement.clone(), options);

        options.IndentBreakStatements = true;

        assertEquals(flat, print(statement.clone(), options));
    }

    @Test
    public void testIndentBreakStatements() {
        final DecompilerSettings settings = settings(JavaFormattingOptions.createDefault());

        settings.setFlattenSwitchBlocks(true);

        assertContains(decompile(Flow.class, settings), "System.out.println(1);\n                break;");

        settings.getJavaFormattingOptions().IndentBreakStatements = false;

        assertContains(decompile(Flow.class, settings), "System.out.println(1);\n            break;");
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Braces and Line Breaks">

    @Test
    public void testForBraceEnforcementRemovesBraces() {
        assertOption(
            Flow.class,
            o -> o.ForBraceEnforcement = BraceEnforcement.RemoveBraces,
            "++i) {\n            System.out.println(i);\n        }\n",
            "++i)\n            System.out.println(i);\n    }"
        );
    }

    @Test
    public void testForEachBraceEnforcementRemovesBraces() {
        final ForEachStatement loop = forEach(new BlockStatement(call("run")));
        final JavaFormattingOptions options = JavaFormattingOptions.createDefault();

        assertEquals("for (T x : items) {\n    run();\n}\n", print(loop.clone(), options));

        options.ForEachBraceEnforcement = BraceEnforcement.RemoveBraces;

        assertEquals("for (T x : items)\n    run();\n", print(loop.clone(), options));
    }

    @Test
    public void testLoopBraceEnforcementKeepsRequiredBraces() {
        final JavaFormattingOptions options = JavaFormattingOptions.createDefault();

        options.ForEachBraceEnforcement = BraceEnforcement.RemoveBraces;

        assertContains(print(forEach(new BlockStatement(call("a"), call("b"))), options), "{\n    a();\n    b();\n}");

        assertContains(
            print(forEach(new BlockStatement(new VariableDeclarationStatement(new SimpleType("T"), "y"))), options),
            "{\n    T y;\n}"
        );

        final BlockStatement commented = new BlockStatement(call("a"));

        commented.insertChildBefore(commented.getStatements().firstOrNullObject(), new Comment(" why"), Roles.COMMENT);

        assertContains(print(forEach(commented), options), "{\n    // why\n    a();\n}");
    }

    @Test
    public void testIfElseAndWhileBraceEnforcementRemoveBracesAroundSoleStatement() {
        final JavaFormattingOptions options = with(
            o -> {
                o.IfElseBraceEnforcement = BraceEnforcement.RemoveBraces;
                o.WhileBraceEnforcement = BraceEnforcement.RemoveBraces;
            }
        );

        final IfElseStatement condition = new IfElseStatement(
            new IdentifierExpression("x"),
            new BlockStatement(call("a")),
            new BlockStatement(call("b"))
        );

        assertEquals("if (x)\n    a();\nelse\n    b();\n", print(condition, options));

        final WhileStatement loop = new WhileStatement(new IdentifierExpression("x"));
        loop.setEmbeddedStatement(new BlockStatement(call("a")));

        assertEquals("while (x)\n    a();\n", print(loop, options));
    }

    @Test
    public void testIfElseBraceEnforcementKeepsRequiredBraces() {
        final JavaFormattingOptions options = with(o -> o.IfElseBraceEnforcement = BraceEnforcement.RemoveBraces);
        final BlockStatement commented = new BlockStatement(call("a"));

        commented.insertChildBefore(commented.getStatements().firstOrNullObject(), new Comment(" why"), Roles.COMMENT);

        final TypeDeclaration localClass = new TypeDeclaration();

        localClass.setClassType(ClassType.CLASS);
        localClass.setName("Local");

        final BlockStatement[] blocks = {
            new BlockStatement(),
            new BlockStatement(call("a"), call("b")),
            new BlockStatement(new VariableDeclarationStatement(new SimpleType("T"), "y")),
            new BlockStatement(new LocalTypeDeclarationStatement(Expression.MYSTERY_OFFSET, localClass)),
            commented
        };

        for (final BlockStatement block : blocks) {
            final IfElseStatement statement = new IfElseStatement(new IdentifierExpression("x"), block);

            assertEquals(print(statement.clone(), JavaFormattingOptions.createDefault()), print(statement, options));
        }
    }

    @Test
    public void testIfElseBraceEnforcementDoesNotRebindElse() {
        final IfElseStatement statement = new IfElseStatement(
            new IdentifierExpression("x"),
            new BlockStatement(new IfElseStatement(new IdentifierExpression("y"), new BlockStatement(call("a")))),
            new BlockStatement(call("c"))
        );

        assertEquals(
            "if (x) {\n    if (y)\n        a();\n} else\n    c();\n",
            print(statement, with(o -> o.IfElseBraceEnforcement = BraceEnforcement.RemoveBraces))
        );
    }

    @Test
    public void testWhileBraceEnforcementKeepsRequiredBraces() {
        final JavaFormattingOptions options = with(o -> o.WhileBraceEnforcement = BraceEnforcement.RemoveBraces);
        final WhileStatement loop = new WhileStatement(new IdentifierExpression("x"));

        loop.setEmbeddedStatement(new BlockStatement(call("a"), call("b")));

        assertEquals("while (x) {\n    a();\n    b();\n}\n", print(loop.clone(), options));

        loop.setEmbeddedStatement(new BlockStatement());

        assertEquals(print(loop.clone(), JavaFormattingOptions.createDefault()), print(loop, options));
    }

    @Test
    public void testLoopBraceEnforcementRemovesBracesAroundJumps() {
        final JavaFormattingOptions options = JavaFormattingOptions.createDefault();

        options.ForEachBraceEnforcement = BraceEnforcement.RemoveBraces;

        final Statement[] jumps = {
            new ReturnStatement(),
            new BreakStatement(Expression.MYSTERY_OFFSET),
            new ContinueStatement(Expression.MYSTERY_OFFSET),
            new ThrowStatement(new IdentifierExpression("e"))
        };

        for (final Statement jump : jumps) {
            assertFalse(print(forEach(new BlockStatement(jump)), options).contains("{"));
        }
    }

    @Test
    public void testLoopBraceEnforcementAddsBraces() {
        final ForStatement forLoop = new ForStatement(Expression.MYSTERY_OFFSET);

        forLoop.setEmbeddedStatement(call("run"));

        final ForEachStatement forEachLoop = forEach(call("run"));
        final JavaFormattingOptions options = JavaFormattingOptions.createDefault();

        assertEquals("for (; ;)\n    run();\n", print(forLoop.clone(), options));
        assertEquals("for (T x : items)\n    run();\n", print(forEachLoop.clone(), options));

        options.ForBraceEnforcement = BraceEnforcement.AddBraces;
        options.ForEachBraceEnforcement = BraceEnforcement.AddBraces;

        assertEquals("for (; ;) {\n    run();\n}\n", print(forLoop.clone(), options));
        assertEquals("for (T x : items) {\n    run();\n}\n", print(forEachLoop.clone(), options));
    }

    @Test
    public void testAlignEmbeddedIfStatements() {
        final IfElseStatement outer = new IfElseStatement(
            new IdentifierExpression("a"),
            new IfElseStatement(new IdentifierExpression("b"), call("run"))
        );

        final JavaFormattingOptions options = JavaFormattingOptions.createDefault();

        assertEquals("if (a)\n    if (b)\n        run();\n", print(outer.clone(), options));

        options.AlignEmbeddedIfStatements = true;

        assertEquals("if (a)\nif (b)\n    run();\n", print(outer.clone(), options));
    }

    @Test
    public void testAllowIfBlockInline() {
        assertOption(
            Flow.class,
            o -> o.AllowIfBlockInline = true,
            "if (n > 0) {\n            return;\n        }",
            "if (n > 0) { return; }\n        System.out.println(n);"
        );
    }

    @Test
    public void testAllowIfBlockInlineYieldsToBraceRemoval() {
        final JavaFormattingOptions options = JavaFormattingOptions.createDefault();

        options.IfElseBraceEnforcement = BraceEnforcement.RemoveBraces;

        final IfElseStatement statement = new IfElseStatement(new IdentifierExpression("a"), new BlockStatement(call("b")));
        final String expected = print(statement.clone(), options);

        options.AllowIfBlockInline = true;

        assertEquals(expected, print(statement.clone(), options));
    }

    @Test
    public void testAllowIfBlockInlineKeepsBlocksThatDoNotFit() {
        final JavaFormattingOptions options = JavaFormattingOptions.createDefault();

        options.AllowIfBlockInline = true;

        assertContains(
            print(new IfElseStatement(new IdentifierExpression("a"), new BlockStatement(call("b"), call("c"))), options),
            "{\n    b();\n    c();\n}"
        );

        assertContains(
            print(
                new IfElseStatement(new IdentifierExpression("a"), new BlockStatement(call("b")), new BlockStatement(call("c"))),
                options
            ),
            "{\n    b();\n}"
        );

        final LambdaExpression lambda = new LambdaExpression(Expression.MYSTERY_OFFSET);

        lambda.setBody(new BlockStatement(call("c")));

        assertContains(
            print(
                new IfElseStatement(
                    new IdentifierExpression("a"),
                    new BlockStatement(new ReturnStatement(lambda))
                ),
                options
            ),
            "if (a) {\n    return"
        );

        assertContains(
            print(
                new IfElseStatement(
                    new IdentifierExpression("a"),
                    new BlockStatement(new ReturnStatement(new InvocationExpression(Expression.MYSTERY_OFFSET, lambda.clone())))
                ),
                options
            ),
            "if (a) {\n    return"
        );
    }

    @Test
    public void testAllowIfBlockInlineKeepsAnonymousClasses() {
        assertContains(
            decompile(Initialized.class, with(o -> o.AllowIfBlockInline = true)),
            "if (add) {\n            items.add(new Object() {"
        );
    }

    @Test
    public void testAllowIfBlockInlineKeepsSwitchExpressions() {
        final SwitchExpression choice = new SwitchExpression(Expression.MYSTERY_OFFSET);

        choice.setGoverningExpression(new IdentifierExpression("b"));

        final String output = print(
            new IfElseStatement(new IdentifierExpression("a"), new BlockStatement(new ReturnStatement(choice))),
            with(o -> o.AllowIfBlockInline = true)
        );

        assertContains(output, "if (a) {\n    return");
    }

    @Test
    public void testPlaceElseIfOnNewLine() {
        assertOption(Flow.class, o -> o.PlaceElseIfOnNewLine = true, "} else if (n < -5)", "} else\n        if (n < -5)");
    }

    @Test
    public void testPlaceWhileOnNewLine() {
        assertOption(Flow.class, o -> o.PlaceWhileOnNewLine = true, "} while (", "}\n        while (");
    }

    @Test
    public void testPlaceWhileOnNewLineAfterSingleStatement() {
        final DoWhileStatement loop = new DoWhileStatement(Expression.MYSTERY_OFFSET);

        loop.setEmbeddedStatement(call("run"));
        loop.setCondition(new IdentifierExpression("a"));

        final JavaFormattingOptions options = JavaFormattingOptions.createDefault();
        final String expected = print(loop.clone(), options);

        options.PlaceWhileOnNewLine = true;

        assertEquals(expected, print(loop.clone(), options));
    }

    @Test
    public void testArrayInitializerBraceStyle() {
        assertOption(
            Calls.class,
            o -> o.ArrayInitializerBraceStyle = BraceStyle.NextLine,
            "values = { 1, 2, 3 };",
            "values = \n    {\n        1, 2, 3\n    };"
        );

        final JavaFormattingOptions options = JavaFormattingOptions.createDefault();

        options.ArrayInitializerWrapping = Wrapping.WrapAlways;

        assertContains(decompile(Calls.class, options), "values = \n    {\n        1,\n        2,\n        3\n    };");

        options.ArrayInitializerBraceStyle = BraceStyle.EndOfLine;

        assertContains(decompile(Calls.class, options), "values = {\n        1,\n        2,\n        3\n    };");
    }

    @Test
    public void testKeepCommentsAtFirstColumn() {
        final BlockStatement block = new BlockStatement(call("run"));

        block.insertChildBefore(block.getStatements().firstOrNullObject(), new Comment(" note"), Roles.COMMENT);

        final ForEachStatement loop = forEach(block);
        final JavaFormattingOptions options = JavaFormattingOptions.createDefault();

        assertEquals("for (T x : items) {\n    // note\n    run();\n}\n", print(loop.clone(), options));

        options.KeepCommentsAtFirstColumn = true;

        assertEquals("for (T x : items) {\n// note\n    run();\n}\n", print(loop.clone(), options));

        block.getChildrenByRole(Roles.COMMENT).firstOrNullObject().setCommentType(CommentType.MultiLine);

        assertContains(print(loop.clone(), options), "{\n    /* note*/");
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Blank Lines">

    @Test
    public void testBlankLinesAfterImports() {
        assertOption(Calls.class, o -> o.BlankLinesAfterImports = 3, "*;\n\nprivate static class", "*;\n\n\n\nprivate static class");
    }

    @Test
    public void testBlankLinesBeforeFirstDeclaration() {
        assertOption(Members.class, o -> o.BlankLinesBeforeFirstDeclaration = 1, "{\n    int first;", "{\n    \n    int first;");
    }

    @Test
    public void testBlankLinesBetweenFieldsAndOtherMembers() {
        assertOption(
            Operation.class,
            o -> o.BlankLinesBetweenMembers = 2,
            "KEEP(1);\n    \n    final int sign;",
            "KEEP(1);\n    \n    \n    final int sign;"
        );
    }

    @Test
    public void testBlankLinesBetweenTypes() {
        assertOption(
            Members.class,
            o -> o.BlankLinesBetweenTypes = 2,
            "int second;\n    \n    static class Nested",
            "int second;\n    \n    \n    static class Nested"
        );
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Spaces">

    @Test
    public void testMethodDeclarationSpacing() {
        assertOption(Calls.class, o -> o.SpaceBetweenEmptyMethodDeclarationParentheses = true, "void idle()", "void idle( )");
        assertOption(Calls.class, o -> o.SpaceBeforeMethodDeclarationParameterComma = true, "int max(final int left, final", "int max(final int left , final");
        assertOption(Calls.class, o -> o.SpaceAfterMethodDeclarationParameterComma = false, "int max(final int left, final", "int max(final int left,final");
    }

    @Test
    public void testMethodCallSpacing() {
        assertOption(Calls.class, o -> o.SpaceBetweenEmptyMethodCallParentheses = true, "Thread.yield();", "Thread.yield( );");
        assertOption(Calls.class, o -> o.SpaceBeforeMethodCallParameterComma = true, "Math.max(left, right)", "Math.max(left , right)");
        assertOption(Calls.class, o -> o.SpaceAfterMethodCallParameterComma = false, "Math.max(left, right)", "Math.max(left,right)");
    }

    @Test
    public void testConstructorDeclarationSpacing() {
        assertOption(Calls.class, o -> o.SpaceBetweenEmptyConstructorDeclarationParentheses = true, "Calls() {", "Calls( ) {");
        assertOption(Calls.class, o -> o.SpaceBeforeConstructorDeclarationParameterComma = true, "Calls(final int a, final", "Calls(final int a , final");
        assertOption(Calls.class, o -> o.SpaceAfterConstructorDeclarationParameterComma = false, "Calls(final int a, final", "Calls(final int a,final");
        assertOption(Calls.class, o -> o.SpaceWithinConstructorDeclarationParentheses = true, "Calls(final int a, final int b)", "Calls( final int a, final int b )");
    }

    @Test
    public void testNewSpacing() {
        assertOption(Calls.class, o -> o.SpaceBeforeNewParentheses = true, "new Calls(3, 4)", "new Calls (3, 4)");
        assertOption(Calls.class, o -> o.SpacesWithinNewParentheses = true, "new Calls(3, 4)", "new Calls( 3, 4 )");
        assertOption(Calls.class, o -> o.SpacesBetweenEmptyNewParentheses = true, "new Calls();", "new Calls( );");
        assertOption(Calls.class, o -> o.SpaceBeforeNewParameterComma = true, "new Calls(3, 4)", "new Calls(3 , 4)");
        assertOption(Calls.class, o -> o.SpaceAfterNewParameterComma = false, "new Calls(3, 4)", "new Calls(3,4)");
        assertOption(Calls.class, o -> o.SpaceBeforeNewParentheses = true, "new Object() {", "new Object () {");
    }

    @Test
    public void testFieldAndLocalVariableCommaSpacing() {
        final FieldDeclaration field = new FieldDeclaration();

        field.setReturnType(new SimpleType("T"));
        field.getVariables().add(new VariableInitializer("a"));
        field.getVariables().add(new VariableInitializer("b"));

        final VariableDeclarationStatement local = new VariableDeclarationStatement(new SimpleType("T"), "a");

        local.getVariables().add(new VariableInitializer("b"));

        final JavaFormattingOptions options = JavaFormattingOptions.createDefault();

        assertEquals("T a, b;\n", print(field.clone(), options));
        assertEquals("T a, b;\n", print(local.clone(), options));

        options.SpaceBeforeFieldDeclarationComma = true;
        options.SpaceAfterFieldDeclarationComma = false;

        assertEquals("T a ,b;\n", print(field.clone(), options));
        assertEquals("T a, b;\n", print(local.clone(), options));

        options.SpaceBeforeLocalVariableDeclarationComma = true;
        options.SpaceAfterLocalVariableDeclarationComma = false;

        assertEquals("T a ,b;\n", print(local.clone(), options));
    }

    @Test
    public void testTryWithResourcesSpacing() {
        assertOption(Calls.class, o -> o.SpaceBeforeUsingParentheses = false, "try (final", "try(final");
        assertOption(Calls.class, o -> o.SpacesWithinUsingParentheses = true, "try (final", "try ( final");
        assertContains(decompile(Calls.class, with(o -> o.SpacesWithinUsingParentheses = true)), "(r) ) {");
    }

    @Test
    public void testBracketSpacing() {
        assertOption(Calls.class, o -> o.SpacesBeforeBrackets = true, "return data[i];", "return data [i];");
        assertOption(Calls.class, o -> o.SpacesWithinBrackets = true, "return data[i];", "return data[ i ];");
        assertOption(Calls.class, o -> o.SpacesWithinBrackets = true, "new int[n]", "new int[ n ]");
        assertOption(Calls.class, o -> o.SpaceBeforeArrayDeclarationBrackets = true, "static int[] values", "static int [] values");
    }

    @Test
    public void testVarargsBracketSpacing() {
        final JavaFormattingOptions options = with(o -> o.SpaceBeforeArrayDeclarationBrackets = true);
        final String output = decompile(Initialized.class, options);

        assertContains(output, "String... values");
        assertContains(output, "int []... values");
    }

    @Test
    public void testMethodReferenceSpacing() {
        assertOption(Calls.class, o -> o.SpaceInNamedArgumentAfterDoubleColon = true, "o::toString", "o:: toString");
    }

    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="Helpers">

    private static ExpressionStatement call(final String name) {
        return new ExpressionStatement(new InvocationExpression(Expression.MYSTERY_OFFSET, new IdentifierExpression(name)));
    }

    private static ForEachStatement forEach(final Statement body) {
        final ForEachStatement loop = new ForEachStatement(Expression.MYSTERY_OFFSET);

        loop.setVariableType(new SimpleType("T"));
        loop.setVariableName("x");
        loop.setInExpression(new IdentifierExpression("items"));
        loop.setEmbeddedStatement(body);

        return loop;
    }

    private static String print(final AstNode node, final JavaFormattingOptions options) {
        final PlainTextOutput output = new PlainTextOutput();

        node.acceptVisitor(new JavaOutputVisitor(output, settings(options)), null);

        return normalize(output.toString());
    }

    private static JavaFormattingOptions with(final Consumer<JavaFormattingOptions> change) {
        final JavaFormattingOptions options = JavaFormattingOptions.createDefault();

        change.accept(options);

        return options;
    }

    private static DecompilerSettings settings(final JavaFormattingOptions options) {
        final DecompilerSettings settings = defaultSettings();

        settings.setJavaFormattingOptions(options);

        return settings;
    }

    private static String decompile(final Class<?> type, final JavaFormattingOptions options) {
        return decompile(type, settings(options));
    }

    private static String decompile(final Class<?> type, final DecompilerSettings settings) {
        try {
            final File root = new File(type.getProtectionDomain().getCodeSource().getLocation().toURI());
            final String path = PathHelper.combine(root.getPath(), type.getName().replace('.', '/') + ".class");
            final PlainTextOutput output = new PlainTextOutput();

            Decompiler.decompile(path, output, settings);

            return normalize(output.toString());
        }
        catch (final URISyntaxException e) {
            throw new AssertionError(e);
        }
    }

    private static String normalize(final String text) {
        return text.replace("\r\n", "\n");
    }

    private static void assertContains(final String actual, final String expected) {
        assertTrue("Expected:\n" + expected + "\nin:\n" + actual, actual.contains(expected));
    }

    /**
     * Asserts that the default options produce {@code before}, and that the changed option turns it into {@code after}.
     */
    private static void assertOption(
        final Class<?> type,
        final Consumer<JavaFormattingOptions> change,
        final String before,
        final String after) {

        final String unchanged = decompile(type, JavaFormattingOptions.createDefault());
        final String changed = decompile(type, with(change));

        assertContains(unchanged, before);
        assertFalse(unchanged.contains(after));
        assertContains(changed, after);
    }

    // </editor-fold>
}
