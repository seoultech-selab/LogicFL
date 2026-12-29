package sample.precond;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class PrecondExamplesTest {

    @Test
    public void testRatio() {
        assertEquals(50, PrecondExamples.ratio(100, 50));
    }

    @Test
    public void testSpan() {
        PrecondExamples.Range r = PrecondExamples.span(new int[] { 3, 4, 5 });
        assertEquals(5, r.hi);
    }

    @Test
    public void testCode() {
        assertEquals(0, PrecondExamples.code(""));
    }

    @Test
    public void testUnitName() {
        assertEquals("day", PrecondExamples.unitName('d'));
    }

    @Test
    public void testSession() {
        PrecondExamples.Session session = new PrecondExamples.Session();
        session.start(0);
        session.add("a");
        assertEquals(1, session.size());
    }

    @Test
    public void testValue() {
        assertEquals("x", PrecondExamples.value("k=x"));
    }

    @Test
    public void testPort() {
        assertEquals(80, PrecondExamples.port("host:80"));
    }

    @Test
    public void testWindow() {
        assertEquals(80, PrecondExamples.window(0).width);
    }

    @Test
    public void testUniform() {
        assertEquals(0.5, new PrecondExamples.Uniform(1.0).solve());
    }

    @Test
    public void testSplitter() {
        PrecondExamples.Splitter splitter = new PrecondExamples.SplitterBuilder().separator("\t").build();
        assertEquals(2, splitter.split("a\tb").length);
    }

    @Test
    public void testFirstHalf() {
        assertEquals(0, PrecondExamples.firstHalf(new int[] {1}).length);
    }
}
