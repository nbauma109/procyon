package com.strobel.assembler.ir;

import org.junit.Test;

import static org.junit.Assert.*;

public class InstructionCollectionContractTests {
    @Test
    public void replacesMiddleInstructionAndReconnectsNeighbors() {
        final InstructionCollection instructions = new InstructionCollection();
        final Instruction first = Instruction.create(OpCode.NOP);
        final Instruction middle = Instruction.create(OpCode.NOP);
        final Instruction last = Instruction.create(OpCode.RETURN);
        instructions.add(first);
        instructions.add(middle);
        instructions.add(last);
        final Instruction replacement = Instruction.create(OpCode.NOP);
        instructions.set(1, replacement);
        assertSame(replacement, first.getNext());
        assertSame(replacement, last.getPrevious());
        assertSame(first, replacement.getPrevious());
        assertSame(last, replacement.getNext());
        assertNull(middle.getPrevious());
        assertNull(middle.getNext());
    }

    @Test
    public void replacingInstructionWithItselfPreservesLinks() {
        final InstructionCollection instructions = new InstructionCollection();
        final Instruction first = Instruction.create(OpCode.NOP);
        final Instruction last = Instruction.create(OpCode.RETURN);
        instructions.add(first);
        instructions.add(last);
        instructions.set(0, first);
        assertSame(last, first.getNext());
        assertSame(first, last.getPrevious());
    }

    @Test
    public void insertsAndRemovesInstructionsWithConsistentLinks() {
        final InstructionCollection instructions = new InstructionCollection();
        final Instruction first = Instruction.create(OpCode.NOP);
        final Instruction last = Instruction.create(OpCode.RETURN);
        final Instruction middle = Instruction.create(OpCode.NOP);
        instructions.add(first);
        instructions.add(last);
        instructions.add(1, middle);
        assertSame(middle, instructions.get(1));
        assertSame(middle, first.getNext());
        assertSame(middle, last.getPrevious());
        instructions.remove(1);
        assertSame(last, first.getNext());
        assertSame(first, last.getPrevious());
        assertNull(middle.getPrevious());
        assertNull(middle.getNext());
        instructions.clear();
        assertTrue(instructions.isEmpty());
        assertNull(first.getNext());
        assertNull(last.getPrevious());
    }

    @Test
    public void recomputesOffsetsUsingEncodedInstructionSizes() {
        final InstructionCollection instructions = new InstructionCollection();
        instructions.recomputeOffsets();
        final Instruction first = Instruction.create(OpCode.BIPUSH, 12);
        final Instruction second = Instruction.create(OpCode.SIPUSH, 256);
        final Instruction last = Instruction.create(OpCode.RETURN);
        instructions.add(first);
        instructions.add(second);
        instructions.add(last);
        instructions.recomputeOffsets();
        assertSame(first, instructions.atOffset(0));
        assertSame(second, instructions.atOffset(2));
        assertSame(last, instructions.atOffset(5));
        assertEquals(6, last.getEndOffset());
        assertNull(instructions.tryGetAtOffset(1));
        assertThrows(IndexOutOfBoundsException.class, () -> instructions.atOffset(3));
    }

    @Test
    public void replacesFirstInstructionAndPreservesTail() {
        final InstructionCollection instructions = new InstructionCollection();
        final Instruction first = Instruction.create(OpCode.NOP);
        final Instruction last = Instruction.create(OpCode.RETURN);
        final Instruction replacement = Instruction.create(OpCode.NOP);
        instructions.add(first);
        instructions.add(last);
        instructions.set(0, replacement);

        assertSame(replacement, instructions.get(0));
        assertNull(replacement.getPrevious());
        assertSame(last, replacement.getNext());
        assertSame(replacement, last.getPrevious());
        assertNull(first.getPrevious());
        assertNull(first.getNext());
    }

    @Test
    public void replacesLastInstructionAndPreservesHead() {
        final InstructionCollection instructions = new InstructionCollection();
        final Instruction first = Instruction.create(OpCode.NOP);
        final Instruction last = Instruction.create(OpCode.RETURN);
        final Instruction replacement = Instruction.create(OpCode.RETURN);
        instructions.add(first);
        instructions.add(last);
        instructions.set(1, replacement);

        assertSame(replacement, instructions.get(1));
        assertSame(replacement, first.getNext());
        assertSame(first, replacement.getPrevious());
        assertNull(replacement.getNext());
        assertNull(last.getPrevious());
        assertNull(last.getNext());
    }

    @Test
    public void replacesOnlyInstructionWithoutCreatingLinks() {
        final InstructionCollection instructions = new InstructionCollection();
        final Instruction original = Instruction.create(OpCode.NOP);
        final Instruction replacement = Instruction.create(OpCode.RETURN);
        instructions.add(original);
        instructions.set(0, replacement);

        assertEquals(1, instructions.size());
        assertSame(replacement, instructions.get(0));
        assertNull(replacement.getPrevious());
        assertNull(replacement.getNext());
        assertNull(original.getPrevious());
        assertNull(original.getNext());
    }

    @Test
    public void removesFirstInstructionAndPreservesRemainingLinks() {
        final InstructionCollection instructions = new InstructionCollection();
        final Instruction first = Instruction.create(OpCode.NOP);
        final Instruction middle = Instruction.create(OpCode.NOP);
        final Instruction last = Instruction.create(OpCode.RETURN);
        instructions.add(first);
        instructions.add(middle);
        instructions.add(last);

        assertSame(first, instructions.remove(0));
        assertEquals(2, instructions.size());
        assertSame(middle, instructions.get(0));
        assertNull(middle.getPrevious());
        assertSame(last, middle.getNext());
        assertSame(middle, last.getPrevious());
        assertNull(first.getNext());
    }

    @Test
    public void removesLastInstructionAndPreservesRemainingLinks() {
        final InstructionCollection instructions = new InstructionCollection();
        final Instruction first = Instruction.create(OpCode.NOP);
        final Instruction last = Instruction.create(OpCode.RETURN);
        instructions.add(first);
        instructions.add(last);

        assertSame(last, instructions.remove(1));
        assertEquals(1, instructions.size());
        assertSame(first, instructions.get(0));
        assertNull(first.getNext());
        assertNull(last.getPrevious());
    }

    @Test
    public void removesOnlyInstructionAndSupportsReuse() {
        final InstructionCollection instructions = new InstructionCollection();
        final Instruction original = Instruction.create(OpCode.NOP);
        instructions.add(original);

        assertSame(original, instructions.remove(0));
        assertTrue(instructions.isEmpty());
        assertNull(instructions.tryGetAtOffset(0));

        final Instruction replacement = Instruction.create(OpCode.RETURN);
        instructions.add(replacement);
        instructions.recomputeOffsets();
        assertSame(replacement, instructions.atOffset(0));
        assertNull(replacement.getPrevious());
        assertNull(replacement.getNext());
    }
}
