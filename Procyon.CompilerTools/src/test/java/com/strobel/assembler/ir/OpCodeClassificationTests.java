package com.strobel.assembler.ir;

import com.strobel.assembler.metadata.CompilerTarget;
import org.junit.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.regex.Pattern;

import static org.junit.Assert.*;

/** What an instruction does follows from its mnemonic, and what a target offers only grows with its version. */
public class OpCodeClassificationTests {
    @Test
    public void classifiesInstructionsAsTheirMnemonicsSay() {
        for (final OpCode code : OpCode.values()) {
            final String name = code.name();

            // These two only appear in the intermediate representation of the decompiler.
            if (code == OpCode.LEAVE || code == OpCode.ENDFINALLY) {
                assertTrue(name, code.isLeave());
                continue;
            }

            // Returning from a subroutine reads the return address from a local.
            assertEquals(name, matches("[ILFDA]LOAD(_[0-3W])?|RET(_W)?", name), code.isLoad());
            assertEquals(name, matches("[ILFDA]STORE(_[0-3W])?", name), code.isStore());
            assertEquals(name, code.isLoad() || code.isStore(), code.isMoveInstruction());
            assertEquals(name, matches("[ILFDABCS]ALOAD", name), code.isArrayLoad());
            assertEquals(name, matches("[ILFDABCS]ASTORE", name), code.isArrayStore());
            assertEquals(name, name.startsWith("INVOKE"), code.isInvoke());
            assertEquals(name, matches("[ILFDA]?RETURN", name), code.isReturn());
            assertEquals(name, "ATHROW".equals(name), code.isThrow());
            assertEquals(name, matches("GOTO(_W)?", name), code.isGoto());
            assertEquals(name, matches("JSR(_W)?", name), code.isJumpToSubroutine());
            assertEquals(name, matches("RET(_W)?", name), code.isReturnFromSubroutine());
            assertEquals(name, code.isJumpToSubroutine(), code.isLeave());
            assertEquals(name, matches("GOTO(_W)?|JSR(_W)?|RET(_W)?|[ILFDA]?RETURN|ATHROW", name),
                         code.endsUnconditionalJumpBlock());
            assertTrue(name, !code.isUnconditionalBranch() || code.isBranch());
            assertEquals(name, matches("GOTO(_W)?|JSR(_W)?|RET(_W)?|[ILFDA]?RETURN|ATHROW|TABLESWITCH|LOOKUPSWITCH", name),
                         code.isUnconditionalBranch());
        }
    }

    @Test
    public void negatesEveryConditionIntoItsOpposite() {
        final String[][] opposites = {
            { "IFEQ", "IFNE" }, { "IFLT", "IFGE" }, { "IFGT", "IFLE" }, { "IF_ICMPEQ", "IF_ICMPNE" },
            { "IF_ICMPLT", "IF_ICMPGE" }, { "IF_ICMPGT", "IF_ICMPLE" }, { "IF_ACMPEQ", "IF_ACMPNE" },
            { "IFNULL", "IFNONNULL" }
        };

        for (final String[] pair : opposites) {
            assertSame(OpCode.valueOf(pair[1]), OpCode.valueOf(pair[0]).negate());
            assertSame(OpCode.valueOf(pair[0]), OpCode.valueOf(pair[1]).negate());
        }
    }

    @Test
    public void findsEveryTargetByItsNameAndVersion() {
        for (final CompilerTarget target : CompilerTarget.values()) {
            assertSame(target, CompilerTarget.lookup(target.name));
            assertSame(target, CompilerTarget.lookup(target.majorVersion, target.minorVersion));
        }

        assertSame(CompilerTarget.JDK1_5, CompilerTarget.lookup("5"));
        assertSame(CompilerTarget.JDK1_8, CompilerTarget.lookup("8"));
        assertSame(CompilerTarget.JDK9, CompilerTarget.lookup("1.9"));
        assertSame(CompilerTarget.MIN(), CompilerTarget.lookup(1, 0));
        assertSame(CompilerTarget.JDK1_1, CompilerTarget.MIN());
        assertSame(CompilerTarget.values()[CompilerTarget.values().length - 1], CompilerTarget.MAX());
    }

    /** A feature of the class file format is introduced or retired once, and never comes back. */
    @Test
    public void changesEveryFeatureAtMostOnceBetweenVersions() throws ReflectiveOperationException {
        int features = 0;

        for (final Method method : CompilerTarget.class.getDeclaredMethods()) {
            if (method.getReturnType() == boolean.class && method.getParameterTypes().length == 0 &&
                !Modifier.isStatic(method.getModifiers())) {

                assertAtMostOneChange(method);
                features++;
            }
        }

        assertTrue(String.valueOf(features), features > 20);

        for (final CompilerTarget target : CompilerTarget.values()) {
            assertEquals('$', target.syntheticNameChar());
            assertEquals(Integer.toString(target.ordinal() + 1), target.multiReleaseValue());
        }
    }

    private static void assertAtMostOneChange(final Method method)
        throws IllegalAccessException, InvocationTargetException {

        Object previous = null;
        int changes = 0;

        for (final CompilerTarget target : CompilerTarget.values()) {
            final Object value = method.invoke(target);

            if (previous != null && !previous.equals(value)) {
                changes++;
            }

            previous = value;
        }

        assertTrue(method.getName(), changes <= 1);
    }

    private static boolean matches(final String pattern, final String name) {
        return Pattern.matches(pattern, name);
    }
}
