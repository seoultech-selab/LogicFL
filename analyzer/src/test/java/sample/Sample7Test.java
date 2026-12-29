package sample;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class Sample7Test {

    @Test
    public void testCount() {
        String text = null;
        assertEquals(0, Sample7.count(text));
    }
}
