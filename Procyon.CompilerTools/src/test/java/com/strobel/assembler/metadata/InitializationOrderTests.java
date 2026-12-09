package com.strobel.assembler.metadata;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** Either of the classes which create the primitive types may be the first one used. */
public class InitializationOrderTests {
    /** Each order has to be tried in a fresh JVM, as a class is initialized only once. */
    public static final class FirstUse {
        public static void main(final String[] args) {
            final boolean builtinFirst = "builtin".equals(args[0]);

            if (builtinFirst) {
                // Initialize BuiltinTypes before anything touches MetadataSystem.
                if (BuiltinTypes.Object == null) {
                    System.exit(4);
                }
            }
            else {
                MetadataSystem.instance();
            }

            final MetadataSystem system = MetadataSystem.instance();

            if (BuiltinTypes.Integer == null || system.lookupType("I") != BuiltinTypes.Integer) {
                System.exit(2);
            }

            if (system.lookupType("J") != BuiltinTypes.Long || system.lookupType("double") != BuiltinTypes.Double) {
                System.exit(3);
            }
        }
    }

    @Test
    public void primitivesAreFoundWhenTheBuiltinTypesComeFirst() throws Exception {
        assertEquals(0, run("builtin"));
    }

    @Test
    public void primitivesAreFoundWhenTheMetadataSystemComesFirst() throws Exception {
        assertEquals(0, run("system"));
    }

    private static int run(final String order) throws IOException, InterruptedException {
        final String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
        final Process process = new ProcessBuilder(
            java, "-cp", System.getProperty("java.class.path"), FirstUse.class.getName(), order)
            .inheritIO()
            .start();

        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("The program did not finish.");
        }

        return process.exitValue();
    }
}
