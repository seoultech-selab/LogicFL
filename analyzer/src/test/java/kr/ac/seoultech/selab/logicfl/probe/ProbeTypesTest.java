package kr.ac.seoultech.selab.logicfl.probe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import javax.tools.ToolProvider;

import org.junit.jupiter.api.Test;

import logicfl.analyzer.StaticAnalyzer;
import logicfl.utils.Configuration;

/**
 * Types and casts (see probefix4/):
 * - a class was left out, if the type of a probe was an inner class of a generic class;
 * - a class was left out, if one of its probes could not be compiled. Only the probes of the statement should be;
 * - the value of a cast was not observed, e.g., (Boolean)null.
 */
public class ProbeTypesTest {

    @Test
    void testTypes() throws Exception {
        String configFilePath = "src/test/resources/config.probefix4.properties";
        Configuration config = new Configuration(configFilePath);
        Files.deleteIfExists(config.getOutputFilePath("classes/sample/probefix4/Types.class"));
        new StaticAnalyzer(configFilePath).run();

        Path probed = config.getOutputFilePath("classes");
        assertTrue(probed.resolve("sample/probefix4/Types.class").toFile().exists(), "the class was not compiled with probes");
        String source = Files.readString(config.getOutputFilePath("src").resolve("sample/probefix4/Types.java"));
        assertTrue(source.matches("(?s).*Types<K>\\.Entry<String> \\w+_line_\\d+ = find\\(\\w+\\);.*"), "no probe for an inner class");
        assertTrue(source.matches("(?s).*Types<K>\\.Entry<String>\\.Position \\w+_line_\\d+ = .*"), "no probe for a nested inner class");
        assertTrue(source.matches("(?s).*Boolean \\w+_line_\\d+ = \\(Boolean\\) ?null;.*"), "no probe for a cast");
        //Only the statements without a possible type have no probes.
        assertTrue(source.contains("first = nested.map().entrySet().iterator().next().getKey();"), "probes of twoBounds() are not left out");
        assertTrue(source.matches("(?s).*Map<.*> \\w+_line_\\d+ = nested_?\\w*\\.map\\(\\);.*") || source.matches("(?s).*int \\w+_line_\\d+ = \\w+\\.size\\(\\);.*"),
            "the other probes of twoBounds() are left out");
        assertFalse(source.matches("(?s).*_line_\\d+ = \\(char\\) ?5;.*"), "a constant is probed");

        Path original = Paths.get("build/probefix4-original");
        Files.createDirectories(original);
        int rc = ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", original.toString(),
            "src/test/resources/probefix4/src/sample/probefix4/Types.java");
        assertEquals(0, rc);
        assertEquals(run(original), run(probed));
    }

    private static String run(Path classes) throws IOException, ReflectiveOperationException {
        try(URLClassLoader loader = new URLClassLoader(new URL[]{classes.toUri().toURL()}, null)) {
            return (String)loader.loadClass("sample.probefix4.Types").getMethod("run").invoke(null);
        }
    }
}
