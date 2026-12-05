package com.strobel.decompiler;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;

public class HistoricalBytecodeTests extends DecompilerTest {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void reconstructsLegacyFinallySubroutines() throws IOException {
        verifyOutput(
            "org/apache/java/lang/Lock",
            defaultSettings(),
            new JavaSamples(folder).resource("historical/jserv-1.0b3/Lock.expected.java.txt")
        );
    }
}
