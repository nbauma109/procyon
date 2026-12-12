package com.strobel.decompiler.ast;

import com.strobel.assembler.ir.FrameValue;
import com.strobel.assembler.ir.Instruction;
import com.strobel.assembler.ir.OpCode;
import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.VariableDefinition;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;

public class AstBuilderToStringTests {
    private static AstBuilder.ByteCode byteCode(final int offset, final AstCode code, final Object operand) {
        final AstBuilder.ByteCode b = new AstBuilder.ByteCode();

        b.offset = offset;
        b.code = code;
        b.operand = operand;

        return b;
    }

    private static Instruction instructionAt(final int offset) {
        final Instruction instruction = new Instruction(OpCode.NOP);

        instruction.setOffset(offset);

        return instruction;
    }

    private static AstBuilder.ByteCode definition(final int offset) {
        return byteCode(offset, AstCode.Nop, null);
    }

    @Test
    public void testByteCodeWithoutOperandOrState() {
        assertEquals("#0007: nop", byteCode(7, AstCode.Nop, null).toString());
    }

    @Test
    public void testLabeledByteCodeIsMarked() {
        final AstBuilder.ByteCode b = byteCode(7, AstCode.Nop, null);

        b.label = new Label("L");

        assertEquals("#0007:* nop", b.toString());
    }

    @Test
    public void testInstructionOperands() {
        assertEquals("#0000: goto #0012", byteCode(0, AstCode.Goto, instructionAt(12)).toString());
        assertEquals(
            "#0000: tableswitch #0012 #0034 ",
            byteCode(0, AstCode.__TableSwitch, new Instruction[] { instructionAt(12), instructionAt(34) }).toString()
        );
    }

    @Test
    public void testLabelOperands() {
        assertEquals("#0000: goto first", byteCode(0, AstCode.Goto, new Label("first")).toString());
        assertEquals(
            "#0000: tableswitch first second ",
            byteCode(0, AstCode.__TableSwitch, new Label[] { new Label("first"), new Label("second") }).toString()
        );
    }

    @Test
    public void testVariableOperands() {
        final MethodDefinition method = MetadataSystem.instance().lookupType("java/lang/Object").resolve().getDeclaredMethods().get(0);
        final VariableDefinition named = new VariableDefinition(3, "count", method, BuiltinTypes.Integer);
        final VariableDefinition unnamed = new VariableDefinition(3, null, method, BuiltinTypes.Integer);

        assertEquals("#0000: load count", byteCode(0, AstCode.Load, named).toString());
        assertEquals("#0000: load $3", byteCode(0, AstCode.Load, unnamed).toString());
    }

    @Test
    public void testOtherOperand() {
        assertEquals("#0000: ldc text", byteCode(0, AstCode.LdC, "text").toString());
    }

    @Test
    public void testStackBefore() {
        final AstBuilder.ByteCode b = byteCode(9, AstCode.Add, null);

        b.stackBefore = new AstBuilder.StackSlot[] {
            new AstBuilder.StackSlot(FrameValue.INTEGER, new AstBuilder.ByteCode[] { definition(1) }),
            new AstBuilder.StackSlot(FrameValue.INTEGER, new AstBuilder.ByteCode[] { definition(2), definition(3) })
        };

        assertEquals("#0009: add StackBefore={#0001,#0002|#0003}", b.toString());
    }

    @Test
    public void testStoreTo() {
        final AstBuilder.ByteCode b = byteCode(0, AstCode.Nop, null);

        b.storeTo = Collections.emptyList();

        assertEquals("#0000: nop", b.toString());

        final Variable first = new Variable();
        final Variable second = new Variable();

        first.setName("first");
        second.setName("second");
        b.storeTo = Arrays.asList(first, second);

        assertEquals("#0000: nop StoreTo={first,second}", b.toString());
    }

    @Test
    public void testVariablesBefore() {
        final AstBuilder.ByteCode b = byteCode(0, AstCode.Nop, null);

        b.variablesBefore = new AstBuilder.VariableSlot[] {
            new AstBuilder.VariableSlot(FrameValue.UNINITIALIZED, new AstBuilder.ByteCode[0]),
            new AstBuilder.VariableSlot(FrameValue.UNINITIALIZED_THIS, new AstBuilder.ByteCode[0]),
            new AstBuilder.VariableSlot(FrameValue.INTEGER, new AstBuilder.ByteCode[] { definition(4), definition(5) })
        };

        assertEquals("#0000: nop VariablesBefore={?,?,#0004|#0005}", b.toString());
    }

    @Test
    public void testStackSlot() {
        final AstBuilder.StackSlot slot = new AstBuilder.StackSlot(FrameValue.INTEGER, new AstBuilder.ByteCode[0]);

        assertEquals("StackSlot(" + FrameValue.INTEGER + ')', slot.toString());
    }
}
