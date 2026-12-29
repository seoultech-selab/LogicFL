package logicfl.analyzer;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.sun.jdi.AbsentInformationException;
import com.sun.jdi.Bootstrap;
import com.sun.jdi.LocalVariable;
import com.sun.jdi.Location;
import com.sun.jdi.ReferenceType;
import com.sun.jdi.StackFrame;
import com.sun.jdi.ThreadReference;
import com.sun.jdi.VMDisconnectedException;
import com.sun.jdi.Value;
import com.sun.jdi.VirtualMachine;
import com.sun.jdi.connect.Connector;
import com.sun.jdi.connect.LaunchingConnector;
import com.sun.jdi.event.BreakpointEvent;
import com.sun.jdi.event.ClassPrepareEvent;
import com.sun.jdi.event.Event;
import com.sun.jdi.event.EventSet;
import com.sun.jdi.event.ExceptionEvent;
import com.sun.jdi.event.MethodExitEvent;
import com.sun.jdi.event.StepEvent;
import com.sun.jdi.event.VMDeathEvent;
import com.sun.jdi.event.VMDisconnectEvent;
import com.sun.jdi.request.BreakpointRequest;
import com.sun.jdi.request.ClassPrepareRequest;
import com.sun.jdi.request.EventRequestManager;
import com.sun.jdi.request.ExceptionRequest;
import com.sun.jdi.request.StepRequest;

import logicfl.coverage.CoverageAnalyzer;
import logicfl.coverage.CoverageInfo;
import logicfl.coverage.JUnit4TestRunner;
import logicfl.coverage.JUnit5TestRunner;
import logicfl.coverage.NPETrace;
import logicfl.coverage.StackTrace;
import logicfl.coverage.TestInfo;
import logicfl.coverage.TestRunner;
import logicfl.logic.FactManager;
import logicfl.logic.ValueFact;
import logicfl.logic.codefacts.Line;
import logicfl.logic.codefacts.NameRef;
import logicfl.probe.LineMatcher;
import logicfl.probe.NodeVisitor;
import logicfl.utils.CodeUtils;
import logicfl.utils.Configuration;
import logicfl.utils.JSONUtils;
import logicfl.utils.Timer;

/**
 * Runs the failing tests on the probed classes under a debugger, and records the values of probes (and variables)
 * as {@link ValueFact}s. When the values are read is given by {@code monitor.point}.
 *
 * <ul>
 *  <li>{@code exception} (default): once, when the analyzed exception is thrown. The stack is still there, so that
 *  the values in every method of the code base on the stack trace are those at the failure. A returned value which
 *  fails in an implicit cast is not in a variable yet, and is read from the call (see {@link UncastValueReader}).</li>
 *  <li>{@code line}: whenever a line on the stack trace ({@code monitor.target=trace}) or a line covered by the
 *  failing tests ({@code monitor.target=coverage}) is reached. The last value of each probe is kept.
 *  This is for failures without an exception in the code base (e.g., assertion failures).</li>
 * </ul>
 *
 * Only the tests of the failures in stack trace facts are executed, since values of other failures do not
 * belong to the analyzed ones.
 */
public class DynamicAnalyzer {

    private static final String JUNIT5_TEST_RUNNER = JUnit5TestRunner.class.getName();
    private static final String JUNIT4_TEST_RUNNER = JUnit4TestRunner.class.getName();
    public static final String PROBE_NPE_TRACE_INFO = "probe.npe.traces.json";
    private static final String PROBE_COVERAGE_INFO = "probe.coverage.json";
    private static final String PROBE_TESTS_INFO = "probe.tests.json";

    private Configuration config;
    private String configFilePath;
    private Map<String, String> classMap;
    private Map<String, String> variableMap;
    private Path npeInfoPath;
    private Path coverageInfoPath;
    private Map<String, LineMatcher> matchers;
    private Map<String, Map<Integer, Set<String>>> monitorTargets;
    /** The analyzed failures, as they occur with the probed classes. */
    private List<Failure> failures;
    /** Types of the exceptions in the stack traces used by the static analyzer. */
    private Set<String> analyzedExceptions;
    /** The last value of each probe, for {@code monitor.point=line}. */
    private Map<String, List<ValueFact>> lineValues;
    private UncastValueReader uncastValues;

    /** A failure of the probed classes, and the values read when its exception was thrown. */
    private static class Failure {
        private final String exception;
        private final List<String> frames = new ArrayList<>();
        private final Set<String> classes = new HashSet<>();
        /** The first frame in the code base. */
        private String topClass;
        private int topLine;
        private Map<String, List<ValueFact>> values = new LinkedHashMap<>();
        private int matched = 0;
        private long exceptionId = -1;

        Failure(NPETrace trace) {
            exception = trace.exception;
            for(StackTrace st : trace.traces) {
                if(st.isTarget) {
                    if(topClass == null) {
                        topClass = st.className;
                        topLine = st.lineNum;
                    }
                    frames.add(frame(st.className, st.lineNum));
                    classes.add(st.className);
                }
            }
        }

        static String frame(String className, int line) {
            return className + ":" + line;
        }

        /** The number of frames of this failure on the current stack. */
        int match(List<String> stack) {
            List<String> rest = new ArrayList<>(stack);
            int count = 0;
            for(String frame : frames) {
                if(rest.remove(frame))
                    count++;
            }
            return count;
        }

        /**
         * The exception can be thrown and handled before the failure, so that the last one of the best matches is taken.
         * An exception thrown again (e.g., by a finally block) has lost frames, and does not replace the first throw.
         */
        boolean isBetter(int count, long id) {
            return count > 0 && (count > matched || (count == matched && id != exceptionId));
        }

        boolean isFound() {
            return matched == frames.size();
        }
    }

    public DynamicAnalyzer(String configFilePath) {
        this.configFilePath = configFilePath;
        config = new Configuration(configFilePath);
        config.loadTestsInfo();
        classMap = new HashMap<>();
        variableMap = new HashMap<>();
        npeInfoPath = config.getOutputFilePath(PROBE_NPE_TRACE_INFO);
        coverageInfoPath = config.getOutputFilePath(PROBE_COVERAGE_INFO);
        matchers = new HashMap<>();
        monitorTargets = new HashMap<>();
        failures = new ArrayList<>();
        analyzedExceptions = new HashSet<>();
        lineValues = new LinkedHashMap<>();
    }

    public Configuration getConfig() {
        return this.config;
    }

    public void run() {
        Timer timer = new Timer("dynamic_analyzer");
        timer.setStart();
        String classPath = config.getOutputFilePath("classes").toAbsolutePath() + File.pathSeparator + config.classPathStr;

        //Run the tests of the analyzed failures with the probed classes, to obtain their stack traces.
        Path allTests = config.testsInfoPath;
        Path analyzedTests = selectAnalyzedTests();
        config.npeInfoPath = npeInfoPath;
        config.coverageInfoPath = coverageInfoPath;
        if(analyzedTests != null)
            config.testsInfoPath = analyzedTests;
        runProbedTests(classPath);
        if(failures.isEmpty() && analyzedTests != null) {
            //A failure can depend on the other failing tests.
            config.testsInfoPath = allTests;
            runProbedTests(classPath);
        }

        loadFromPredicates();
        JSONUtils.loadLineMatcher(matchers, config.lineInfoPath);

        if(config.monitorException()) {
            if(failures.isEmpty())
                System.err.println("No exception to monitor. The probed classes do not have the analyzed failure.");
            else
                monitor(classPath, new HashMap<>());
        } else {
            if(config.monitorTargetOnly())
                JSONUtils.loadMonitorTargets(monitorTargets, config.monitorTargetPath);
            monitor(classPath, getTargetLines(classPath));
        }
        exportPredicates();
        timer.setEnd();
        JSONUtils.exportExecutionTime(timer, config.execTimePath);
        System.out.println("Exec. Time - " + timer.getExecTimeStr());
    }

    private void runProbedTests(String classPath) {
        if(config.monitorCoverage() && !config.monitorException())
            TestRunner.runTestsWithCoverage(configFilePath, classPath, config, true);
        else
            TestRunner.runTests(configFilePath, classPath, config, true);
        failures.clear();
        for(NPETrace trace : JSONUtils.loadTracesFromJSON(npeInfoPath)) {
            Failure failure = new Failure(trace);
            //The probed classes can fail for another reason (e.g., a different JDK): its values are not related.
            boolean isAnalyzed = analyzedExceptions.isEmpty() || analyzedExceptions.contains(failure.exception);
            if(failure.exception != null && isAnalyzed && !failure.frames.isEmpty())
                failures.add(failure);
        }
    }

    /**
     * Select the failing tests of the stack traces used by the static analyzer.
     *
     * @return the path of the tests information with the selected tests, or {@code null} to run all failing tests.
     */
    private Path selectAnalyzedTests() {
        if(config.testsInfo == null)
            return null;
        Set<String> analyzed = new HashSet<>();
        for(NPETrace trace : JSONUtils.loadTracesFromJSON(config.npeInfoPath)) {
            if(!trace.traces.isEmpty()) {
                analyzed.add(trace.testClass + "#" + methodName(trace.testMethod));
                if(trace.exception != null)
                    analyzedExceptions.add(trace.exception);
            }
        }
        TestInfo selected = new TestInfo(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new HashMap<>());
        config.testsInfo.failedTests.forEach((testClass, methods) -> methods.forEach(method -> {
            if(analyzed.contains(testClass + "#" + methodName(method)))
                selected.addFailedTest(testClass, method);
        }));
        if(selected.failedTests.isEmpty())
            return null;
        try {
            Path path = config.getOutputFilePath(PROBE_TESTS_INFO);
            JSONUtils.exportTestInfo(selected, path);
            return path;
        } catch (IOException e) {
            e.printStackTrace();
            return null;
        }
    }

    /** The name of a test method without parameters, e.g., test(int) or test[0]. */
    private static String methodName(String testMethod) {
        return testMethod == null ? "" : testMethod.split("[(\\[]")[0];
    }

    /** Lines of the probed classes where values are read, for {@code monitor.point=line}. */
    private Map<String, List<Integer>> getTargetLines(String classPath) {
        if(config.monitorCoverage()) {
            CoverageInfo coverage = new CoverageInfo();
            try {
                new CoverageAnalyzer(configFilePath)
                    .analyzeCoverageData(coverage, coverageInfoPath, npeInfoPath, classPath, true);
                return coverage.getCoveredLines();
            } catch (IOException e) {
                e.printStackTrace();
                System.err.println("Failed to analyze coverage. Using traces instead.");
            }
        }
        return JSONUtils.loadTraceInfoFromJSON(npeInfoPath, true, true);
    }

    /**
     * Run the tests again under a debugger and read values.
     *
     * @param targets lines to stop at (empty for {@code monitor.point=exception}).
     */
    private void monitor(String classPath, Map<String, List<Integer>> targets) {
        VirtualMachine vm = null;
        List<Thread> readers = new ArrayList<>();
        try {
            LaunchingConnector connector = Bootstrap.virtualMachineManager().defaultConnector();
            Map<String, Connector.Argument> options = connector.defaultArguments();
            String runnerClass = config.junitVersion.equals(Configuration.JUNIT4) ?
                JUNIT4_TEST_RUNNER : JUNIT5_TEST_RUNNER;
            //The stack traces are already stored: this run should not replace them.
            String commandLine = String.join(" ", runnerClass, configFilePath, "true",
                npeInfoPath.toString() + ".monitor", config.testsInfoPath.toString());
            options.get("main").setValue(commandLine);
            options.get("options").setValue("-cp " + classPath);
            vm = connector.launch(options);
            //Without readers, the tests stop when the output buffer is full.
            readers.add(readOutput(vm.process().getInputStream()));
            readers.add(readOutput(vm.process().getErrorStream()));

            EventRequestManager requests = vm.eventRequestManager();
            for(String className : targets.keySet())
                requestClassPrepare(requests, className);
            uncastValues = new UncastValueReader(config.getOutputFilePath("src"), requests);
            for(Failure failure : failures) {
                if(config.monitorException() && failure.exception.equals(ClassCastException.class.getName()))
                    uncastValues.addLine(failure.topClass, failure.topLine);
            }
            for(String className : uncastValues.getClasses())
                requestClassPrepare(requests, className);
            Set<String> exceptions = new HashSet<>();
            failures.forEach(f -> exceptions.add(f.exception));
            for(String exception : exceptions) {
                vm.classesByName(exception).forEach(type -> requestException(requests, type));
                requestClassPrepare(requests, exception);
            }

            boolean disconnected = false;
            while(!disconnected) {
                EventSet eventSet = vm.eventQueue().remove();
                for(Event event : eventSet) {
                    if(event instanceof VMDisconnectEvent) {
                        disconnected = true;
                    } else if(event instanceof ExceptionEvent e) {
                        handleException(e, requests);
                    } else if(event instanceof BreakpointEvent e) {
                        if(!uncastValues.handleBreakpoint(e))
                            handleBreakpoint(e, requests);
                    } else if(event instanceof MethodExitEvent e) {
                        uncastValues.handleMethodExit(e);
                    } else if(event instanceof StepEvent e) {
                        handleStep(e, requests);
                    } else if(event instanceof ClassPrepareEvent e) {
                        ReferenceType type = e.referenceType();
                        if(exceptions.contains(type.name()))
                            requestException(requests, type);
                        uncastValues.prepare(type);
                        if(targets.containsKey(type.name()))
                            requestBreakpoints(requests, type, targets.get(type.name()));
                    } else if(event instanceof VMDeathEvent) {
                        continue;
                    }
                }
                eventSet.resume();
            }
        } catch (VMDisconnectedException e) {
            //The tests are finished.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            e.printStackTrace();
            if(vm != null)
                vm.process().destroyForcibly();
        } finally {
            for(Thread reader : readers) {
                try {
                    reader.join(1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            try {
                Files.deleteIfExists(Path.of(npeInfoPath.toString() + ".monitor"));
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    private static void requestClassPrepare(EventRequestManager requests, String className) {
        ClassPrepareRequest request = requests.createClassPrepareRequest();
        request.addClassFilter(className);
        request.enable();
    }

    private static void requestException(EventRequestManager requests, ReferenceType type) {
        ExceptionRequest request = requests.createExceptionRequest(type, true, true);
        request.enable();
    }

    private static void requestBreakpoints(EventRequestManager requests, ReferenceType type, List<Integer> lines)
        throws AbsentInformationException {
        for(Integer lineNumber : lines) {
            List<Location> locations = type.locationsOfLine(lineNumber);
            if(locations.isEmpty()) {
                System.err.printf("No break point locations at %s (line %d)\n", type.name(), lineNumber);
                continue;
            }
            Location loc = locations.get(locations.size()-1);
            BreakpointRequest request = requests.createBreakpointRequest(loc);
            request.enable();
            //A line with more code ranges (for (T x : array), the header of a loop) also
            //breaks at its first one: the exception can be thrown before the last range is reached.
            Location first = locations.stream().min(Comparator.comparingLong(Location::codeIndex)).get();
            if(!first.equals(loc) && first.codeIndex() < loc.codeIndex()) {
                request = requests.createBreakpointRequest(first);
                request.enable();
            }
        }
    }

    /** Read the values on the stack when an analyzed exception is thrown. */
    private void handleException(ExceptionEvent event, EventRequestManager requests) throws Exception {
        List<StackFrame> stack = event.thread().frames();
        List<String> frames = new ArrayList<>();
        for(StackFrame frame : stack)
            frames.add(Failure.frame(frame.location().declaringType().name(), frame.location().lineNumber()));
        String exception = event.exception().referenceType().name();
        long id = event.exception().uniqueID();
        for(Failure failure : failures) {
            int count = exception.equals(failure.exception) ? failure.match(frames) : 0;
            if(!failure.isBetter(count, id))
                continue;
            failure.matched = count;
            failure.exceptionId = id;
            if(!config.monitorException())
                continue;
            failure.values = new LinkedHashMap<>();
            UncastValueReader.UncastValue uncast = uncastValues.read(event.thread(), event.location());
            if(uncast != null)
                addValue(event.location(), uncast.probe(), uncast.value(), "", failure.values);
            for(StackFrame frame : stack) {
                if(failure.classes.contains(frame.location().declaringType().name())) {
                    //A recursive method has the same probes in several frames: the innermost one is used.
                    readVisibleVariables(frame).forEach(failure.values::putIfAbsent);
                }
            }
        }
        //Values after the failure are not related to it.
        if(!config.monitorException() && failures.stream().allMatch(Failure::isFound)) {
            requests.breakpointRequests().forEach(BreakpointRequest::disable);
            requests.stepRequests().forEach(StepRequest::disable);
        }
    }

    private void handleBreakpoint(BreakpointEvent event, EventRequestManager requests) throws Exception {
        if(config.monitorAllVisible()) {
            lineValues.putAll(readVisibleVariables(event.thread().frame(0)));
        } else if(!getMonitoredVariables(event.location()).isEmpty()) {
            fireStepOverRequest(requests, event.thread());
            stepOrigin = event.location();
        }
    }

    /** The location of the breakpoint before the current step. */
    private Location stepOrigin;

    private void handleStep(StepEvent event, EventRequestManager requests) throws Exception {
        StackFrame top = event.thread().frame(0);
        for(String varName : getMonitoredVariables(stepOrigin)) {
            LocalVariable variable = top.visibleVariableByName(varName);
            if(variable != null)
                readVariable(top, variable, stepOrigin, lineValues);
            else if(config.printDebugInfo)
                System.out.printf("The variable %s is not visible at line %d.\n", varName, stepOrigin.lineNumber());
        }
        // Disable the step request after the step over
        StepRequest curr = (StepRequest)event.request();
        curr.disable();
        requests.deleteEventRequest(curr);
    }

    private Set<String> getMonitoredVariables(Location loc) {
        String className = CodeUtils.getIncludingClass(loc.declaringType().name());
        return monitorTargets.getOrDefault(className, Map.of()).getOrDefault(loc.lineNumber(), Set.of());
    }

    private Map<String, List<ValueFact>> readVisibleVariables(StackFrame frame) throws Exception {
        Map<String, List<ValueFact>> values = new LinkedHashMap<>();
        try {
            for(LocalVariable variable : frame.visibleVariables())
                readVariable(frame, variable, frame.location(), values);
        } catch (AbsentInformationException e) {
            if(config.printDebugInfo)
                System.out.println("No variable information - " + frame.location());
        }
        return values;
    }

    /** Read a variable, and replace its previous value if there is any. */
    private void readVariable(StackFrame frame, LocalVariable variable, Location loc, Map<String, List<ValueFact>> values) {
        addValue(loc, variable.name(), frame.getValue(variable), variable.typeName(), values);
    }

    private void addValue(Location loc, String varName, Value observed, String typeName, Map<String, List<ValueFact>> values) {
        String className = CodeUtils.getIncludingClass(loc.declaringType().name());
        String classRef = classMap.getOrDefault(className, className);
        String key = varName;
        String expr = null;
        int lineNum = -1;
        if(varName.contains(NodeVisitor.LINE_SEP)) {
            int index = varName.lastIndexOf(NodeVisitor.LINE_SEP);
            int pIndex = varName.indexOf(NodeVisitor.PROBE_INDEX_SEP, index);
            lineNum = Integer.parseInt(
                    varName.substring(index + NodeVisitor.LINE_SEP.length(),
                        pIndex < 0 ? varName.length() : pIndex));
            expr = varName.substring(0, index);
        } else {
            LineMatcher matcher = matchers.get(classRef);
            lineNum = matcher == null ? loc.lineNumber() : matcher.getOriginalLine(loc.lineNumber());
            key = classRef + NodeVisitor.CLASS_SEP + varName + NodeVisitor.LINE_SEP + lineNum;
            expr = variableMap.get(key);
        }
        if(expr == null) {
            if(config.printDebugInfo)
                System.out.println("Cannot find the variable - " + varName + " (" + key + ")");
            return;
        }
        ObservedValue value = ObservedValue.of(observed, typeName);
        if(config.printDebugInfo)
            System.out.println(varName + " - " + value);
        values.put(key, value.toFacts(expr, new Line(classRef, lineNum)));
    }

    private void fireStepOverRequest(EventRequestManager eventRequestManager, ThreadReference thread) {
        //Make sure previous step requests are removed.
        for(StepRequest stepRequest : eventRequestManager.stepRequests()) {
            stepRequest.disable();
            eventRequestManager.deleteEventRequest(stepRequest);
        }
        StepRequest stepRequest = eventRequestManager.createStepRequest(
            thread,
            StepRequest.STEP_LINE,
            StepRequest.STEP_OVER
        );
        stepRequest.addCountFilter(1); // Next step only
        stepRequest.enable();
    }

    private Thread readOutput(InputStream stream) {
        Thread thread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream))) {
                String s = null;
                while((s = reader.readLine()) != null) {
                    if(config.printDebugInfo)
                        System.out.println(s);
                }
            } catch (IOException e) {
                //The process is finished.
            }
        });
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private void exportPredicates() {
        try {
            Map<String, ValueFact> unique = new HashMap<>();
            for(Failure failure : failures)
                failure.values.values().forEach(facts -> facts.forEach(f -> unique.put(f.toString(), f)));
            lineValues.values().forEach(facts -> facts.forEach(f -> unique.put(f.toString(), f)));
            List<ValueFact> predicates = new ArrayList<>(unique.values());
            predicates.sort(Comparator.comparing(ValueFact::getLine).thenComparing(ValueFact::toString));
            String facts = FactManager.exportDynamicFacts(config.dynamicFactsPath, predicates);
            System.out.println(facts);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private void loadFromPredicates() {
        try {
            List<String> lines = Files.readAllLines(config.codeFactsPath);
            for(String s : lines) {
                if(s.startsWith(NameRef.PREFIX+"(")) {
                    NameRef ref = new NameRef(s);
                    if(ref != null && ref.isVariable()) {
                        addVariable(ref, variableMap);
                    }
                } else if(s.startsWith("class(")) {
                    FactManager.parseClassPredicate(s, classMap);
                }
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private void addVariable(NameRef ref, Map<String, String> variables) {
        variables.put(ref.getKey(), ref.getId());
    }

    public static void main(String[] args) {
        String configFilePath = "config.properties";
        if(args.length > 0) {
            configFilePath = args[0];
        }
        System.out.println("Getting configurations from "+configFilePath);

        DynamicAnalyzer analyzer = new DynamicAnalyzer(configFilePath);
        analyzer.run();
    }
}
