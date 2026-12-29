package kr.ac.seoultech.selab.logicfl.analyzer;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import logicfl.analyzer.FaultLocalizer;
import logicfl.analyzer.StaticAnalyzer;
import logicfl.coverage.CoverageAnalyzer;
import logicfl.utils.Configuration;

/**
 * Runs LogicFL with fault.kind=cast on the examples in {@code sample.cast.CastExamples},
 * and checks that the faulty line is ranked within the given rank.
 * Requires test-sample.jar (gradle testJar) and SWI-Prolog with JPL, as {@link FaultLocalizerTest}.
 */
public class CastFaultLocalizerTest {

    @ParameterizedTest(name = "ct{0} - line {1} within top-{2}")
    @CsvSource({
        "1, 17, 1",     //an unguarded downcast of an argument: (Comparable) a
        "3, 34, 4",     //a default value of a wrong boxed type: put(double.class, 0), tied with other int literals
        "4, 51, 5",     //the component type of a created array is too general: type = Object.class (tied with the other two assignments)
        "5, 68, 1",     //the array receiving a store is created with a too specific component type
        "6, 77, 1",     //a type check tests a wider type than the cast: value instanceof CharSequence
        "7, 96, 2"      //an object of a wrong type is registered by another method: r.register("noop")
    })
    void testFaultLocation(int example, int expectedLine, int maxRank) throws IOException {
        localize(example, expectedLine, maxRank, "");
    }

    /** With the runtime type of the object, observed by DynamicAnalyzer. Creating an object with its own type is no evidence (ct4, ct7). */
    @ParameterizedTest(name = "ct{0} with the observed type - line {1} within top-{2}")
    @CsvSource(delimiter = ';', value = {
        //a dispatch creating an object misses a case (after the creation of the HashMap)
        "2; 23; 2; type_val(cast_examples_test_1_expr9, ''java.util.HashMap'', line(cast_examples_test_1, 20)).",
        "4; 51; 5; type_val(cast_examples_test_1_expr21, ''java.lang.Object[]'', line(cast_examples_test_1, 33)).",
        "7; 96; 2; type_val(f_handler_20, ''java.lang.String'', line(cast_examples_1, 90))."
    })
    void testFaultLocationWithObservedType(int example, int expectedLine, int maxRank, String value) throws IOException {
        localize(example, expectedLine, maxRank, value.replace("''", "'"));
    }

    private void localize(int example, int expectedLine, int maxRank, String values) throws IOException {
        String configFilePath = "src/test/resources/cast/config.ct" + example + ".properties";
        Configuration config = new Configuration(configFilePath);
        assertTrue(config.isCast());

        new CoverageAnalyzer(configFilePath, config).run();
        new StaticAnalyzer(configFilePath).run();
        Files.writeString(config.dynamicFactsPath, values + "\n");
        new FaultLocalizer(configFilePath).run();
        Files.delete(config.dynamicFactsPath);

        List<String> faultLocs = Files.readAllLines(config.faultyLinesPath).stream().distinct().toList();
        int rank = faultLocs.indexOf("sample.cast.CastExamples " + expectedLine) + 1;
        System.out.println("ct" + example + " rank " + rank + " " + faultLocs);
        assertTrue(rank > 0 && rank <= maxRank, "rank " + rank + " " + faultLocs);
    }
}
