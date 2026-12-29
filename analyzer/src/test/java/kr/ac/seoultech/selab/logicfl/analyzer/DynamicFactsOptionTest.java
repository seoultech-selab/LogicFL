package kr.ac.seoultech.selab.logicfl.analyzer;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import logicfl.analyzer.FaultLocalizer;

/** The fault localizer uses the values of the dynamic analyzer only with use.dynamic.facts=true. */
public class DynamicFactsOptionTest {

    private static final String LINE = "line(sample_1, ";

    @TempDir
    Path dir;

    /** if(a.b(c).d() ...): the values tell that c (not a.b(c)) was null at the failing line. */
    private List<String> localize(boolean dynamicFacts) throws IOException {
        Files.writeString(dir.resolve("logic-fl.pl"), String.join("\n",
            ":- style_check(-discontiguous).",
            "test_failure(failure_1, 'sample.SampleTest', 'test').",
            "trace(trace_1, failure_1, m_run_1, " + LINE + "10), failure_1, target).",
            "method_invoc(sample_1_expr1, m_first_1, " + LINE + "10)).",
            "method_invoc(sample_1_expr2, m_second_1, " + LINE + "10)).",
            "ref(v_x_1, sample_1_expr1, " + LINE + "10)).",
            "ref(v_y_1, sample_1_expr2, " + LINE + "10)).",
            "assign(v_x_1, sample_1_literal1, " + LINE + "5)).",
            "assign(v_y_1, sample_1_literal2, " + LINE + "6)).", ""));
        Files.writeString(dir.resolve("code-facts.pl"), String.join("\n",
            ":- style_check(-discontiguous).",
            "class(sample_1, 'sample.Sample').",
            "class(sample_test_1, 'sample.SampleTest').",
            "method(m_run_1, range(sample_1, 0, 100, 1, 20)).",
            "name_ref(v_x_1, var, 'x', 'x').", "name_ref(v_y_1, var, 'y', 'y').",
            "name_ref(m_first_1, method, 'first', 'first').", "name_ref(m_second_1, method, 'second', 'second').",
            "literal(sample_1_literal1, null_literal, p, initializer, range(sample_1, 0, 4, 5, 5), null).",
            "literal(sample_1_literal2, null_literal, p, initializer, range(sample_1, 0, 4, 6, 6), null).",
            "stmt(s1, expression_statement, b, (statements, 0), range(sample_1, 0, 4, 5, 5)).",
            "block(b1, block, d1, body, range(sample_1, 0, 100, 1, 20)).",
            "expr(sample_1_expr1, method_invocation, s2, expression, range(sample_1, 0, 9, 10, 10), \"x.first()\").",
            "expr(sample_1_expr2, method_invocation, s2, expression, range(sample_1, 0, 9, 10, 10), \"y.second()\").",
            "code(c1, method_declaration, p, body, range(sample_1, 0, 100, 1, 20)).", ""));
        Files.writeString(dir.resolve("dynamic-facts.pl"), "null_val(v_y_1, " + LINE + "10)).\n");
        Path config = dir.resolve("config.properties");
        Files.writeString(config, "base.dir=" + dir + "\nrules.pl=src/main/resources/npe-rules.pl\nuse.dynamic.facts=" + dynamicFacts + "\n");
        Files.deleteIfExists(dir.resolve("fault_locs.txt"));
        new FaultLocalizer(config.toString()).run();
        return Files.readAllLines(dir.resolve("fault_locs.txt"));
    }

    @Test
    void testStartFromObservedValue() throws IOException {
        List<String> locs = localize(true);
        assertTrue(locs.contains("sample.Sample 6"), locs.toString());
        assertFalse(locs.contains("sample.Sample 5"), locs.toString());
    }

    @Test
    void testStartFromFailingLine() throws IOException {
        List<String> locs = localize(false);
        assertTrue(locs.containsAll(List.of("sample.Sample 5", "sample.Sample 6", "sample.Sample 10")), locs.toString());
    }
}
