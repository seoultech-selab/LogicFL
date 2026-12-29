package sample.probefix2;

/** A chained call over two lines: an NPE in .length() is reported at line 12, the chain starts at line 11. */
public class Chain {
    static String find(String key) {
        return key.isEmpty() ? null : key;
    }

    static int nameOf(String key) {
        StringBuilder sb = new StringBuilder();
        int n = sb.append(key).toString().concat(find(key)
            .trim()).length();
        return n;
    }

    public static int run() {
        return nameOf("");
    }
}
