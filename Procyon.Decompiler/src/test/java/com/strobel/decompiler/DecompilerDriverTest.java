package com.strobel.decompiler;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;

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
        DecompilerDriver.main("src/test/resources/jar/platform-1.0.0.jar",
            "--filter", "com\\.example\\.platform\\.api\\..*", "-o", target.getAbsolutePath());

        assertTrue(new File(target, "com/example/platform/api/ApiMarker.java").isFile());
        assertTrue(new File(target, "com/example/platform/api/package-info.java").isFile());
        assertFalse(new File(target, "com/example/platform/internal/InternalMarker.java").exists());
        assertFalse(new File(target, "module-info.java").exists());
    }

    @Test
    public void filtersDeprecatedJarOptionWithoutPartialMatches() throws IOException {
        final File target = folder.newFolder();
        DecompilerDriver.main("-jar", "src/test/resources/jar/platform-1.0.0.jar",
            "-f", "ApiMarker", "-o", target.getAbsolutePath());

        assertEquals(0, target.list().length);
    }

    @Test
    public void filtersExplicitClassNames() throws IOException {
        final File target = folder.newFolder();
        DecompilerDriver.main("java.lang.Runnable", "java.lang.Cloneable",
            "-f", "java\\.lang\\.Runnable", "-o", target.getAbsolutePath());

        assertTrue(new File(target, "java/lang/Runnable.java").isFile());
        assertFalse(new File(target, "java/lang/Cloneable.java").exists());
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
		DecompilerDriver.main("src/test/resources/jar/platform-1.0.0.jar", "--suppress-banner", "-o", outputDir.getAbsolutePath());
		assertEqualsIgnoreEOL(getResourceAsString("/txt/platform-1.0.0/module-info.txt"), getFileAsString(outputDir, "module-info.java"));
	}

	@Test
	public void testDecompileModuleByteCode() throws Exception {
		PrintStream systemOut = System.out;
		try {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			System.setOut(new PrintStream(out, true, UTF_8.name()));
			DecompilerDriver.main("src/test/resources/jar/platform-1.0.0.jar", "--suppress-banner", "-r", "-cp", "-lv", "-ta", "-v");
			assertEqualsIgnoreEOL(getResourceAsString("/txt/platform-1.0.0/platform-1.0.0-bytecode.txt"), new String(out.toByteArray(), UTF_8));
		} finally {
			System.setOut(systemOut);
		}
	}
	
	@Test
	public void testDecompileAllJavaSyntaxes() throws Exception {
		File outputDir = new File("build/all-java-syntaxes");
		DecompilerDriver.main("src/test/resources/jar/all-java-syntaxes.jar", "--suppress-banner", "-o", outputDir.getAbsolutePath());
		assertEqualsIgnoreEOL(getResourceAsString("/txt/all-java-syntaxes/all-java-syntaxes.txt"), getFileAsString(outputDir, "demo/AllJavaSyntaxes.java"));
	}
	
	@Test
	public void testDecompileAllJavaSyntaxesByteCode() throws Exception {
		PrintStream systemOut = System.out;
		try {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			System.setOut(new PrintStream(out, true, UTF_8.name()));
			DecompilerDriver.main("src/test/resources/jar/all-java-syntaxes.jar", "--suppress-banner", "-r", "-cp", "-lv", "-ta", "-v");
			assertEqualsIgnoreEOL(getResourceAsString("/txt/all-java-syntaxes/all-java-syntaxes-bytecode.txt"), new String(out.toByteArray(), UTF_8));
		} finally {
			System.setOut(systemOut);
		}
	}
	
}
