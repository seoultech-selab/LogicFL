package sample.oob;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Index-related faults far from the failure point, used to check facts and rules
 * for fault.kind=oob. Each fault is marked with "FAULT".
 */
public class BacktrackExamples {

    // 11. A guarded update leaves a field stale: an index map is not rebuilt after a removal,
    //     and a later lookup uses a stale index.
    public static class Registry {
        private final List<String> names = new ArrayList<>();
        private final Map<String, Integer> indexMap = new HashMap<>();

        public void add(String name) {
            names.add(name);
            indexMap.put(name, names.size() - 1);
        }

        public void remove(String name) {
            int index = indexMap.get(name);
            names.remove(index);
            indexMap.remove(name);
            if (index < names.size() - 1) { // FAULT: should be index < names.size()
                rebuild();
            }
        }

        private void rebuild() {
            indexMap.clear();
            for (int i = 0; i < names.size(); i++) {
                indexMap.put(names.get(i), i);
            }
        }

        public String find(String name) {
            int index = indexMap.get(name);
            return names.get(index);
        }
    }

    // 12. An explicit throw of an index exception, decided by a value computed earlier.
    private static final String[] SLOTS = {"head", "body", "tail"};

    public static String slotName(String code) {
        int sep = code.indexOf(':');
        int slot = code.length() - sep; // FAULT: should be code.length() - sep - 1
        if (slot >= SLOTS.length) {
            throw new IndexOutOfBoundsException("Unknown slot: " + slot);
        }
        return SLOTS[slot];
    }

    // 13. The first value of pos is overwritten, so it is not a cause. The second one is used by +=.
    public static int cell(int[] cells, int row, int column) {
        int pos = 0;
        pos = row * 4; // FAULT: should be row * 3
        pos += column;
        return cells[pos];
    }
}
