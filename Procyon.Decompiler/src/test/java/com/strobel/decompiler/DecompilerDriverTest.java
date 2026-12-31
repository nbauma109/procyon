package com.strobel.decompiler;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import com.beust.jcommander.JCommander;
import com.beust.jcommander.ParameterException;

public class DecompilerDriverTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void filtersJarClassesByQualifiedName() throws IOException {
        final File target = folder.newFolder();
        DecompilerDriver.main("-leg", "src/test/resources/jar/platform-1.0.0.jar",
            "--filter", "com\\.example\\.platform\\.api\\..*", "-o", target.getAbsolutePath());

        assertTrue(new File(target, "com/example/platform/api/ApiMarker.java").isFile());
        assertTrue(new File(target, "com/example/platform/api/package-info.java").isFile());
        assertFalse(new File(target, "com/example/platform/internal/InternalMarker.java").exists());
        assertFalse(new File(target, "module-info.java").exists());
    }

    @Test
    public void filtersDeprecatedJarOptionWithoutPartialMatches() throws IOException {
        final File target = folder.newFolder();
        DecompilerDriver.main("-leg", "-jar", "src/test/resources/jar/platform-1.0.0.jar",
            "-f", "ApiMarker", "-o", target.getAbsolutePath());

        assertEquals(0, target.list().length);
    }

    @Test
    public void filtersExplicitClassNames() throws IOException {
        final File target = folder.newFolder();
        DecompilerDriver.main("-leg", "java.lang.Runnable", "java.lang.Cloneable",
            "-f", "java\\.lang\\.Runnable", "-o", target.getAbsolutePath());

        assertTrue(new File(target, "java/lang/Runnable.java").isFile());
        assertFalse(new File(target, "java/lang/Cloneable.java").exists());
    }

    @Test
    public void keepsBothClassesWhoseNamesDifferOnlyByCase() throws IOException {
        final File jar = folder.newFile("case.jar");

        try (JarOutputStream output = new JarOutputStream(new FileOutputStream(jar))) {
            for (final String name : new String[] { "aa", "Aa" }) {
                output.putNextEntry(new JarEntry(name + ".class"));
                output.write(emptyClass(name));
                output.closeEntry();
            }
        }

        final File target = folder.newFolder();
        final File lower = new File(target, "aa.java");
        final File upper = new File(target, "Aa.java");

        // Where file names regard case, a link makes "Aa.java" name the same file as "aa.java".
        assertTrue(lower.createNewFile());

        if (!upper.exists()) {
            Files.createSymbolicLink(upper.toPath(), lower.toPath());
        }

        DecompilerDriver.main("-leg", jar.getPath(), "-o", target.getAbsolutePath());

        assertTrue(getFileAsString(target, "aa.java").contains("class aa"));
        assertTrue(getFileAsString(target, "Aa_2.java").contains("class Aa"));
    }

    private static byte[] emptyClass(final String name) throws IOException {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final DataOutputStream output = new DataOutputStream(bytes);

        output.writeInt(0xCAFEBABE);
        output.writeInt(52);                 // minor and major version
        output.writeShort(5);                // constant pool count
        output.writeByte(7);
        output.writeShort(2);
        output.writeByte(1);
        output.writeUTF(name);
        output.writeByte(7);
        output.writeShort(4);
        output.writeByte(1);
        output.writeUTF("java/lang/Object");
        output.writeShort(0x0021);           // public super
        output.writeShort(1);                // this class
        output.writeShort(3);                // super class
        output.writeLong(0L);                // no interfaces, fields, methods or attributes

        return bytes.toByteArray();
    }

    @Test(expected = ParameterException.class)
    public void rejectsInvalidClassFilter() {
        JCommander.newBuilder().addObject(new CommandLineOptions()).build().parse("--filter", "[");
    }


	private void assertEqualsIgnoreEOL(String expected, String actual) {
        assertEquals(expected.replaceAll("\\s*\r?\n", "\n"), actual.replaceAll("\\s*\r?\n", "\n"));
    }

    private String getResourceAsString(String path) throws IOException {
        return IOUtils.toString(getClass().getResource(path), UTF_8);
    }

	private String getFileAsString(File outputDir, String pathname) throws IOException {
		return FileUtils.readFileToString(new File(outputDir, pathname), UTF_8);
	}

	@Test
	public void testDecompileModule() throws Exception {
		File outputDir = new File("build/platform-1.0.0_decompiled");
		DecompilerDriver.main("-leg", "src/test/resources/jar/platform-1.0.0.jar", "--suppress-banner", "-o", outputDir.getAbsolutePath());
		assertEqualsIgnoreEOL(getResourceAsString("/txt/platform-1.0.0/module-info.txt"), getFileAsString(outputDir, "module-info.java"));
	}

	@Test
	public void testDecompileModuleByteCode() throws Exception {
		PrintStream systemOut = System.out;
		try {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			System.setOut(new PrintStream(out, true, UTF_8.name()));
			DecompilerDriver.main("-leg", "src/test/resources/jar/platform-1.0.0.jar", "--suppress-banner", "-r", "-cp", "-lv", "-ta", "-v");
			assertEqualsIgnoreEOL(getResourceAsString("/txt/platform-1.0.0/platform-1.0.0-bytecode.txt"), new String(out.toByteArray(), UTF_8));
		} finally {
			System.setOut(systemOut);
		}
	}
	
	@Test
	public void testDecompileAllJavaSyntaxes() throws Exception {
		File outputDir = new File("build/all-java-syntaxes");
		DecompilerDriver.main("-leg", "src/test/resources/jar/all-java-syntaxes.jar", "--suppress-banner", "-o", outputDir.getAbsolutePath());
		assertEqualsIgnoreEOL(getResourceAsString("/txt/all-java-syntaxes/all-java-syntaxes.txt"), getFileAsString(outputDir, "demo/AllJavaSyntaxes.java"));
	}
	
	@Test
	public void testDecompileAllJavaSyntaxesByteCode() throws Exception {
		PrintStream systemOut = System.out;
		try {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			System.setOut(new PrintStream(out, true, UTF_8.name()));
			DecompilerDriver.main("-leg", "src/test/resources/jar/all-java-syntaxes.jar", "--suppress-banner", "-r", "-cp", "-lv", "-ta", "-v");
			assertEqualsIgnoreEOL(getResourceAsString("/txt/all-java-syntaxes/all-java-syntaxes-bytecode.txt"), new String(out.toByteArray(), UTF_8));
		} finally {
			System.setOut(systemOut);
		}
	}
	
}
