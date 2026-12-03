package com.strobel.decompiler;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The --compiler-target option.
 */
public class CompilerTargetTest extends RoundTripSupport {
    @Test
    public void keepsEnumDeclarationsForOldTargets() throws Exception {
        final String code = assertRoundTrips("-g", "--compiler-target", "1.4");

        assertFalse(code, code.contains("$VALUES"));
    }

    @Test
    public void rejectsUnknownCompilerTargets() {
        final CommandLineOptions options = new CommandLineOptions();

        try {
            new com.beust.jcommander.JCommander(options).parse("--compiler-target", "banana");
            throw new AssertionError("accepted");
        }
        catch (final com.beust.jcommander.ParameterException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("banana"));
        }
    }
}
