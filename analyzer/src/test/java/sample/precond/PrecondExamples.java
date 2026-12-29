package sample.precond;

import java.util.ArrayList;
import java.util.List;

/**
 * Examples of faults whose failure is an explicitly thrown standard exception
 * (IllegalArgumentException, IllegalStateException, NumberFormatException),
 * for fault.kind=precond. Each faulty line is marked with "fault".
 */
public class PrecondExamples {

    //1. The check is too strict: 100 percent is valid.
    public static int ratio(int percent, int total) {
        if (percent < 0 || percent >= 100) //fault: percent > 100
            throw new IllegalArgumentException("Percent out of range: " + percent);
        return total * percent / 100;
    }

    //2. A caller computes a wrong argument, rejected by the callee.
    public static class Range {
        final int lo;
        final int hi;
        public Range(int lo, int hi) {
            if (lo > hi)
                throw new IllegalArgumentException("Requires lo <= hi.");
            this.lo = lo;
            this.hi = hi;
        }
    }

    public static Range span(int[] values) {
        int lo = values[0];
        int hi = lo - values.length + 1; //fault: lo + values.length - 1
        return new Range(lo, hi);
    }

    //3. An early-exit validation misses a case, and a library rejects the value (Integer.parseInt).
    public static int code(String text) {
        if (text.length() > 3)
            return -1; //fault: missing if (text.isEmpty()) return 0;
        return Integer.parseInt(text);
    }

    //4. A dispatch misses a case, and the last branch throws.
    public static String unitName(char unit) {
        if (unit == 's') {
            return "second";
        } else if (unit == 'm') {
            return "minute";
        } else if (unit == 'h') { //fault: missing else if (unit == 'd')
            return "hour";
        } else {
            throw new IllegalArgumentException("Unknown unit: " + unit);
        }
    }

    //5. A guarded update leaves the state uninitialized, and a later call rejects the state.
    public static class Session {
        private List<String> buffer;
        public void start(int capacity) {
            if (capacity > 0) //fault: capacity >= 0
                buffer = new ArrayList<>();
        }
        public void add(String item) {
            if (buffer == null)
                throw new IllegalStateException("Session is not started.");
            buffer.add(item);
        }
        public int size() {
            return buffer.size();
        }
    }

    //6. A value checked by an exception helper is computed wrongly by the caller.
    public static String requireText(String text) {
        if (text == null || text.isEmpty())
            throw new IllegalArgumentException("Text must not be empty");
        return text;
    }

    public static String value(String entry) {
        int eq = entry.indexOf('=');
        String text = entry.substring(eq + 1, entry.length() - 1); //fault: entry.length()
        return requireText(text);
    }

    //7. A value rejected by a library (Integer.parseInt) is computed in the method.
    public static int port(String address) {
        int colon = address.indexOf(':');
        String digits = address.substring(colon); //fault: colon + 1
        return Integer.parseInt(digits);
    }

    //8. The message reports the rejected value, which is given by a constant in a caller.
    public static class Window {
        final int width;
        public Window(int width) {
            if (width <= 0)
                throw new IllegalArgumentException("Bad width: " + width);
            this.width = width;
        }
    }

    public static Window window(int columns) {
        int width = 0; //fault: 80
        if (columns > 0)
            width = columns * 8;
        return new Window(width);
    }

    //9. A rejected argument is returned by an override, called on this in a superclass (not on stack traces).
    public static class Solver {
        public static double bracket(double initial, double lo, double hi) {
            if (initial < lo || initial > hi)
                throw new IllegalArgumentException("Bad initial: " + initial);
            return initial;
        }
    }

    public abstract static class Distribution {
        protected abstract double initial();

        public double solve() {
            return Solver.bracket(initial(), 0.0, 10.0);
        }
    }

    public static class Uniform extends Distribution {
        final double width;

        public Uniform(double width) {
            this.width = width;
        }

        @Override
        protected double initial() {
            double ret = width - 2.0; //fault: width / 2.0
            return ret;
        }

        @Override
        public double solve() {
            return super.solve();
        }
    }

    //10. A rejected state was set when the object was built by another object (not on stack traces).
    public static class Splitter {
        private final String separator;

        public Splitter(String separator) {
            this.separator = separator;
        }

        public String[] split(String line) {
            if (separator.isEmpty())
                throw new IllegalStateException("No separator");
            return line.split(separator);
        }
    }

    public static class SplitterBuilder {
        private String separator = ",";

        public SplitterBuilder separator(String separator) {
            this.separator = separator;
            return this;
        }

        public Splitter build() {
            return new Splitter(separator.trim()); //fault: separator
        }
    }

    //11. A caller makes a wrong argument in the call (it does not pass a variable on).
    public static int[] range(int[] values, int from, int to) {
        if (to < from)
            throw new IllegalArgumentException("Bad range: " + from + " > " + to);
        return java.util.Arrays.copyOfRange(values, from, to);
    }

    public static int[] firstHalf(int[] values) {
        if (values == null)
            return new int[0];
        return range(values, 1, values.length / 2); //fault: 0
    }
}
