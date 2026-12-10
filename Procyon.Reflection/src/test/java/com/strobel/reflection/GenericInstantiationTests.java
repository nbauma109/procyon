package com.strobel.reflection;

import org.junit.Test;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Function;

import static org.junit.Assert.*;

/** The members of a parameterized type have to carry its type arguments, as Java's generics do. */
public class GenericInstantiationTests {
    private static final Class<?>[] ARGUMENTS = { String.class, Integer.class, Thread.class };

    private static final Class<?>[] GENERIC_CLASSES = {
        ArrayList.class, LinkedList.class, HashMap.class, LinkedHashMap.class, TreeMap.class, HashSet.class,
        TreeSet.class, ArrayDeque.class, PriorityQueue.class, Optional.class, Function.class, BiFunction.class,
        ConcurrentHashMap.class, CompletableFuture.class, List.class, Map.class, Set.class, Iterator.class,
        Iterable.class, Comparator.class, Vector.class, Stack.class, Hashtable.class, WeakHashMap.class,
        AbstractList.class, AbstractMap.class, NavigableMap.class, SortedSet.class, ListIterator.class
    };

    private final List<String> failures = new ArrayList<>();

    @Test
    public void methodsOfParameterizedTypesSubstituteTheArguments() {
        for (final Class<?> generic : GENERIC_CLASSES) {
            final Map<TypeVariable<?>, Class<?>> mapping = mapping(generic);
            final Type<?> type = instantiate(generic);
            final Set<String> expected = new TreeSet<>();
            final Set<String> actual = new TreeSet<>();

            for (final Method method : generic.getDeclaredMethods()) {
                if (!method.isSynthetic() && Modifier.isPublic(method.getModifiers()) &&
                    !Modifier.isStatic(method.getModifiers())) {

                    final StringBuilder text = new StringBuilder(method.getName()).append('(');

                    for (final java.lang.reflect.Type parameter : method.getGenericParameterTypes()) {
                        text.append(erase(parameter, mapping).getName()).append(',');
                    }

                    expected.add(text.append(')').append(erase(method.getGenericReturnType(), mapping).getName())
                                     .toString());
                }
            }

            for (final MethodInfo method : type.getMethods(BindingFlags.PublicInstanceDeclared)) {
                if (!method.getRawMethod().isSynthetic()) {
                    final StringBuilder text = new StringBuilder(method.getName()).append('(');

                    for (final ParameterInfo parameter : method.getParameters()) {
                        text.append(parameter.getParameterType().getErasedClass().getName()).append(',');
                    }

                    actual.add(text.append(')').append(method.getReturnType().getErasedClass().getName()).toString());
                    assertFalse(method.getSignature().isEmpty());
                    assertFalse(method.getDescription().isEmpty());
                }
            }

            compare(generic.getSimpleName() + " methods", expected, actual);
        }

        report();
    }

    @Test
    public void supertypesOfParameterizedTypesSubstituteTheArguments() {
        for (final Class<?> generic : GENERIC_CLASSES) {
            final Map<TypeVariable<?>, Class<?>> mapping = mapping(generic);
            final Type<?> type = instantiate(generic);
            final List<java.lang.reflect.Type> supertypes = new ArrayList<>(
                Arrays.asList(generic.getGenericInterfaces())
            );

            if (generic.getGenericSuperclass() != null) {
                supertypes.add(generic.getGenericSuperclass());
            }

            assertSame(generic, type.getErasedClass());
            assertSame(Type.of(generic), type.getGenericTypeDefinition());
            assertEquals(generic.getTypeParameters().length, type.getTypeArguments().size());
            assertTrue(Type.of(generic).makeGenericType(type.getTypeArguments()).isEquivalentTo(type));

            for (final java.lang.reflect.Type supertype : supertypes) {
                if (!(supertype instanceof ParameterizedType)) {
                    continue;
                }

                final java.lang.reflect.Type[] arguments = ((ParameterizedType) supertype).getActualTypeArguments();
                final Class<?> raw = erase(supertype, mapping);
                final Type<?> actual = raw.isInterface() ? type.getExplicitInterfaces()
                                                               .stream()
                                                               .filter(t -> t.getErasedClass() == raw)
                                                               .findFirst()
                                                               .orElse(null)
                                                         : type.getBaseType();

                if (actual == null) {
                    failures.add(generic.getSimpleName() + " lacks " + raw.getSimpleName());
                    continue;
                }

                for (int i = 0; i < arguments.length; i++) {
                    if (arguments[i] instanceof TypeVariable<?> &&
                        actual.getTypeArguments().get(i).getErasedClass() != erase(arguments[i], mapping)) {

                        failures.add(generic.getSimpleName() + ": " + actual.getFullName());
                    }
                }

                assertTrue(generic.getName(), Type.of(raw).makeGenericType(actual.getTypeArguments())
                                                  .isAssignableFrom(type));
            }
        }

        report();
    }

    @Test
    public void membersCanBeInvokedAndAssigned() {
        final Type<Holder> holder = Type.of(Holder.class);
        final Holder instance = holder.newInstance();

        assertEquals(7, Type.of(Math.class).getMethod("max", PrimitiveTypes.Integer, PrimitiveTypes.Integer)
                            .invoke(null, 3, 7));
        assertEquals("value-2", holder.getMethod("describe", PrimitiveTypes.Integer).invoke(instance, 2));
        assertEquals("a,b", holder.getMethod("join", Types.String.makeArrayType())
                                  .invoke(instance, (Object) new String[] { "a", "b" }));

        final FieldInfo field = holder.getField("name");

        field.setValue(instance, "changed");
        assertEquals("changed", field.getValue(instance));
        assertEquals("changed", instance.name);

        final ConstructorInfo constructor = holder.getConstructor(Types.String);

        assertEquals("given", ((Holder) constructor.invoke("given")).name);

        assertTrue(field.isAnnotationPresent(Label.class));
        assertEquals("field", field.getAnnotation(Label.class).value());
        assertEquals(1, field.getAnnotations().length);
        assertTrue(holder.isAnnotationPresent(Label.class));
        assertEquals("type", holder.getAnnotation(Label.class).value());
        assertEquals("method", holder.getMethod("describe", PrimitiveTypes.Integer).getAnnotation(Label.class).value());
        assertTrue(holder.getMethod("describe", PrimitiveTypes.Integer).isAnnotationPresent(Label.class));
        assertEquals(1, holder.getMethod("describe", PrimitiveTypes.Integer).getAnnotations().length);
        assertEquals("constructor", constructor.getAnnotation(Label.class).value());
        assertTrue(constructor.isAnnotationPresent(Label.class));
        assertEquals(1, constructor.getAnnotations().length);
    }

    @Retention(RetentionPolicy.RUNTIME)
    public @interface Label {
        String value();
    }

    @Label("type")
    public static class Holder {
        @Label("field")
        public String name = "value";

        public Holder() {
        }

        @Label("constructor")
        public Holder(final String name) {
            this.name = name;
        }

        @Label("method")
        public String describe(final int number) {
            return name + '-' + number;
        }

        public String join(final String... parts) {
            return String.join(",", parts);
        }
    }

    private static Map<TypeVariable<?>, Class<?>> mapping(final Class<?> generic) {
        final Map<TypeVariable<?>, Class<?>> mapping = new HashMap<>();

        for (int i = 0; i < generic.getTypeParameters().length; i++) {
            mapping.put(generic.getTypeParameters()[i], ARGUMENTS[i % ARGUMENTS.length]);
        }

        return mapping;
    }

    private static Type<?> instantiate(final Class<?> generic) {
        final Type<?>[] arguments = new Type<?>[generic.getTypeParameters().length];

        for (int i = 0; i < arguments.length; i++) {
            arguments[i] = Type.of(ARGUMENTS[i % ARGUMENTS.length]);
        }

        return Type.of(generic).makeGenericType(arguments);
    }

    private static Class<?> erase(final java.lang.reflect.Type type, final Map<TypeVariable<?>, Class<?>> mapping) {
        if (type instanceof Class<?>) {
            return (Class<?>) type;
        }

        if (type instanceof ParameterizedType) {
            return (Class<?>) ((ParameterizedType) type).getRawType();
        }

        if (type instanceof GenericArrayType) {
            return Array.newInstance(erase(((GenericArrayType) type).getGenericComponentType(), mapping), 0).getClass();
        }

        final TypeVariable<?> variable = (TypeVariable<?>) type;
        final Class<?> argument = mapping.get(variable);

        return argument != null ? argument : erase(variable.getBounds()[0], mapping);
    }

    private void compare(final String description, final Set<String> expected, final Set<String> actual) {
        final Set<String> missing = new TreeSet<>(expected);
        final Set<String> unexpected = new TreeSet<>(actual);

        missing.removeAll(actual);
        unexpected.removeAll(expected);

        if (!missing.isEmpty() || !unexpected.isEmpty()) {
            failures.add(description + " missing " + missing + " unexpected " + unexpected);
        }
    }

    private void report() {
        assertTrue(failures.size() + " failures:\n" +
                   String.join("\n", failures.subList(0, Math.min(25, failures.size()))), failures.isEmpty());
    }
}
