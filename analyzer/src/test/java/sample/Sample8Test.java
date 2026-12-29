package sample;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

public class Sample8Test {

    @Test
    public void testJoin() {
        assertEquals("ab3", Sample8.join(List.of("a", "b", 3)));
    }
}
