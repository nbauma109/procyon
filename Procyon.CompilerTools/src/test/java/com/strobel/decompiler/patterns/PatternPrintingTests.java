package com.strobel.decompiler.patterns;

import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodReference;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.languages.java.JavaOutputVisitor;
import com.strobel.decompiler.languages.java.ast.IdentifierExpression;
import org.junit.Test;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

/** Patterns are printed as a notation of their own, which is how transforms are inspected. */
public class PatternPrintingTests {
    @Test
    public void printsEveryKindOfNode() {
        final INode name = new IdentifierExpression(com.strobel.decompiler.languages.java.ast.Expression.MYSTERY_OFFSET, "x");

        assertPrints("x", new NamedNode(null, name));
        assertPrints("value:x", new NamedNode("value", name));
        assertPrints("", new AnyNode());
        assertPrints("any:*", new AnyNode("any"));
        assertPrints("backReference(any)", new BackReference("any"));
        assertPrints("identifierBackReference(any)", new IdentifierBackReference("any"));
        assertPrints("optional(x)", new OptionalNode(name));
        assertPrints("repeat(x)", new Repeat(name));
        assertPrints("parameterAt(1)", new ParameterReferenceNode(1));
        assertPrints("anyOf(IdentifierExpression)", new TypedNode(IdentifierExpression.class));
        assertPrints("memberReference[MethodReference](x)", new MemberReferenceTypeNode(name, MethodReference.class));
        assertPrints("choice(x,backReference(any))", new Choice(name, new BackReference("any")));
        assertPrints("optional(repeat(choice(x)))", new OptionalNode(new Repeat(new Choice(name))));

        final Repeat bounded = new Repeat(name);

        bounded.setMinCount(1);
        bounded.setMaxCount(2);

        assertPrints("repeat(1,2,x)", bounded);

        final TypeReference string = MetadataSystem.instance().lookupType("java/lang/String").resolve();

        assertPrints("astType(java.lang.String)", new AstTypeMatch(string));
    }

    /** Whatever a literal is escaped to has to read back as the same character. */
    @Test
    public void escapedCharactersCompileToThemselves() throws IOException, ReflectiveOperationException {
        final StringBuilder source = new StringBuilder("public class Escapes {\n");
        final int blockSize = 4096;

        for (int block = 0; block < 65536 / blockSize; block++) {
            source.append("  public static String block").append(block).append("() {\n    return \"");

            for (int i = 0; i < blockSize; i++) {
                source.append(JavaOutputVisitor.convertCharacter((char) (block * blockSize + i)));
            }

            source.append("\";\n  }\n");
        }

        final File folder = Files.createTempDirectory("escapes").toFile();
        final File file = new File(folder, "Escapes.java");
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();

        Files.write(file.toPath(), source.append("}\n").toString().getBytes(StandardCharsets.UTF_8));

        try {
            assertEquals(0, compiler.run(null, null, null, "-encoding", "UTF-8", "-nowarn", file.getPath()));

            try (final URLClassLoader loader = new URLClassLoader(new URL[] { folder.toURI().toURL() })) {
                final Class<?> escapes = loader.loadClass("Escapes");

                for (int block = 0; block < 65536 / blockSize; block++) {
                    final String text = (String) escapes.getMethod("block" + block).invoke(null);

                    assertEquals(blockSize, text.length());

                    for (int i = 0; i < blockSize; i++) {
                        assertEquals(block * blockSize + i, text.charAt(i));
                    }
                }
            }
        }
        finally {
            for (final File output : folder.listFiles()) {
                Files.delete(output.toPath());
            }

            Files.delete(folder.toPath());
        }
    }

    private static void assertPrints(final String expected, final Pattern pattern) {
        assertEquals(expected, pattern.toExpression().getText().replaceAll("\\s+", ""));
    }
}
