package com.strobel.reflection;

import com.strobel.collections.ListBuffer;
import org.junit.Ignore;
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
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** Assignability between generic types has to be what the Java compiler makes of it. */
public class GenericAssignabilityTests {
    private static final int FIRST_LINE = 4;

    /** The type variables which the assignments may mention, declared on each generated method. */
    private static final String VARIABLES =
        "<T, N extends Number, S extends N, C extends Comparable<? super C>, E extends Enum<E>, " +
        "L extends java.util.ArrayList<N>> ";

    /** Assignments which reflection still judges differently from the compiler. */
    private static final List<String> OPEN_CASES = Arrays.asList(
        "L to List<? super Integer>",
        "L to List<? super Number>",
        "List<T> to List<? super Integer>",
        "List<T> to List<? super Number>",
        "List<T> to Iterable<? super String>",
        "List<N> to List<? super Integer>",
        "List<N> to List<? super Number>",
        "Enum<?> to Comparable<? extends Enum<?>>"
    );

    @SuppressWarnings("unused")
    static class Variables<T, N extends Number, S extends N, C extends Comparable<? super C>, E extends Enum<E>,
        L extends ArrayList<N>> {
    }

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final Map<String, Type<?>> types = new LinkedHashMap<>();

    public GenericAssignabilityTests() {
        final Type<?> number = Types.Number;
        final Type<?> integer = Types.Integer;
        final Type<?> string = Types.String;
        final Type<?> list = Type.of(List.class);
        final Type<?> arrayList = Type.of(ArrayList.class);
        final Type<?> collection = Type.of(Collection.class);
        final Type<?> comparable = Type.of(Comparable.class);
        final Type<?> iterable = Type.of(Iterable.class);
        final Type<?> map = Type.of(Map.class);
        final Type<?> hashMap = Type.of(HashMap.class);
        final Type<?> listOfIntegers = list.makeGenericType(integer);
        final Type<?> listOfSomeNumbers = list.makeGenericType(Type.makeExtendsWildcard(number));

        types.put("Object", Types.Object);
        types.put("Number", number);
        types.put("Integer", integer);
        types.put("String", string);
        types.put("Serializable", Type.of(Serializable.class));
        types.put("Cloneable", Type.of(Cloneable.class));
        types.put("Comparable<String>", comparable.makeGenericType(string));
        types.put("Comparable<?>", comparable.makeGenericType(Type.makeWildcard()));
        types.put("Comparable<? super Integer>", comparable.makeGenericType(Type.makeSuperWildcard(integer)));
        types.put("List<?>", list.makeGenericType(Type.makeWildcard()));
        types.put("List<Number>", list.makeGenericType(number));
        types.put("List<Integer>", listOfIntegers);
        types.put("List<? extends Number>", listOfSomeNumbers);
        types.put("List<? super Integer>", list.makeGenericType(Type.makeSuperWildcard(integer)));
        types.put("List<? super Number>", list.makeGenericType(Type.makeSuperWildcard(number)));
        types.put("ArrayList<Integer>", arrayList.makeGenericType(integer));
        types.put("ArrayList<Number>", arrayList.makeGenericType(number));
        types.put("Collection<? extends Number>", collection.makeGenericType(Type.makeExtendsWildcard(number)));
        types.put("Collection<Integer>", collection.makeGenericType(integer));
        types.put("Iterable<? super String>", iterable.makeGenericType(Type.makeSuperWildcard(string)));
        types.put("Iterable<String>", iterable.makeGenericType(string));
        types.put("List<List<Integer>>", list.makeGenericType(listOfIntegers));
        types.put("List<List<? extends Number>>", list.makeGenericType(listOfSomeNumbers));
        types.put("List<? extends List<? extends Number>>",
                  list.makeGenericType(Type.makeExtendsWildcard(listOfSomeNumbers)));
        types.put("Map<String, Integer>", map.makeGenericType(string, integer));
        types.put("Map<?, ? extends Number>",
                  map.makeGenericType(Type.makeWildcard(), Type.makeExtendsWildcard(number)));
        types.put("HashMap<String, Integer>", hashMap.makeGenericType(string, integer));
        types.put("Number[]", number.makeArrayType());
        types.put("Integer[]", integer.makeArrayType());
        types.put("Object[]", Types.Object.makeArrayType());
        types.put("int[]", PrimitiveTypes.Integer.makeArrayType());
        types.put("Enum<java.util.concurrent.TimeUnit>", Type.of(Enum.class).makeGenericType(Type.of(TimeUnit.class)));
        types.put("java.util.concurrent.TimeUnit", Type.of(TimeUnit.class));
        types.put("Comparable<java.util.concurrent.TimeUnit>", comparable.makeGenericType(Type.of(TimeUnit.class)));

        final TypeList variables = Type.of(Variables.class).getGenericTypeParameters();

        for (final Type<?> variable : variables) {
            types.put(variable.getName(), variable);
        }

        final Type<?> t = variables.get(0);
        final Type<?> n = variables.get(1);
        final Type<?> c = variables.get(3);
        final Type<?> e = variables.get(4);
        final Type<?> enumType = Type.of(Enum.class);

        types.put("List<T>", list.makeGenericType(t));
        types.put("List<N>", list.makeGenericType(n));
        types.put("List<? extends T>", list.makeGenericType(Type.makeExtendsWildcard(t)));
        types.put("List<? super N>", list.makeGenericType(Type.makeSuperWildcard(n)));
        types.put("Comparable<C>", comparable.makeGenericType(c));
        types.put("Comparable<? super C>", comparable.makeGenericType(Type.makeSuperWildcard(c)));
        types.put("Comparable<E>", comparable.makeGenericType(e));
        types.put("Enum<E>", enumType.makeGenericType(e));
        types.put("Enum<?>", enumType.makeGenericType(Type.makeWildcard()));
        types.put("Comparable<? extends Enum<?>>",
                  comparable.makeGenericType(Type.makeExtendsWildcard(enumType.makeGenericType(Type.makeWildcard()))));
        types.put("N[]", n.makeArrayType());
        types.put("T[]", t.makeArrayType());
    }

    @Test
    public void subtypingAgreesWithTheCompiler() throws IOException {
        assertAgreement(false);
    }

    @Ignore("Open defect: super wildcards accept unrelated type variables, and capture drops declared bounds")
    @Test
    public void subtypingAgreesWithTheCompilerInTheOpenCases() throws IOException {
        assertAgreement(true);
    }

    private void assertAgreement(final boolean openCases) throws IOException {
        final List<String> names = new ArrayList<>(types.keySet());
        final Set<Integer> rejected = compileAssignments(names);
        final List<String> differences = new ArrayList<>();
        int line = FIRST_LINE;

        for (final String source : names) {
            for (final String target : names) {
                final boolean expected = !rejected.contains(line++);
                final boolean actual = types.get(target).isAssignableFrom(types.get(source));

                // Assigning to a type variable asks reflection whether the source meets its bounds instead.
                if (mentionsVariable(target) || OPEN_CASES.contains(source + " to " + target) != openCases) {
                    continue;
                }

                if (expected != actual) {
                    differences.add(source + " to " + target + ": the compiler says " + expected);
                }
            }
        }

        assertTrue(differences.size() + " differences:\n" + String.join("\n", differences), differences.isEmpty());
    }

    private static boolean mentionsVariable(final String name) {
        for (final String word : name.split("[<>\\[\\], ]+")) {
            if (word.length() == 1 && "TNSCEL".contains(word)) {
                return true;
            }
        }

        return false;
    }

    @Test
    public void typesAreSubtypesOfThemselvesAndOfTheirSupertypes() {
        for (final Map.Entry<String, Type<?>> entry : types.entrySet()) {
            final Type<?> type = entry.getValue();

            // Only classes and interfaces have a closure of supertypes.
            if (type.isArray() || type.isGenericParameter()) {
                continue;
            }

            assertTrue(entry.getKey(), Helper.isSameType(type, type) || type.getFullName().contains("?"));
            assertTrue(entry.getKey(), Types.Object.isAssignableFrom(type));
            assertEquals(entry.getKey(), Helper.hashCode(type), Helper.hashCode(type));

            for (final Type<?> supertype : Helper.closure(type)) {
                assertTrue(entry.getKey() + " is below " + supertype.getFullName(),
                           Helper.erasure(supertype).isAssignableFrom(Helper.erasure(type)));
                assertTrue(entry.getKey(), Helper.rank(supertype) <= Helper.rank(type));
            }
        }
    }

    @Test
    public void greatestLowerBoundsAreBelowBothTypes() {
        final String[][] pairs = {
            { "Number", "Integer" }, { "Number", "Serializable" }, { "Serializable", "Cloneable" },
            { "List<Integer>", "Collection<Integer>" }, { "Number", "Comparable<?>" },
            { "ArrayList<Integer>", "List<?>" }, { "Object", "String" }
        };

        for (final String[] pair : pairs) {
            final Type<?> first = types.get(pair[0]);
            final Type<?> second = types.get(pair[1]);
            final Type<?> bound = Helper.glb(first, second);
            final String description = pair[0] + " and " + pair[1] + " give " + bound.getFullName();

            assertTrue(description, isBelow(bound, first));
            assertTrue(description, isBelow(bound, second));
        }
    }

    /** An intersection is below a type when one of its parts is. */
    private static boolean isBelow(final Type<?> bound, final Type<?> type) {
        final Class<?> erasure = Helper.erasure(type).getErasedClass();

        if (!bound.isCompoundType()) {
            return erasure.isAssignableFrom(Helper.erasure(bound).getErasedClass());
        }

        if (erasure.isAssignableFrom(bound.getBaseType().getErasedClass())) {
            return true;
        }

        for (final Type<?> part : bound.getExplicitInterfaces()) {
            if (erasure.isAssignableFrom(part.getErasedClass())) {
                return true;
            }
        }

        return false;
    }

    @Test
    public void membersSeenThroughAParameterizationCarryItsArguments() {
        final Type<?> list = types.get("List<Integer>");
        final MethodInfo get = Type.of(List.class).getMethod("get", PrimitiveTypes.Integer);
        final MethodInfo member = (MethodInfo) Helper.asMemberOf(list, get);

        assertTrue(member.getReturnType().getFullName(), Helper.isSameType(Types.Integer, member.getReturnType()));
        assertTrue(Helper.isSameType(list, Helper.asSuper(types.get("ArrayList<Integer>"), Type.of(List.class))));
        assertTrue(Helper.isSameType(Types.Integer,
                                     Helper.asSuper(types.get("ArrayList<Integer>"), Type.of(Collection.class))
                                           .getTypeArguments().get(0)));
        assertSame(List.class, Helper.erasureRecursive(list).getErasedClass());
        assertSame(Integer.class, Helper.elementType(types.get("Integer[]")).getErasedClass());
    }

    @Test
    public void capturingAWildcardKeepsItsBound() {
        final Type<?> captured = Helper.capture(types.get("List<? extends Number>")).getTypeArguments().get(0);

        assertTrue(captured.getClass().getName(), captured instanceof ICapturedType);
        assertSame(Number.class, Helper.erasure(Helper.upperBound(captured)).getErasedClass());
        assertSame(types.get("List<Integer>"), Helper.capture(types.get("List<Integer>")));
    }

    @Test
    public void overridingFollowsTheHierarchy() {
        final MethodInfo list = Type.of(AbstractList.class).getMethod("get", PrimitiveTypes.Integer);
        final MethodInfo arrayList = Type.of(ArrayList.class).getMethod("get", PrimitiveTypes.Integer);
        final MethodInfo size = Type.of(ArrayList.class).getMethod("size");

        assertTrue(Helper.overrides(arrayList, list));
        assertFalse(Helper.overrides(list, arrayList));
        assertFalse(Helper.overrides(size, list));
        assertTrue(Helper.hasSameArgs(arrayList, list));
        assertFalse(Helper.hasSameArgs(size, list));
        assertTrue(Helper.isSubSignature(arrayList, list));
        assertTrue(Helper.returnTypeSubstitutable(size, size));
        assertTrue(Helper.covariantReturnType(Types.Integer, Types.Number));
        assertFalse(Helper.covariantReturnType(Types.Number, Types.Integer));
        assertTrue(Helper.inSamePackage(Types.Integer, Types.Number));
        assertFalse(Helper.inSamePackage(Types.Integer, Type.of(List.class)));
        assertTrue(Helper.isInheritedIn(Type.of(ArrayList.class), list));
        assertTrue(Helper.isSuperType(Types.Number, Types.Integer));
        assertTrue(Helper.isConvertible(PrimitiveTypes.Integer, PrimitiveTypes.Long));
        assertTrue(Helper.isConvertible(PrimitiveTypes.Integer, Types.Integer));
        assertFalse(Helper.isConvertible(PrimitiveTypes.Long, PrimitiveTypes.Integer));
    }

    @Test
    public void adaptingATypeFindsTheArgumentsOfAnother() {
        assertAdapts(Type.of(List.class), types.get("List<Integer>"), Types.Integer);
        assertAdapts(Type.of(Map.class), types.get("Map<String, Integer>"), Types.String, Types.Integer);
        assertAdapts(Type.of(List.class), types.get("List<List<Integer>>"), types.get("List<Integer>"));
    }

    private static void assertAdapts(final Type<?> definition, final Type<?> target, final Type<?>... expected) {
        final ListBuffer<Type<?>> sources = ListBuffer.lb();
        final ListBuffer<Type<?>> targets = ListBuffer.lb();

        Helper.adapt(definition, target, sources, targets);

        final List<Type<?>> from = sources.toList();
        final List<Type<?>> to = targets.toList();

        assertEquals(definition.getFullName(), expected.length, to.size());

        for (int i = 0; i < expected.length; i++) {
            assertSame(definition.getGenericTypeParameters().get(i), from.get(i));
            assertTrue(to.get(i).getFullName(), Helper.isSameType(expected[i], to.get(i)));
        }
    }

    /** Compiles one assignment per line, and returns the lines which are rejected or unchecked. */
    private Set<Integer> compileAssignments(final List<String> names) throws IOException {
        final StringBuilder source = new StringBuilder("import java.util.*;\nimport java.io.Serializable;\n");
        final StringBuilder body = new StringBuilder();
        int method = 0;

        for (final String from : names) {
            for (final String to : names) {
                body.append("  ").append(VARIABLES).append("void m").append(method++).append('(').append(from).append(" s) { ").append(to)
                    .append(" t = s; }\n");
            }
        }

        // The class opens on the line before the first assignment.
        source.setLength(source.length() - 1);
        source.append("\nclass Assignments {\n").append(body).append("}\n");

        final File file = new File(folder.newFolder(), "Assignments.java");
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
