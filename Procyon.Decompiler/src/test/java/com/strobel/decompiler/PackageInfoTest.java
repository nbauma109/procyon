package com.strobel.decompiler;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;

import org.apache.commons.io.FileUtils;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PackageInfoTest {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void decompilesPackageInfoOfAJarIntoSourceWhichCompiles() throws Exception {
        final File sources = folder.newFolder("sources");
        final File marker = write(sources, "m/Marker.java",
                                  "package m; @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME) " +
                                  "public @interface Marker { String value(); }");
        final File annotated = write(sources, "a/package-info.java", "@Deprecated\n@m.Marker(\"x\")\npackage a;\n");
        final File plain = write(sources, "b/package-info.java", "package b;\n");
        final File classes = compile("classes", null, marker, annotated, plain);
        final File jar = folder.newFile("in.jar");

        try (final JarOutputStream out = new JarOutputStream(new FileOutputStream(jar))) {
            for (final String name : new String[] { "a/package-info.class", "b/package-info.class", "m/Marker.class" }) {
                out.putNextEntry(new JarEntry(name));
                out.write(FileUtils.readFileToByteArray(new File(classes, name)));
            }
        }

        final File output = folder.newFolder("output");

        DecompilerDriver.main("-leg", jar.getPath(), "--suppress-banner", "-o", output.getPath());

        final File a = new File(output, "a/package-info.java");
        final File b = new File(output, "b/package-info.java");
        final String code = FileUtils.readFileToString(a, UTF_8);

        assertTrue(code, code.contains("@Deprecated") && code.contains("Marker(\"x\")") && !code.contains("interface"));

        final File recompiled = compile("recompiled", classes, a, b);

        assertTrue(new File(recompiled, "a/package-info.class").isFile());
        assertTrue(new File(recompiled, "b/package-info.class").isFile());
    }

    @Test
    public void decompilesPackageInfoAskedForByItsClassFile() throws Exception {
        final File sources = folder.newFolder("sources");
        final File classes = compile("classes", null, write(sources, "a/package-info.java", "@Deprecated\npackage a;\n"));
        final File output = folder.newFolder("output");

        DecompilerDriver.main("-leg", new File(classes, "a/package-info.class").getPath(), "--suppress-banner", "-o", output.getPath());

        final String code = FileUtils.readFileToString(new File(output, "a/package-info.java"), UTF_8);

        assertTrue(code, code.contains("@Deprecated") && code.contains("package a;") && !code.contains("interface"));
    }

    /** javac writes no class for a package-info of the default package, but other tools can. */
    @Test
    public void writesNoDeclarationForTheDefaultPackage() throws Exception {
        final File sources = folder.newFolder("sources");
        final File classes = compile("classes", null, write(sources, "a/package-info.java", "@Deprecated\npackage a;\n"));
        final File unnamed = folder.newFile("package-info.class");

        // The same class, renamed: constant pool strings are preceded by their length.
        final String code = new String(FileUtils.readFileToByteArray(new File(classes, "a/package-info.class")), ISO_8859_1)
            .replace("\u0000\u000ea/package-info", "\u0000\u000cpackage-info");

        FileUtils.writeByteArrayToFile(unnamed, code.getBytes(ISO_8859_1));

        final File output = folder.newFolder("output");

        DecompilerDriver.main("-leg", unnamed.getPath(), "--suppress-banner", "-o", output.getPath());

        final String written = FileUtils.readFileToString(new File(output, "package-info.java"), UTF_8);

        assertEquals("", written.trim());
    }

    private static File write(final File root, final String path, final String code) throws Exception {
        final File file = new File(root, path);

        FileUtils.writeStringToFile(file, code, UTF_8);

        return file;
    }

    private File compile(final String name, final File classPath, final File... sources) throws Exception {
        final File classes = folder.newFolder(name);
        final String[] arguments = new String[sources.length + 5];

        arguments[0] = "-Xpkginfo:always";
        arguments[1] = "-d";
        arguments[2] = classes.getPath();
        arguments[3] = "-cp";
        arguments[4] = classPath != null ? classPath.getPath() : classes.getPath();

        for (int i = 0; i < sources.length; i++) {
            arguments[i + 5] = sources[i].getPath();
        }

        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments));

        return classes;
    }
}
