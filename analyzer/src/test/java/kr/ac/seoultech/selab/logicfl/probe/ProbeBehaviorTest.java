package kr.ac.seoultech.selab.logicfl.probe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;

import javax.tools.ToolProvider;

import org.junit.jupiter.api.Test;

import logicfl.analyzer.StaticAnalyzer;
import logicfl.utils.Configuration;

/**
 * Runs a class with and without probes, and checks that the results are the same (found on Jsoup-34 and Closure-125):
 * - the condition of a loop which is the body of an if or a loop without braces was moved out of the loop;
 * - an operand of && or || was evaluated unconditionally, if there is no probe for the previous operand;
 * - a variable was read before i++ or an assignment in the same statement, if they have no probe.
 */
public class ProbeBehaviorTest {

    private static final String CLASS_NAME = "sample.probefix3.Behavior";

    @Test
    void testSameBehavior() throws Exception {
        String configFilePath = "src/test/resources/config.probefix3.properties";
        Configuration config = new Configuration(configFilePath);
        Files.deleteIfExists(config.getOutputFilePath("classes/sample/probefix3/Behavior.class"));
        new StaticAnalyzer(configFilePath).run();

        Path probed = config.getOutputFilePath("classes");
        assertTrue(probed.resolve("sample/probefix3/Behavior.class").toFile().exists(), "the class was not compiled with probes");
        String source = Files.readString(config.getOutputFilePath("src").resolve("sample/probefix3/Behavior.java"));
        assertTrue(source.contains("PROBE_START_LINE_"), "no probe");
        //The first operand of or() is not covered, but the second one is: both are probed.
        assertTrue(source.matches("(?s).*boolean (\\w+) = \\w+ == null;\\s*boolean \\w+ = false;\\s*if \\(!\\1\\) \\{.*"),
            "no probe for the condition of a covered operand");
        //a[i++] = a[i++] * 10 + a[i];
        assertTrue(source.matches("(?s).*int (\\w+) = i\\+\\+;.*\\w+\\[\\1\\] = \\w+;.*"), "no probe for i++");

        Path original = Paths.get("build/probefix3-original");
        Files.createDirectories(original);
        int rc = ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", original.toString(),
            "src/test/resources/probefix3/src/sample/probefix3/Behavior.java");
        assertEquals(0, rc);
        String expected = run(original);
        assertEquals(expected, assertTimeoutPreemptively(Duration.ofSeconds(20), () -> run(probed)));
    }

    private static String run(Path classes) throws IOException, ReflectiveOperationException {
        try(URLClassLoader loader = new URLClassLoader(new URL[]{classes.toUri().toURL()}, null)) {
            return (String)loader.loadClass(CLASS_NAME).getMethod("run").invoke(null);
        }
    }
}
