package com.strobel.reflection.emit;

import com.strobel.reflection.Type;
import com.strobel.reflection.TypeList;
import com.strobel.reflection.Types;
import org.junit.Ignore;
import org.junit.Test;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Modifier;
import java.util.Comparator;

import static org.junit.Assert.*;

/** Defects of the bytecode emitter which are not fixed yet. */
public class OpenEmitterDefectTests {
    @Test
    @Ignore("Class files are written as version 49, which may not call static methods of interfaces.")
    public void staticMethodsOfInterfacesCanBeCalled() throws ReflectiveOperationException {
        final TypeBuilder<?> builder = new TypeBuilder<>(
            "CallsInterface", Modifier.PUBLIC | Modifier.FINAL, Types.Object, TypeList.empty(), MethodHandles.lookup()
        );
        final Type<?> comparator = Type.of(Comparator.class);
        final CodeGenerator code = builder.defineMethod(
            "order", Modifier.PUBLIC | Modifier.STATIC, comparator, TypeList.empty()
        ).getCodeGenerator();

        code.call(comparator.getMethod("naturalOrder"));
        code.emitReturn(comparator);

        assertNotNull(builder.createType().getErasedClass().getMethod("order").invoke(null));
    }
}
