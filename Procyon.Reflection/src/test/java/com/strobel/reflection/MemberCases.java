package com.strobel.reflection;

import java.io.IOException;
import java.io.Serializable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** The tests of one area, each in a class of its own so that they are reported separately. */
public final class MemberCases {
    private MemberCases() {}

    public static class ConstructorMetadataTests {
        @Retention(RetentionPolicy.RUNTIME)
        public @interface Marker {
            String value();
        }

        public static class Fixture {
            private final String label;
            private final int number;

            public Fixture() {
                label = "";
                number = 0;
            }

            @Marker("constructor")
            public Fixture(final String label, final int number) throws IOException {
                if (number < 0) {
                    throw new IOException("Negative value.");
                }
                this.label = label;
                this.number = number;
            }

            public String getLabel() {
                return label;
            }

            public int getNumber() {
                return number;
            }

            public static int identity(final int value) {
                return value;
            }

            public static final int LIMIT = 7;

            public class Inner {
            }
        }

        public static class GenericFailure<E extends Exception> {
            public GenericFailure(final E failure) throws E {
                if (failure != null) {
                    throw failure;
                }
            }
        }

        public static class MultipleFailures {
            public MultipleFailures(final int code) throws IOException, ReflectiveOperationException {
                if (code < 0) {
                    throw new IOException("Negative value.");
                }
                if (code > 0) {
                    throw new ReflectiveOperationException("Positive value.");
                }
            }
        }

        @Test
        public void preservesMultipleDeclaredExceptionsInCachedConstructors() {
            final Type<?> type = Type.of(MultipleFailures.class);
            final ConstructorInfo constructor = type.getConstructor(PrimitiveTypes.Integer);
            final TypeList expected = Type.list(constructor.getRawConstructor().getExceptionTypes());
            assertEquals(2, expected.size());
            assertEquals(expected, constructor.getThrownTypes());
            assertEquals(expected, type.getConstructors().get(0).getThrownTypes());
            assertEquals(TypeList.empty(), Type.of(Fixture.class).getConstructor().getThrownTypes());
        }

        @Test
        public void preservesSpecializedGenericConstructorExceptions() {
            final Type<?> definition = Type.of(GenericFailure.class);
            final Type<?> parameter = definition.getGenericTypeParameters().get(0);
            final ConstructorInfo unbound = definition.getConstructor(parameter);
            assertEquals(Type.list(parameter), unbound.getThrownTypes());
            final Type<?> exception = Type.of(IOException.class);
            final Type<?> specialized = definition.makeGenericType(exception);
            final ConstructorInfo constructor = specialized.getConstructor(exception);
            assertNotNull(constructor);
            assertEquals(Type.list(exception), constructor.getParameters().getParameterTypes());
            assertEquals(Type.list(exception), constructor.getThrownTypes());
        }

        @Test
        public void readsConstructorSignaturesAndParameters() throws Exception {
            final ConstructorInfo constructor = constructor();
            assertEquals("<init>", constructor.getName());
            assertEquals(MemberType.Constructor, constructor.getMemberType());
            assertSame(Type.of(Fixture.class), constructor.getDeclaringType());
            assertEquals("(Ljava/lang/String;I)V", constructor.getSignature());
            assertEquals(constructor.getSignature(), constructor.getErasedSignature());
            assertEquals(Type.list(Types.String, PrimitiveTypes.Integer),
                constructor.getParameters().getParameterTypes());
            assertEquals(Type.list(Type.of(IOException.class)), constructor.getThrownTypes());
            assertEquals(Fixture.class.getConstructor(String.class, int.class), constructor.getRawConstructor());
            assertTrue(constructor.isPublic());
        }

        @Test
        public void describesConstructorsAndDeclaredExceptions() {
            final ConstructorInfo constructor = constructor();
            assertTrue(constructor.getDescription().contains("throws java.io.IOException"));
            assertTrue(constructor.getSimpleDescription().contains("throws IOException"));
            assertTrue(constructor.getBriefDescription().contains("<init>"));
            assertTrue(constructor.getBriefDescription().contains("String"));
            assertTrue(constructor.getErasedDescription().contains("int"));
            assertTrue(constructor.getErasedDescription().contains("String"));
        }

        @Test
        public void readsRuntimeConstructorAnnotations() {
            final ConstructorInfo constructor = constructor();
            assertTrue(constructor.isAnnotationPresent(Marker.class));
            assertEquals("constructor", constructor.getAnnotation(Marker.class).value());
            assertEquals(1, constructor.getAnnotations().length);
            assertEquals(1, constructor.getDeclaredAnnotations().length);
            assertFalse(Type.of(Fixture.class).getConstructor().isAnnotationPresent(Marker.class));
        }

        @Test
        public void invokesConstructorsWithArguments() {
            final Fixture result = (Fixture) constructor().invoke("label", 42);
            assertEquals("label", result.getLabel());
            assertEquals(42, result.getNumber());
            final Fixture empty = Type.of(Fixture.class).newInstance();
            assertEquals("", empty.getLabel());
            assertEquals(0, empty.getNumber());
        }

        @Test
        public void preservesConstructorInvocationFailures() {
            final ConstructorInfo constructor = constructor();
            final RuntimeException failure = assertThrows(RuntimeException.class,
                () -> constructor.invoke("label", -1));
            Throwable cause = failure;
            while (cause.getCause() != null) {
                cause = cause.getCause();
            }
            assertEquals(IOException.class, cause.getClass());
            assertEquals("Negative value.", cause.getMessage());
        }

        @Test
        public void preservesStaticMemberIdentity() {
            final Type<?> type = Type.of(Fixture.class);
            final MethodInfo method = type.getMethod("identity", PrimitiveTypes.Integer);
            final FieldInfo field = type.getField("LIMIT");
            assertSame(method, Helper.asMemberOf(type, method));
            assertSame(field, Helper.asMemberOf(type, field));
        }

        @Test
        public void searchesEnclosingTypesAndTerminatesOnMissingSupertypes() {
            final Type<?> outer = Type.of(Fixture.class);
            final Type<?> inner = Type.of(Fixture.Inner.class);
            assertSame(outer, Helper.asOuterSuper(inner, outer));
            assertSame(Types.Object, Helper.asOuterSuper(inner, Types.Object));
            assertNull(Helper.asOuterSuper(Types.String, Types.Number));
            assertNull(Helper.asOuterSuper(inner, Types.Number));
            assertNull(Helper.asOuterSuper(PrimitiveTypes.Integer, Types.Number));
        }

        private static ConstructorInfo constructor() {
            final ConstructorInfo constructor = Type.of(Fixture.class).getConstructor(Types.String, PrimitiveTypes.Integer);
            assertNotNull(constructor);
            return constructor;
        }
    }

    public static class FieldMetadataTests {
        @Retention(RetentionPolicy.RUNTIME)
        public @interface Marker {
            String value();
        }

        public enum Choice {
            FIRST, SECOND;

            public static final Choice ALIAS = FIRST;
            public static final int LIMIT = 7;
        }

        public static class GenericFields<T> {
            @Marker("field")
            public T value;
            public int number;
        }

        @Test
        public void distinguishesEnumConstantsFromOrdinaryStaticFields() {
            final Type<?> type = Type.of(Choice.class);
            for (final Field field : Choice.class.getFields()) {
                final FieldInfo cached = type.getField(field.getName());
                assertNotNull(field.getName(), cached);
                assertEquals(field.getName(), field.isEnumConstant(), cached.isEnumConstant());
            }
            assertTrue(type.getField("FIRST").isEnumConstant());
            assertFalse(type.getField("ALIAS").isEnumConstant());
            assertSame(Choice.FIRST, type.getField("FIRST").getValue(null));
        }

        @Test
        public void preservesEnumIdentityInErasedFieldWrappers() {
            final Type<?> type = Type.of(Choice.class);
            final FieldInfo constant = type.getField("SECOND");
            final FieldInfo ordinary = type.getField("ALIAS");
            final FieldInfo erasedConstant = new ErasedField(constant, type, type);
            final FieldInfo erasedOrdinary = new ErasedField(ordinary, type, type);
            assertTrue(erasedConstant.isEnumConstant());
            assertFalse(erasedOrdinary.isEnumConstant());
            assertEquals(constant.getRawField(), erasedConstant.getRawField());
            assertEquals(constant.getModifiers(), erasedConstant.getModifiers());
            assertSame(Choice.SECOND, erasedConstant.getValue(null));
        }

        @Test
        public void specializesGenericFieldTypesAndPreservesAnnotations() {
            final Type<?> definition = Type.of(GenericFields.class);
            final Type<?> specialized = definition.makeGenericType(Types.String);
            final FieldInfo generic = definition.getField("value");
            final FieldInfo field = specialized.getField("value");
            assertTrue(generic.getFieldType().isGenericParameter());
            assertSame(Types.String, field.getFieldType());
            assertEquals(generic.getRawField(), field.getRawField());
            assertTrue(field.isAnnotationPresent(Marker.class));
            assertEquals("field", field.getAnnotation(Marker.class).value());
            assertEquals(1, field.getDeclaredAnnotations().length);
            assertTrue(field.getDescription().contains("java.lang.String"));
        }

        @Test
        public void readsAndWritesSpecializedInstanceFields() {
            final GenericFields<String> instance = new GenericFields<>();
            final Type<?> specialized = Type.of(GenericFields.class).makeGenericType(Types.String);
            final FieldInfo value = specialized.getField("value");
            final FieldInfo number = specialized.getField("number");
            assertNull(value.getValue(instance));
            value.setValue(instance, "text");
            assertEquals("text", instance.value);
            assertEquals("text", value.getValue(instance));
            number.setValue(instance, 42);
            assertEquals(42, instance.number);
            assertEquals(42, number.getValue(instance));
        }
    }

    /** The members of a raw type are those of the class, with the type arguments erased. */
    public static class RawMemberTests {
        @Retention(RetentionPolicy.RUNTIME)
        @interface Mark {
        }

        public static class Holder<T extends Number> {
            @Mark
            public T value;

            public static final int COUNTER = 0;

            public Holder() {
                // A raw type needs nothing beyond an instance to invoke its members on.
            }

            @Mark
            public T swap(final T next) throws IOException {
                if (next == null) {
                    throw new IOException("nothing to swap in");
                }
                final T previous = value;
                value = next;
                return previous;
            }

            public List<T> all() {
                final List<T> all = new ArrayList<>();
                all.add(value);
                return all;
            }
        }

        @Test
        public void erasesTheTypesOfFields() throws ReflectiveOperationException {
            final Type<?> raw = Type.of(Holder.class).getErasedType();
            final FieldInfo value = raw.getField("value");

            assertSame(Number.class, value.getFieldType().getErasedClass());
            assertFalse(value.getFieldType().isGenericParameter());
            assertEquals("value", value.getName());
            assertEquals(Holder.class.getField("value").getModifiers(), value.getModifiers());
            assertEquals(Holder.class.getField("value"), value.getRawField());
            assertNotNull(value.getAnnotation(Mark.class));
            assertEquals(1, value.getAnnotations().length);
            assertEquals(1, value.getDeclaredAnnotations().length);
            assertTrue(value.isAnnotationPresent(Mark.class));
            assertSame(raw, value.getDeclaringType());
            assertSame(raw, value.getReflectedType());
            assertTrue(value.isEquivalentTo(value));
            assertFalse(value.isEquivalentTo(raw.getField("COUNTER")));
            assertEquals("Ljava/lang/Number;", value.getErasedSignature());
            assertTrue(value.getDescription(), value.getDescription().contains("value"));

        }

        @Test
        public void describesTheErasedMethodsOfARawType() throws ReflectiveOperationException {
            final Type<?> raw = Type.of(Holder.class).getErasedType();
            final MethodInfo swap = raw.getMethod("swap");

            assertEquals("swap", swap.getName());
            assertSame(Number.class, swap.getReturnType().getErasedClass());
            assertSame(Number.class, swap.getParameters().get(0).getParameterType().getErasedClass());
            assertSame(IOException.class, swap.getThrownTypes().get(0).getErasedClass());
            assertEquals(Holder.class.getMethod("swap", Number.class).getModifiers(), swap.getModifiers());
            assertEquals(Holder.class.getMethod("swap", Number.class), swap.getRawMethod());
            assertSame(raw, swap.getDeclaringType());
            assertSame(raw, swap.getReflectedType());
        }

        @Test
        public void reportsTheAnnotationsAndSignaturesOfErasedMethods() {
            final Type<?> raw = Type.of(Holder.class).getErasedType();
            final MethodInfo swap = raw.getMethod("swap");
            final MethodInfo all = raw.getMethod("all");

            assertNotNull(swap.getAnnotation(Mark.class));
            assertEquals(1, swap.getAnnotations().length);
            assertEquals(1, swap.getDeclaredAnnotations().length);
            assertTrue(swap.isAnnotationPresent(Mark.class));
            assertTrue(swap.isEquivalentTo(swap));
            assertFalse(swap.isEquivalentTo(all));
            assertEquals("(Ljava/lang/Number;)Ljava/lang/Number;", swap.getErasedSignature());
            assertEquals(1, swap.getSignatureType().getParameterTypes().size());
            assertTrue(swap.getDescription(), swap.getDescription().contains("swap"));
            assertSame(List.class, all.getReturnType().getErasedClass());
            assertFalse(all.getReturnType().isGenericType() && !all.getReturnType().getTypeArguments().isEmpty()
                        && all.getReturnType().getTypeArguments().get(0).isGenericParameter());

        }

        @Test
        public void invokesErasedMethodsOnInstances() throws ReflectiveOperationException {
            final Type<?> raw = Type.of(Holder.class).getErasedType();
            final FieldInfo value = raw.getField("value");
            final MethodInfo swap = raw.getMethod("swap");
            final Holder<Integer> holder = new Holder<>();

            holder.value = 1;

            assertEquals(1, swap.invoke(holder, 2));
            assertEquals((Object) 2, value.getRawField().get(holder));
        }

        @Test
        public void findsTheMethodsWhichAreOverridden() {
            final MethodInfo arrayListGet = Type.of(ArrayList.class).getMethod("get", PrimitiveTypes.Integer);
            final MethodInfo overridden = arrayListGet.findOverriddenMethod();

            assertNotNull(overridden);
            assertSame(AbstractList.class, overridden.getDeclaringType().getErasedClass());
            assertEquals("get", overridden.getName());
            assertEquals("get", arrayListGet.findBaseMethod(Type.of(List.class)).getName());
            assertNull(Types.Object.getMethod("toString").findOverriddenMethod());
            assertNull(Types.Integer.getMethod("valueOf", PrimitiveTypes.Integer).findBaseMethod(Types.Number));

            final Type<?> unrelated = Types.String;

            assertThrows(RuntimeException.class, () -> arrayListGet.findBaseMethod(unrelated));
        }

        @Test
        public void describesIntersectionsInTheNotationOfTheLanguageAndOfClassFiles() {
            final Type<?> bounded = Type.makeCompoundType(
                Types.Number, Type.list(Type.of(Runnable.class), Type.of(Serializable.class)));
            final Type<?> interfaces = Type.makeCompoundType(
                Types.Object, Type.list(Type.of(Runnable.class), Type.of(Serializable.class)));

            assertEquals("Ljava/lang/Number;:Ljava/lang/Runnable;:Ljava/io/Serializable;", bounded.getSignature());
            assertEquals(":Ljava/lang/Runnable;:Ljava/io/Serializable;", interfaces.getSignature());
            assertTrue(bounded.getBriefDescription(), bounded.getBriefDescription().contains(" & "));
            assertEquals("Number & Runnable & Serializable",
                         bounded.getSimpleDescription().replace("java.lang.", "").replace("java.io.", ""));
            assertFalse(interfaces.getSimpleDescription(), interfaces.getSimpleDescription().contains("Object"));
            assertTrue(interfaces.getBriefDescription(), interfaces.getBriefDescription().contains("Serializable"));
            assertTrue(bounded.getErasedDescription(), bounded.getErasedDescription().contains("Serializable"));
            assertTrue(bounded.isCompoundType());
            assertTrue(bounded.isSynthetic());
            assertNull(bounded.getDeclaringType());
            assertSame(Number.class, bounded.getErasedClass());
            assertEquals(2, bounded.getInterfaces().size());
            assertSame(Types.Number, bounded.getExtendsBound());
        }
    }

    public static class MemberDiscoveryTests {
        public static class Fixture {
            public int number;
            String hidden;

            public Fixture() {
                this(0);
            }

            public Fixture(final int number) {
                this.number = number;
            }

            public int calculate(final int value) {
                return number + value;
            }

            public static String calculateText(final String text) {
                return text;
            }

            @Deprecated
            public <T extends Number> T identity(final T value) throws IOException {
                if (value == null) {
                    throw new IOException("Missing value.");
                }
                return value;
            }

            public static class Nested {
            }
        }

        @Test
        public void findsMembersByNameAndKind() {
            final Type<Fixture> type = Type.of(Fixture.class);
            assertEquals(1, type.getMember("number", MemberType.Field).size());
            assertEquals(1, type.getMember("calculate", MemberType.Method).size());
            assertEquals(1, type.getMember("number").size());
            assertEquals(0, type.getMember("absent").size());
            assertEquals(0, type.getMember("absent", MemberType.Field).size());
            assertEquals(0, type.getMember("absent", MemberType.Method).size());
            assertEquals(0, type.getMember("absent", MemberType.Constructor).size());
            assertEquals(0, type.getMember("absent", MemberType.NestedType).size());
            assertEquals(0, type.getMember("number", BindingFlags.All, EnumSet.noneOf(MemberType.class)).size());
            assertEquals("number", type.getMember("NUMBER",
                EnumSet.of(BindingFlags.Public, BindingFlags.Instance, BindingFlags.IgnoreCase),
                EnumSet.of(MemberType.Field)).get(0).getName());
            assertEquals(2, type.getMember("calculate*", BindingFlags.PublicAll,
                EnumSet.of(MemberType.Method)).size());
        }

        @Test
        public void enumeratesAndFiltersDeclaredMembers() {
            final Type<Fixture> type = Type.of(Fixture.class);
            final Set<String> fieldNames = new HashSet<>();
            for (final MemberInfo member : type.getMembers(BindingFlags.AllDeclared, MemberType.Field)) {
                final FieldInfo field = (FieldInfo) member;
                if (!field.getRawField().isSynthetic()) {
                    assertEquals(Fixture.class, field.getRawField().getDeclaringClass());
                    assertTrue(fieldNames.add(field.getName()));
                }
            }
            assertEquals(new HashSet<>(Arrays.asList("number", "hidden")), fieldNames);
            assertEquals(2, type.getMembers(BindingFlags.AllDeclared, MemberType.Constructor).size());
            final Set<String> methodNames = new HashSet<>();
            for (final MemberInfo member : type.getMembers(BindingFlags.AllDeclared, MemberType.Method)) {
                final MethodInfo method = (MethodInfo) member;
                if (!method.getRawMethod().isSynthetic()) {
                    assertEquals(Fixture.class, method.getRawMethod().getDeclaringClass());
                    assertTrue(methodNames.add(method.getName()));
                }
            }
            assertEquals(new HashSet<>(Arrays.asList("calculate", "calculateText", "identity")), methodNames);
            assertEquals(0, type.getMembers(BindingFlags.AllDeclared, EnumSet.noneOf(MemberType.class)).size());
            final MemberList<?> members = type.getMembers(BindingFlags.AllDeclared);
            assertTrue(members.size() >= 7);
            final MemberList<?> methods = type.findMembers(EnumSet.of(MemberType.Method), BindingFlags.AllDeclared,
                (member, criteria) -> member.getName().startsWith((String) criteria), "calculate");
            assertEquals(2, methods.size());
            final MemberList<?> fields = type.findMembers(EnumSet.of(MemberType.Field), BindingFlags.AllDeclared,
                (member, criteria) -> member.getName().equals(criteria), "hidden");
            assertEquals(1, fields.size());
            assertEquals("hidden", fields.get(0).getName());
            assertEquals(2, type.findMembers(EnumSet.of(MemberType.Constructor), BindingFlags.AllDeclared, null, null).size());
            assertEquals(Fixture.Nested.class, type.getNestedType("Nested").getErasedClass());
        }

        @Test
        public void describesGenericMethodsAndDeclaredExceptions() {
            final Type<Fixture> type = Type.of(Fixture.class);
            final MethodInfo method = type.getMethod("identity", Types.Number);
            assertNotNull(method);
            assertTrue(method.isGenericMethodDefinition());
            assertTrue(method.containsGenericParameters());
            assertTrue(method.isAnnotationPresent(Deprecated.class));
            assertNotNull(method.getAnnotation(Deprecated.class));
            assertEquals(1, method.getDeclaredAnnotations().length);
            assertEquals(1, method.getAnnotations().length);
            assertTrue(method.getDescription().contains("identity("));
            assertTrue(method.getDescription().contains("IOException"));
            assertTrue(method.getSimpleDescription().contains("identity("));
            assertTrue(method.getBriefDescription().contains("identity("));
            assertTrue(method.getErasedDescription().contains("identity("));
            final MethodInfo closed = method.makeGenericMethod(Types.Integer);
            assertFalse(closed.containsGenericParameters());
            assertEquals(Integer.class, closed.getReturnType().getErasedClass());
        }
    }

    /**
     * Members of raw generic types and classes nested in an instantiated one report what their
     * declarations do.
     */
    public static class ErasedAndNestedMemberTests {
        @Retention(RetentionPolicy.RUNTIME)
        public @interface Marked {
        }

        public static class Holder<T extends Number> {
            @Marked
            public T value;

            @Marked
            public T replace(final T next) {
                final T previous = value;
                value = next;
                return previous;
            }

            @Marked
            public class Inner {
                public T current() {
                    return value;
                }
            }
        }

        private static void assertDescribes(final MemberInfo member, final int modifiers) {
            assertEquals(modifiers, member.getModifiers());
            assertTrue(member.isAnnotationPresent(Marked.class));
            assertNotNull(member.getAnnotation(Marked.class));
            assertEquals(1, member.getAnnotations().length);
            assertEquals(1, member.getDeclaredAnnotations().length);
        }

        @Test
        public void membersOfARawTypeAreErased() {
            final Type<?> raw = Type.of(Holder.class).getErasedType();
            final FieldInfo field = raw.getField("value");
            final MethodInfo method = raw.getMethod("replace");

            assertDescribes(field, Modifier.PUBLIC);
            assertDescribes(method, Modifier.PUBLIC);
            assertEquals(Types.Number, field.getFieldType());
            assertEquals(Types.Number, method.getReturnType());
            assertEquals(Types.Number, method.getParameters().get(0).getParameterType());
            assertSame(raw, field.getDeclaringType());
            assertSame(raw, method.getDeclaringType());
            assertTrue(method.isEquivalentTo(method));
            assertTrue(field.getErasedSignature(), field.getErasedSignature().contains("Number"));
            assertTrue(method.getErasedSignature(), method.getErasedSignature().contains("Number"));
            assertTrue(field.getErasedDescription(), field.getErasedDescription().contains("value"));
            assertTrue(method.getErasedDescription(), method.getErasedDescription().contains("replace"));
            assertNotNull(field.getReflectedType());
            assertNotNull(method.getReflectedType());
        }

        @Test
        public void aClassNestedInAnInstantiationTakesItsTypeArguments() {
            final Type<?> definition = Type.of(Holder.class);
            final Type<?> instantiation = definition.makeGenericType(Types.Integer);
            final Type<?> inner = instantiation.getNestedType("Inner", BindingFlags.PublicInstanceDeclared);
            final Type<?> declared = Type.of(Holder.Inner.class);

            assertDescribes(inner, declared.getModifiers());
            assertEquals(Holder.Inner.class, inner.getErasedClass());
            assertEquals(MemberType.TypeInfo, inner.getMemberType());
            assertTrue(inner.isGenericType());
            assertTrue(inner.isEquivalentTo(inner));
            assertTrue(inner.isEquivalentTo(declared));
            assertSame(instantiation, inner.getReflectedType());
            assertEquals(Types.Integer, inner.getMethod("current").getReturnType());
            assertEquals(Types.Object, inner.getBaseType());
            assertTrue(inner.getExplicitInterfaces().isEmpty());
        }
    }

    /**
     * The body of a lambda becomes a method of the enclosing class, whose signature may mention a local
     * class.  Resolving the members of such a class must not start over.
     */
    public static class LocalClassSignatureTests {
        @Test
        public void membersOfTheCollectorsCanBeListed() {
            assertTrue(Type.of(Collectors.class).getMethods(BindingFlags.PublicAllDeclared).size() > 30);
        }

        @Test
        public void localClassesOfLambdaSignaturesKnowTheirDeclaringMethod() {
            int found = 0;

            for (final MethodInfo method : Type.of(Holder.class).getMethods(BindingFlags.AllDeclared)) {
                for (final ParameterInfo parameter : method.getParameters()) {
                    final Type<?> type = parameter.getParameterType();

                    if (type.getErasedClass().isLocalClass()) {
                        assertNotNull(type.getDeclaringMethod());
                        assertEquals("counted", type.getDeclaringMethod().getName());
                        found++;
                    }
                }
            }

            assertTrue(found > 0);
        }

        public static final class Holder {
            static int counted() {
                class Box {
                    int value = 3;
                }

                final java.util.function.ToIntFunction<Box> read = box -> box.value;

                return read.applyAsInt(new Box());
            }
        }
    }
}
