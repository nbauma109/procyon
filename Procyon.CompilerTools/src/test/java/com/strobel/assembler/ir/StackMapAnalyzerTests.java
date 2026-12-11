package com.strobel.assembler.ir;

import com.strobel.assembler.metadata.MetadataSystem;
import com.strobel.assembler.metadata.MethodDefinition;
import com.strobel.assembler.metadata.SwitchInfo;
import com.strobel.assembler.metadata.TypeDefinition;
import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;

public class StackMapAnalyzerTests {
    @Test
    public void computesFramesForBranchesAndLoops() {
        assertFrames("choose");
        assertFrames("sum");
    }

    @Test
    public void computesFramesForSwitchTargets() {
        assertFrames("denseSwitch");
        assertFrames("sparseSwitch");
    }

    @Test
    public void computesFramesForExceptionHandlers() {
        assertFrames("divide");
    }

    @Test
    public void aHandlerKeepsTheLocalsItReads() {
        // The handler returns the parameter: its frame must still hold it, as the frame before the try does.
        final List<StackMapFrame> frames = StackMapAnalyzer.computeStackMapTable(method("recover").getBody());
        final StackMapFrame handler = frames.get(frames.size() - 1);

        assertEquals(FrameType.Same1, handler.getFrame().getFrameType());
    }

    @Test
    public void aMergeKeepsOnlyTheLocalsAllPathsShare() {
        final Frame three = frame(new FrameValue[]{FrameValue.INTEGER, FrameValue.INTEGER, FrameValue.INTEGER});
        final Frame two = frame(new FrameValue[]{FrameValue.INTEGER, FrameValue.INTEGER});
        final Frame handler = Frame.forHandler(new FrameValue[]{FrameValue.INTEGER});

        // The first path into a handler gives it its locals, and a path with fewer of them takes some away.
        final Frame first = Frame.merge(three, three, handler, null);

        assertEquals(3, first.getLocalValues().size());
        assertEquals(2, Frame.merge(two, two, first, null).getLocalValues().size());
        assertEquals(2, Frame.merge(three, three, Frame.merge(two, two, first, null), null).getLocalValues().size());
    }

    @Test
    public void aStoreOnAPathKeepsTheLocalItCreates() {
        final Frame one = frame(new FrameValue[]{FrameValue.INTEGER});
        final Frame two = frame(new FrameValue[]{FrameValue.INTEGER, FrameValue.INTEGER});

        // The path stores into the second local: what it leaves has two, though what it started from has one.
        assertEquals(2, Frame.merge(one, two, two, null).getLocalValues().size());
    }

    @Test
    public void aStoreOnAPathMergesTheLocalItCreatesWithWhatTheFrameHolds() {
        final Frame one = frame(new FrameValue[]{FrameValue.INTEGER});
        final Frame two = frame(new FrameValue[]{FrameValue.INTEGER, FrameValue.INTEGER});
        final Frame known = frame(new FrameValue[]{FrameValue.INTEGER, FrameValue.FLOAT});

        // The second local holds an int on this path and a float on the other: the merge cannot keep either.
        assertEquals(FrameValue.TOP, Frame.merge(one, two, known, null).getLocalValues().get(1));
    }

    @Test
    public void aMergeWhichDropsALocalLeavesTheFrameItIsMergedIntoUnchanged() {
        final Frame one = frame(new FrameValue[]{FrameValue.INTEGER});
        final Frame two = frame(new FrameValue[]{FrameValue.INTEGER, FrameValue.INTEGER});

        // The second local is not in the frame, so it must not look like a change: that would never end a loop.
        assertSame(one, Frame.merge(one, two, one, null));
    }

    @Test
    public void computesNoFramesForStraightLineMethod() {
        assertTrue(StackMapAnalyzer.computeStackMapTable(method("identity").getBody()).isEmpty());
    }

    @Test
    public void computesCompressedFrameKinds() {
        final Frame empty = frame(FrameValue.EMPTY_VALUES);
        final Frame integer = frame(new FrameValue[]{FrameValue.INTEGER});
        final Frame floating = frame(new FrameValue[]{FrameValue.FLOAT});
        assertEquals(FrameType.Same, Frame.computeDelta(empty, empty).getFrameType());
        assertEquals(FrameType.Append, Frame.computeDelta(empty, integer).getFrameType());
        assertEquals(FrameType.Chop, Frame.computeDelta(integer, empty).getFrameType());
        assertEquals(FrameType.Full, Frame.computeDelta(integer, floating).getFrameType());
        final Frame onStack = new Frame(FrameType.New, FrameValue.EMPTY_VALUES,
                                       new FrameValue[]{FrameValue.INTEGER});
        assertEquals(FrameType.Same1, Frame.computeDelta(empty, onStack).getFrameType());
    }

    private static Frame frame(final FrameValue[] locals) {
        return new Frame(FrameType.New, locals, FrameValue.EMPTY_VALUES);
    }

    private static MethodDefinition method(final String name) {
        final TypeDefinition type = MetadataSystem.instance()
            .lookupType(Fixture.class.getName().replace('.', '/')).resolve();
        assertNotNull(type);
        for (final MethodDefinition method : type.getDeclaredMethods()) {
            if (name.equals(method.getName())) {
                return method;
            }
        }
        throw new AssertionError("Missing fixture method: " + name);
    }

    private static void assertFrames(final String name) {
        final MethodDefinition definition = method(name);
        final List<StackMapFrame> frames = StackMapAnalyzer.computeStackMapTable(definition.getBody());
        assertFalse(name, frames.isEmpty());
        int previous = -1;
        for (final StackMapFrame frame : frames) {
            assertNotNull(frame.getFrame());
            final Instruction instruction = frame.getStartInstruction();
            assertTrue(definition.getBody().getInstructions().contains(instruction));
            assertTrue(instruction.getOffset() > previous);
            previous = instruction.getOffset();
        }

        // Every branch or switch target, and every handler, starts a frame.
        final Set<Instruction> starts = new HashSet<>();

        for (final StackMapFrame frame : frames) {
            starts.add(frame.getStartInstruction());
        }

        for (final Instruction instruction : definition.getBody().getInstructions()) {
            final OperandType operandType = instruction.getOpCode().getOperandType();

            if (operandType == OperandType.BranchTarget || operandType == OperandType.BranchTargetWide) {
                assertTrue(name + " lacks a frame at a branch target", starts.contains(instruction.<Instruction>getOperand(0)));
            }
            else if (operandType == OperandType.Switch) {
                final SwitchInfo info = instruction.getOperand(0);

                assertTrue(name + " lacks a frame at the default target", starts.contains(info.getDefaultTarget()));

                for (final Instruction target : info.getTargets()) {
                    assertTrue(name + " lacks a frame at a switch target", starts.contains(target));
                }
            }
        }
    }

    public static class Fixture {
        public static int identity(final int value) {
            return value;
        }

        public static int choose(final int value) {
            if (value < 0) {
                return -value;
            }
            return value;
        }

        public static int sum(final int[] values) {
            int result = 0;
            for (final int value : values) {
                result += value;
            }
            return result;
        }

        public static int denseSwitch(final int value) {
            switch (value) {
                case 1: return 10;
                case 2: return 20;
                case 3: return 30;
                default: return -1;
            }
        }

        public static int sparseSwitch(final int value) {
            switch (value) {
                case 1: return 10;
                case 100: return 20;
                case 1000: return 30;
                default: return -1;
            }
        }

        public static int recover(final int value) {
            try {
                return 1 / value;
            }
            catch (final ArithmeticException e) {
                return value;
            }
        }

        public static int divide(final int left, final int right) {
            try {
                return left / right;
            }
            catch (final ArithmeticException exception) {
                return -1;
            }
        }
    }
}
