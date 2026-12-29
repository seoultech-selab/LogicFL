package logicfl.utils;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

import logicfl.coverage.CoverageInfo;
import logicfl.coverage.TestInfo;

public class Configuration {

    public static final String K_SOURCE_PATH = "source.path";
    public static final String K_CLASS_PATH = "class.path";
    public static final String K_COVERAGE_INFO = "coverage.info";

    public static final String JUNIT4 = "junit4";
    public static final String JUNIT5 = "junit5";

    public static final String MONITOR_TRACE = "trace";
    public static final String MONITOR_COVERAGE = "coverage";
    /** Read values once, when the analyzed exception is thrown. */
    public static final String MONITOR_EXCEPTION = "exception";
    /** Read values whenever a target line (monitor.target) is reached. */
    public static final String MONITOR_LINE = "line";
    public static final String MONITOR_ALL_VISIBLE = "all_visible";
    public static final String MONITOR_TARGET_ONLY = "target_only";
    /** Fault kinds - which failures are analyzed. */
    public static final String FAULT_NPE = "npe";
    public static final String FAULT_OOB = "oob";
    /** Explicitly thrown standard exceptions rejecting an argument or a state (e.g., IllegalArgumentException). */
    public static final String FAULT_PRECOND = "precond";
    /** Type errors of objects: ClassCastException and ArrayStoreException. */
    public static final String FAULT_CAST = "cast";

    public CoverageInfo coverage;
    public String baseDir;
    public String outputDir;
    public String[] srcPath;
    public String[] classPath;
    public String classPathStr;
    public String jvm;
    public Path testsInfoPath;
    public String junitVersion;
    public String jacocoPath;
    public Path jacocoExecPath;
    public String targetPackagePrefix;
    public Path coverageInfoPath;
    public Path npeInfoPath;
    public Path flFactsPath;
    public Path codeFactsPath;
    /** Facts observed by the dynamic analyzer, apart from the static facts so that a localization can leave them out. */
    public Path dynamicFactsPath;
    public Path rulesPath;
    public boolean printDebugInfo;
    public TestInfo testsInfo;
    public Path rootCausePath;
    public Path lineInfoPath;
    public String monitorTarget;
    public String monitorPoint;
    public String monitorMethod;
    public boolean coveredOnly;
    public Path faultyLinesPath;
    public Path monitorTargetPath;
    public Path execTimePath;
    public String faultKind;
    /** Whether the static analyzer injects and compiles probes for the dynamic analyzer. */
    public boolean injectProbes;
    /** Whether the fault localizer uses the facts of the dynamic analyzer in addition to the static facts. */
    public boolean useDynamicFacts;
    public boolean dependenceFacts;
    //Also analyze the classes declaring methods and fields referenced in the methods of stack traces (one step).
    public boolean scopeCallees;
    //With covered.only, count all lines of the methods on the failure trace as covered (coverage.trace.methods).
    public boolean coverTraceMethods;
    //With covered.only, count the statements dominating each trace line in its method as covered (coverage.trace.dominators).
    public boolean coverTraceDominators;

    public Configuration(String filePath) {
        loadConfig(filePath);
    }

    public void loadConfig(String filePath) {
        try(FileInputStream fis = new FileInputStream(Paths.get(filePath).toFile())){
            Properties prop = new Properties();
            prop.load(fis);

            //Path
            baseDir = prop.getProperty("base.dir", "");
            outputDir = prop.getProperty("output.dir", ".");
            String srcPathStr = prop.getProperty(K_SOURCE_PATH, "");
            srcPath = srcPathStr != null ?
                    Arrays.stream(srcPathStr.split(File.pathSeparator))
                        .map(p -> baseDir + File.separator + p)
                        .toArray(String[]::new)
                    : new String[]{};
            CodeUtils.setSourcePaths(srcPath);
            classPathStr = prop.getProperty(K_CLASS_PATH, "");
            setClassPath(classPathStr);

            //Test and Coverage
            jvm = prop.getProperty("jvm", "/usr/bin/java");
            junitVersion = prop.getProperty("junit.version", JUNIT5);
            jacocoPath = prop.getProperty("jacoco.path", "jacocoagent.jar");
            jacocoExecPath = getOutputFilePath(prop.getProperty("jacoco.exec", "jacoco.exec"));
            testsInfoPath = getBaseDirFilePath(prop.getProperty("tests.info", "tests.json"));
            targetPackagePrefix = prop.getProperty("target.prefix", "");
            coverageInfoPath = getBaseDirFilePath(prop.getProperty(K_COVERAGE_INFO, "coverage.json"));
            loadCoverage();

            rulesPath = Paths.get(prop.getProperty("rules.pl", "npe-rules.pl"));

            //Output directory files.
            npeInfoPath = getOutputFilePath(prop.getProperty("npe.info.path", "npe.traces.json"));
            flFactsPath = getOutputFilePath(prop.getProperty("facts.pl", "logic-fl.pl"));
            codeFactsPath = getOutputFilePath(prop.getProperty("code.facts.pl", "code-facts.pl"));
            dynamicFactsPath = getOutputFilePath(prop.getProperty("dynamic.facts.pl", "dynamic-facts.pl"));
            rootCausePath = getOutputFilePath(prop.getProperty("root.cause", "root_cause.txt"));
            faultyLinesPath = getOutputFilePath(prop.getProperty("fault.loc", "fault_locs.txt"));
            lineInfoPath = getOutputFilePath(prop.getProperty("line.info", "line.info.json"));
            monitorTargetPath = getOutputFilePath(prop.getProperty("monitor.target.path", "monitor.targets.json"));
            execTimePath = getOutputFilePath(prop.getProperty("exec.time.path", "exec.time.json"));

            //Options
            printDebugInfo = Boolean.parseBoolean(prop.getProperty("print.debug.info", "false"));
            monitorTarget = prop.getProperty("monitor.target", MONITOR_TRACE);
            monitorPoint = prop.getProperty("monitor.point", MONITOR_EXCEPTION).trim().toLowerCase();
            monitorMethod = prop.getProperty("monitor.method", MONITOR_ALL_VISIBLE);
            coveredOnly = Boolean.parseBoolean(prop.getProperty("covered.only", "true"));
            faultKind = prop.getProperty("fault.kind", FAULT_NPE).trim().toLowerCase();
            injectProbes = Boolean.parseBoolean(prop.getProperty("inject.probes", "true"));
            useDynamicFacts = Boolean.parseBoolean(prop.getProperty("use.dynamic.facts", "true"));
            dependenceFacts = Boolean.parseBoolean(prop.getProperty("dependence.facts", "true"));
            scopeCallees = Boolean.parseBoolean(prop.getProperty("scope.callees", "false"));
            coverTraceMethods = Boolean.parseBoolean(prop.getProperty("coverage.trace.methods", "false"));
            coverTraceDominators = Boolean.parseBoolean(prop.getProperty("coverage.trace.dominators", "false"));
        }catch(IOException e) {
            System.out.println("Error while loading coverage information.");
            e.printStackTrace();
        }
    }

    public void loadCoverage() {
        coverage = JSONUtils.loadCoverage(coverageInfoPath);
    }

    public void setClassPath(String classPathStr) {
        List<String> classPathEntries = new ArrayList<>();
        if(classPathStr != null) {
            for(String entry : classPathStr.split(File.pathSeparator)) {
                if(entry.endsWith("*")) {
                    classPathEntries.addAll(getAllJars(entry.substring(0, entry.length()-1)));
                } else {
                    classPathEntries.add(entry);
                }
            }
        }
        classPath = classPathEntries.toArray(new String[classPathEntries.size()]);
    }

    public Path getBaseDirFilePath(String filePath) {
        Path path = Paths.get(filePath);
        if(path.isAbsolute() || path.startsWith(Paths.get(baseDir)))
            return path;
        return Paths.get(baseDir, filePath);
    }

    public Path getOutputFilePath(String filePath) {
        Path path = Paths.get(filePath);
        if(path.isAbsolute() || path.startsWith(Paths.get(baseDir)))
            return path;
        return Paths.get(baseDir, outputDir, filePath);
    }

    public String getTotalClassPathStr() {
        return String.join(File.pathSeparator, classPath);
    }

    public List<String> getAllJars(String path) {
        List<String> fileList = new ArrayList<>();
        File dir = new File(path);

        if (dir.exists() && dir.isDirectory()) {
            File[] files = dir.listFiles();
            if (files != null) {
                for (File file : files) {
                    if (file.isFile() && file.getName().toLowerCase().endsWith("jar")) {
                        fileList.add(file.getAbsolutePath());
                    }
                }
            }
        }

        return fileList;
    }

    public boolean monitorAllVisible() {
        return this.monitorMethod.equals(MONITOR_ALL_VISIBLE);
    }

    public boolean monitorTargetOnly() {
        return this.monitorMethod.equals(MONITOR_TARGET_ONLY);
    }

    public boolean monitorCoverage() {
        return this.monitorTarget.equals(MONITOR_COVERAGE);
    }

    public boolean monitorException() {
        return !this.monitorPoint.equals(MONITOR_LINE);
    }

    public void loadTestsInfo() {
        try {
            testsInfo = JSONUtils.loadTestsInfo(testsInfoPath);
        } catch (IOException e) {
            System.out.println("Cannot load test information from " + testsInfoPath);
            e.printStackTrace();
            System.exit(1);
        }
    }

    public boolean isOOB() {
        return FAULT_OOB.equals(faultKind);
    }

    public boolean isPrecond() {
        return FAULT_PRECOND.equals(faultKind);
    }

    public boolean isCast() {
        return FAULT_CAST.equals(faultKind);
    }

    /**
     * Simple names of the exceptions analyzed with fault.kind=cast: an object of a wrong runtime type
     * is cast (ClassCastException) or stored in an array (ArrayStoreException).
     */
    public static final java.util.Set<String> CAST_EXCEPTIONS = java.util.Set.of(
        "ClassCastException", "ArrayStoreException");

    /**
     * Simple names of the standard exceptions analyzed with fault.kind=precond.
     * They are thrown when an argument or the state of an object is rejected by a check
     * (in the code base or in a library), and include their subclasses in the JDK
     * (e.g., NumberFormatException is an IllegalArgumentException).
     */
    public static final java.util.Set<String> PRECOND_EXCEPTIONS = java.util.Set.of(
        "IllegalArgumentException", "NumberFormatException", "PatternSyntaxException",
        "IllegalFormatException", "UnknownFormatConversionException", "DateTimeException",
        "IllegalStateException", "UnsupportedOperationException", "ReadOnlyBufferException",
        "NoSuchElementException", "InputMismatchException", "ConcurrentModificationException");

    /** Whether a class is a target, i.e., whether its name starts with target.prefix or one of its prefixes. */
    public boolean isTarget(String className) {
        return isTarget(className, targetPackagePrefix);
    }

    /**
     * Whether the name of a class starts with one of the prefixes, which are separated by commas.
     * Every class is a target if there is no prefix.
     */
    public static boolean isTarget(String className, String prefixes) {
        if(prefixes.isBlank())
            return true;
        for(String prefix : prefixes.split(",")) {
            if(!prefix.isBlank() && className.startsWith(prefix.trim()))
                return true;
        }
        return false;
    }
}
