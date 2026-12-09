package com.strobel.reflection.emit;

import com.strobel.reflection.PrimitiveTypes;
import com.strobel.reflection.Type;
import javax.lang.model.type.TypeKind;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.Types;
import org.junit.Test;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/** What can be asked of a type, a method or a type variable while it is being built. */
public class BuilderStructureTests {
    private static final AtomicInteger COUNTER = new AtomicInteger();

    @Test
    public void describesTheTypeVariablesOfATypeUnderConstruction() {
        final TypeBuilder<?> builder = builder(Types.Object);
        final GenericParameterBuilder<?>[] variables = builder.defineGenericParameters("T", "U");
        final GenericParameterBuilder<?> t = variables[0];
        final GenericParameterBuilder<?> u = variables[1];

        t.setBaseTypeConstraint(Types.Number);
        u.setInterfaceConstraints(Type.list(Type.of(Comparable.class)));

        assertTrue(t.isGenericParameter());
        assertEquals(0, t.getGenericParameterPosition());
        assertEquals(1, u.getGenericParameterPosition());
        assertEquals(TypeKind.TYPEVAR, t.getKind());
        assertSame(builder, t.getDeclaringType());
        assertEquals("T", t.getShortName());
        assertEquals("T", t.getFullName().replaceAll(" .*", ""));
        assertSame(Types.Number, t.getBaseType());
        assertEquals(1, u.getInterfaces().size());
        assertFalse(t.isPrimitive());
        assertFalse(t.isCompoundType());
        assertFalse(t.isInstance("text"));
        assertTrue(t.appendBriefDescription(new StringBuilder()).toString().startsWith("T"));
        assertTrue(t.appendDescription(new StringBuilder()).toString().startsWith("T"));
        assertTrue(t.appendSimpleDescription(new StringBuilder()).toString().startsWith("T"));
        assertNotNull(t.appendSignature(new StringBuilder()).toString());
        assertNotNull(t.appendErasedSignature(new StringBuilder()).toString());
        assertNotNull(t.appendErasedDescription(new StringBuilder()).toString());
        assertNotNull(t.getInternalName());
        assertEquals(t.hashCode(), t.hashCode());
        assertTrue(t.isEquivalentTo(t));
        assertFalse(t.isEquivalentTo(u));
        assertTrue(builder.isGenericTypeDefinition());
    }

    @Test
    public void describesAMethodBeforeAndAfterItsTypeIsCreated() throws Exception {
        final TypeBuilder<?> builder = builder(Types.Object);
        final MethodBuilder method = builder.defineMethod(
            "twice", Modifier.PUBLIC | Modifier.STATIC, PrimitiveTypes.Integer, Type.list(PrimitiveTypes.Integer));
        final CodeGenerator code = method.getCodeGenerator(64);

        assertSame(builder, method.getReflectedType());
        assertSame(builder, method.getDeclaringType());
        assertEquals("twice", method.getName());
        assertSame(PrimitiveTypes.Integer, method.getReturnType());
        assertEquals(1, method.getParameterTypes().size());
        assertEquals(1, method.getSignatureType().getParameterTypes().size());
        assertFalse(method.isTypeCreated());
        assertFalse(method.isGenericMethod());
        assertFalse(method.isFinished());
        assertSame(code, method.getCodeGenerator());

        code.emitLoadArgument(0);
        code.emitInteger(2);
        code.emit(OpCode.IMUL);
        code.emitReturn(PrimitiveTypes.Integer);

        final Type<?> created = builder.createType();
        final Method raw = created.getErasedClass().getMethod("twice", int.class);

        assertTrue(method.isTypeCreated());
        assertEquals(raw, method.getRawMethod());
        assertEquals(14, raw.invoke(null, 7));
        assertEquals(14, method.getReturnType() == PrimitiveTypes.Integer ? raw.invoke(null, 7) : null);
    }

    @Test
    public void describesAnAnnotationTypeAndItsDefaultValue() throws Exception {
        final TypeBuilder<?> builder = new TypeBuilder<>(
            "com.strobel.reflection.emit.Defaults" + COUNTER.incrementAndGet(),
            Modifier.PUBLIC | Modifier.INTERFACE | Modifier.ABSTRACT | 0x2000,
            null,
            Type.list(Types.Annotation),
            MethodHandles.lookup()
        );
        final MethodBuilder value = builder.defineMethod(
            "value", Modifier.PUBLIC | Modifier.ABSTRACT, PrimitiveTypes.Integer, TypeList.empty());

        value.setDefaultValue(5);

        assertEquals(5, value.getDefaultValue());
        assertEquals(5, ((Number) value.getDefaultValue()).intValue());

        final Class<?> generated = builder.createType().getErasedClass();

        assertTrue(generated.isAnnotation());
        assertEquals(5, generated.getMethod("value").getDefaultValue());
    }

    @Test
    public void rejectsADefaultValueForAnOrdinaryMethod() {
        final TypeBuilder<?> builder = builder(Types.Object);
        final MethodBuilder method = builder.defineMethod(
            "plain", Modifier.PUBLIC, PrimitiveTypes.Integer, TypeList.empty());

        assertThrows(IllegalStateException.class, () -> method.setDefaultValue(5));
    }

    private static TypeBuilder<?> builder(final Type<?> baseType) {
        return new TypeBuilder<>(
            "com.strobel.reflection.emit.Structure" + COUNTER.incrementAndGet(),
            Modifier.PUBLIC,
            baseType,
            TypeList.empty(),
            MethodHandles.lookup()
        );
    }
}
