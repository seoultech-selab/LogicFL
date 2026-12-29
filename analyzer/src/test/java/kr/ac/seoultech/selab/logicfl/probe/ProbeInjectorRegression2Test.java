package kr.ac.seoultech.selab.logicfl.probe;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import org.junit.jupiter.api.Test;

import logicfl.analyzer.StaticAnalyzer;
import logicfl.utils.Configuration;

/**
 * Probe types (found on the bugs Woodstox-5 and stellar-java-stellar-sdk-15cc6d2):
 * - a jar with classes in JDK packages (javax.xml.*) on the class path left those types unresolved for JDT;
 * - a probe type with the simple name of a type used in the class (java.security.KeyPair in class KeyPair) was
 *   imported, which clashes;
 * - implicit dereferences (unboxing, switch on an enum) had no ref/3, and the probe of an unboxed initializer was
 *   primitive (Math-33, traccar-8ae0436, jsoup-8e89706).
 */
public class ProbeInjectorRegression2Test {

    /** A jar with a class in package javax.xml.stream, compiled for Java 8 (no modules). */
    private static void makeSplitPackageJar(Path jar) throws IOException {
        Path dir = jar.getParent().resolve("split-src");
        Path src = dir.resolve("javax/xml/stream/SplitPackageClass.java");
        Files.createDirectories(src.getParent());
        Files.writeString(src, "package javax.xml.stream; public class SplitPackageClass {}\n");
        Path classes = dir.resolve("classes");
        Files.createDirectories(classes);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        int rc = compiler.run(null, null, null, "--release", "8", "-d", classes.toString(), src.toString());
        assertTrue(rc == 0, "cannot compile the split package class");
        try(var out = new java.util.zip.ZipOutputStream(Files.newOutputStream(jar))) {
            Path cls = classes.resolve("javax/xml/stream/SplitPackageClass.class");
            out.putNextEntry(new java.util.zip.ZipEntry("javax/xml/stream/SplitPackageClass.class"));
            out.write(Files.readAllBytes(cls));
            out.closeEntry();
        }
    }

    @Test
    void testProbeFix2Sample() throws IOException {
        String configFilePath = "src/test/resources/config.probefix2.properties";
        Path jar = Paths.get("build/probefix2-lib/split-javax-xml.jar");
        Files.createDirectories(jar.getParent());
        makeSplitPackageJar(jar);
        Configuration config = new Configuration(configFilePath);
        Path outDir = config.getOutputFilePath("");
        if(outDir.toFile().exists()) {
            try(Stream<Path> paths = Files.walk(outDir)) {
                paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        new StaticAnalyzer(configFilePath).run();

        assertTrue(config.flFactsPath.toFile().exists(), "probed classes did not compile (no facts)");
        for(String cls : List.of("KeyPair", "XmlConfig", "ImplicitDeref"))
            assertTrue(config.getOutputFilePath("classes").resolve("sample/probefix2/" + cls + ".class").toFile().exists());
        Path srcDir = config.getOutputFilePath("src").resolve("sample/probefix2");
        String keyPair = Files.readString(srcDir.resolve("KeyPair.java"));
        assertFalse(keyPair.contains("import java.security.KeyPair;"), "clashing import added");
        String xml = Files.readString(srcDir.resolve("XmlConfig.java"));
        assertFalse(xml.contains("sample.probefix2.XMLReporter") || xml.contains("sample.probefix2.XMLResolver"),
            "unresolved javax.xml type written as a type of the class's package");
        String deref = Files.readString(srcDir.resolve("ImplicitDeref.java"));
        assertTrue(deref.matches("(?s).*Integer implicit_deref_\\w*_line_16 = find\\(.*"), "probe of find(key) is not boxed");
        String facts = Files.readString(config.flFactsPath);
        assertTrue(facts.matches("(?s).*\\nref\\(implicit_deref_1_expr\\d+, implicit_deref_1_stmt\\d+, line\\(implicit_deref_1, 16\\)\\)\\..*"),
            "no ref/3 for the unboxed find(key)");
        assertTrue(facts.matches("(?s).*\\nref\\(p_mode_\\d+, implicit_deref_1_stmt\\d+, line\\(implicit_deref_1, 21\\)\\)\\..*"),
            "no ref/3 for the switch on mode");
        assertTrue(facts.matches("(?s).*\\nref\\(p_names_\\d+, implicit_deref_1_stmt\\d+, line\\(implicit_deref_1, 31\\)\\)\\..*"),
            "no ref/3 for the enhanced for over names");
        assertFalse(facts.matches("(?s).*\\nref\\(m_find_\\d+, .*"), "ref/3 for the method name of find(key)");
    }
}
