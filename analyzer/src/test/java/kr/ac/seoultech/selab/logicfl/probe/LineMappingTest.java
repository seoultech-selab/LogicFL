package kr.ac.seoultech.selab.logicfl.probe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.tools.ToolProvider;

import org.eclipse.jdt.core.dom.CompilationUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import logicfl.coverage.CoverageInfo;
import logicfl.logic.Facts;
import logicfl.probe.LineMatcher;
import logicfl.probe.NodeVisitor;
import logicfl.probe.ProbeInjector;
import logicfl.utils.CodeUtils;

/**
 * Every line of a probed class must be matched to its original line. In the code of a test, # is a call with its own
 * line number, n(line), and /*#* / a comment with it. The first line number written in a line of the probed class,
 * in one of them or in the name of a probe, is the expected original line.
 */
public class LineMappingTest {
    private static final String CLASS = "Shape";
    private static final Pattern LINE = Pattern.compile("\\bn\\((\\d+)\\)|/\\*(\\d+)\\*/|_(?:line|LINE)_(\\d+)");

    @TempDir
    Path dir;

    /** Check a class with the given members: with probes in all lines, in each single line, and from each line on. */
    private void check(String members) throws IOException {
        String code = "import java.util.*;\npublic class Shape {\nstatic int n(int i) { return i; }\nstatic boolean b(int i) { return i > 0; }\n"
            + "static Object o(Object... a) { return a; }\n" + members + "\n}\n";
        String[] lines = code.split("\n", -1);
        for(int i = 0; i < lines.length; i++)
            lines[i] = lines[i].replace("/*#*/", "/*" + (i + 1) + "*/").replace("#", "n(" + (i + 1) + ")");
        String source = String.join("\n", lines);
        Set<Integer> all = new TreeSet<>();
        for(int i = 6; i <= lines.length; i++)
            all.add(i);
        checkLines(source, all, true);
        checkLines(source.replace("\n", "\r\n"), all, true);
        for(int line : all) {
            checkLines(source, Set.of(line), false);
            Set<Integer> rest = new TreeSet<>(all);
            rest.removeIf(l -> l < line);
            checkLines(source, rest, false);
        }
    }

    private void checkLines(String source, Set<Integer> covered, boolean compile) throws IOException {
        Path src = Files.createDirectories(dir.resolve("src"));
        Files.writeString(src.resolve("Shape.java"), source);
        CompilationUnit cu = CodeUtils.getCompilationUnit("shape_1", new String[0], new String[] { src.toString() }, source);
        CoverageInfo coverage = new CoverageInfo();
        covered.forEach(line -> coverage.addCoverage(CLASS, line));
        NodeVisitor visitor = new NodeVisitor(CLASS, "shape_1", cu, coverage, new Facts(), true);
        cu.accept(visitor);
        Path out = Files.createDirectories(dir.resolve("out")).resolve("Shape.java");
        ProbeInjector injector = new ProbeInjector(cu, source);
        String probed = injector.inject(visitor.getProbes(), out, visitor.getNonInitMap());
        LineMatcher matcher = injector.getLineMatcher();
        if(compile)
            assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", dir.toString(), out.toString()), probed);

        List<String> wrong = new ArrayList<>();
        Set<Integer> found = new TreeSet<>();
        String[] probedLines = probed.split("\r?\n", -1);
        for(int i = 0; i < probedLines.length; i++) {
            Matcher m = LINE.matcher(probedLines[i]);
            if(!m.find())
                continue;
            int expected = Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3));
            found.add(expected);
            int actual = matcher.getOriginalLine(i + 1);
            if(expected != actual)
                wrong.add((i + 1) + " -> " + actual + ", not " + expected + ": " + probedLines[i].trim());
        }
        assertTrue(wrong.isEmpty(), "covered " + covered + "\n" + String.join("\n", wrong) + "\n" + probed);
        assertTrue(found.size() > 1);
    }

    @Test
    void testForWithEmptyBodyInSeveralLines() throws IOException {
        check("void m() {\nfor(int j = #, k = # + 1;\n j < # - k;\n j++, k += #) {}\nint a = #;\n\nint b = #;\n} /*#*/\nint c = #;");
    }

    @Test
    void testForHeaderInSeveralLines() throws IOException {
        check("void m(int x) {\nfor(int j = #;\n j < # && b(#);\n j += #) {\n x += #; /*#*/\n if(x > #)\n continue;\n x -= #;\n} /*#*/\nx = #;\n} /*#*/");
        check("void m(int x) {\nint i;\nfor(i = #,\n x = #;\n i < #;\n i++)\n x += #;\nx = #;\n} /*#*/");
    }

    @Test
    void testVoidLambda() throws IOException {
        check("static void run(Runnable r, int i) { r.run(); }\nstatic void v(int i) { }\n"
            + "void m(int x, List<Integer> l) {\nrun(() -> n(#), #);\nrun(() -> v(# + l.size()), #);\nrun(() -> l.add(#), #);\n"
            + "l.forEach(e -> l.forEach(f -> {\n v(e + f + #);\n}));\nl.forEach(e -> new ArrayList<>(#));\nint[] a = { # };\nl.forEach(e -> a[0]++);\n"
            + "l.forEach(e -> a[0] = e + #);\nl.removeIf(e -> b(e + #));\nx = #;\n} /*#*/");
    }

    @Test
    void testCallInForHeader() throws IOException {
        check("void v(int i) { }\nvoid m(int x) {\nfor(; x < #; v(x + #), n(x++))\n v(#);\nfor(n(x), n(#); x < #; n(x)) {\n x += #;\n}\nx = #;\n} /*#*/");
    }

    @Test
    void testAssignedInCondition() throws IOException {
        check("int m(int x) {\nint c;\nwhile(x < # && (c = n(x)) != #\n && c != # && c > x)\n x += #;\nString s, t;\n"
            + "if(b(x) || (s = \"\" + #).isEmpty()\n || (t = s + #).length() < s.length() || t.isEmpty())\n return #;\nx = #;\nreturn s.length() + t.length() + #;\n} /*#*/");
        check("int m(int x) {\nint c;\nif((c = n(x)) < # && b(#))\n return #;\njava.util.function.IntSupplier r = () -> c + #;\nreturn r.getAsInt() + #;\n} /*#*/");
    }

    @Test
    void testTypesWithoutName() throws IOException {
        check("static <T> T[] a(T[] a, T[] b) { return a; }\nvoid m(int x) {\n"
            + "Object[] y = a(new Integer[] { # }, new Long[] { 1L });\nint z = a(new Integer[] { # }, new String[] { }).length;\n"
            + "List l = (List) Arrays.asList(new StringBuilder(#), \"\" + #);\nz = Arrays.asList(1, \"\" + #).size();\n} /*#*/");
        check("void m(int x) {\nclass Local { int i = #; Local a() { return this; } }\nclass Box<T> { T t; Box<T> a() { return this; } }\n"
            + "int y = (new Local()).a().i + #;\nObject z = (new Box<Local>()).a().t;\ny = (new Object() { int k = #; }).hashCode() + #;\n} /*#*/");
    }

    /** Types in a subpackage, and classes of java.lang with the same name as a class in the package. */
    @Test
    void testTypesOfOtherPackages() throws IOException {
        Path src = dir.resolve("src");
        write(src.resolve("p/ClassLoader.java"), "package p;\npublic class ClassLoader { }\n");
        write(src.resolve("p/sub/Box.java"), "package p.sub;\npublic class Box<T> {\npublic T t;\npublic Box<T> next() { return this; }\n}\n");
        write(src.resolve("p/sub/Boxes.java"), "package p.sub;\npublic class Boxes {\npublic static Box<String> make() { return new Box<>(); }\n}\n");
        String source = "package p;\nimport p.sub.Boxes;\npublic class Shape {\nObject m() {\nObject o = getClass().getClassLoader().getParent();\n"
            + "return o == null ? Boxes.make().next().next().t : Thread.currentThread().getState().name();\n}\n}\n";
        write(src.resolve("p/Shape.java"), source);
        CompilationUnit cu = CodeUtils.getCompilationUnit("shape_1", new String[0], new String[] { src.toString() }, source);
        CoverageInfo coverage = new CoverageInfo();
        for(int line = 4; line < 8; line++)
            coverage.addCoverage("p.Shape", line);
        NodeVisitor visitor = new NodeVisitor("p.Shape", "shape_1", cu, coverage, new Facts(), true);
        cu.accept(visitor);
        Path out = Files.createDirectories(dir.resolve("out/p")).resolve("Shape.java");
        String probed = new ProbeInjector(cu, source).inject(visitor.getProbes(), out, visitor.getNonInitMap());
        assertTrue(probed.contains("_line_6"), probed);
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", dir.toString(),
            "-sourcepath", src.toString(), out.toString()), probed);
    }

    private static void write(Path file, String source) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, source);
    }

    @Test
    void testFinalLoopVariable() throws IOException {
        check("void m(int x) {\nfor(final int i = #, j = i + #;\n x < i + j; x++) {\n x += #;\n}\nfor(final int[] y = new int[] { # }; x < y[0]; x++)\n x += #;\nx = #;\n} /*#*/");
        check("void m(int x) {\nfor(final int i = #;\n x < i; x++) {\n java.util.function.IntSupplier r = () -> n(i);\n x += #;\n}\nfor(final int i = #; x < i; x++) {\n x += o(new Object() { int k = i; }).hashCode();\n}\nx = #;\n} /*#*/");
    }

    @Test
    void testWhileAndDo() throws IOException {
        check("void m(int x) {\nwhile(x < #\n && b(#)) {\n x += #;\n} /*#*/\nx = #;\nwhile(x++ < #) {}\nx = #;\nwhile(b(#))\n x += #;\nx = #;\n} /*#*/");
        check("void m(int x) {\ndo {\n x += #;\n if(x == #)\n continue;\n x += #;\n} while(x < #\n && b(#));\nx = #;\ndo {} while(x-- > #);\nx = #;\n} /*#*/");
        check("void m(int x) {\nif(b(#))\n do\n  x += #;\n while(x < #);\nelse\n x = #;\nx = #;\n} /*#*/");
    }

    @Test
    void testLabeledLoop() throws IOException {
        check("void m(int x) {\nouter:\nwhile(x < #) {\n for(int i = #;\n  i < #; i++) {\n  if(b(#))\n   continue outer;\n  x += #;\n }\n} /*#*/\nx = #;\n} /*#*/");
    }

    @Test
    void testStatementInSeveralLines() throws IOException {
        check("int m(int x) {\nx = # +\n #\n + #;\nx = #;\nif(b(# +\n #) &&\n b(#)) {\n x = #;\n} /*#*/\nreturn x +\n # +\n #;\n} /*#*/\nint c = #;");
    }

    @Test
    void testFieldInitializerInSeveralLines() throws IOException {
        check("static final Object F = o(#,\n o(#),\n #);\nint c = #;\nint[] d = {\n #,\n #\n};\nvoid m(int x) {\nx = #;\n} /*#*/");
    }

    @Test
    void testAnonymousClass() throws IOException {
        check("Object f = new Object() {\n int g = #;\n public int hashCode() {\n  int x = # +\n   #;\n  return x + #;\n } /*#*/\n}; /*#*/\nint c = #;\n"
            + "Object m(int x) {\nObject r = o(#, new Object() {\n public int hashCode() {\n  int y = #;\n  return # +\n   y;\n } /*#*/\n});\nx = #;\nreturn r;\n} /*#*/");
    }

    /** The probes of the arguments after an anonymous class or a lambda do not belong to its body. */
    @Test
    void testArgumentAfterAnonymousClass() throws IOException {
        check("Object m(int x) {\nObject r = o(#, new Object() {\n public int hashCode() {\n  int y = #;\n  return # + y;\n } /*#*/\n}, #,\n o(#));\nx = #;\nreturn r;\n} /*#*/");
        check("static int f(java.util.function.IntUnaryOperator g, int i, java.util.function.IntUnaryOperator h, int j) { return g.applyAsInt(i) + h.applyAsInt(j); }\n"
            + "int m(int x) {\nx = f(i -> {\n int y = #;\n return # + y;\n}, #, i -> i + #,\n #);\nreturn b(#) ? f(i -> i + #, #, i -> {\n  return # + i;\n }, #) : #;\n} /*#*/");
    }

    @Test
    void testLambda() throws IOException {
        check("void m(int x) {\nComparator<String> c = (p, q) ->\n p.length() + # -\n q.length();\nx = #;\nRunnable r = () -> {\n int y = #;\n y = y + # +\n  #;\n}; /*#*/\nx = #;\n} /*#*/");
    }

    @Test
    void testBranchWithoutBlock() throws IOException {
        check("int m(int x) {\nif(x > #)\n x = # +\n  #;\nelse if(x < #)\n x = #;\nelse\n throw new IllegalStateException(\"\" + #\n  + #);\nx = #;\nfor(int i : new int[] { #,\n # })\n x += i + #;\nreturn #;\n} /*#*/\nint c = #;");
        check("int m(int x) {\nif(x > #) {\n x = #;\n} else {\n x = # +\n  #;\n} /*#*/\nif(b(#))\n while(x > #)\n  x -= #;\nreturn #;\n} /*#*/");
    }

    @Test
    void testArrayCreation() throws IOException {
        check("void m(int x) {\nif(b(#))\n for(int i = 0; i < x; i++) {\n  int[][] y = new int[#\n   + #][];\n  y[#] = new int[] { #,\n   # };\n }\nx = new int[#][#].length;\n} /*#*/");
    }

    @Test
    void testSwitchAndTry() throws IOException {
        check("int m(int x) {\nswitch(x + #) {\ncase 1:\n x = # +\n  #;\n break;\ncase 2: x = #; break;\ndefault:\n x = #;\n} /*#*/\ntry {\n x = #;\n} catch(RuntimeException e) {\n x = e.hashCode() + #;\n} finally {\n x = #;\n} /*#*/\nsynchronized(this) {\n x = #;\n}\nreturn #;\n} /*#*/");
    }

    @Test
    void testConditionalOperands() throws IOException {
        check("int m(int x) {\nx = b(#) ?\n # + 1 :\n # + 2;\nboolean a = b(#)\n || b(#)\n || b(#);\nx = #;\nreturn a ? # :\n #;\n} /*#*/");
    }

    @Test
    void testUninitializedVariableAndSeveralStatementsInLine() throws IOException {
        check("int m(int x) {\nint y,\n z = #;\ny = #; x = y + #;\nx = #; if(b(#)) { x = #; }\n\n// comment /*#*/\n\nreturn x + y + z + #;\n} /*#*/");
    }

    /** Lines of code without any line number: ends of blocks, blank lines, and comments. */
    @Test
    void testOtherUnchangedLines() throws IOException {
        String source = "public class Shape {\n    int f(String s) {\n\n        // first\n        int x = s.length();\n\n"
            + "        /* second\n         * third\n         */\n        if(x > 1) {\n            x = s.length();\n        }\n        return x;\n    }\n\n    // end\n}\n";
        Path src = Files.createDirectories(dir.resolve("src"));
        Files.writeString(src.resolve("Shape.java"), source);
        CompilationUnit cu = CodeUtils.getCompilationUnit("shape_1", new String[0], new String[] { src.toString() }, source);
        CoverageInfo coverage = new CoverageInfo();
        for(int line = 1; line < source.split("\n").length; line++)
            coverage.addCoverage(CLASS, line);
        NodeVisitor visitor = new NodeVisitor(CLASS, "shape_1", cu, coverage, new Facts(), true);
        cu.accept(visitor);
        ProbeInjector injector = new ProbeInjector(cu, source);
        String[] probed = injector.inject(visitor.getProbes(), dir.resolve("Shape.java"), visitor.getNonInitMap()).split("\n", -1);
        String[] lines = source.split("\n", -1);
        assertTrue(probed.length > lines.length);
        for(int i = 0; i < probed.length - 1; i++) {
            int line = injector.getLineMatcher().getOriginalLine(i + 1);
            if(!probed[i].contains("_line_") && !probed[i].contains("PROBE_"))
                assertEquals(lines[line - 1].trim(), probed[i].trim(), "line " + (i + 1));
        }
        assertEquals(lines.length - 1, injector.getLineMatcher().getOriginalLine(probed.length - 1));
    }
}
