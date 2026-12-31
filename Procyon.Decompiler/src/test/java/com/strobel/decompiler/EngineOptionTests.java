package com.strobel.decompiler;

import com.beust.jcommander.JCommander;
import org.junit.Test;

import static org.junit.Assert.*;

public class EngineOptionTests {
    @Test
    public void defaultDoesNotSelectLegacy() {
        final CommandLineOptions options = new CommandLineOptions();
        JCommander.newBuilder().addObject(options).build().parse("Sample.class");
        assertFalse(options.getLegacyEngine());
    }

    @Test
    public void bothLegacySpellingsSelectClassicAnalysis() {
        for (final String option : new String[] { "--legacy-engine", "--legacy" }) {
            final CommandLineOptions options = new CommandLineOptions();
            JCommander.newBuilder().addObject(options).build().parse(option, "Sample.class");
            assertTrue(options.getLegacyEngine());
        }
    }
}
