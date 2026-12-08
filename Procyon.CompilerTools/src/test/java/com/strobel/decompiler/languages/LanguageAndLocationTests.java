package com.strobel.decompiler.languages;

import com.strobel.assembler.ir.Frame;
import com.strobel.assembler.ir.FrameType;
import com.strobel.assembler.ir.FrameValue;
import com.strobel.assembler.metadata.FieldDefinition;
import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.TypeDefinition;
import com.strobel.decompiler.DecompilationOptions;
import com.strobel.decompiler.PlainTextOutput;
import com.strobel.decompiler.languages.java.ast.BinaryOperatorExpression;
import com.strobel.decompiler.languages.java.ast.BinaryOperatorType;
import com.strobel.decompiler.languages.java.ast.Expression;
import com.strobel.decompiler.languages.java.ast.PrimitiveExpression;
import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class LanguageAndLocationTests {
    private static final Language LANGUAGE = new Language() {
        @Override
        public String getName() {
            return "Comments";
        }

        @Override
        public String getFileExtension() {
            return ".txt";
        }
    };

    @Test
    public void aLanguageWritesWhatItWasAskedForAsComments() {
        final TypeDefinition type = MetadataSystem.instance().lookupType("java/lang/String").resolve();
        final MethodDefinition method = type.getDeclaredMethods().get(0);
        final FieldDefinition field = type.getDeclaredFields().get(0);
        final PlainTextOutput output = new PlainTextOutput();
        final DecompilationOptions options = new DecompilationOptions();

        LANGUAGE.decompilePackage("java.lang", Collections.singletonList(type), output, options);
        assertTrue(LANGUAGE.decompileType(type, output, options).getLineNumberPositions().isEmpty());
        LANGUAGE.decompileMethod(method, output, options);
        LANGUAGE.decompileField(field, output, options);

        assertEquals("// java.lang\n// java.lang.String\n// java.lang.String." + method.getName() +
                     "\n// java.lang.String." + field.getName() + "\n",
                     output.toString().replace("\r\n", "\n"));
        assertEquals("String", LANGUAGE.typeToString(type, false));
        assertEquals("String", LANGUAGE.formatTypeName(type));
        assertTrue(LANGUAGE.isMemberBrowsable(field));
        assertEquals("java.lang.String", LANGUAGE.getHint(type));
        assertEquals(field.toString(), LANGUAGE.getHint(field));
    }

    /** Locations are compared by position, as they do not override equality. */
    private static void assertAt(final TextLocation expected, final TextLocation actual) {
        assertEquals(expected + " but was " + actual, 0, expected.compareTo(actual));
    }

    @Test
    public void expressionsSpanFromTheirFirstToTheirLastChild() {
        final PrimitiveExpression left = new PrimitiveExpression(Expression.MYSTERY_OFFSET, 12, new TextLocation(3, 5), "12");
        final PrimitiveExpression right = new PrimitiveExpression(Expression.MYSTERY_OFFSET, 7, new TextLocation(3, 12), "7");
        final BinaryOperatorExpression sum = new BinaryOperatorExpression(left, BinaryOperatorType.ADD, right);

        assertAt(new TextLocation(3, 5), sum.getStartLocation());
        assertAt(new TextLocation(3, 13), sum.getEndLocation());
        assertTrue(sum.contains(3, 5));
        assertFalse(sum.contains(3, 13));
        assertTrue(sum.isInside(3, 13));
        assertFalse(sum.isInside(3, 14));
        assertFalse(sum.contains(TextLocation.EMPTY));
        assertFalse(sum.isInside((TextLocation) null));
        assertEquals(13, sum.getRegion().getEndColumn());

        right.setLiteralValue("700");
        assertAt(new TextLocation(3, 15), sum.getEndLocation());

        right.setStartLocation(new TextLocation(4, 1));
        assertAt(new TextLocation(4, 4), right.getEndLocation());
    }

    @Test
    public void aLiteralWithoutAStartLocationStillHasAnEnd() {
        final PrimitiveExpression literal =
            new PrimitiveExpression(Expression.MYSTERY_OFFSET, 1, (TextLocation) null, "1");

        assertEquals(TextLocation.EMPTY, literal.getStartLocation());
        assertAt(new TextLocation(TextLocation.EMPTY.line(), TextLocation.EMPTY.column() + 1), literal.getEndLocation());
    }

    @Test
    public void framesCompareByTypeAndValues() {
        final FrameValue[] integers = { FrameValue.INTEGER };
        final FrameValue[] floats = { FrameValue.FLOAT };
        final FrameValue[] none = {};
        final Frame frame = new Frame(FrameType.Full, integers, floats);
        final Frame same = new Frame(FrameType.Full, integers, floats);

        // Typed as an object so that equals() is exercised with the frame itself and with another type.
        final Object itself = frame;
        final Object unrelated = "frame";

        assertEquals(itself, frame);
        assertEquals(frame, same);
        assertEquals(frame.hashCode(), same.hashCode());
        assertNotEquals(frame, new Frame(FrameType.New, integers, floats));
        assertNotEquals(frame, new Frame(FrameType.Full, floats, floats));
        assertNotEquals(frame, new Frame(FrameType.Full, integers, none));
        assertNotEquals(unrelated, frame);
        assertFalse(frame.toString().isEmpty());
    }
}
