package logicfl.probe;

import java.util.Collection;
import java.util.Map.Entry;
import java.util.TreeMap;

/** Finds the line of the original class for each line of a probed class (see {@link LineMapper}). */
public class LineMatcher {
    private final TreeMap<Integer, LineRange> ranges = new TreeMap<>();

    public LineMatcher() {
    }

    /** @param orgLines the original line of each line of the probed class; {@code orgLines[0]} is for line 1. */
    public LineMatcher(int[] orgLines) {
        for(int i = 0; i < orgLines.length; ) {
            boolean sameLine = i + 1 < orgLines.length && orgLines[i + 1] == orgLines[i];
            int step = sameLine ? 0 : 1;
            int next = i + 1;
            while(next < orgLines.length && orgLines[next] == orgLines[next - 1] + step)
                next++;
            addRange(new LineRange(i + 1, orgLines[i], sameLine));
            i = next;
        }
    }

    public int getOriginalLine(int lineNum) {
        Entry<Integer, LineRange> range = ranges.floorEntry(lineNum);
        return range == null ? lineNum : range.getValue().getOriginalLine(lineNum);
    }

    public Collection<LineRange> getRanges() {
        return ranges.values();
    }

    public void addRange(LineRange range) {
        ranges.put(range.startLine(), range);
    }
}
