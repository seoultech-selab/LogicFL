package sample.oob;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

/**
 * Each test fails with an index-related exception caused by a fault in {@link IndexExamples}.
 */
public class IndexExamplesTest {

    private IndexExamples examples = new IndexExamples();

    @Test
    public void testSumAll() {
        assertEquals(6, examples.sumAll(new int[]{1, 2, 3}));
    }

    @Test
    public void testLastItem() {
        assertEquals("b", examples.lastItem(Arrays.asList("a", "b")));
    }

    @Test
    public void testKeyOf() {
        assertEquals("abc", examples.keyOf("abc"));
    }

    @Test
    public void testFirstWord() {
        assertEquals("hello", examples.firstWord("hello"));
    }

    @Test
    public void testFirstLongName() {
        assertEquals(null, examples.firstLongName(Arrays.asList("Kim", "Song")));
    }

    @Test
    public void testPrevious() {
        assertEquals(1, examples.previous(new int[]{1, 2, 3}, 0));
    }

    @Test
    public void testCopyRange() {
        assertEquals(0, examples.copyRange(new int[]{1, 2, 3}, 2, 1).length);
    }

    @Test
    public void testLastChar() {
        assertEquals('c', examples.lastChar("abc"));
    }

    @Test
    public void testHead() {
        assertEquals("", examples.head("abc", -1));
    }

    @Test
    public void testCountMark() {
        assertEquals(1, examples.countMark(new char[]{'a', 'b', 'c', '#'}, 3, '#'));
    }
}
