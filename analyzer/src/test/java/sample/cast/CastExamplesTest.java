package sample.cast;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.SortedMap;

import org.junit.jupiter.api.Test;

public class CastExamplesTest {

    @Test
    public void testCompareFirst() {
        assertThrows(IllegalArgumentException.class, () -> CastExamples.compareFirst(new Object(), "x"));
    }

    @Test
    public void testNewContainer() {
        SortedMap<?, ?> map = (SortedMap<?, ?>) CastExamples.newContainer(SortedMap.class);
        assertEquals(0, map.size());
    }

    @Test
    public void testDefaultValue() {
        double d = CastExamples.defaultValue(double.class);
        assertEquals(0.0, d);
    }

    @Test
    public void testAppend() {
        assertThrows(IllegalArgumentException.class, () -> {
            String[] s = CastExamples.append((String[]) null, (String) null);
            assertNotNull(s);
        });
    }

    @Test
    public void testFill() {
        Number[] out = CastExamples.fill(1, new Number[] { 2.5 });
        assertEquals(2, out.length);
    }

    @Test
    public void testLength() {
        assertEquals(2, CastExamples.length(new StringBuilder("ab")));
    }

    @Test
    public void testSetup() {
        CastExamples.setup().handler().run();
    }
}
