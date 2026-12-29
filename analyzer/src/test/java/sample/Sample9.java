package sample;

/** A null literal with a cast is unboxed. */
public class Sample9 {

    static int length(boolean isLong) {
        return isLong ? 10 : 1;
    }

    public static int total() {
        int total = length((Boolean) true);
        return total + length((Boolean) null);
    }
}
