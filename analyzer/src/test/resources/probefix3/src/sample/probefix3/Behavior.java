package sample.probefix3;

/** Loops without braces and operands on uncovered lines: probes must not change what is executed. */
public class Behavior {

    private String name;
    private int calls = 0;

    public Behavior(String name) {
        this.name = name;
    }

    private boolean call(boolean value) {
        calls++;
        return value;
    }

    private Behavior next() {
        calls++;
        return name == null ? null : this;
    }

    private static String show(Object... values) {
        return java.util.Arrays.deepToString(values);
    }

    //Loops as the body of an if statement or another loop, without braces.
    public static int whileInIf(char[] input, char c) {
        int offset = 0;
        if(c != input[offset])
            while(++offset < input.length && c != input[offset]);
        return offset;
    }

    public static int whileBodyInIf(int n) {
        int i = 0;
        if(n > 0)
            while(i < n)
                i += 2;
        return i;
    }

    public static int doInIf(int n) {
        int i = 0;
        if(n > 0)
            do i += 3; while(i < n);
        return i;
    }

    public static int forInFor(int n) {
        int sum = 0;
        for(int i = 0; i < n; i++)
            for(int j = i; j < n; j++)
                sum += i * j;
        return sum;
    }

    public static int forInWhile(int n) {
        int sum = 0;
        while(n-- > 0)
            for(int j = 0; j < n; j++)
                sum += j;
        return sum;
    }

    //The first operand is on a line which is not covered: see coverage.json.
    public String or(Behavior other) {
        return show(
            other == null || //NOT COVERED
            other.next().call(true));
    }

    public String and(Behavior other) {
        return show(
            other != null && //NOT COVERED
            other.next().call(true) &&
            other.call(false));
    }

    public String middle(Behavior other) {
        return show(call(true) &&
            other != null && //NOT COVERED
            other.next().call(true));
    }

    public String conditional(Behavior other) {
        return show(
            other == null //NOT COVERED
            ? "none"
            : other.next().name.length());
    }

    //Operands without a probe of their own.
    public String negated(Behavior other) {
        return show(!(other != null) || other.next().call(true), !call(false) && call(true), !call(true) && call(true));
    }

    public String typeTest(Object value) {
        return show(value instanceof String && ((String)value).length() > 1, value instanceof Behavior && next() != null);
    }

    public String assigned(Behavior other) {
        Behavior b = null;
        boolean found = (b = other) != null && b.next() != null && b.call(true);
        return show(found, b == null);
    }

    //i++ and ++i: probed in the order of evaluation, or left in the expression.
    private int count = 0;

    private int count() {
        return count;
    }

    public String increment() {
        int[] a = {5, 6, 7, 8, 9, 10};
        int i = 0;
        a[i++] = a[i++] * 10 + a[i];
        int first = a[i++] - i;
        int sum = i + i++ * i + ++i;
        i -= i--;
        int assigned = i = i++ + 1;
        i += i++ + i;
        a[a[5] - 10]++;
        int element = a[1]++ + a[1] + --a[1];
        this.count++;
        int field = this.count++ + count() + count++ + this.count;
        count += count++;
        Integer boxed = 1000;
        Integer old = boxed++;
        char c = 'a';
        String text = "" + c++ + c;
        byte b = 127;
        int overflow = b++ + b;
        return show(a, i, first, sum, assigned, element, count, field, boxed, old, text, overflow) + show(a[0], a[1], a[2], a[3]);
    }

    public String incrementInCondition(int n) {
        int i = 0, j = 0, k = 0;
        while(i++ < n && (j += 2) < 100)
            if(i % 2 == 0 && k++ < 3 || ++k > 5)
                j = i > 2 ? j++ : --j;
        do k--; while(k-- > 0);
        for(int m = n; m-- > 0; i++, j--)
            k += m > 1 ? i++ : j++;
        int x = j;
        String s = show(
            x, //NOT COVERED
            x++, x);
        return s + show(i, j, k, x, (i = 3) + i++, i);
    }

    public String assignment() {
        int i = 1, n;
        int[] a = {1, 2, 3};
        int sum = (i = 5) + i + (i += 2) * i;
        String s = show(n = i, n + 1, (a[1] = 7) + a[1], this.count = 3, count(), count);
        boolean b = (n = 9) > 8 && n > 8 || (n = 1) < n;
        for(int j = 0, k = i; (j += 2) < k && j < 100; k--)
            sum += j;
        int pos;
        if(((pos = s.indexOf('x')) != -1 && pos <= 5) || ((pos = s.indexOf(',')) != -1 && pos <= 5)) sum += pos;
        a[0] = 1; int m = 0; a[m++] = a[m];
        java.util.function.IntUnaryOperator f = x -> x++ + x;
        return s + show(sum, b, n, a, m, f.applyAsInt(2));
    }

    public static int manyIncrements(int[] a) {
        int i = 0;
        return a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + a[i++] + i;
    }

    /** Final loop variables are evaluated once, also with continue and in a nested loop. */
    public static String finalInFor(int[] a) {
        int calls = 0, sum = 0;
        for(final int n = a.length + calls++, m = n * 2; sum < m * 10; sum += n) {
            for(final int[] b = a.clone(); b[0]++ < 3;) {
                if(b[0] == 2)
                    continue;
                sum += b[0] + n;
            }
        }
        java.util.function.IntSupplier s = null;
        for(final int k = a.length + 1; s == null;)
            s = () -> k + 1;
        return show(calls, sum, s.getAsInt());
    }

    /** Calls without a used result, and a variable which gets its first value in a condition. */
    public static String unusedResults(String text) {
        java.util.List<Object> list = new java.util.ArrayList<>();
        java.util.function.Consumer<String> add = s -> list.add(s.length() + list.size());
        java.util.Arrays.asList("a", "bcd").forEach(s -> add.accept(s + text));
        for(list.add("start"); list.size() < 6; list.add(text.length() + list.size()))
            list.add(list.size() * 2);
        int pos = text.length();
        char c;
        while(pos > 0 && (c = text.charAt(pos - 1)) != 'b' && c != 'x')
            pos--;
        class Local { int size = list.size(); Local next() { size++; return this; } }
        list.add((new Local()).next().next().size);
        return show(list, pos);
    }

    public String incrementAfterCreation() {
        return show(new Behavior(name + count).name, count++, count, new Behavior(name + count++).name);
    }

    public static final boolean FIELD = System.getProperty("no.such.property") != null && System.getProperty("no.such.property").length() > 0;

    public static String run() {
        StringBuilder sb = new StringBuilder();
        Behavior[] others = {null, new Behavior("b")};
        sb.append(show(whileInIf("abcd".toCharArray(), 'c'), whileInIf("abcd".toCharArray(), 'x'), whileInIf("abcd".toCharArray(), 'a')));
        sb.append(show(whileBodyInIf(0), whileBodyInIf(5), doInIf(0), doInIf(7), manyIncrements(new int[60]), forInFor(4), forInWhile(5), finalInFor(new int[3]), unusedResults("abcd"), unusedResults("cc"), FIELD));
        for(Behavior other : others) {
            Behavior b = new Behavior("a");
            sb.append(b.or(other)).append(b.and(other)).append(b.middle(other)).append(b.conditional(other));
            sb.append(b.negated(other)).append(b.typeTest(other)).append(b.typeTest("text")).append(b.assigned(other));
            sb.append(b.increment()).append(b.incrementInCondition(7)).append(b.incrementInCondition(0)).append(b.incrementAfterCreation()).append(b.assignment());
            sb.append(b.calls).append(other == null ? "" : other.calls);
        }
        return sb.toString();
    }
}
