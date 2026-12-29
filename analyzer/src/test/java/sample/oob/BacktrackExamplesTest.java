package sample.oob;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class BacktrackExamplesTest {

    @Test
    public void testRegistryFind() {
        BacktrackExamples.Registry registry = new BacktrackExamples.Registry();
        registry.add("a");
        registry.add("b");
        registry.add("c");
        registry.remove("b");
        assertEquals("c", registry.find("c"));
    }

    @Test
    public void testSlotName() {
        assertEquals("tail", BacktrackExamples.slotName("body:12"));
    }

    @Test
    public void testCell() {
        assertEquals(0, BacktrackExamples.cell(new int[9], 2, 1));
    }
}
