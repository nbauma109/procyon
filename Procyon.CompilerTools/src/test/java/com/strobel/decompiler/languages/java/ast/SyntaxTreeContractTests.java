package com.strobel.decompiler.languages.java.ast;

import com.strobel.assembler.InputTypeLoader;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.decompiler.DecompilationOptions;
import com.strobel.decompiler.DecompilerSettings;
import com.strobel.decompiler.PlainTextOutput;
import com.strobel.decompiler.languages.java.JavaLanguage;
import com.strobel.decompiler.languages.java.JavaOutputVisitor;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.*;

import static org.junit.Assert.*;

/** The contracts every node of a syntax tree has to honour, checked on the trees of real classes. */
@RunWith(Parameterized.class)
public class SyntaxTreeContractTests {
    private static final String[] CLASSES = {
        "java/lang/Enum", "java/util/concurrent/TimeUnit", "java/util/stream/Collectors",
        "java/lang/annotation/Retention", "java/util/Optional", "java/net/URI"
    };

    private static final int REPORTED = 40;

    @Parameterized.Parameters(name = "{0}")
    public static List<String> classes() {
        return Arrays.asList(CLASSES);
    }

    private final String internalName;
    private final Set<String> violations = new TreeSet<>();

    public SyntaxTreeContractTests(final String internalName) {
        this.internalName = internalName;
    }

    @Test
    public void copiesMatchAndPrintLikeTheOriginal() {
        final CompilationUnit tree = tree();
        final AstNode copy = tree.clone();

        assertEquals(print(tree), print(copy));

        final List<AstNode> originals = nodes(tree);
        final List<AstNode> copies = nodes(copy);

        assertEquals(originals.size(), copies.size());

        for (int i = 0; i < originals.size(); i++) {
            final AstNode original = originals.get(i);

            if (original.getClass() != copies.get(i).getClass()) {
                violations.add("copy of " + name(original) + " is a " + name(copies.get(i)));
            }
            else if (!original.matches(copies.get(i)) && childrenMatch(original, copies.get(i))) {
                violations.add(name(original) + " does not match its copy: " + brief(original));
            }
        }

        report();
    }

    @Test
    public void nodesOfOtherKindsOrNamesDoNotMatch() {
        final MethodDeclaration method = new MethodDeclaration();
        final ConstructorDeclaration constructor = new ConstructorDeclaration();

        method.setBody(new BlockStatement());
        constructor.setBody(new BlockStatement());
        assertFalse(constructor.matches(method));
        assertTrue(constructor.matches(constructor.clone()));

        final MethodGroupExpression first = new MethodGroupExpression(0, new IdentifierExpression(0, "a"), "run");
        final MethodGroupExpression second = new MethodGroupExpression(0, new IdentifierExpression(0, "a"), "stop");
        final MethodGroupExpression third = new MethodGroupExpression(0, new IdentifierExpression(0, "b"), "run");

        assertTrue(first.matches(first.clone()));
        assertFalse(first.matches(second));
        assertFalse(first.matches(third));
    }

    @Test
    public void matchingConcreteNodesIsSymmetric() {
        final Map<Class<?>, List<AstNode>> byClass = new LinkedHashMap<>();

        for (final AstNode node : nodes(tree())) {
            final List<AstNode> samples = byClass.computeIfAbsent(node.getClass(), c -> new ArrayList<>());

            if (samples.size() < 25) {
                samples.add(node);
            }
        }

        for (final List<AstNode> samples : byClass.values()) {
            for (final AstNode first : samples) {
                for (final AstNode second : samples) {
                    if (first.matches(second) != second.matches(first)) {
                        violations.add(name(first) + ": " + brief(first) + " / " + brief(second));
                    }
                }
            }
        }

        report();
    }

    @Test
    public void accessorsReturnChildrenAndAcceptReplacements() throws IllegalAccessException {
        final AstNode copy = tree().clone();

        for (final AstNode node : nodes(copy)) {
            for (final Method getter : node.getClass().getMethods()) {
                if (!isChildAccessor(getter)) {
                    continue;
                }

                final Object value = invoke(getter, node);

                if (value instanceof AstNodeCollection<?>) {
                    for (final Object element : (AstNodeCollection<?>) value) {
                        if (((AstNode) element).getParent() != node) {
                            violations.add(name(node) + '.' + getter.getName() + " has a foreign element");
                        }
                    }
                }
                else if (value instanceof AstNode && !((AstNode) value).isNull()) {
                    final AstNode child = (AstNode) value;

                    if (child.getParent() != null && child.getParent() != node) {
                        violations.add(name(node) + '.' + getter.getName() + " is not a child");
                    }
                    else if (child.getParent() == node) {
                        replace(node, getter, child);
                    }
                }
            }
        }

        report();
    }

    @Test
    public void declaredVariablesCanBeResolvedByName() {
        for (final AstNode node : nodes(tree())) {
            // Only declarations which record their variable can be resolved: those the loop transforms make, and
            // those of several variables, do not.
            if (node instanceof VariableDeclarationStatement && recordsItsVariable((VariableDeclarationStatement) node)) {
                for (final VariableInitializer variable : ((VariableDeclarationStatement) node).getVariables()) {
                    final NameResolveResult found = JavaNameResolver.resolve(variable.getName(), variable);

                    if (!found.hasMatch()) {
                        violations.add("unresolved " + variable.getName() + " in " + brief(node));
                    }
                }
            }
        }

        report();
    }

    private static boolean recordsItsVariable(final VariableDeclarationStatement declaration) {
        return declaration.getVariables().size() == 1 &&
               (declaration.getUserData(Keys.VARIABLE) != null ||
                declaration.getVariables().firstOrNullObject().getUserData(Keys.VARIABLE) != null);
    }

    /** Tells whether the children match, so that only the node at fault is reported. */
    private static boolean childrenMatch(final AstNode original, final AstNode copy) {
        AstNode first = original.getFirstChild();
        AstNode second = copy.getFirstChild();

        while (first != null && second != null) {
            if (!first.matches(second)) {
                return false;
            }

            first = first.getNextSibling();
            second = second.getNextSibling();
        }

        return true;
    }

    private void replace(final AstNode node, final Method getter, final AstNode child) throws IllegalAccessException {
        for (final Method setter : node.getClass().getMethods()) {
            if (setter.getName().equals('s' + getter.getName().substring(1)) &&
                setter.getParameterTypes().length == 1 &&
                setter.getParameterTypes()[0] == getter.getReturnType()) {

                final AstNode replacement = child.clone();

                try {
                    setter.invoke(node, replacement);
                }
                catch (final InvocationTargetException e) {
                    violations.add(name(node) + '.' + setter.getName() + " threw " + e.getCause());
                    return;
                }

                if (invoke(getter, node) != replacement || replacement.getParent() != node) {
                    violations.add(name(node) + '.' + setter.getName() + " did not replace the child");
                }

                return;
            }
        }
    }

    private Object invoke(final Method getter, final AstNode node) throws IllegalAccessException {
        try {
            return getter.invoke(node);
        }
        catch (final InvocationTargetException e) {
            violations.add(name(node) + '.' + getter.getName() + " threw " + e.getCause());
            return null;
        }
    }

    private static boolean isChildAccessor(final Method method) {
        return method.getName().startsWith("get") &&
               method.getParameterTypes().length == 0 &&
               !Modifier.isStatic(method.getModifiers()) &&
               method.getDeclaringClass() != AstNode.class &&
               // Neighbouring statements are not children.
               !method.getName().endsWith("NextStatement") &&
               !method.getName().endsWith("PreviousStatement") &&
               !method.isBridge() &&
               (AstNode.class.isAssignableFrom(method.getReturnType()) ||
                AstNodeCollection.class.isAssignableFrom(method.getReturnType()));
    }

    private CompilationUnit tree() {
        final DecompilerSettings settings = new DecompilerSettings();

        settings.setTypeLoader(new InputTypeLoader());

        final TypeReference reference = new MetadataSystem(settings.getTypeLoader()).lookupType(internalName);

        assertNotNull(internalName, reference);

        final TypeDefinition type = reference.resolve();
        final DecompilationOptions options = new DecompilationOptions();

        options.setSettings(settings);
        options.setFullDecompilation(true);

        return new JavaLanguage().decompileTypeToAst(type, options);
    }

    private static String print(final AstNode node) {
        final PlainTextOutput output = new PlainTextOutput();

        node.acceptVisitor(new JavaOutputVisitor(output, DecompilerSettings.javaDefaults()), null);
        return output.toString();
    }

    private static List<AstNode> nodes(final AstNode root) {
        final List<AstNode> nodes = new ArrayList<>();

        for (final AstNode node : root.getDescendantsAndSelf()) {
            nodes.add(node);
        }

        return nodes;
    }

    private static String name(final AstNode node) {
        return node.getClass().getSimpleName();
    }

    private static String brief(final AstNode node) {
        final String text = print(node).replaceAll("\\s+", " ");

        return text.substring(0, Math.min(80, text.length()));
    }

    private void report() {
        final List<String> shown = new ArrayList<>(violations);

        assertTrue(violations.size() + " violations:\n" +
                   String.join("\n", shown.subList(0, Math.min(REPORTED, shown.size()))), violations.isEmpty());
    }
}
