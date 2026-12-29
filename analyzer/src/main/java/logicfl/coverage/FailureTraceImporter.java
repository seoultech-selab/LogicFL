package logicfl.coverage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;

import logicfl.utils.CodeUtils;
import logicfl.utils.Configuration;

/**
 * Builds the inputs of the static analyzer from a recorded failure,
 * without running any test.
 *
 * <p>The input is the text of a failing test's stack trace, as printed by the JVM
 * or stored by Defects4J ({@code trigger_tests/<bug.id>}):</p>
 * <pre>
 * --- pkg.FooTest::testBar
 * java.lang.StringIndexOutOfBoundsException: String index out of range: 2
 *     at java.lang.String.charAt(String.java:658)
 *     at pkg.Foo.bar(Foo.java:95)
 *     ...
 * </pre>
 *
 * <p>The importer selects the first exception block (the top one or a {@code Caused by:} one)
 * whose exception matches {@code fault.kind} (the last one for {@code fault.kind=precond}), and writes
 * {@code npe.traces.json} (traces, exception class and message) and
 * {@code coverage.json} (target classes appearing in the trace, with no line coverage).
 * Use it with {@code covered.only=false}, since no coverage is observed.</p>
 */
public class FailureTraceImporter {

    private static final Pattern P_HEADER = Pattern.compile("^---\\s+(\\S+)::(\\S+)\\s*$");
    private static final Pattern P_EXCEPTION = Pattern.compile("^(?:Caused by:\\s*)?([\\w$.]+(?:Exception|Error|Throwable))(?::\\s?(.*))?$");
    //A frame can have a class loader and module prefix since Java 9 (e.g., at java.base/java.util.ArrayList.get(...)).
    private static final Pattern P_FRAME = Pattern.compile("^\\s*at\\s+(?:[^\\s/()]*/)*([\\w$.<>]+)\\.([\\w$<>]+)\\(([^)]*)\\)\\s*$");
    private static final Pattern P_MORE = Pattern.compile("^\\s*\\.\\.\\.\\s*(\\d+)\\s+more\\s*$");

    /** One exception block of a trace text. */
    public static class Block {
        String exception;
        String message;
        List<String[]> frames = new ArrayList<>();
        int more = 0;
    }

    /** One failing test of a trace text. */
    public static class Failure {
        String testClass;
        String testMethod;
        List<Block> blocks = new ArrayList<>();
    }

    private final Configuration config;

    public FailureTraceImporter(Configuration config) {
        this.config = config;
    }

    public static void main(String[] args) throws IOException {
        if(args.length < 2) {
            System.out.println("Usage: FailureTraceImporter <config.properties> <trace.txt> [test.class::test.method]");
            return;
        }
        Configuration config = new Configuration(args[0]);
        String selected = args.length > 2 ? args[2] : null;
        new FailureTraceImporter(config).run(Paths.get(args[1]), selected);
    }

    /**
     * Imports the first failure of the trace file (or the selected one) whose exception matches the fault kind.
     *
     * @return the imported trace, or {@code null} if no failure matched.
     */
    public NPETrace run(Path traceFile, String selected) throws IOException {
        List<Failure> failures = parse(Files.readAllLines(traceFile));
        NPETrace trace = null;
        for(Failure f : failures) {
            if(selected != null && !selected.equals(f.testClass + "::" + f.testMethod))
                continue;
            trace = toTrace(f, config.targetPackagePrefix, config.faultKind);
            if(trace != null)
                break;
        }
        if(trace == null) {
            System.out.println("No failure matched fault.kind=" + config.faultKind + " in " + traceFile);
            return null;
        }
        export(trace);
        return trace;
    }

    public static List<Failure> parse(List<String> lines) {
        List<Failure> failures = new ArrayList<>();
        Failure curr = null;
        Block block = null;
        for(String line : lines) {
            Matcher m = P_HEADER.matcher(line);
            if(m.matches()) {
                curr = new Failure();
                curr.testClass = m.group(1);
                curr.testMethod = m.group(2);
                failures.add(curr);
                block = null;
                continue;
            }
            if(curr == null) {
                curr = new Failure();
                failures.add(curr);
            }
            m = P_FRAME.matcher(line);
            if(m.matches()) {
                if(block != null) {
                    String location = m.group(3);
                    int colon = location.lastIndexOf(':');
                    String lineNum = colon >= 0 ? location.substring(colon + 1) : "-1";
                    block.frames.add(new String[] { m.group(1), m.group(2), lineNum });
                }
                continue;
            }
            m = P_MORE.matcher(line);
            if(m.matches()) {
                if(block != null)
                    block.more = Integer.parseInt(m.group(1));
                continue;
            }
            m = P_EXCEPTION.matcher(line.trim());
            if(m.matches() && (block == null || !block.frames.isEmpty() || line.startsWith("Caused by"))) {
                block = new Block();
                block.exception = m.group(1);
                block.message = m.group(2);
                curr.blocks.add(block);
            }
        }
        return failures;
    }

    public static NPETrace toTrace(Failure f, String targetPrefix, String faultKind) {
        int n = f.blocks.size();
        //For fault.kind=precond, the innermost matching exception (the last "Caused by:") is the one thrown by the check;
        //outer ones wrap it (e.g., an IllegalStateException wrapped by a RuntimeException of a compiler).
        boolean innermost = Configuration.FAULT_PRECOND.equals(faultKind);
        for(int k=0; k<n; k++) {
            int i = innermost ? n - 1 - k : k;
            Block b = f.blocks.get(i);
            if(!isTargetException(b.exception, faultKind))
                continue;
            String testClass = f.testClass;
            String testMethod = f.testMethod;
            if(testClass == null) {
                String[] test = findTestFrame(f, targetPrefix);
                testClass = test[0];
                testMethod = test[1];
            }
            NPETrace trace = new NPETrace(testClass, testMethod);
            trace.exception = b.exception;
            trace.message = b.message;
            for(String[] frame : fullFrames(f.blocks, i)) {
                trace.addTrace(new StackTrace(frame[0], frame[1], Integer.parseInt(frame[2]),
                    !targetPrefix.isEmpty() && Configuration.isTarget(frame[0], targetPrefix)));
            }
            return trace;
        }
        return null;
    }

    /**
     * Returns the frames of the i-th block, including frames omitted with "... n more",
     * which are the last n frames of the enclosing block.
     */
    public static List<String[]> fullFrames(List<Block> blocks, int i) {
        Block b = blocks.get(i);
        List<String[]> frames = new ArrayList<>(b.frames);
        if(b.more > 0 && i > 0) {
            List<String[]> outer = fullFrames(blocks, i-1);
            frames.addAll(outer.subList(Math.max(0, outer.size() - b.more), outer.size()));
        }
        return frames;
    }

    private static String[] findTestFrame(Failure f, String targetPrefix) {
        String[] test = { "unknown", "unknown" };
        for(Block b : f.blocks) {
            for(String[] frame : b.frames) {
                if(Configuration.isTarget(frame[0], targetPrefix)) {
                    test[0] = frame[0];
                    test[1] = frame[1];
                }
            }
        }
        return test;
    }

    public static boolean isTargetException(String className, String faultKind) {
        if(className == null)
            return false;
        String simple = className.substring(className.lastIndexOf('.') + 1);
        if(Configuration.FAULT_OOB.equals(faultKind)) {
            return simple.endsWith("IndexOutOfBoundsException")
                || simple.equals("NegativeArraySizeException");
        }
        if(Configuration.FAULT_PRECOND.equals(faultKind)) {
            return Configuration.PRECOND_EXCEPTIONS.contains(simple);
        }
        if(Configuration.FAULT_CAST.equals(faultKind)) {
            return Configuration.CAST_EXCEPTIONS.contains(simple);
        }
        return simple.equals("NullPointerException");
    }

    private void export(NPETrace trace) throws IOException {
        JSONArray traces = new JSONArray();
        traces.put(trace.getJSONObject(false));
        JSONObject root = new JSONObject();
        root.put("npe.traces", traces);
        Path npeInfoPath = config.npeInfoPath;
        if(npeInfoPath.getParent() != null)
            Files.createDirectories(npeInfoPath.getParent());
        Files.writeString(npeInfoPath, root.toString(2));

        Set<String> classes = new TreeSet<>();
        for(StackTrace st : trace.traces) {
            if(st.isTarget)
                classes.add(CodeUtils.getIncludingClass(st.className));
        }
        JSONObject coverage = new JSONObject();
        coverage.put("classes", new JSONArray(classes));
        coverage.put("coverage", new JSONArray());
        Path coveragePath = config.coverageInfoPath;
        if(coveragePath.getParent() != null)
            Files.createDirectories(coveragePath.getParent());
        Files.writeString(coveragePath, coverage.toString(2));
        config.loadCoverage();
        System.out.println("Imported " + trace.exception + " from " + trace.testClass + "::" + trace.testMethod
            + " (" + trace.traces.size() + " frames, " + classes.size() + " target classes).");
    }
}
