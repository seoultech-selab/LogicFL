package kr.ac.seoultech.selab.logicfl.probe;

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
 * A stack frame on the continuation line of a chained call (JXR-1: the JVM gives the line of
 * .getName(), the facts of the chain are at the line where it starts) gets the statement's start line.
 * See probefix2/src/sample/probefix2/Chain.java and npe.traces.json.
 */
public class TraceLineTest {

    @Test
    void testContinuationLine() throws IOException {
        String configFilePath = "src/test/resources/config.traceline.properties";
        Configuration config = new Configuration(configFilePath);
        Path outDir = config.getOutputFilePath("");
        if(outDir.toFile().exists()) {
            try(Stream<Path> paths = Files.walk(outDir)) {
                paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        Files.createDirectories(outDir);
        Files.copy(Path.of("src/test/resources/probefix2/npe.traces.json"), config.npeInfoPath);
        new StaticAnalyzer(configFilePath).run();
        String facts = Files.readString(config.flFactsPath);
        assertTrue(facts.contains("trace(trace_1, failure_1, m_name_of_"), facts);
        assertTrue(facts.matches("(?s).*trace\\(trace_1, failure_1, m_name_of_\\d+, line\\(chain_1, 11\\).*"),
            "frame line 12 (continuation) not mapped to 11");
        assertTrue(facts.matches("(?s).*trace\\(trace_2, trace_1, m_run_\\d+, line\\(chain_1, 16\\).*"),
            "frame line 16 (statement start) changed");
    }
}
