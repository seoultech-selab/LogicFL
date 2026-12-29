package sample.probefix4;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** Values whose types are hard to write, and casts. */
public class Types<K> {

    /** An inner class of a generic class: its type needs the type arguments of both classes. */
    class Entry<T> {
        final K key;
        final List<T> values = new ArrayList<>();

        Entry(K key) {
            this.key = key;
        }

        class Position {
            final int index = values.size();
        }

        Position position() {
            return new Position();
        }
    }

    static class Holder<T> {
        final T value;

        Holder(T value) {
            this.value = value;
        }

        T get() {
            return value;
        }
    }

    interface Nested<T extends Comparable<T> & java.io.Serializable> {
        Map<T, String> map();
    }

    private final Map<K, Entry<String>> entries = new HashMap<>();

    Entry<String> find(K key) {
        return entries.get(key);
    }

    Holder<Entry<String>> hold(K key) {
        return new Holder<>(find(key));
    }

    String add(K key, String value) {
        if(find(key) == null)
            entries.put(key, new Entry<>(key));
        find(key).values.add(value);
        int count = 0;
        for(Iterator<Entry<String>> it = entries.values().iterator(); it.hasNext();)
            count += it.next().values.size();
        return hold(key).get().key + ":" + find(key).position().index + ":" + entries.entrySet().iterator().next().getValue().values.size() + ":" + count;
    }

    /** The key type is Comparable and Serializable. No type of a variable can keep both of them. */
    static String twoBounds(Nested<?> nested) {
        java.io.Serializable first = nested.map().entrySet().iterator().next().getKey();
        Comparable<?> second = nested.map().entrySet().iterator().next().getKey();
        return first + "" + second + nested.map().size();
    }

    static String show(Object... values) {
        return Arrays.deepToString(values);
    }

    static String unbox(boolean value) {
        return "primitive " + value;
    }

    static String box(Boolean value) {
        return "boxed " + value;
    }

    static String overload(Object value) {
        return "object";
    }

    static String overload(String value) {
        return "string";
    }

    static String overload(char value) {
        return "char";
    }

    static String overload(int value) {
        return "int";
    }

    @SuppressWarnings("unchecked")
    static <T extends Comparable<T>> T max(Object[] values) {
        T max = (T)values[0];
        for(Object value : values)
            max = ((T)value).compareTo(max) > 0 ? (T)value : max;
        return max;
    }

    @SuppressWarnings("unchecked")
    static String casts(Object object, int number) {
        byte narrowed = (char)5;
        final int constant = (int)3L;
        byte b = (byte)number;
        b += (byte)(number + b);
        int i = 0;
        int[] a = {1, 2, 3};
        a[(int)1L] = (short)number;
        long sum = (long)number * Integer.MAX_VALUE + (int)(char)i++ + a[(byte)i];
        String text = object instanceof String && ((String)object).length() > 1 ? ((String)object).trim() : (String)null;
        Runnable run = (Runnable & java.io.Serializable)() -> a[0]++;
        run.run();
        ((Runnable)() -> a[0] += (int)2.5).run();
        java.util.function.Function<Object, String> f = o -> (String)o;
        List<String> list = (List<String>)(List<?>)Arrays.asList((Object)"a", (Object)"b");
        switch(number) {
            case (int)3L: b++; break;
            default: b--;
        }
        return show(narrowed, constant, b, a, i, sum, text, f.apply(text), list, max(new Object[] {2, 7, 5}),
            overload((Object)"s"), overload((String)null), overload((char)number), overload((int)'c'),
            box((Boolean)null), box((Boolean)true), unbox((Boolean)false));
    }

    static String failures() {
        String result = "";
        try {
            result += unbox((Boolean)null);
        } catch(NullPointerException e) {
            result += "null";
        }
        Object number = 3;
        try {
            result += ((String)number).length();
        } catch(ClassCastException e) {
            result += "cast";
        }
        return result;
    }

    public static String run() {
        Types<Integer> types = new Types<>();
        Map<String, String> map = new HashMap<>();
        map.put("k", "v");
        Nested<String> nested = () -> map;
        return types.add(3, "a") + types.add(4, "b") + types.add(3, "c") + twoBounds(nested)
            + casts(" text ", 3) + casts("t", 300) + casts(5, -1) + failures();
    }
}
