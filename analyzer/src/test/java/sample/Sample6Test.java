package sample;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class Sample6Test {

    @Test
    public void testLastIndex() {
        assertEquals(2, Sample6.lastIndex(new int[]{1, 2, 3}));
    }
}
