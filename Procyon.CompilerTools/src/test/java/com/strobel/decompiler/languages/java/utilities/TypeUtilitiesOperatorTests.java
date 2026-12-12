package com.strobel.decompiler.languages.java.utilities;

import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.languages.java.ast.BinaryOperatorType;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;

/** A binary operator applies to the operand types to which the Java compiler lets it apply. */
public class TypeUtilitiesOperatorTests {
    private static final String[] TYPE_NAMES = {
        "boolean", "byte", "char", "short", "int", "long", "float", "double",
        "Boolean", "Integer", "Long", "String", "Object"
    };

    private static final BinaryOperatorType[] OPERATORS = {
        BinaryOperatorType.BITWISE_AND, BinaryOperatorType.BITWISE_OR, BinaryOperatorType.EXCLUSIVE_OR,
        BinaryOperatorType.LOGICAL_AND, BinaryOperatorType.LOGICAL_OR, BinaryOperatorType.GREATER_THAN,
        BinaryOperatorType.GREATER_THAN_OR_EQUAL, BinaryOperatorType.LESS_THAN, BinaryOperatorType.LESS_THAN_OR_EQUAL,
        BinaryOperatorType.EQUALITY, BinaryOperatorType.INEQUALITY, BinaryOperatorType.ADD,
        BinaryOperatorType.SUBTRACT, BinaryOperatorType.MULTIPLY, BinaryOperatorType.DIVIDE,
        BinaryOperatorType.MODULUS, BinaryOperatorType.SHIFT_LEFT, BinaryOperatorType.SHIFT_RIGHT,
        BinaryOperatorType.UNSIGNED_SHIFT_RIGHT
    };

    private static final String[] TOKENS = {
        "&", "|", "^", "&&", "||", ">", ">=", "<", "<=", "==", "!=", "+", "-", "*", "/", "%", "<<", ">>", ">>>"
    };

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void operatorsApplyToTheSameOperandsAsInTheCompiler() throws IOException {
        final Set<Integer> rejected = compile();
        final List<String> differences = new ArrayList<>();
        int line = 2;

        for (int op = 0; op < OPERATORS.length; op++) {
            for (final String left : TYPE_NAMES) {
                for (final String right : TYPE_NAMES) {
                    final boolean expected = !rejected.contains(line++);

                    if (isLenient(OPERATORS[op], left, right)) {
                        continue;
                    }

                    final boolean actual = TypeUtilities.isBinaryOperatorApplicable(
                        OPERATORS[op], type(left), type(right), null, false);

                    if (expected != actual) {
                        differences.add(left + ' ' + TOKENS[op] + ' ' + right + ": the compiler says " + expected);
                    }
                }
            }
        }

        assertTrue(differences.size() + " differences:\n" + String.join("\n", differences), differences.isEmpty());
    }

    /**
     * The utility is meant for decompiled code, in which booleans are integers and a primitive may be
     * compared with an object, so it accepts some operands which the compiler rejects.
     */
    private static boolean isLenient(final BinaryOperatorType operator, final String left, final String right) {
        final boolean booleans = isBoolean(left) || isBoolean(right);

        switch (operator) {
            case BITWISE_AND:
            case BITWISE_OR:
            case EXCLUSIVE_OR:
                return booleans && !(isBoolean(left) && isBoolean(right));

            case EQUALITY:
            case INEQUALITY:
                return "Object".equals(left) && isPrimitive(right) || "Object".equals(right) && isPrimitive(left);

            default:
                return false;
        }
    }

    private static boolean isBoolean(final String name) {
        return "boolean".equals(name) || "Boolean".equals(name);
    }

    private static boolean isPrimitive(final String name) {
        return Character.isLowerCase(name.charAt(0));
    }

    @Test
    public void classifiesTypesAsPrimitiveBooleanOrArithmetic() {
        assertTrue(TypeUtilities.isPrimitive(BuiltinTypes.Integer));
        assertFalse(TypeUtilities.isPrimitive(type("Integer")));
        assertFalse(TypeUtilities.isPrimitive(null));
        assertTrue(TypeUtilities.isPrimitiveOrWrapper(type("Integer")));
        assertFalse(TypeUtilities.isPrimitiveOrWrapper(type("String")));
        assertFalse(TypeUtilities.isPrimitiveOrWrapper(null));
        assertTrue(TypeUtilities.isBoolean(type("Boolean")));
        assertTrue(TypeUtilities.isBoolean(type("boolean")));
        assertFalse(TypeUtilities.isBoolean(type("int")));
        assertFalse(TypeUtilities.isBoolean(null));
        assertTrue(TypeUtilities.isArithmetic(type("Long")));
        assertTrue(TypeUtilities.isArithmetic(type("char")));
        assertFalse(TypeUtilities.isArithmetic(type("Boolean")));
        assertFalse(TypeUtilities.isArithmetic(type("Object")));
        assertFalse(TypeUtilities.isArithmetic(null));
        assertTrue(TypeUtilities.isBinaryOperatorApplicable(BinaryOperatorType.ADD, null, type("int"), null, true));
    }

    @Test
    public void acceptsLiteralsWhichFitTheTargetType() {
        assertTrue(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Byte, 127));
        assertFalse(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Byte, 128));
        assertTrue(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Character, 65535));
        assertFalse(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Character, -1));
        assertTrue(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Short, (short) -32768));
        assertFalse(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Short, 32768));
        assertTrue(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Integer, 'c'));
        assertFalse(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Integer, 1L));
        assertTrue(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Long, 1L));
        assertTrue(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Float, 1L));
        assertTrue(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Float, 0.5d));
        assertFalse(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Float, 0.1d));
        assertTrue(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Double, 0.1f));
        assertFalse(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Long, 0.5d));
        assertTrue(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Boolean, true));
        assertFalse(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Boolean, 1));
        assertFalse(TypeUtilities.isValidPrimitiveLiteralAssignment(BuiltinTypes.Integer, true));
        assertFalse(TypeUtilities.isValidPrimitiveLiteralAssignment(type("String"), 1));
    }

    private static TypeReference type(final String name) {
        switch (name) {
            case "boolean": return BuiltinTypes.Boolean;
            case "byte": return BuiltinTypes.Byte;
            case "char": return BuiltinTypes.Character;
            case "short": return BuiltinTypes.Short;
            case "int": return BuiltinTypes.Integer;
            case "long": return BuiltinTypes.Long;
            case "float": return BuiltinTypes.Float;
            case "double": return BuiltinTypes.Double;
            default:
                return MetadataSystem.instance().lookupType("java/lang/" + name);
        }
    }

    /** Compiles one operation per line, and returns the lines which are rejected. */
    private Set<Integer> compile() throws IOException {
        final StringBuilder source = new StringBuilder("class Operations {\n");
        int method = 0;

        for (int op = 0; op < OPERATORS.length; op++) {
            for (final String left : TYPE_NAMES) {
                for (final String right : TYPE_NAMES) {
                    source.append("  void m").append(method++).append('(').append(left).append(" a, ")
                          .append(right).append(" b) { Object r = a ").append(TOKENS[op]).append(" b; }\n");
                }
            }
        }

        source.append("}\n");

        final File file = new File(folder.newFolder(), "Operations.java");
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        final DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();

        Files.write(file.toPath(), source.toString().getBytes(StandardCharsets.UTF_8));

        try (final StandardJavaFileManager files = compiler.getStandardFileManager(diagnostics, null, null)) {
            compiler.getTask(
                null, files, diagnostics, Arrays.asList("-d", file.getParent(), "-Xmaxerrs", "100000", "-proc:none"),
                null, files.getJavaFileObjects(file)
            ).call();
        }

        final Set<Integer> rejected = new HashSet<>();

        for (final Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
            if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
                rejected.add((int) diagnostic.getLineNumber());
            }
        }

        return rejected;
    }
}
