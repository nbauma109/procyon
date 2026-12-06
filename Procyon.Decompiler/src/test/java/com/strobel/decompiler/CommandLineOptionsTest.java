package com.strobel.decompiler;

import com.beust.jcommander.JCommander;
import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class CommandLineOptionsTest {
    @Test
    public void parsesPositionalInputs() {
        final CommandLineOptions options = new CommandLineOptions();
        JCommander.newBuilder().addObject(options).build()
                  .parse("java.lang.String", "--suppress-banner", "example.jar");

        assertEquals(Arrays.asList("java.lang.String", "example.jar"), options.getInputs());
        assertTrue(options.getSuppressBanner());
    }

    @Test
    public void leavesInputsEmptyWithoutPositionalArguments() {
        final CommandLineOptions options = new CommandLineOptions();
        JCommander.newBuilder().addObject(options).build().parse("--version");

        assertTrue(options.getInputs().isEmpty());
        assertTrue(options.getPrintVersion());
    }
}
