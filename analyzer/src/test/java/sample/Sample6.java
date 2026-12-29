package sample;

/** A wrong value which only fails an assertion (no exception in the code base). */
public class Sample6 {

    public static int lastIndex(Object items) {
        int[] array = (int[])items;
        int last = array.length; // FAULT: should be array.length - 1
        return last;
    }
}
