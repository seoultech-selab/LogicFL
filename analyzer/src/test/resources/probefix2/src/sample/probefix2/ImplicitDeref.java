package sample.probefix2;

/**
 * Dereferences without a receiver in the code (Math-33 / traccar: int x = getInteger(); jsoup: switch on an enum).
 * A null there throws an NPE, so the code facts need ref/3 for them, and the probe of an unboxed initializer must
 * keep the boxed value (a primitive probe throws the NPE itself and no probe variable holds the null).
 */
public class ImplicitDeref {
    enum Mode { A, B }

    static Integer find(int key) {
        return key > 0 ? Integer.valueOf(key) : null;
    }

    public static int unboxed(int key) {
        int row = find(key);
        return row + 1;
    }

    public static int switchOn(Mode mode) {
        switch (mode) {
            case A:
                return 1;
            default:
                return 2;
        }
    }

    public static int loop(String[] names) {
        int n = 0;
        for (String s : names) {
            n += s.length();
        }
        return n;
    }
}
