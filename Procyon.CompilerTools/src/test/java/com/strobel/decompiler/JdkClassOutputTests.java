package com.strobel.decompiler;

import com.strobel.assembler.InputTypeLoader;
import com.strobel.decompiler.languages.Language;
import com.strobel.decompiler.languages.Languages;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.Assert.*;

/**
 * Every language has to render classes of the class library, which exercise far more constructs than
 * handwritten samples, and colouring the output must not change its text.
 */
@RunWith(Parameterized.class)
public class JdkClassOutputTests {
    private static final Pattern ESCAPE_SEQUENCE = Pattern.compile("\u001b\\[[0-9;]*m");

    private static final String[] CLASSES = {
        "java/lang/String", "java/lang/Integer", "java/lang/Character", "java/lang/Class", "java/lang/Thread",
        "java/lang/Math", "java/lang/Enum", "java/lang/ProcessBuilder", "java/util/ArrayList",
        "java/util/HashMap", "java/util/TreeMap", "java/util/Arrays", "java/util/Collections",
        "java/util/Formatter", "java/util/Scanner", "java/util/PriorityQueue", "java/util/EnumMap",
        "java/util/concurrent/ConcurrentHashMap", "java/util/concurrent/ThreadPoolExecutor",
        "java/util/concurrent/TimeUnit", "java/util/regex/Pattern", "java/util/stream/Collectors",
        "java/io/ObjectInputStream", "java/math/BigInteger", "java/net/URI", "java/text/DecimalFormat",
        "java/nio/charset/CharsetDecoder", "java/time/format/DateTimeFormatterBuilder",
        "java/lang/Deprecated", "java/lang/annotation/RetentionPolicy", "java/lang/Comparable"
    };

    @Parameterized.Parameters(name = "{0}")
    public static List<Object[]> classes() {
        final List<Object[]> parameters = new ArrayList<>();

        for (final String name : CLASSES) {
            parameters.add(new Object[] { name });
        }

        return parameters;
    }

    private final String internalName;

    public JdkClassOutputTests(final String internalName) {
        this.internalName = internalName;
    }

    @Test
    public void rendersJavaSource() {
        final String text = assertSameText(Languages.java(), new DecompilerSettings());
        final DecompilerSettings verbose = new DecompilerSettings();

        verbose.setForceExplicitImports(true);
        verbose.setForceExplicitTypeArguments(true);
        verbose.setForceFullyQualifiedReferences(true);
        verbose.setRetainRedundantCasts(true);
        verbose.setShowSyntheticMembers(true);
        verbose.setFlattenSwitchBlocks(true);
        verbose.setShowDebugLineNumbers(true);
        verbose.setIncludeLineNumbersInBytecode(true);
        verbose.setSimplifyMemberReferences(true);
        verbose.setMergeVariables(true);

        final String simpleName = internalName.substring(internalName.lastIndexOf('/') + 1);

        assertTrue(text, text.contains(simpleName));
        assertTrue(assertSameText(Languages.java(), verbose).contains(simpleName));
    }

    @Test
    public void rendersBytecode() {
        final DecompilerSettings settings = new DecompilerSettings();

        settings.setIncludeLineNumbersInBytecode(true);

        assertTrue(assertSameText(Languages.bytecode(), settings).contains(internalName.replace('/', '.')));
    }

    @Test
    public void rendersTheOptimizedSyntaxTree() {
        assertSameText(Languages.bytecodeAst(), new DecompilerSettings());
    }

    private String assertSameText(final Language language, final DecompilerSettings settings) {
        final String plain = render(language, settings, new PlainTextOutput());
        final String coloured = render(language, settings, new AnsiTextOutput());

        assertFalse(plain, plain.contains("could not be decompiled"));
        assertFalse(plain, plain.contains("!!! ERROR"));
        // A syntax tree which fails to build is rendered as a stack trace.
        assertFalse(plain, plain.contains("at com.strobel."));
        assertEquals(plain, ESCAPE_SEQUENCE.matcher(coloured).replaceAll(""));
        return plain;
    }

    private String render(final Language language, final DecompilerSettings settings, final ITextOutput output) {
        settings.setLanguage(language);
        settings.setTypeLoader(new InputTypeLoader());
        Decompiler.decompile(internalName, output, settings);
        return output.toString();
    }
}
