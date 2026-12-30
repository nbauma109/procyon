package com.strobel.assembler.metadata;

import com.strobel.assembler.ir.attributes.BootstrapMethodsTableEntry;
import com.strobel.core.VerifyArgument;

/**
 * A {@code CONSTANT_Dynamic} constant pool entry (JVMS 4.4.10). Its bootstrap method may be declared
 * after the point where the constant is first referenced, as when one bootstrap method takes the
 * constant as an argument, so the reader links it once the whole table has been read.
 */
public final class DynamicConstant {
    private final int _bootstrapMethodIndex;
    private final String _name;
    private final TypeReference _type;

    private BootstrapMethodsTableEntry _bootstrapMethod;

    public DynamicConstant(final int bootstrapMethodIndex, final String name, final TypeReference type) {
        _bootstrapMethodIndex = bootstrapMethodIndex;
        _name = VerifyArgument.notNull(name, "name");
        _type = VerifyArgument.notNull(type, "type");
    }

    public int getBootstrapMethodIndex() {
        return _bootstrapMethodIndex;
    }

    public String getName() {
        return _name;
    }

    public TypeReference getType() {
        return _type;
    }

    /** Returns the bootstrap method and its arguments, or {@code null} until the constant is linked. */
    public BootstrapMethodsTableEntry getBootstrapMethod() {
        return _bootstrapMethod;
    }

    public void link(final BootstrapMethodsTableEntry bootstrapMethod) {
        _bootstrapMethod = VerifyArgument.notNull(bootstrapMethod, "bootstrapMethod");
    }
}
