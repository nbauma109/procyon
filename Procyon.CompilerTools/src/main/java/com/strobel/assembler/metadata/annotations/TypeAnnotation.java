/*
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 */

package com.strobel.assembler.metadata.annotations;

import com.strobel.assembler.ir.Instruction;
import com.strobel.assembler.ir.InstructionCollection;
import com.strobel.core.VerifyArgument;

/**
 * An annotation on a use of a type, as stored by the {@code RuntimeVisibleTypeAnnotations} and
 * {@code RuntimeInvisibleTypeAnnotations} attributes (JVMS 4.7.20).
 */
public final class TypeAnnotation {
    public static final int CLASS_TYPE_PARAMETER = 0x00;
    public static final int METHOD_TYPE_PARAMETER = 0x01;
    public static final int SUPERTYPE = 0x10;
    public static final int CLASS_TYPE_PARAMETER_BOUND = 0x11;
    public static final int METHOD_TYPE_PARAMETER_BOUND = 0x12;
    public static final int FIELD = 0x13;
    public static final int METHOD_RETURN = 0x14;
    public static final int METHOD_RECEIVER = 0x15;
    public static final int METHOD_FORMAL_PARAMETER = 0x16;
    public static final int THROWS = 0x17;

    /** The targets within the code of a method. */
    public static final int LOCAL_VARIABLE = 0x40;
    public static final int RESOURCE_VARIABLE = 0x41;
    public static final int EXCEPTION_PARAMETER = 0x42;
    public static final int INSTANCEOF = 0x43;
    public static final int NEW = 0x44;
    public static final int CONSTRUCTOR_REFERENCE = 0x45;
    public static final int METHOD_REFERENCE = 0x46;
    public static final int CAST = 0x47;
    public static final int CONSTRUCTOR_INVOCATION_TYPE_ARGUMENT = 0x48;
    public static final int METHOD_INVOCATION_TYPE_ARGUMENT = 0x49;
    public static final int CONSTRUCTOR_REFERENCE_TYPE_ARGUMENT = 0x4A;
    public static final int METHOD_REFERENCE_TYPE_ARGUMENT = 0x4B;

    /** The {@link #getIndex() index} of the superclass among the supertypes. */
    public static final int SUPERCLASS_INDEX = 0xFFFF;

    /** The kinds of the steps of a {@link #getPath() type path}. */
    public static final int ARRAY_PATH = 0;
    public static final int INNER_TYPE_PATH = 1;
    public static final int WILDCARD_PATH = 2;
    public static final int TYPE_ARGUMENT_PATH = 3;

    private final int _targetType;
    private final int _index;
    private final int _boundIndex;
    private final byte[] _path;
    private final CustomAnnotation _annotation;
    private final int _offset;
    private final int[] _localRanges;

    private static final int[] NO_RANGES = new int[0];

    public TypeAnnotation(final int targetType, final int index, final int boundIndex, final byte[] path, final CustomAnnotation annotation) {
        this(targetType, index, boundIndex, path, annotation, -1, NO_RANGES);
    }

    /**
     * @param offset
     *     The offset of the instruction which the annotation is on, or -1.
     * @param localRanges
     *     The {@code start_pc}, {@code length} and {@code index} of each entry of the table of a local variable.
     */
    public TypeAnnotation(
        final int targetType,
        final int index,
        final int boundIndex,
        final byte[] path,
        final CustomAnnotation annotation,
        final int offset,
        final int[] localRanges) {

        _offset = offset;
        _localRanges = VerifyArgument.notNull(localRanges, "localRanges").clone();
        _targetType = targetType;
        _index = index;
        _boundIndex = boundIndex;
        _path = VerifyArgument.notNull(path, "path").clone();
        _annotation = VerifyArgument.notNull(annotation, "annotation");
    }

    public int getTargetType() {
        return _targetType;
    }

    /** The index of the type parameter, supertype, formal parameter, thrown type, exception table entry or type argument; for a
     * cast, that of the type of an intersection; zero for the other targets. */
    public int getIndex() {
        return _index;
    }

    /** The index of the bound of a type parameter. */
    public int getBoundIndex() {
        return _boundIndex;
    }

    /** The offset of the instruction which the annotation is on, or -1. */
    public int getOffset() {
        return _offset;
    }

    /** The number of live ranges of an annotated local variable. */
    public int getLocalRangeCount() {
        return _localRanges.length / 3;
    }

    public int getLocalStart(final int range) {
        return _localRanges[range * 3];
    }

    public int getLocalLength(final int range) {
        return _localRanges[range * 3 + 1];
    }

    public int getLocalSlot(final int range) {
        return _localRanges[range * 3 + 2];
    }

    /**
     * Whether an instruction which accesses a slot accesses the annotated local variable: one within its live ranges, or
     * the store which ends where a range starts, and so initializes the variable.
     */
    public boolean isLocalAccess(final int slot, final int offset, final InstructionCollection instructions) {
        for (int i = 0; i < getLocalRangeCount(); i++) {
            final int start = getLocalStart(i);

            if (getLocalSlot(i) != slot) {
                continue;
            }

            if (offset >= start && offset < start + getLocalLength(i)) {
                return true;
            }

            final Instruction instruction = instructions.tryGetAtOffset(offset);

            if (instruction != null && instruction.getEndOffset() == start && instruction.getOpCode().isStore()) {
                return true;
            }
        }

        return false;
    }

    public int getPathLength() {
        return _path.length / 2;
    }

    public int getPathKind(final int step) {
        return _path[step * 2] & 0xFF;
    }

    public int getPathArgument(final int step) {
        return _path[step * 2 + 1] & 0xFF;
    }

    public CustomAnnotation getAnnotation() {
        return _annotation;
    }
}
