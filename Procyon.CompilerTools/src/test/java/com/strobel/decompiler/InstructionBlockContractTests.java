package com.strobel.decompiler;

import com.strobel.assembler.ir.Instruction;
import com.strobel.assembler.ir.InstructionBlock;
import com.strobel.assembler.ir.OpCode;
import com.strobel.decompiler.ast.Range;
import org.junit.Test;

import static org.junit.Assert.*;

public class InstructionBlockContractTests {
    @Test
    public void containsInstructionsAndRangesAtBlockBoundaries() {
        final Instruction first = new Instruction(2, OpCode.NOP);
        final Instruction last = new Instruction(5, OpCode.NOP);
        final InstructionBlock block = new InstructionBlock(first, last);

        assertSame(first, block.getFirstInstruction());
        assertSame(last, block.getLastInstruction());
        assertTrue(block.contains(first));
        assertTrue(block.contains(last));
        assertFalse(block.contains(new Instruction(1, OpCode.NOP)));
        assertFalse(block.contains(new Instruction(6, OpCode.NOP)));
        assertTrue(block.contains(new Range(2, 6)));
        assertFalse(block.contains(new Range(1, 6)));
        assertFalse(block.contains(new Range(2, 7)));
    }

    @Test
    public void comparesBlocksAndTestsIntersection() {
        final Instruction first = new Instruction(2, OpCode.NOP);
        final Instruction last = new Instruction(5, OpCode.NOP);
        final InstructionBlock block = new InstructionBlock(first, last);
        final InstructionBlock equal = new InstructionBlock(first, last);
        final InstructionBlock inner = new InstructionBlock(first, first);
        final InstructionBlock outside = new InstructionBlock(
            new Instruction(7, OpCode.NOP), new Instruction(8, OpCode.NOP));

        assertEquals(block, equal);
        assertEquals(block.hashCode(), equal.hashCode());
        assertNotEquals(block, inner);
        assertTrue(block.contains(inner));
        assertFalse(block.contains(outside));
        assertTrue(block.intersects(inner));
        assertFalse(block.intersects(outside));
        assertTrue(block.intersects(new Range(4, 7)));
        assertFalse(block.intersects(new Range(7, 9)));
        assertTrue(InstructionBlock.containsInstructionPredicate(first).test(block));
        assertFalse(InstructionBlock.containsBlockPredicate(outside).test(block));
    }
}
