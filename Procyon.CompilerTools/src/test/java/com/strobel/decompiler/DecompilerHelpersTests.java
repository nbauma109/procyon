package com.strobel.decompiler;

import com.strobel.assembler.ir.ExceptionHandler;
import com.strobel.assembler.ir.Frame;
import com.strobel.assembler.ir.FrameType;
import com.strobel.assembler.ir.FrameValue;
import com.strobel.assembler.ir.Instruction;
import com.strobel.assembler.ir.InstructionBlock;
import com.strobel.assembler.ir.OpCode;
import com.strobel.assembler.metadata.BuiltinTypes;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.TypeReference;
import com.strobel.assembler.metadata.WildcardType;
import org.junit.Test;

import java.util.function.Consumer;

import static org.junit.Assert.*;

public class DecompilerHelpersTests {
    @Test
    public void escapesIdentifiersWithoutLosingValidCharacters() {
        assertEquals("", DecompilerHelpers.escapeIdentifier(""));
        assertEquals("validName", DecompilerHelpers.escapeIdentifier("validName"));
        assertEquals("$value_1", DecompilerHelpers.escapeIdentifier("$value_1"));
        assertEquals("caf\u00e9", DecompilerHelpers.escapeIdentifier("caf\u00e9"));
        assertEquals("\\u0031value", DecompilerHelpers.escapeIdentifier("1value"));
        assertEquals("prefix\\u002dsuffix", DecompilerHelpers.escapeIdentifier("prefix-suffix"));
        assertEquals("first\\u0020second\\u0021", DecompilerHelpers.escapeIdentifier("first second!"));
        assertEquals("name\\u002e", DecompilerHelpers.escapeIdentifier("name."));
        assertThrows(IllegalArgumentException.class, () -> DecompilerHelpers.escapeIdentifier(null));
    }

    @Test
    public void writesPrimitiveAndEscapedLiterals() {
        assertLiteral("null", null);
        assertLiteral("true", true);
        assertLiteral("false", false);
        assertLiteral("-7", (byte) -7);
        assertLiteral("258", (short) 258);
        assertLiteral("42", 42);
        assertLiteral("65539L", 65539L);
        assertLiteral("-1.25f", -1.25f);
        assertLiteral("2.5", 2.5d);
        assertLiteral("\"line\\nend\"", "line\nend");
        assertLiteral("'a'", 'a');
    }

    @Test
    public void writesSpecialFloatingPointValues() {
        assertLiteral("Float.POSITIVE_INFINITY", Float.POSITIVE_INFINITY);
        assertLiteral("Float.NEGATIVE_INFINITY", Float.NEGATIVE_INFINITY);
        assertLiteral("Float.NaN", Float.NaN);
        assertLiteral("Double.POSITIVE_INFINITY", Double.POSITIVE_INFINITY);
        assertLiteral("Double.NEGATIVE_INFINITY", Double.NEGATIVE_INFINITY);
        assertLiteral("Double.NaN", Double.NaN);
        assertLiteral("-0.0f", -0.0f);
        assertLiteral("-0.0", -0.0d);
    }

    @Test
    public void writesInstructionOffsetsAndOperands() {
        final Instruction target = new Instruction(24, OpCode.RETURN);
        final Instruction branch = Instruction.create(OpCode.GOTO, target);
        branch.setOffset(3);
        assertEquals("#0024", render(output -> DecompilerHelpers.writeOperand(output, target)));
        assertEquals("#0025", render(output -> DecompilerHelpers.writeEndOffsetReference(output, target)));
        assertEquals("#0003: GOTO #0024", render(output -> DecompilerHelpers.writeInstruction(output, branch)));
        final Instruction load = Instruction.create(OpCode.BIPUSH, 7);
        load.setOffset(0);
        assertEquals("#0000: BIPUSH 7", render(output -> DecompilerHelpers.writeInstruction(output, load)));
        final Instruction[] targets = {branch, target};
        assertEquals("(#0003, #0024)", render(output -> DecompilerHelpers.writeOperand(output, targets)));
        assertEquals("()", render(output -> DecompilerHelpers.writeOperand(output, new Instruction[0])));
    }

    @Test
    public void writesExceptionHandlerRanges() {
        final InstructionBlock guarded = new InstructionBlock(
            new Instruction(0, OpCode.NOP), new Instruction(4, OpCode.NOP));
        final InstructionBlock handler = new InstructionBlock(
            new Instruction(10, OpCode.NOP), new Instruction(14, OpCode.RETURN));
        final TypeReference exception = type("java/lang/Exception");
        final ExceptionHandler caught = ExceptionHandler.createCatch(guarded, handler, exception);
        final ExceptionHandler cleanup = ExceptionHandler.createFinally(guarded, handler);
        assertEquals("Try #0000 - #0005 Catch Ljava/lang/Exception; #0010 - #0015",
            render(output -> DecompilerHelpers.writeExceptionHandler(output, caught)));
        assertEquals("Try #0000 - #0005 Finally #0010 - #0015",
            render(output -> DecompilerHelpers.writeExceptionHandler(output, cleanup)));
    }

    @Test
    public void writesLocalAndOperandStackFrameValues() {
        final FrameValue reference = FrameValue.makeReference(type("java/lang/String"));
        final Frame frame = new Frame(FrameType.Full,
            new FrameValue[]{FrameValue.INTEGER, reference},
            new FrameValue[]{FrameValue.NULL, reference, FrameValue.LONG});
        final String result = render(output -> DecompilerHelpers.writeFrame(output, frame));
        assertTrue(result, result.startsWith("Full"));
        assertTrue(result, result.contains("Locals: [Integer, Reference(Ljava/lang/String;)]"));
        assertTrue(result, result.contains("Stack: [Null, Reference(Ljava/lang/String;), Long]"));
        assertEquals("Same", render(output -> DecompilerHelpers.writeFrame(output, Frame.SAME)));
    }

    @Test
    public void writesGenericAndErasedTypeSyntax() {
        final TypeReference list = type("java/util/List");
        final TypeReference string = type("java/lang/String");
        final TypeReference generic = list.makeGenericType(string);
        assertType("Ljava/util/List<Ljava/lang/String;>;", generic, NameSyntax.SIGNATURE);
        assertType("Ljava/util/List;", generic, NameSyntax.ERASED_SIGNATURE);
        assertType("java/util/List", generic, NameSyntax.DESCRIPTOR);
        assertType("java.util.List<java.lang.String>", generic, NameSyntax.TYPE_NAME);
        assertType("List<String>", generic, NameSyntax.SHORT_TYPE_NAME);
        assertType("[[I", BuiltinTypes.Integer.makeArrayType().makeArrayType(), NameSyntax.SIGNATURE);
        assertType("int[][]", BuiltinTypes.Integer.makeArrayType().makeArrayType(), NameSyntax.TYPE_NAME);
    }

    @Test
    public void writesWildcardBounds() {
        final TypeReference number = type("java/lang/Number");
        final TypeReference upper = WildcardType.makeExtends(number);
        final TypeReference lower = WildcardType.makeSuper(number);
        assertType("+Ljava/lang/Number;", upper, NameSyntax.SIGNATURE);
        assertType("-Ljava/lang/Number;", lower, NameSyntax.SIGNATURE);
        assertType("? extends Number", upper, NameSyntax.SHORT_TYPE_NAME);
        assertType("? super Number", lower, NameSyntax.SHORT_TYPE_NAME);
    }

    private static TypeReference type(final String name) {
        return MetadataSystem.instance().lookupType(name);
    }

    private static String render(final Consumer<PlainTextOutput> writer) {
        final PlainTextOutput output = new PlainTextOutput();
        writer.accept(output);
        return output.toString();
    }

    private static void assertLiteral(final String expected, final Object value) {
        assertEquals(expected, render(output -> DecompilerHelpers.writePrimitiveValue(output, value)));
    }

    private static void assertType(final String expected, final TypeReference type, final NameSyntax syntax) {
        assertEquals(expected, render(output -> DecompilerHelpers.writeType(output, type, syntax)));
    }
}
