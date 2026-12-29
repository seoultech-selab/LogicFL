package kr.ac.seoultech.selab.logicfl.analyzer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import logicfl.analyzer.FaultLocalizer;
import logicfl.analyzer.StaticAnalyzer;
import logicfl.coverage.CoverageAnalyzer;
import logicfl.utils.Configuration;

/**
 * Runs LogicFL with fault.kind=oob on the examples in {@code sample.oob.IndexExamples},
 * and checks that the faulty line is the top-ranked fault location.
 * Requires test-sample.jar (gradle testJar) and SWI-Prolog with JPL, as {@link FaultLocalizerTest}.
 */
public class OOBFaultLocalizerTest {

    @ParameterizedTest(name = "oob{0} - top-1 line {1}")
    @CsvSource({
        "1, 16",    //off-by-one loop bound: i <= values.length
        "2, 24",    //size() used as an index: items.get(items.size())
        "3, 29",    //indexOf() returning -1 used as an index
        "5, 45",    //get(0) on an empty list
        "6, 59",    //negative index: values[index - 1]
        "7, 64",    //negative array size: new int[to - from]
        "8, 72",    //length() used as an index: text.charAt(text.length())
        "9, 78"     //a validation missing a case: if (count > len) return; <missing count < 0>
    })
    void testTopRankedFaultLocation(int example, int expectedLine) throws IOException {
        String configFilePath = "src/test/resources/oob/config.oob" + example + ".properties";
        Configuration config = new Configuration(configFilePath);
        assertTrue(config.isOOB());

        new CoverageAnalyzer(configFilePath, config).run();
        new StaticAnalyzer(configFilePath).run();
        new FaultLocalizer(configFilePath).run();

        List<String> faultLocs = Files.readAllLines(config.faultyLinesPath);
        assertTrue(faultLocs.size() > 0);
        assertEquals("sample.oob.IndexExamples " + expectedLine, faultLocs.get(0));
    }

    /**
     * Faults far from the failure point (backtracking from the failure point).
     * The faulty line is checked to be ranked within the given rank, not at the top:
     * several closer candidates (the access itself, the definition of the bad index) come first.
     */
    @ParameterizedTest(name = "oob{0} - {1} line {2} within top-{3}")
    @CsvSource({
        "4, IndexExamples, 34, 3",     //indexOf() returning -1 passed through a parameter
        "10, IndexExamples, 91, 7",    //a search loop bounded by a wrong limit: limit = buf.length
        "11, BacktrackExamples, 29, 7",    //a guarded update leaves a field stale: if (index < names.size() - 1) rebuild();
        "12, BacktrackExamples, 52, 3"     //an explicit throw decided by a value computed earlier: slot = len - sep
    })
    void testBacktrackFaultLocation(int example, String className, int expectedLine, int maxRank) throws IOException {
        String configFilePath = "src/test/resources/oob/config.oob" + example + ".properties";
        Configuration config = new Configuration(configFilePath);

        new CoverageAnalyzer(configFilePath, config).run();
        new StaticAnalyzer(configFilePath).run();
        new FaultLocalizer(configFilePath).run();

        List<String> faultLocs = Files.readAllLines(config.faultyLinesPath).stream().distinct().toList();
        int rank = faultLocs.indexOf("sample.oob." + className + " " + expectedLine) + 1;
        assertTrue(rank > 0 && rank <= maxRank, "rank " + rank);
    }

    /** A value overwritten before the access is not a cause, but a value used by a later update (pos += column) is. */
    @Test
    void testOverwrittenValue() throws IOException {
        String configFilePath = "src/test/resources/oob/config.oob13.properties";
        Configuration config = new Configuration(configFilePath);
        new CoverageAnalyzer(configFilePath, config).run();
        new StaticAnalyzer(configFilePath).run();
        new FaultLocalizer(configFilePath).run();
        List<String> faultLocs = Files.readAllLines(config.faultyLinesPath);
        assertTrue(faultLocs.contains("sample.oob.BacktrackExamples 62"), faultLocs.toString());
        assertFalse(faultLocs.contains("sample.oob.BacktrackExamples 61"), faultLocs.toString());
    }

    /** indexOf() returning the observed value (-1) is a candidate, but it is not preferred: -1 is a correct result. */
    @Test
    void testObservedIndex() throws IOException {
        String configFilePath = "src/test/resources/oob/config.oob4.properties";
        Configuration config = new Configuration(configFilePath);
        new CoverageAnalyzer(configFilePath, config).run();
        new StaticAnalyzer(configFilePath).run();
        Files.writeString(config.dynamicFactsPath, "int_val(p_length_7, -1, line(index_examples_1, 39)).\n");
        new FaultLocalizer(configFilePath).run();
        Files.delete(config.dynamicFactsPath);
        List<String> faultLocs = Files.readAllLines(config.faultyLinesPath).stream().distinct().toList();
        assertEquals(List.of("sample.oob.IndexExamples 35", "sample.oob.IndexExamples 39", "sample.oob.IndexExamples 34"), faultLocs);
    }
}
