package sample;

/** The final variable n is assigned in a condition, so that this class cannot be compiled with probes. */
public class Sample7 {

    public static int count(String text) {
        final int n;
        if(text.isEmpty() || (n = text.length()) < 2)
            return 0;
        return n;
    }
}
