package sample.oob;

import java.util.ArrayList;
import java.util.List;

/**
 * Small programs with typical index-related faults, used to check facts and rules for
 * IndexOutOfBoundsException/NegativeArraySizeException (fault.kind=oob).
 * Each method contains one fault, marked with "FAULT".
 */
public class IndexExamples {

    // 1. Off-by-one loop bound on an array (AIOOBE thrown in project code).
    public int sumAll(int[] values) {
        int sum = 0;
        for(int i = 0; i <= values.length; i++) { // FAULT: should be i < values.length
            sum += values[i];
        }
        return sum;
    }

    // 2. size() used as the last index (IOOBE thrown in JDK List.get()).
    public String lastItem(List<String> items) {
        return items.get(items.size()); // FAULT: should be items.size() - 1
    }

    // 3. Not-found sentinel (-1) from indexOf() used as an index (SIOOBE in JDK substring()).
    public String keyOf(String entry) {
        return entry.substring(0, entry.indexOf('=')); // FAULT: missing check for -1
    }

    // 4. A bad index passed through a parameter to another method.
    public String firstWord(String sentence) {
        int end = sentence.indexOf(' '); // FAULT: missing check for -1
        return prefix(sentence, end);
    }

    public String prefix(String text, int length) {
        return text.substring(0, length);
    }

    // 5. Accessing an empty list returned by another method.
    public String firstLongName(List<String> names) {
        List<String> longNames = selectLong(names);
        return longNames.get(0); // FAULT: missing check for an empty list
    }

    public List<String> selectLong(List<String> names) {
        List<String> selected = new ArrayList<>();
        for(String name : names) {
            if(name.length() > 10)
                selected.add(name);
        }
        return selected;
    }

    // 6. An index computed by subtraction becomes negative.
    public int previous(int[] values, int index) {
        return values[index - 1]; // FAULT: index can be 0
    }

    // 7. A negative array size computed by subtraction (NegativeArraySizeException).
    public int[] copyRange(int[] values, int from, int to) {
        int[] range = new int[to - from]; // FAULT: from can be larger than to
        for(int i = 0; i < range.length; i++)
            range[i] = values[from + i];
        return range;
    }

    // 8. length() used as the last index of a string (SIOOBE in JDK charAt()).
    public char lastChar(String text) {
        return text.charAt(text.length()); // FAULT: should be text.length() - 1
    }

    // 9. An early-exit validation checks the range of a count, but misses a case (a negative count).
    public String head(String text, int count) {
        if (count > text.length())
            return text; // FAULT: a check for count < 0 is missing after this validation
        return text.substring(0, count);
    }

    // 10. A search loop returns an index bounded by a wrong limit.
    public int countMark(char[] buf, int size, char mark) {
        int[] counts = new int[size];
        int index = indexOfMark(buf, size, mark);
        counts[index]++;
        return counts[index];
    }

    private int indexOfMark(char[] buf, int size, char mark) {
        int limit = buf.length; // FAULT: should be size
        for (int i = 0; i < limit; i++) {
            if (buf[i] == mark)
                return i;
        }
        return -1;
    }
}
