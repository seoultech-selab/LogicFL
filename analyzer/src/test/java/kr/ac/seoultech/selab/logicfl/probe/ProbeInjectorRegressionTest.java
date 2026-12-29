package kr.ac.seoultech.selab.logicfl.probe;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import logicfl.analyzer.StaticAnalyzer;
import logicfl.utils.Configuration;

/**
 * Probe injection on code shapes that used to crash the injector or give probed sources that do not compile
 * (found on Defects4J Closure-2/85/171/174, Collections-28 and JxPath-1); see probefix/ProbeFixSample.java.
 * StaticAnalyzer writes the facts only when the probed classes compile.
 */
public class ProbeInjectorRegressionTest {

    @Test
    void testProbeFixSample() throws IOException {
        String configFilePath = "src/test/resources/config.probefix.properties";
        Configuration config = new Configuration(configFilePath);
        Path outDir = config.getOutputFilePath("");
        if(outDir.toFile().exists()) {
            try(Stream<Path> paths = Files.walk(outDir)) {
                paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        new StaticAnalyzer(configFilePath).run();

        assertTrue(config.flFactsPath.toFile().exists(), "probed classes did not compile (no facts)");
        Path classFile = config.getOutputFilePath("classes").resolve("sample/probefix/ProbeFixSample.class");
        assertTrue(classFile.toFile().exists());
        Path probed = config.getOutputFilePath("src").resolve("sample/probefix/ProbeFixSample.java");
        String src = Files.readString(probed);
        //The do-while condition stays in the labeled loop: no probe of it before the label.
        int label = src.indexOf("outer:");
        assertTrue(label > 0);
        assertFalse(src.substring(0, label).contains("_line_47 ="), "loop condition probed outside the loop");
        //No cast around the generic call of the field initializer.
        assertFalse(src.contains(") (newMap())") || src.contains(")(newMap())"));
    }
}
