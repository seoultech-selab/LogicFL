package sample.cast;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/**
 * Examples of faults whose failure is a type error of an object (ClassCastException, ArrayStoreException),
 * for fault.kind=cast. Each faulty line is marked with "fault".
 */
public class CastExamples {

    //1. An unguarded downcast: the argument is not checked before the cast.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static int compareFirst(Object a, Object b) {
        Comparable c = (Comparable) a; //fault: missing if (!(a instanceof Comparable)) throw new IllegalArgumentException
        return c.compareTo(b);
    }

    //2. A dispatch creating an object misses a case: an object of another type is created.
    public static Object newContainer(Class<?> type) {
        if (Map.class.isAssignableFrom(type)) { //fault: missing case for SortedMap (new TreeMap) before
            return new HashMap<Object, Object>();
        }
        return new ArrayList<Object>();
    }

    //3. A default value of a wrong (boxed) type is registered.
    private static final Map<Class<?>, Object> DEFAULTS = new HashMap<Class<?>, Object>();
    static {
        DEFAULTS.put(int.class, 0);
        DEFAULTS.put(long.class, 0L);
        DEFAULTS.put(double.class, 0); //fault: 0D
    }

    @SuppressWarnings("unchecked")
    public static <T> T defaultValue(Class<T> type) {
        return (T) DEFAULTS.get(type);
    }

    //4. The component type of a created array is too general.
    @SuppressWarnings("unchecked")
    public static <T> T[] append(T[] array, T element) {
        Class<?> type;
        if (array != null) {
            type = array.getClass().getComponentType();
        } else if (element != null) {
            type = element.getClass();
        } else {
            type = Object.class; //fault: should reject both null (throw new IllegalArgumentException)
        }
        T[] result = (T[]) grow(array, type);
        result[result.length - 1] = element;
        return result;
    }

    private static Object grow(Object array, Class<?> type) {
        int n = array == null ? 0 : Array.getLength(array);
        Object result = Array.newInstance(type, n + 1);
        if (array != null)
            System.arraycopy(array, 0, result, 0, n);
        return result;
    }

    //5. The component type of a created array is too specific for the stored values (ArrayStoreException).
    public static Number[] fill(Number first, Number[] rest) {
        Number[] out = (Number[]) Array.newInstance(first.getClass(), rest.length + 1); //fault: new Number[rest.length + 1]
        out[0] = first;
        for (int i = 0; i < rest.length; i++)
            out[i + 1] = rest[i];
        return out;
    }

    //6. A guard checks a wider type than the cast.
    public static int length(Object value) {
        if (value instanceof CharSequence) { //fault: value instanceof String
            return ((String) value).length();
        }
        return -1;
    }

    //7. An object of a wrong type is registered in another method, and cast when it is used.
    public static class Registry {
        private Object handler;
        public void register(Object h) {
            handler = h;
        }
        public Runnable handler() {
            return (Runnable) handler;
        }
    }

    public static Registry setup() {
        Registry r = new Registry();
        r.register("noop"); //fault: r.register(new Noop())
        return r;
    }
}
