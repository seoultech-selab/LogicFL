package logicfl.analyzer;

import static org.junit.jupiter.api.Assertions.fail;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.TreeSet;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.Assignment;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.Expression;
import org.eclipse.jdt.core.dom.Initializer;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;
import org.eclipse.jdt.core.dom.VariableDeclarationStatement;

import logicfl.coverage.NPETrace;
import logicfl.coverage.StackTrace;
import logicfl.coverage.TraceDominators;
import logicfl.logic.FactManager;
import logicfl.logic.Facts;
import logicfl.logic.Throw;
import logicfl.logic.codefacts.CodeEntity;
import logicfl.logic.codefacts.Line;
import logicfl.probe.DependenceAnalyzer;
import logicfl.probe.LineMatcher;
import logicfl.probe.MethodMatcher;
import logicfl.probe.NodeVisitor;
import logicfl.probe.Probe;
import logicfl.probe.ProbeInjector;
import logicfl.probe.ProbeRecord;
import logicfl.utils.CodeUtils;
import logicfl.utils.Configuration;
import logicfl.utils.JSONUtils;
import logicfl.utils.Timer;

public class StaticAnalyzer {

    private Configuration config;
    private Facts facts;
    private Map<String, MethodMatcher> methodMatchers;
    private Map<String, Map<Integer, Set<String>>> monitorTargets;
    private Map<String, ProbedClass> probedClasses;

    /** What is needed to inject the probes of a class again. */
    private record ProbedClass(String classId, String source, ProbeRecord probes) {}

    public StaticAnalyzer(String configFilePath) {
        this(new Configuration(configFilePath));
    }

    public StaticAnalyzer(Configuration config) {
        this.config = config;
        facts = new Facts();
        methodMatchers = new HashMap<>();
        monitorTargets = new HashMap<>();
        probedClasses = new HashMap<>();
    }

    public void run() {
        Timer timer = new Timer("static_analyzer");
        timer.setStart();
        NodeVisitor visitor = null;
        List<String> classes = new ArrayList<>(config.coverage.getClasses());
        Collections.sort(classes);
        System.out.println("Total " + classes.size() + " Target classes.");

        try {
            Path srcDir = config.getOutputFilePath("src");
            Path classDir = config.getOutputFilePath("classes");
            deleteDirectory(srcDir);
            deleteDirectory(classDir);

            Map<String, LineMatcher> lineMatchers = new HashMap<>();
            loadTracesFromJSON();

            Set<String> queued = new HashSet<>(classes);
            List<String> extra = new ArrayList<>();
            for(int ci = 0; ci < classes.size() + extra.size(); ci++) {
                String className = ci < classes.size() ? classes.get(ci) : extra.get(ci - classes.size());
                System.out.println("Analyzing class - "+className);
                String source = CodeUtils.getSource(className, config.srcPath);
                if(source == null) {
                    System.out.println("Cannot read the class. Skip analysis on the class.");
                    continue;
                }
                String classId = getClassId(className);
                CompilationUnit cu = CodeUtils.getCompilationUnit(classId, config.classPath, config.srcPath, source);
                MethodMatcher methodMatcher = methodMatchers.get(className);
                if(config.coverTraceMethods)
                    coverTraceMethods(className, cu);
                if(config.coverTraceDominators) {
                    for(int line : TraceDominators.collect(cu, traceLines(className)))
                        config.coverage.addCoverage(className, line);
                }
                visitor = new NodeVisitor(className, classId, cu, config.coverage, facts, config.coveredOnly);
                visitor.setMethodMatcher(methodMatcher);
                cu.accept(visitor);
                //One step of scope expansion: classes referenced in trace methods (not expanded further).
                if(config.scopeCallees && ci < classes.size()) {
                    for(String ref : ReferencedClasses.collect(cu, traceLines(className), config.targetPackagePrefix)) {
                        if(queued.add(ref))
                            extra.add(ref);
                    }
                }
                //Intra-procedural control/data dependence facts.
                if(config.dependenceFacts)
                    new DependenceAnalyzer(cu, facts, classId).run();

                //Add remaining throw/3 predicates if there is no other candidate.
                if(methodMatcher != null) {
                    Map<Integer, List<CodeEntity>> candidates = methodMatcher.getCandidates();
                    for(Entry<Integer, List<CodeEntity>> e : candidates.entrySet()) {
                        int lineNum = e.getKey();
                        List<CodeEntity> entities = e.getValue();
                        if(entities.size() == 1) {
                            CodeEntity ce = entities.get(0);
                            Throw t = new Throw(ce.getId(), Facts.NPE_ATOM, new Line(ce.getClassId(), lineNum));
                            visitor.addPredicate(t);
                        }
                    }
                }

                //Probes are only needed by the dynamic analyzer.
                if(!config.injectProbes)
                    continue;

                //Store probed classes.
                String newSource = null;
                Path newJavaFile = Paths.get(srcDir.toString(), CodeUtils.qualifiedToPath(className, ".java"));
                if(newJavaFile.getParent().toFile().exists()
                    || newJavaFile.getParent().toFile().mkdirs()) {
                    try {
                        ProbeRecord record = new ProbeRecord(visitor.getProbes(), visitor.getNonInitMap());
                        ProbeInjector probeInjector = new ProbeInjector(cu, source);
                        newSource = probeInjector.inject(visitor.getProbes(), newJavaFile, visitor.getNonInitMap());
                        lineMatchers.put(classId, probeInjector.getLineMatcher());
                        probedClasses.put(className, new ProbedClass(classId, source, record));
                    } catch (RuntimeException e) {
                        //The original class is used, as for a class which cannot be compiled with probes.
                        e.printStackTrace();
                        System.out.println("Probes left out - " + className);
                        Files.deleteIfExists(newJavaFile);
                    }
                }

                //Identify monitor targets, only if target_only is set.
                if(config.monitorTargetOnly())
                    identifyMonitorTargets(className, classId, newSource, visitor.getProbeNames());

            }
            //Compile probed classes.
            if(config.injectProbes) {
                compileProbedClasses(srcDir, classDir, lineMatchers);
            }
            FactManager.exportClassFacts(facts, config);
            JSONUtils.exportLineInfo(lineMatchers, config.lineInfoPath);
            if(config.monitorTargetOnly())
                JSONUtils.exportMonitorTargets(monitorTargets, config.monitorTargetPath);
        } catch (IOException e) {
            e.printStackTrace();
        }
        timer.setEnd();
        JSONUtils.exportExecutionTime(timer, config.execTimePath);
        System.out.println("Exec. Time - " + timer.getExecTimeStr());
    }

    /**
     * Compile the probed classes. If a class cannot be compiled, the probes of the statements with the errors are left
     * out (e.g., there is no type in Java code for the value). If this is not enough, the class is left out, and the
     * original class in the class path is used instead of it, so that the values in the other classes can still be
     * observed. Facts of source code do not depend on probes.
     */
    private void compileProbedClasses(Path srcDir, Path classDir, Map<String, LineMatcher> lineMatchers) throws IOException {
        while(!CodeUtils.getJavaFiles(srcDir.toFile()).isEmpty()) {
            Map<Path, Set<Integer>> failedFiles = new HashMap<>();
            if(CodeUtils.compileJavaFiles(srcDir, classDir, config.getTotalClassPathStr(), failedFiles))
                return;
            if(failedFiles.isEmpty())
                break;
            for(Path file : failedFiles.keySet()) {
                String path = srcDir.toAbsolutePath().normalize().relativize(file).toString();
                String className = path.substring(0, path.length() - ".java".length()).replace(File.separatorChar, '.');
                if(injectWithoutErrors(className, file, failedFiles.get(file), lineMatchers))
                    continue;
                System.out.println("Probes left out - " + className);
                Files.delete(file);
                lineMatchers.remove(probedClasses.get(className).classId());
            }
        }
        System.err.println("No class is probed. The dynamic analyzer runs the original classes.");
    }

    /**
     * Inject the probes of a class again, without the ones of the statements with compile errors.
     *
     * @param errorLines the lines of the errors in the probed class.
     * @return {@code false} if there is no probe to leave out.
     */
    private boolean injectWithoutErrors(String className, Path file, Set<Integer> errorLines, Map<String, LineMatcher> lineMatchers) {
        ProbedClass probed = probedClasses.get(className);
        Set<Integer> lines = new TreeSet<>();
        for(int line : errorLines)
            lines.add(lineMatchers.get(probed.classId()).getOriginalLine(line));
        try {
            CompilationUnit cu = CodeUtils.getCompilationUnit(probed.classId(), config.classPath, config.srcPath, probed.source());
            if(!probed.probes().removeProbes(lines, cu))
                return false;
            Map<Probe, VariableDeclarationFragment> nonInitMap = new HashMap<>();
            List<Probe> probes = probed.probes().createProbes(cu, nonInitMap);
            ProbeInjector probeInjector = new ProbeInjector(cu, probed.source());
            String newSource = probeInjector.inject(probes, file, nonInitMap);
            lineMatchers.put(probed.classId(), probeInjector.getLineMatcher());
            if(config.monitorTargetOnly())
                identifyMonitorTargets(className, probed.classId(), newSource, probed.probes().getNames());
        } catch (RuntimeException e) {
            e.printStackTrace();
            return false;
        }
        System.out.println("Probes left out at lines " + lines + " - " + className);
        return true;
    }

    private void identifyMonitorTargets(String className, String classId, String newSource, Set<String> probeNames) {
        if(newSource == null) {
            System.out.println("Probe injection wasn't successful. Skip identifying monitor targets.");
            return;
        }
        Map<Integer, Set<String>> targetMap = new HashMap<>();
        monitorTargets.put(className, targetMap);
        final CompilationUnit newCu = CodeUtils.getCompilationUnit(classId, config.classPath, config.srcPath, newSource);
        newCu.accept(new ASTVisitor() {
            @Override
            public boolean visit(Assignment node) {
                Expression lhs = node.getLeftHandSide();
                if(lhs instanceof SimpleName n) {
                    addToTargetMap(n);
                }
                return super.visit(node);
            }

            @Override
            public boolean visit(VariableDeclarationStatement node) {
                //Probes only have one fragment.
                if(node.fragments().size() == 1) {
                    VariableDeclarationFragment vdf = (VariableDeclarationFragment)node.fragments().get(0);
                    SimpleName n = vdf.getName();
                    addToTargetMap(n);
                }
                return super.visit(node);
            }

            private void addToTargetMap(SimpleName n) {
                if(probeNames.contains(n.getIdentifier())) {
                    int lineNum = CodeUtils.getStartLine(n, newCu);
                    targetMap.putIfAbsent(lineNum, new HashSet<>());
                    targetMap.get(lineNum).add(n.getIdentifier());
                }
            }
        });
    }

    private void deleteDirectory(Path directory) {
        if(directory.toFile().exists()) {
            try {
                Files.walk(directory)
                    .sorted(Comparator.reverseOrder())
                    .forEach(file -> {
                        try {
                            Files.delete(file);
                        } catch (IOException e) {
                            e.printStackTrace();
                        }
                });
            } catch (IOException e) {
                e.printStackTrace();
                fail();
            }
        }
    }

    public static void main(String[] args) {
        String configFilePath = "config.properties";
        if(args.length > 0) {
            configFilePath = args[0];
        }
        System.out.println("Getting configurations from "+configFilePath);
        StaticAnalyzer analyzer = new StaticAnalyzer(configFilePath);
        analyzer.run();
    }

    public String getClassId(String className) {
        String simpleLower = CodeUtils.camelToLower(CodeUtils.qualifiedToSimple(className));
        int index = 1;
        String classId = CodeUtils.createClassId(simpleLower, index++);
        while(facts.hasClassId(classId)) {
            classId = CodeUtils.createClassId(simpleLower, index++);
        }
        facts.addClassId(classId, className);
        return classId;
    }

    private List<NPETrace> traces = new ArrayList<>();

    /**
     * Marks every line of the methods on the failure trace as covered.
     * JaCoCo marks a line covered only when a probe after it runs, so the lines of a method left by
     * the exception (before the failing line in the same probe region) are reported as not covered,
     * although the failure trace shows that the method was running. Lines without bytecode (e.g., case labels)
     * are never covered either. Other code keeps its line coverage.
     */
    private void coverTraceMethods(String className, CompilationUnit cu) {
        Set<Integer> lines = traceLines(className);
        if(lines.isEmpty())
            return;
        cu.accept(new ASTVisitor() {
            @Override
            public boolean visit(MethodDeclaration node) {
                cover(node);
                return true;
            }
            @Override
            public boolean visit(Initializer node) {
                cover(node);
                return true;
            }
            private void cover(ASTNode node) {
                int start = cu.getLineNumber(node.getStartPosition());
                int end = cu.getLineNumber(node.getStartPosition() + node.getLength() - 1);
                if(lines.stream().anyMatch(l -> start <= l && l <= end)) {
                    for(int l = start; l <= end; l++)
                        config.coverage.addCoverage(className, l);
                }
            }
        });
    }

    //Lines of a class in stack traces.
    private Set<Integer> traceLines(String className) {
        Set<Integer> lines = new HashSet<>();
        for(NPETrace trace : traces) {
            for(StackTrace st : trace.traces) {
                if(CodeUtils.getIncludingClass(st.className).equals(className))
                    lines.add(st.lineNum);
            }
        }
        return lines;
    }

    private void loadTracesFromJSON() {
        traces = JSONUtils.loadTracesFromJSON(config.npeInfoPath);
        facts.addTraces(traces);
        updateMethodCallInfo(traces);
    }

    private void updateMethodCallInfo(List<NPETrace> traces) {
        for(NPETrace trace : traces) {
            List<StackTrace> list = trace.traces;
            for(int i=0; i<list.size(); i++) {
                StackTrace curr = list.get(i);
                if(!curr.isTarget || i == 0) {
                    StackTrace next = i+1 < list.size() ? list.get(i+1) : null;
                    //Add a throw predicate for methods called by a target method appeared in stack traces.
                    if(next != null && next.isTarget) {
                        methodMatchers.putIfAbsent(next.className, new MethodMatcher());
                        MethodMatcher matcher = methodMatchers.get(next.className);
                        //Use className as methodName for constructor <init>.
                        if(curr.methodName.equals("<init>")) {
                            String simpleClassName = curr.className.substring(curr.className.lastIndexOf('.')+1);
                            matcher.addMethodCallInfo(curr.className, simpleClassName, next.lineNum);
                        } else {
                            matcher.addMethodCallInfo(curr.className, curr.methodName, next.lineNum);
                        }
                    }
                }
            }
        }
    }
}
