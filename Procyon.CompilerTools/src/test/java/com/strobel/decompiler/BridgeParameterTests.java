package com.strobel.decompiler;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * Since JDK 21, javac flags the parameters of bridge methods as synthetic in
 * {@code MethodParameters}. Calls to such a bridge, as to
 * {@code StringBuilder.setLength(int)}, keep their arguments. The checked in
 * classes are javac 21's output for the adjacent source, so that the JDK
 * running the test does not matter.
 */
public class BridgeParameterTests {
    @Test
    public void keepsTheArgumentsOfACallToABridge() {
        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(
            BridgeParameterTests.class.getResource("/bridge-parameters/Caller.class").getPath(),
            output,
            DecompilerSettings.legacyDefaults()
        );

        assertTrue(output.toString(), output.toString().contains(".setLength(5);"));
    }
}
