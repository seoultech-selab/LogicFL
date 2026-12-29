package kr.ac.seoultech.selab.logicfl.tree;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import logicfl.analyzer.StaticAnalyzer;
import logicfl.probe.LineMatcher;
import logicfl.utils.Configuration;
import logicfl.utils.JSONUtils;

public class LineMatcherTest {
    /** The line information written by the static analyzer. */
    private static LineMatcher loadLineMatcher(Configuration config, String classId) {
        Map<String, LineMatcher> matchers = new HashMap<>();
        JSONUtils.loadLineMatcher(matchers, config.lineInfoPath);
        return matchers.get(classId);
    }

    @Test
    void testRanges() {
        //Lines 1-3, a probe of line 4 in three lines, line 4, and line 7.
        LineMatcher matcher = new LineMatcher(new int[] { 1, 2, 3, 4, 4, 4, 4, 7, 8, 8 });
        int[] expected = { 1, 2, 3, 4, 4, 4, 4, 7, 8, 8 };
        for(int i = 0; i < expected.length; i++)
            assertEquals(expected[i], matcher.getOriginalLine(i + 1));
        assertEquals(5, new LineMatcher().getOriginalLine(5));
    }

    @Test
    void testGetOriginalLineSample() {
        String configFilePath = "src/test/resources/config.properties";
        Configuration config = new Configuration(configFilePath);
        config.coveredOnly = false;
        StaticAnalyzer analyzer = new StaticAnalyzer(config);
        analyzer.run();
        LineMatcher matcher = loadLineMatcher(config, "example_1");
        assertEquals(12, matcher.getOriginalLine(13));
        assertEquals(13, matcher.getOriginalLine(20));
        assertEquals(17, matcher.getOriginalLine(28));
        assertEquals(18, matcher.getOriginalLine(31));
    }

    @Test
    void testGetOriginalLineSample4() {
        String configFilePath = "src/test/resources/config.sample4.properties";
        Configuration config = new Configuration(configFilePath);
        config.coverageInfoPath = Paths.get("src/test/resources/sample4_probe_coverage.json");
        StaticAnalyzer analyzer = new StaticAnalyzer(config);
        analyzer.run();
        LineMatcher matcher = loadLineMatcher(config, "sample4_1");
        assertEquals(11, matcher.getOriginalLine(14));
        assertEquals(16, matcher.getOriginalLine(22));
        assertEquals(18, matcher.getOriginalLine(34));
        assertEquals(21, matcher.getOriginalLine(41));
        assertEquals(29, matcher.getOriginalLine(61));
        assertEquals(31, matcher.getOriginalLine(63));
        assertEquals(37, matcher.getOriginalLine(91));
        assertEquals(39, matcher.getOriginalLine(97));
        assertEquals(41, matcher.getOriginalLine(99));
        assertEquals(48, matcher.getOriginalLine(146));
        assertEquals(50, matcher.getOriginalLine(148));
        assertEquals(54, matcher.getOriginalLine(155));
        assertEquals(56, matcher.getOriginalLine(164));
        assertEquals(61, matcher.getOriginalLine(169));
        //The condition of the do statement, and the header of the for statement in lines 65 to 67.
        assertEquals(42, matcher.getOriginalLine(74));
        assertEquals(65, matcher.getOriginalLine(200));
        assertEquals(66, matcher.getOriginalLine(213));
        assertEquals(67, matcher.getOriginalLine(206));
        assertEquals(71, matcher.getOriginalLine(221));
        assertEquals(74, matcher.getOriginalLine(227));
        assertEquals(77, matcher.getOriginalLine(242));
        assertEquals(79, matcher.getOriginalLine(244));
    }
}
