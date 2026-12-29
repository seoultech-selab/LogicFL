package kr.ac.seoultech.selab.logicfl.analyzer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import org.junit.jupiter.api.Test;

import logicfl.analyzer.DynamicAnalyzer;
import logicfl.analyzer.StaticAnalyzer;
import logicfl.coverage.CoverageAnalyzer;
import logicfl.utils.Configuration;

public class DynamicAnalyzerTest {
    @Test
    void testExample() throws IOException {
        List<String> facts = runExample("src/test/resources/config.properties");
        assertTrue(facts.stream().anyMatch(s -> s.startsWith("null_val(")), facts.toString());
    }

    @Test
    void testSample() throws IOException {
        List<String> facts = runExample("src/test/resources/config.sample.properties");
        assertTrue(facts.stream().anyMatch(s -> s.startsWith("null_val(")), facts.toString());
        assertTrue(facts.stream().anyMatch(s -> s.startsWith("bool_val(")), facts.toString());
    }

    @Test
    void testSample2() throws IOException {
        List<String> facts = runExample("src/test/resources/config.sample2.properties");
        assertTrue(facts.stream().anyMatch(s -> s.startsWith("null_val(")), facts.toString());
    }

    @Test
    void testSample3() throws IOException {
        List<String> facts = runExample("src/test/resources/config.sample3.properties");
        assertTrue(facts.stream().anyMatch(s -> s.startsWith("null_val(")), facts.toString());
    }

    @Test
    void testSample4() throws IOException {
        List<String> facts = runExample("src/test/resources/config.sample4.properties");
        assertTrue(facts.stream().anyMatch(s -> s.startsWith("null_val(")), facts.toString());
        assertTrue(facts.stream().anyMatch(s -> s.startsWith("bool_val(")), facts.toString());
    }

    @Test
    void testSample5() throws IOException {
        List<String> facts = runExample("src/test/resources/config.sample5.properties");
        assertTrue(facts.stream().anyMatch(s -> s.startsWith("null_val(")), facts.toString());
    }

    /** Values are read once, when the exception is thrown (monitor.point=exception). */
    @Test
    void testValuesAtException() throws IOException {
        List<String> facts = runExample("src/test/resources/config.sample4.exception.properties");
        //field1 is null in the second generate(), where the NPE is thrown at if(field1.length() > 0).
        assertTrue(facts.stream().anyMatch(s -> s.matches("null_val\\(f_field_?1_\\d+, line\\(sample_?4_1, 28\\)\\)\\.")), facts.toString());
        //generate() is on the stack, but method1() to method5() already returned.
        assertTrue(facts.stream().noneMatch(s -> s.matches(".*line\\(sample_?4_1, (4[0-9]|[5-9][0-9])\\)\\)\\.")), facts.toString());
    }

    /** The same facts are recorded for the other fault kinds: a stale index 2 is used for a list with 2 elements. */
    @Test
    void testIndexValues() throws IOException {
        List<String> facts = runExample("src/test/resources/oob/config.oob11.dynamic.properties");
        assertTrue(facts.stream().anyMatch(s -> s.matches("int_val\\(v_index_\\d+, 2, line\\(backtrack_examples_1, 43\\)\\)\\.")), facts.toString());
        assertTrue(facts.stream().anyMatch(s -> s.matches("length_val\\(f_names_\\d+, 2, line\\(backtrack_examples_1, 43\\)\\)\\.")), facts.toString());
        assertTrue(facts.stream().anyMatch(s -> s.startsWith("type_val(") && s.contains("'java.util.ArrayList'")), facts.toString());
    }

    /** An assertion failure has no exception in the code base: values are read at covered lines (monitor.point=line). */
    @Test
    void testAssertionFailure() throws IOException {
        List<String> facts = runExample("src/test/resources/config.sample6.properties");
        assertTrue(facts.stream().anyMatch(s -> s.matches("int_val\\(v_last_\\d+, 3, line\\(sample_?6_1, 9\\)\\)\\.")), facts.toString());
        assertTrue(facts.stream().anyMatch(s -> s.startsWith("type_val(p_items_") && s.contains("'int[]'")), facts.toString());
        assertTrue(facts.stream().anyMatch(s -> s.startsWith("length_val(p_items_") && s.contains(", 3, ")), facts.toString());
    }

    /** Sample7 cannot be compiled with probes: it is executed without them, and the others are still observed. */
    @Test
    void testClassWithoutProbes() throws IOException {
        List<String> facts = runExample("src/test/resources/config.sample7.properties");
        assertTrue(facts.stream().anyMatch(s -> s.matches("null_val\\(v_text_\\d+, line\\(sample7_test_1, 12\\)\\)\\.")), facts.toString());
    }

    /** The returned Integer is not a String: the exception is thrown before the value is stored in the probe. */
    @Test
    void testUncastValue() throws IOException {
        List<String> facts = runExample("src/test/resources/config.sample8.properties");
        List<String> types = facts.stream().filter(s -> s.startsWith("type_val(sample8_1_expr") && s.contains("line(sample8_1, 18)")).toList();
        assertEquals(1, types.size(), facts.toString());
        assertTrue(types.get(0).contains("'java.lang.Integer'"), types.toString());
        String expr = types.get(0).substring("type_val(".length(), types.get(0).indexOf(','));
        assertTrue(facts.contains("int_val(" + expr + ", 3, line(sample8_1, 18))."), facts.toString());
    }

    /** The exception is thrown by the unboxing of (Boolean) null, after its value is stored in the probe. */
    @Test
    void testNullCast() throws IOException {
        List<String> facts = runExample("src/test/resources/config.sample9.properties");
        assertEquals(1, facts.stream().filter(s -> s.startsWith("null_val(sample9_1_expr") && s.contains("line(sample9_1, 12)")).count(), facts.toString());
    }

    private List<String> runExample(String configFilePath) throws IOException {
        Configuration config = new Configuration(configFilePath);
        Files.createDirectories(config.getOutputFilePath(""));
        Files.createDirectories(config.coverageInfoPath.getParent());
        CoverageAnalyzer.main(new String[]{configFilePath});
        new StaticAnalyzer(configFilePath).run();
        DynamicAnalyzer analyzer = new DynamicAnalyzer(configFilePath);
        analyzer.run();
        List<String> lines = getFactStrings(analyzer.getConfig());
        return lines.stream().filter(s -> s.matches("(null|bool|int|length|type)_val\\(.*")).toList();
    }

    private List<String> getFactStrings(Configuration config) throws IOException {
        File factsFile = config.dynamicFactsPath.toFile();
        List<String> lines = Files.readAllLines(factsFile.toPath());
        return lines;
    }
}
