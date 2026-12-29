package kr.ac.seoultech.selab.logicfl.coverage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;

import org.junit.jupiter.api.Test;

import logicfl.coverage.FailureTraceImporter;
import logicfl.coverage.FailureTraceImporter.Failure;
import logicfl.coverage.NPETrace;
import logicfl.utils.Configuration;

public class FailureTraceImporterTest {

    private static final List<String> SIMPLE = List.of(
        "--- pkg.FooTest::testBar",
        "java.lang.StringIndexOutOfBoundsException: String index out of range: 2",
        "\tat java.lang.String.charAt(String.java:658)",
        "\tat pkg.Foo.bar(Foo.java:95)",
        "\tat pkg.FooTest.testBar(FooTest.java:10)",
        "\tat sun.reflect.NativeMethodAccessorImpl.invoke0(Native Method)");

    private static final List<String> NESTED = List.of(
        "--- pkg.FooTest::testWrapped",
        "pkg.WrapperException: failed",
        "\tat pkg.Foo.outer(Foo.java:20)",
        "\tat pkg.FooTest.testWrapped(FooTest.java:30)",
        "\tat sun.reflect.NativeMethodAccessorImpl.invoke0(Native Method)",
        "Caused by: java.text.ParseException: bad",
        "\tat pkg.Foo.middle(Foo.java:40)",
        "\t... 3 more",
        "Caused by: java.lang.IndexOutOfBoundsException: Index: 2, Size: 1",
        "\tat pkg.Foo.inner(Foo.java:50)",
        "\t... 4 more");

    @Test
    void testSimpleTrace() {
        List<Failure> failures = FailureTraceImporter.parse(SIMPLE);
        assertEquals(1, failures.size());
        NPETrace trace = FailureTraceImporter.toTrace(failures.get(0), "pkg", Configuration.FAULT_OOB);
        assertNotNull(trace);
        assertEquals("pkg.FooTest", trace.testClass);
        assertEquals("testBar", trace.testMethod);
        assertEquals("java.lang.StringIndexOutOfBoundsException", trace.exception);
        assertEquals("String index out of range: 2", trace.message);
        assertEquals(4, trace.traces.size());
        assertFalse(trace.traces.get(0).isTarget);
        assertTrue(trace.traces.get(1).isTarget);
        assertEquals(95, trace.traces.get(1).lineNum);
        assertEquals(-1, trace.traces.get(3).lineNum);
    }

    @Test
    void testNestedCause() {
        List<Failure> failures = FailureTraceImporter.parse(NESTED);
        NPETrace trace = FailureTraceImporter.toTrace(failures.get(0), "pkg", Configuration.FAULT_OOB);
        assertNotNull(trace);
        assertEquals("java.lang.IndexOutOfBoundsException", trace.exception);
        //inner + middle + (outer, test, invoke0) restored from "... n more".
        assertEquals(5, trace.traces.size());
        assertEquals("inner", trace.traces.get(0).methodName);
        assertEquals("middle", trace.traces.get(1).methodName);
        assertEquals("outer", trace.traces.get(2).methodName);
        assertEquals("testWrapped", trace.traces.get(3).methodName);
    }

    @Test
    void testFaultKind() {
        List<Failure> failures = FailureTraceImporter.parse(SIMPLE);
        assertNull(FailureTraceImporter.toTrace(failures.get(0), "pkg", Configuration.FAULT_NPE));
    }

    private static final List<String> MODULE = List.of(
        "--- pkg.FooTest::testGet",
        "java.lang.IndexOutOfBoundsException: Index 0 out of bounds for length 0",
        "\tat java.base/jdk.internal.util.Preconditions.outOfBounds(Preconditions.java:100)",
        "\tat java.base/java.util.ArrayList.get(ArrayList.java:427)",
        "\tat app//pkg.Foo.first(Foo.java:8)",
        "\tat pkg.FooTest.testGet(FooTest.java:13)");

    @Test
    void testModulePrefix() {
        //Frames of Java 9+ have class loader and module names (e.g., java.base/).
        List<Failure> failures = FailureTraceImporter.parse(MODULE);
        NPETrace trace = FailureTraceImporter.toTrace(failures.get(0), "pkg", Configuration.FAULT_OOB);
        assertNotNull(trace);
        assertEquals(4, trace.traces.size());
        assertEquals("get", trace.traces.get(1).methodName);
        assertFalse(trace.traces.get(1).isTarget);
        assertTrue(trace.traces.get(2).isTarget);
        assertEquals(8, trace.traces.get(2).lineNum);
    }
}
