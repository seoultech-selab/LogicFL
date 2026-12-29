package sample.probefix;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Code shapes the probe injector used to break (see ProbeInjectorRegressionTest).
 */
public class ProbeFixSample<N, E> {
    //Generic field initializer: the probe must not cast the generic call (inference loses its target type).
    protected final Map<N, List<E>> nodes = newMap();

    static <K, V> HashMap<K, V> newMap() {
        return new HashMap<K, V>();
    }

    //Member type of a parameterized type: ProbeFixSample<N,E>.Entry.
    class Entry {
        N value;
        Entry next;
    }

    Entry head;

    Entry second() {
        Entry e = head.next;
        return e;
    }

    //for statement with a fragment without an initializer.
    int count(Entry start) {
        int n = 0;
        for (Entry next, c = start; c != null; c = next) {
            next = c.next;
            n++;
        }
        return n;
    }

    //Labeled do-while: the condition must stay inside the loop.
    int labeled(int[] a, int start) {
        int i = a.length;
        outer: do {
            if (a[--i] < 0)
                continue outer;
        } while (i != start);
        return i;
    }

    //Endless for loop: the method must still end without a return after the loop.
    Entry last(Entry start) {
        for (Entry c = start; true; c = c.next) {
            if (c.next == null)
                return c;
        }
    }

    int size() {
        return nodes.size();
    }
}
