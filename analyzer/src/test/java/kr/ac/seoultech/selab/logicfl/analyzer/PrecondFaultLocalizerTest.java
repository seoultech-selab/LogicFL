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
 * Runs LogicFL with fault.kind=precond on the examples in {@code sample.precond.PrecondExamples},
 * and checks that the faulty line is ranked within the given rank.
 * Candidates are ordered by the distance from the check, so a cause in a caller comes after those near the check,
 * unless the caller made the rejected argument in the call (11).
 * Requires test-sample.jar (gradle testJar) and SWI-Prolog with JPL, as {@link FaultLocalizerTest}.
 */
public class PrecondFaultLocalizerTest {

    @ParameterizedTest(name = "pc{0} - line {1} within top-{2}")
    @CsvSource({
        "1, 15, 1",     //the check is too strict: percent >= 100
        "2, 34, 5",     //a caller computes a wrong argument: hi = lo - values.length + 1 (lo is computed too)
        "3, 41, 2",     //an early-exit validation misses a case before Integer.parseInt(text)
        "4, 51, 1",     //a dispatch misses a case, and the last branch throws
        "5, 62, 4",     //a guarded update leaves the state uninitialized: if (capacity > 0)
        "6, 84, 2",     //a value checked by an exception helper is computed wrongly by the caller
        "7, 91, 2",     //a value rejected by Integer.parseInt() is computed in the method
        "8, 106, 5",    //the message reports the rejected value given by a constant: width = 0 (tied with width = columns * 8)
        "9, 138, 3",    //an override called on this in a superclass returns the rejected value: ret = width - 2.0
        "10, 172, 5",   //the object with the rejected state was built elsewhere: new Splitter(separator.trim()),
                        //after the check, the constructor write and the builder setter (also on the source path)
        "11, 186, 1"     //a caller makes a wrong argument in the call: range(values, 1, values.length / 2)
    })
    void testFaultLocation(int example, int expectedLine, int maxRank) throws IOException {
        String configFilePath = "src/test/resources/precond/config.pc" + example + ".properties";
        Configuration config = new Configuration(configFilePath);
        assertTrue(config.isPrecond());

        new CoverageAnalyzer(configFilePath, config).run();
        new StaticAnalyzer(configFilePath).run();
        new FaultLocalizer(configFilePath).run();

        List<String> faultLocs = Files.readAllLines(config.faultyLinesPath).stream().distinct().toList();
        int rank = faultLocs.indexOf("sample.precond.PrecondExamples " + expectedLine) + 1;
        System.out.println("pc" + example + " rank " + rank + " " + faultLocs);
        assertTrue(rank > 0 && rank <= maxRank, "rank " + rank + " " + faultLocs);
    }
}
