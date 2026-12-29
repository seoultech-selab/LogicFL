package logicfl.utils;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaCompiler.CompilationTask;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTParser;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.BooleanLiteral;
import org.eclipse.jdt.core.dom.CharacterLiteral;
import org.eclipse.jdt.core.dom.ChildListPropertyDescriptor;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.LambdaExpression;
import org.eclipse.jdt.core.dom.Expression;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.NullLiteral;
import org.eclipse.jdt.core.dom.NumberLiteral;
import org.eclipse.jdt.core.dom.ParameterizedType;
import org.eclipse.jdt.core.dom.PrimitiveType;
import org.eclipse.jdt.core.dom.QualifiedType;
import org.eclipse.jdt.core.dom.Statement;
import org.eclipse.jdt.core.dom.StringLiteral;
import org.eclipse.jdt.core.dom.StructuralPropertyDescriptor;
import org.eclipse.jdt.core.dom.Type;
import org.eclipse.jdt.core.dom.WildcardType;
import org.eclipse.jdt.core.dom.rewrite.ASTRewrite;
import org.eclipse.jdt.core.dom.rewrite.ListRewrite;

import logicfl.logic.codefacts.Range;
import logicfl.probe.TreePath;

public class CodeUtils {

    public static final int JAVA_LEVEL = AST.getJLSLatest();
    public static final String JAVA_VERSION = JavaCore.latestSupportedJavaVersion();
    public static final String NAME_KEY_DELIM = "#";
    private static Pattern pCamelCase = Pattern.compile("([a-z_]*)([_A-Z0-9]+[_a-z0-9]*)");
    private static Pattern pJavaLangSubPkgClasses = Pattern.compile("java\\.lang\\.(.+)\\.(.*)");

    public static CompilationUnit getCompilationUnit(String unitName, String[] classPath, String[] sourcePath, String source) {
        ASTParser parser = ASTParser.newParser(JAVA_LEVEL);
        parser.setKind(ASTParser.K_COMPILATION_UNIT);
        Map<String, String> options = JavaCore.getOptions();
        JavaCore.setComplianceOptions(JAVA_VERSION, options);
        parser.setCompilerOptions(options);
        parser.setEnvironment(parserClassPath(classPath), sourcePath, null, true);
        parser.setUnitName(unitName);
        parser.setResolveBindings(true);
        //Recover bindings with missing types (e.g., libraries not in the class path).
        parser.setBindingsRecovery(true);
        parser.setSource(source.toCharArray());
        CompilationUnit cu = (CompilationUnit) parser.createAST(null);

        return cu;
    }

    private static final Map<String, Boolean> splitJars = new java.util.concurrent.ConcurrentHashMap<>();
    private static Set<String> systemPackages;

    /**
     * The class path for the JDT parser, without jars holding classes in packages of the JDK's system modules
     * (e.g. xml-apis or stax-api with javax.xml.*, org.w3c.dom): such a split package leaves the types of the
     * package unresolved for JDT (neither the JDK's nor the jar's), and probes then get wrong type names.
     * The JDK provides those APIs; the compilation of the probed classes keeps the full class path.
     */
    public static String[] parserClassPath(String[] classPath) {
        if(classPath == null)
            return null;
        List<String> res = new ArrayList<>();
        for(String entry : classPath) {
            if(entry != null && entry.endsWith(".jar") && splitsSystemPackage(entry))
                continue;
            res.add(entry);
        }
        return res.toArray(new String[0]);
    }

    private static synchronized Set<String> systemPackages() {
        if(systemPackages == null) {
            Set<String> pkgs = new java.util.HashSet<>();
            for(java.lang.module.ModuleReference ref : java.lang.module.ModuleFinder.ofSystem().findAll())
                pkgs.addAll(ref.descriptor().packages());
            systemPackages = pkgs;
        }
        return systemPackages;
    }

    public static boolean splitsSystemPackage(String jarPath) {
        return splitJars.computeIfAbsent(jarPath, path -> {
            File file = new File(path);
            if(!file.isFile())
                return false;
            Set<String> sys = systemPackages();
            try(java.util.zip.ZipFile zip = new java.util.zip.ZipFile(file)) {
                java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = zip.entries();
                while(entries.hasMoreElements()) {
                    String name = entries.nextElement().getName();
                    int i = name.lastIndexOf('/');
                    if(name.endsWith(".class") && i > 0 && !name.startsWith("META-INF/")
                        && sys.contains(name.substring(0, i).replace('/', '.'))) {
                        System.out.println("Left out of the parser class path (classes in JDK package "
                            + name.substring(0, i).replace('/', '.') + "): " + path);
                        return true;
                    }
                }
            } catch(IOException e) {
                return false;
            }
            return false;
        });
    }

    public static CompilationUnit getCompilationUnit(String source) {
        ASTParser parser = ASTParser.newParser(JAVA_LEVEL);
        parser.setKind(ASTParser.K_COMPILATION_UNIT);
        Map<String, String> options = JavaCore.getOptions();
        JavaCore.setComplianceOptions(JAVA_VERSION, options);
        parser.setCompilerOptions(options);
        parser.setSource(source.toCharArray());
        CompilationUnit cu = (CompilationUnit) parser.createAST(null);

        return cu;
    }

    public static String getSource(String className, String srcPath) throws IOException {
        return getSource(className, new String[]{ srcPath });
    }

    public static String getSource(String className, String[] srcPaths) throws IOException {
        String filePath = CodeUtils.qualifiedToPath(className, ".java");
        String source = null;
        //Use a file found from a directory in the order of the source path configuration.
        for(String sourcePath : srcPaths) {
            Path srcFile = Paths.get(sourcePath, filePath);
            if(srcFile.toFile().exists())
                source = Files.readString(srcFile);
        }
        return source;
    }

    public static String getMethodCode(String className, String methodName, String[] srcPaths) {
        return getMethodCode(className, methodName, -1, srcPaths);
    }

    public static String getMethodCode(String className, String methodName, int lineNum, String[] srcPaths) {
        Map<String, String> methodCode = new HashMap<>();
        try {
            String source = CodeUtils.getSource(getIncludingClass(className), srcPaths);
            if(source == null) {
                throw new IOException("Cannot read source code of " + className + " from " + Arrays.toString(srcPaths));
            }
            CompilationUnit cu = CodeUtils.getCompilationUnit(source);            
            cu.accept(new ASTVisitor() {
                @Override
                public boolean visit(MethodDeclaration node) {
                    if(node.getName().getIdentifier().equals(methodName)) {
                        if(lineNum < 0 ||
                            lineNum >= getStartLine(node, cu) && lineNum <= getEndLine(node, cu)) {
                            methodCode.put(methodName, node.toString());
                        }                        
                    }
                    return false;
                }
            });
        } catch (IOException e) {
            e.printStackTrace();
        }
        return methodCode.get(methodName);
    }

    public static String getMethodSignature(IMethodBinding mb) {
        mb = mb.getMethodDeclaration();
        if(mb != null) {
            StringBuffer sb = new StringBuffer();
            sb.append(mb.getName());
            sb.append("(");
            for(ITypeBinding param : mb.getParameterTypes()) {
                sb.append(getStrippedClass(param.getQualifiedName()));
                sb.append(",");
            }
            sb.append(")");
            return sb.toString();
        }
        return null;
    }

    public static String getMethodKey(IMethodBinding mb) {
        mb = mb.getMethodDeclaration();
        if(mb != null) {
            StringBuffer sb = new StringBuffer();
            ITypeBinding declType = mb.getDeclaringClass();
            sb.append(declType != null ? getStrippedClass(declType.getQualifiedName()) : "unknown");
            sb.append(";");
            sb.append(getMethodSignature(mb));
            return sb.toString();
        }
        return null;
    }

    public static String getVariableKey(IVariableBinding vb) {
        //Consider fields only at the momment.
        if(vb != null && vb.isField()) {
            StringBuffer sb = new StringBuffer();
            ITypeBinding declType = vb.getDeclaringClass();
            sb.append(declType != null ? getStrippedClass(declType.getQualifiedName()) : "unknown");
            sb.append(";");
            sb.append(vb.getName());
            return sb.toString();
        }
        return null;
    }

    public static String getTypeName(int type) {
        return type == -1 ? "root" : ASTNode.nodeClassForType(type).getSimpleName();
    }

    public static String camelToLower(String className) {
        List<String> words = new ArrayList<>();
        int index = className.lastIndexOf('.');
        if(index >= 0) {
            String[] packages = className.substring(0, index).split("\\.");
            words.addAll(Arrays.asList(packages));
            className = className.substring(index+1);
        }
        Matcher m = pCamelCase.matcher(className);
        while(m.find()){
            if(m.group(1).length() > 0) {
                words.add(m.group(1));
            }
            words.add(m.group(2).toLowerCase());
        }
        return words.size() > 0 ? String.join("_", words) : className;
    }

    public static String qualifiedToSimple(String qualifiedName) {
        int index = qualifiedName.lastIndexOf('.');
        return index > 0 && index < qualifiedName.length()-1 ?
            qualifiedName.substring(index+1) : qualifiedName;
    }

    public static String getPackageFromQualified(String qualifiedName) {
        int index = qualifiedName.lastIndexOf('.');
        return index > 0 && index < qualifiedName.length()-1 ?
            qualifiedName.substring(0, index) : null;
    }

    public static String qualifiedToPath(String qulifiedName) {
        return qulifiedName.replaceAll("\\.", File.separator);
    }

    public static String qualifiedToPath(String qulifiedName, String extension) {
        return qulifiedName.replaceAll("\\.", File.separator) + extension;
    }

    public static String pathToQualified(String filePath) {
        return pathToQualified(filePath, true);
    }

    public static String pathToQualified(String filePath, boolean hasExtension) {
        int index = filePath.lastIndexOf('.');
        String qualified = hasExtension && index > 0 ? filePath.substring(0, index) : filePath;
        return qualified.replaceAll("\\/", "\\.");
    }

    public static String createClassId(String simpleLower, int index) {
        return simpleLower + "_" + index;
    }

    // Source folders of the analyzed project, set by Configuration. With them a '$' that belongs to a top-level class
    // name (Gson's $Gson$Types in $Gson$Types.java) is told apart from the separator of a nested class.
    private static String[] sourcePaths = new String[0];
    private static final java.util.Map<String, String> includingClassCache = new java.util.concurrent.ConcurrentHashMap<>();

    public static void setSourcePaths(String[] paths) {
        sourcePaths = paths == null ? new String[0] : paths;
        includingClassCache.clear();
    }

    public static String getIncludingClass(String className) {
        if(className.indexOf('$') < 0) return className;
        return includingClassCache.computeIfAbsent(className, CodeUtils::findIncludingClass);
    }

    // The top-level class of a class from its source file name as the class file records it (JaCoCo, JDI): the name
    // up to the source file's name when the class is that file's class or nested in it; else getIncludingClass.
    public static String getIncludingClass(String className, String sourceFileName) {
        if(sourceFileName != null && sourceFileName.endsWith(".java")) {
            int dot = className.lastIndexOf('.');
            String top = className.substring(0, dot + 1) + sourceFileName.substring(0, sourceFileName.length() - 5);
            if(className.equals(top) || className.startsWith(top + "$")) return top;
        }
        return getIncludingClass(className);
    }

    // The longest prefix of the name ending before a '$' (or the whole name) whose source file exists in the source
    // folders; else, as before, the name up to its first '$'.
    private static String findIncludingClass(String className) {
        int start = className.lastIndexOf('.') + 1;
        int end = className.length();
        while(end > start) {
            String top = className.substring(0, end);
            String file = top.replace('.', java.io.File.separatorChar) + ".java";
            for(String root : sourcePaths) {
                if(java.nio.file.Files.isRegularFile(java.nio.file.Paths.get(root, file))) return top;
            }
            end = className.lastIndexOf('$', end - 1);
        }
        return className.substring(0, className.indexOf('$'));
    }

    public static Statement getEnclosingStatement(ASTNode node) {
        ASTNode parent = node.getParent();
        while(parent != null && !(parent instanceof Statement)) {
            parent = parent.getParent();
        }
        return (Statement)parent;
    }

    public static ListRewrite getListRewrite(ASTRewrite rewrite, ASTNode loc) {
        ASTNode parent = loc.getParent();
        if(loc.getLocationInParent() instanceof ChildListPropertyDescriptor desc)
            return rewrite.getListRewrite(parent, desc);
        return null;
    }

    public static Type getTypeNode(AST ast, ITypeBinding binding) {
        return getTypeNode(ast, binding, null, null, null);
    }

    @SuppressWarnings("unchecked")
    public static Type getTypeNode(AST ast, ITypeBinding binding, String packageName, Set<String> importedClasses, Set<String> missingClasses) {
        return getTypeNode(ast, binding, packageName, importedClasses, missingClasses, null);
    }

    /**
     * boundTypes: qualified names of the types that the compilation unit refers to by simple name (declared,
     * same-package and imported types). A type with the same simple name as one of them is not imported (the import
     * would clash or change what the simple name means) but written with its qualified name.
     */
    @SuppressWarnings("unchecked")
    public static Type getTypeNode(AST ast, ITypeBinding binding, String packageName, Set<String> importedClasses, Set<String> missingClasses, Set<String> boundTypes) {
        if (binding == null) {
            return ast.newSimpleType(ast.newName("java.lang.Object"));
        }

        if (binding.isPrimitive()) {
            return ast.newPrimitiveType(PrimitiveType.toCode(binding.getName()));
        }

        if (binding.isArray()) {
            Type elementType = getTypeNode(ast, binding.getElementType(), packageName, importedClasses, missingClasses, boundTypes);
            return ast.newArrayType(elementType, binding.getDimensions());
        }

        if (binding.isWildcardType()) {
            WildcardType wildcardType = ast.newWildcardType();
            ITypeBinding bound = binding.getBound();
            if (bound != null) {
                Type boundType = getTypeNode(ast, bound, packageName, importedClasses, missingClasses, boundTypes);
                if(!(boundType instanceof WildcardType wt) || wt.getBound() != null) {
                    wildcardType.setBound(boundType, binding.isUpperbound());
                }
            }
            return wildcardType;
        }

        if (binding.isCapture()) {
            return getTypeNode(ast, binding.getWildcard(), packageName, importedClasses, missingClasses, boundTypes);
        }

        if (binding.isIntersectionType()) {
            //A variable or a type argument cannot have an intersection type: use its class, or the first interface.
            ITypeBinding type = null;
            for (ITypeBinding bound : binding.getTypeBounds()) {
                if(type == null || type.isInterface() && bound.isClass() || isObject(type))
                    type = isObject(bound) && type != null ? type : bound;
            }
            return getTypeNode(ast, type, packageName, importedClasses, missingClasses, boundTypes);
        }

        //An anonymous class has no name: use its super type.
        if (binding.isAnonymous()) {
            ITypeBinding[] interfaces = binding.getInterfaces();
            return getTypeNode(ast, interfaces.length > 0 ? interfaces[0] : binding.getSuperclass(),
                packageName, importedClasses, missingClasses, boundTypes);
        }

        if (binding.isParameterizedType() || binding.isGenericType()) {
            ITypeBinding erasureBinding = binding.getErasure();
            //A class declared in a method has only a simple name.
            boolean isQualified = erasureBinding.isNested() && !erasureBinding.isLocal();
            if(!erasureBinding.isTypeVariable() && !erasureBinding.isLocal())
                isQualified |= checkMissingImport(erasureBinding.getQualifiedName(), packageName, importedClasses, missingClasses, boundTypes);
            String erasureTypeName = isQualified ? erasureBinding.getQualifiedName() : erasureBinding.getName();
            Type erasure = null;
            //An inner class of a generic class needs the type arguments of both classes: Outer<K>.Inner<T>.
            if(isInnerClass(erasureBinding)) {
                Type outer = getTypeNode(ast, binding.getDeclaringClass(), packageName, importedClasses, missingClasses, boundTypes);
                if(outer instanceof ParameterizedType || outer instanceof QualifiedType)
                    erasure = ast.newQualifiedType(outer, ast.newSimpleName(erasureBinding.getName()));
            }
            if(erasure == null)
                erasure = ast.newSimpleType(ast.newName(erasureTypeName));
            ParameterizedType parameterizedType = ast.newParameterizedType(erasure);
            ITypeBinding[] arguments = binding.isGenericType() ? binding.getTypeParameters() : binding.getTypeArguments();
            for (ITypeBinding typeArg : arguments) {
                Type arg = getTypeNode(ast, typeArg, packageName, importedClasses, missingClasses, boundTypes);
                if(hasCapturedParameter(typeArg)) {
                    WildcardType wildcardType = ast.newWildcardType();
                    wildcardType.setBound(arg);
                    arg = wildcardType;
                }
                parameterizedType.typeArguments().add(arg);
            }
            return parameterizedType;
        }

        // Member type of a parameterized type, e.g. AbstractPatriciaTrie<K,V>.PrefixRangeEntrySet: its qualified
        // name has type arguments, which ast.newName() rejects. Build Outer<K,V>.Inner as a qualified type.
        if(binding.isMember() && binding.getDeclaringClass() != null
            && binding.getQualifiedName().contains("<")) {
            Type outer = getTypeNode(ast, binding.getDeclaringClass(), packageName, importedClasses, missingClasses, boundTypes);
            if(outer instanceof ParameterizedType)
                return ast.newQualifiedType(outer, ast.newSimpleName(binding.getName()));
            if(outer instanceof org.eclipse.jdt.core.dom.SimpleType st)
                return ast.newSimpleType(ast.newName(st.getName().getFullyQualifiedName() + "." + binding.getName()));
        }

        // Qualified Types and Simple Types
        String qualifiedName = binding.getQualifiedName();
        boolean isSkipped = false;
        if(!binding.isTypeVariable() && !binding.isLocal())
            isSkipped = checkMissingImport(qualifiedName, packageName, importedClasses, missingClasses, boundTypes);
        if (isSkipped || qualifiedName.contains(".") && !isJavaLangPackage(qualifiedName)) {
            return ast.newSimpleType(ast.newName(qualifiedName));
        } else {
            return ast.newSimpleType(ast.newSimpleName(binding.getName()));
        }
    }

    /** Whether the method of a lambda expression has no result: its body is a statement, e.g., x -> list.add(x). */
    public static boolean isVoid(LambdaExpression lambda) {
        ITypeBinding type = lambda.resolveTypeBinding();
        IMethodBinding method = type == null ? null : type.getFunctionalInterfaceMethod();
        if(method != null)
            return "void".equals(method.getReturnType().getName());
        ITypeBinding body = lambda.getBody() instanceof Expression e ? e.resolveTypeBinding() : null;
        return body != null && "void".equals(body.getName());
    }

    /** Whether the class is a member of another class and not static, so that it can use the type parameters of that class. */
    private static boolean isInnerClass(ITypeBinding tb) {
        return tb.isMember() && tb.isClass() && !Modifier.isStatic(tb.getModifiers())
            && tb.getDeclaringClass() != null && !tb.getDeclaringClass().isInterface();
    }

    private static boolean isObject(ITypeBinding tb) {
        return "java.lang.Object".equals(tb.getQualifiedName());
    }

    private static boolean hasCapturedParameter(ITypeBinding tb) {
        if(tb.isParameterizedType()) {
            for(ITypeBinding typeArg : tb.getTypeArguments()) {
                if(typeArg.isCapture() || hasCapturedParameter(typeArg))
                    return true;
            }
        }
        return false;
    }

    /** Whether the type has to be written with its qualified name. If not, it is added to the missing imports if needed. */
    private static boolean checkMissingImport(String qualifiedName, String packageName, Set<String> importedClasses,
            Set<String> missingClasses, Set<String> boundTypes) {
        //The package can have a class with the same name, e.g., ClassLoader, if the simple name is not used.
        if(boundTypes != null && qualifiedName != null && isJavaLangPackage(qualifiedName)
            && !boundTypes.contains(qualifiedName))
            return true;
        if(boundTypes != null && qualifiedName != null && !isJavaLangPackage(qualifiedName)
            && !boundTypes.contains(qualifiedName)) {
            String simple = "." + qualifiedToSimple(qualifiedName);
            for(String bound : boundTypes) {
                //Another type with this simple name is in use: write the qualified name, no import.
                if(bound.endsWith(simple))
                    return true;
            }
        }
        return checkMissingImport(qualifiedName, packageName, importedClasses, missingClasses);
    }

    private static boolean checkMissingImport(String qualifiedName, String packageName, Set<String> importedClasses,
            Set<String> missingClasses) {
        if(importedClasses != null && missingClasses != null && qualifiedName != null
            && !isInPackage(qualifiedName, packageName)
            && !isJavaLangPackage(qualifiedName)
            && !importedClasses.contains(qualifiedName)) {
            String className = qualifiedToSimple(qualifiedName);
            for(String importedClass : importedClasses) {
                //Ignore identical class name.
                if(importedClass.endsWith("."+className))
                    return true;
            }
            missingClasses.add(qualifiedName);
            importedClasses.add(qualifiedName);
        }
        return false;
    }

    /** Whether a class is in the package, not in one of its subpackages (their names start with a lower case letter). */
    private static boolean isInPackage(String qualifiedName, String packageName) {
        if(packageName == null)
            return !qualifiedName.contains(".");
        int start = packageName.length() + 1;
        return qualifiedName.startsWith(packageName + ".") && start < qualifiedName.length()
            && !Character.isLowerCase(qualifiedName.charAt(start));
    }

    public static boolean isJavaLangPackage(String qualifiedName) {
        if(qualifiedName.startsWith("java.lang")) {
            Matcher m = pJavaLangSubPkgClasses.matcher(qualifiedName);
            return !m.matches();
        }
        return false;
    }

    public static boolean compileJavaFiles(Path sourceDirectory, Path outputDirectory, String classPath) {
        return compileJavaFiles(sourceDirectory, outputDirectory, classPath, new HashMap<>());
    }

    /**
     * @param failedFiles the source files with compile errors are added to this map, with the lines of the errors.
     */
    public static boolean compileJavaFiles(Path sourceDirectory, Path outputDirectory, String classPath,
            Map<Path, Set<Integer>> failedFiles) {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        StandardJavaFileManager fileManager = compiler.getStandardFileManager(diagnostics, null, null);
        boolean success = false;

        try {
            // Create a list of all .java files in the source directory and its sub-directories
            List<File> javaFiles = getJavaFiles(sourceDirectory.toFile());

            // Prepare the compilation task
            Iterable<? extends JavaFileObject> compilationUnits = fileManager.getJavaFileObjectsFromFiles(javaFiles);
            List<String> options = new ArrayList<>(Arrays.asList("-cp", classPath, "-g", "-d", outputDirectory.toString()));
            //-Dlogicfl.compile.release=8: compile the probed classes against the Java 8 API (as Defects4J builds
            //them), e.g. JDK 21+ SequencedMap.firstEntry() clashes with package-private firstEntry() in old code.
            String release = System.getProperty("logicfl.compile.release");
            if(release != null && !release.isBlank())
                options.addAll(Arrays.asList("--release", release.trim(), "-nowarn", "-Xlint:-options"));
            CompilationTask task = compiler.getTask(null, fileManager, diagnostics, options, null, compilationUnits);

            // Compile the source code
            success = task.call();

            if (success) {
                System.out.println("Compilation successful!");
            } else {
                System.out.println("Compilation failed!");
                for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
                    if(diagnostic.getSource() != null) {
                        if(diagnostic.getKind() == Diagnostic.Kind.ERROR)
                            failedFiles.computeIfAbsent(Path.of(diagnostic.getSource().toUri()).toAbsolutePath().normalize(),
                                k -> new TreeSet<>()).add((int)diagnostic.getLineNumber());
                        System.err.println(diagnostic.getSource().getName());
                        System.err.println(diagnostic.getMessage(null));
                        System.err.println("Line:"+diagnostic.getLineNumber());
                    }
                }
            }

            fileManager.close();
        } catch (IOException e) {
            e.printStackTrace();
        }

        return success;
    }

    public static List<File> getJavaFiles(File directory) {
        List<File> javaFiles = new ArrayList<>();
        File[] files = directory.listFiles();

        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    javaFiles.addAll(getJavaFiles(file));
                } else if (file.getName().endsWith(".java")) {
                    javaFiles.add(file);
                }
            }
        }

        return javaFiles;
    }

    public static int getStartLine(ASTNode node) {
        if(node != null && node.getRoot() instanceof CompilationUnit cu) {
            return getStartLine(node, cu);
        } else {
            throw new IllegalArgumentException("The given node doesn't have CompilationUnit root.");
        }
    }

    public static int getEndLine(ASTNode node) {
        if(node != null && node.getRoot() instanceof CompilationUnit cu) {
            return getEndLine(node, cu);
        } else {
            throw new IllegalArgumentException("The given node doesn't have CompilationUnit root.");
        }
    }

    public static int getStartLine(ASTNode node, CompilationUnit cu) {
        return cu.getLineNumber(node.getStartPosition());
    }

    public static int getEndLine(ASTNode node, CompilationUnit cu) {
        return cu.getLineNumber(node.getStartPosition() + node.getLength());
    }

    public static Range getRange(String classId, ASTNode node, CompilationUnit cu) {
        return new Range(classId, node.getStartPosition(), node.getLength(),
            getStartLine(node, cu), getEndLine(node, cu));
    }

    public static int getNumberOfLines(ASTNode node) {
        if(node != null) {
            if(node.getRoot() instanceof CompilationUnit cu) {
                int startLine = getStartLine(node, cu);
                int endLine = getEndLine(node, cu);
                return endLine - startLine + 1;
            } else {
                return node.toString().split("\\r?\\n|\\r").length;
            }
        }
        return 0;
    }

    public static String getNodeType(int nodeType) {
        try {
            return ASTNode.nodeClassForType(nodeType).getSimpleName();
        } catch (Exception e) {
            return "invalid";
        }
    }

    /**
     * Find a {@code TreePath} from {@code fromNode} to{@code toNode}.
     * The path is found by climbing up to the {@code toNode},
     * and we can trace back to {@code fromNode} using the returned {@code TreePath}.
     *
     * @param fromNode the node where the path tracking starts.
     * @param toNode the node where the path tracking ends.
     * @return a {@code TreePath} instance corresponds to the path in {@code toNode}.
     * If it is the same as {@code fromNode}, an empty {@code TreePath} instance will be returned.
     */
    public static TreePath findTreePath(ASTNode fromNode, ASTNode toNode) {
        if(fromNode != null && fromNode.equals(toNode))
            return new TreePath();
        TreePath curr = new TreePath(fromNode);
        ASTNode parent = fromNode.getParent();
        while(parent != null && fromNode != null) {
            if(parent.equals(toNode)) {
                break;
            }
            curr.setParent(new TreePath(parent));
            curr = curr.getParent();
            fromNode = parent;
            parent = fromNode.getParent();
        }
        return curr;
    }

    public static boolean isIdentical(ListRewrite listRewrite1, ListRewrite listRewrite2) {
        if(listRewrite1 == null && listRewrite2 == null) {
            return true;
        }
        if(listRewrite1 != null && listRewrite2 != null) {
            return listRewrite1.getParent().equals(listRewrite2.getParent())
                && listRewrite2.getLocationInParent().equals(listRewrite2.getLocationInParent());
        }
        return false;
    }

    public static String getStrippedClass(String className) {
        className = removeTypeParameters(className);
        return getIncludingClass(className);
    }

    public static String removeTypeParameters(String className) {
        StringBuffer sb = new StringBuffer();
        int openCount = 0;
        char c = ' ';
        for(int i=0; i < className.length(); i++) {
            c = className.charAt(i);
            if(c == '<') {
                openCount++;
            } else if(c == '>') {
                openCount--;
                continue;
            }
            if(openCount == 0)
                sb.append(className.charAt(i));
        }
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    public static void replaceNodeInAST(ASTNode node, ASTNode replacement) {
        ASTNode parent = node.getParent();
        StructuralPropertyDescriptor desc = node.getLocationInParent();
        if(parent != null && desc != null) {
            if (desc.isChildProperty()) {
                parent.setStructuralProperty(desc, replacement);
            } else if (desc.isChildListProperty()) {
                List<ASTNode> list = (List<ASTNode>) parent.getStructuralProperty(desc);
                int index = list.indexOf(node);
                if (index != -1) {
                    list.set(index, replacement);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    public static void replaceNodeWithRewrite(ASTNode node, ASTNode replacement, ASTRewrite rewrite) {
        ASTNode parent = node.getParent();
        StructuralPropertyDescriptor desc = node.getLocationInParent();
        if(parent != null && desc != null) {
            if (desc.isChildProperty()) {
                rewrite.set(parent, desc, replacement, null);
            } else if (desc.isChildListProperty()) {
                List<ASTNode> list = (List<ASTNode>) parent.getStructuralProperty(desc);
                int index = list.indexOf(node);
                if (index != -1) {
                    rewrite.replace(list.get(index), replacement, null);
                }
            }
        }
    }

    public static void replaceNode(ASTNode node, ASTNode replacement, ASTRewrite rewrite) {
        replaceNodeInAST(node, replacement);
        replaceNodeWithRewrite(node, replacement, rewrite);
    }

    public static boolean isLiteral(ASTNode node) {
        return node instanceof NullLiteral ||
            node instanceof NumberLiteral ||
            node instanceof StringLiteral ||
            node instanceof BooleanLiteral ||
            node instanceof CharacterLiteral;
    }
}
