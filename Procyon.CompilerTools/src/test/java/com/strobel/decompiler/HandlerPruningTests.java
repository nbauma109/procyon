package com.strobel.decompiler;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Exception handler pruning, on methods of published libraries. */
public class HandlerPruningTests {
    private static String decompileMethod(final String internalName, final String signature) {
        final PlainTextOutput output = new PlainTextOutput();

        Decompiler.decompile(internalName, output, DecompilerTest.defaultSettings());

        final String code = output.toString().replace("\r\n", "\n");
        final int start = code.indexOf("    " + signature);

        assertTrue(code, start >= 0);

        return code.substring(start, code.indexOf("\n    }\n", start) + 7);
    }

    /** The catch-all handler of the finally block also covers the catch block, which has to be trimmed. */
    @Test
    public void testReturnsInsideTryCatchFinallyInSynchronizedBlock() {
        assertEquals(
            "    public Properties read(final File file) {\n" +
            "        synchronized (this.getLock(file)) {\n" +
            "            FileLock lock = null;\n" +
            "            FileInputStream stream = null;\n" +
            "            try {\n" +
            "                if (!file.exists()) {\n" +
            "                    return null;\n" +
            "                }\n" +
            "                stream = new FileInputStream(file);\n" +
            "                lock = this.lock(stream.getChannel(), Math.max(1L, file.length()), true);\n" +
            "                final Properties props = new Properties();\n" +
            "                props.load(stream);\n" +
            "                return props;\n" +
            "            } catch (final IOException e) {\n" +
            "                this.logger.warn(\"Failed to read tracking file \" + file, (Throwable)e);\n" +
            "            } finally {\n" +
            "                this.release(lock, file);\n" +
            "                this.close(stream, file);\n" +
            "            }\n" +
            "        }\n" +
            "        return null;\n" +
            "    }\n",
            decompileMethod("org/eclipse/aether/internal/impl/TrackingFileManager", "public Properties read(")
        );
    }
}
