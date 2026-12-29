package logicfl.probe;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.AbstractMap.SimpleEntry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.AbstractTypeDeclaration;
import org.eclipse.jdt.core.dom.AnonymousClassDeclaration;
import org.eclipse.jdt.core.dom.ArrayType;
import org.eclipse.jdt.core.dom.Assignment;
import org.eclipse.jdt.core.dom.Block;
import org.eclipse.jdt.core.dom.BodyDeclaration;
import org.eclipse.jdt.core.dom.BooleanLiteral;
import org.eclipse.jdt.core.dom.CastExpression;
import org.eclipse.jdt.core.dom.CharacterLiteral;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.ConditionalExpression;
import org.eclipse.jdt.core.dom.Dimension;
import org.eclipse.jdt.core.dom.DoStatement;
import org.eclipse.jdt.core.dom.Expression;
import org.eclipse.jdt.core.dom.ExpressionStatement;
import org.eclipse.jdt.core.dom.FieldDeclaration;
import org.eclipse.jdt.core.dom.ForStatement;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.IExtendedModifier;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.IfStatement;
import org.eclipse.jdt.core.dom.ImportDeclaration;
import org.eclipse.jdt.core.dom.InfixExpression;
import org.eclipse.jdt.core.dom.LabeledStatement;
import org.eclipse.jdt.core.dom.LambdaExpression;
import org.eclipse.jdt.core.dom.MethodInvocation;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.Name;
import org.eclipse.jdt.core.dom.PackageDeclaration;
import org.eclipse.jdt.core.dom.ParenthesizedExpression;
import org.eclipse.jdt.core.dom.PrefixExpression;
import org.eclipse.jdt.core.dom.PrimitiveType;
import org.eclipse.jdt.core.dom.ReturnStatement;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.Statement;
import org.eclipse.jdt.core.dom.StructuralPropertyDescriptor;
import org.eclipse.jdt.core.dom.Type;
import org.eclipse.jdt.core.dom.VariableDeclarationExpression;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;
import org.eclipse.jdt.core.dom.VariableDeclarationStatement;
import org.eclipse.jdt.core.dom.WhileStatement;
import org.eclipse.jdt.core.dom.rewrite.ASTRewrite;
import org.eclipse.jdt.core.dom.rewrite.ListRewrite;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.Document;
import org.eclipse.text.edits.MalformedTreeException;
import org.eclipse.text.edits.TextEdit;

import logicfl.utils.CodeUtils;

@SuppressWarnings("unchecked")
public class ProbeInjector {
    public static final String MARKER_START = "PROBE_START_LINE_";
    public static final String MARKER_END = "PROBE_END_LINE_";
    public static final String DO_COND_TOGGLE = "DO_COND_TOGGLE_LINE_";
    public static final String FOR_STMT_TOGGLE = "FOR_STMT_TOGGLE_LINE_";
    public static final int MODE_STATEMENT = 0;
    public static final int MODE_FIELD = 1;
    public static final int MODE_SHORT_CIRCUIT = 2;
    public static final int MODE_ASSIGN_ONLY = 3;

    private Set<String> importedClasses;
    private Set<String> missingClasses;
    private Set<String> boundTypes;
    private String packageName;
    private CompilationUnit cu;
    private LineMatcher matcher;
    private LineMapper mapper;
    private AST ast;
    private Document doc;
    private ASTRewrite rewrite;
    private ListRewrite listRewrite;
    private Map<String, SimpleEntry<VariableDeclarationStatement, ListRewrite>> markerStartMap;
    private Map<String, SimpleEntry<VariableDeclarationStatement, ListRewrite>> markerEndMap;
    private Map<ASTNode, ASTNode> relocatedNodes;
    private Map<Probe, VariableDeclarationFragment> nonInitMap;

    public ProbeInjector(CompilationUnit cu, String source) {
        this.cu = cu;
        importedClasses = new HashSet<>();
        missingClasses = new HashSet<>();
        boundTypes = new HashSet<>();
        packageName = getImportedClasses();
        ast = cu.getAST();
        doc = new Document(source);
        rewrite = ASTRewrite.create(ast);
        matcher = new LineMatcher();
        mapper = new LineMapper(cu, rewrite);
        listRewrite = null;
        markerStartMap = null;
        markerEndMap = null;
        nonInitMap = null;
    }

    public String inject(List<Probe> probes, Path outFilePath, Map<Probe, VariableDeclarationFragment> nonInitMap) {
        markerStartMap = new HashMap<>();
        markerEndMap = new HashMap<>();
        relocatedNodes = new HashMap<>();
        this.nonInitMap = nonInitMap;
        //Store relocated initializers.
        Map<ForStatement, LocationInfo> forInitMap = new HashMap<>();
        //Store the new if statement and the path to the original condition.
        Map<ForStatement, LocationInfo> forExprMap = new HashMap<>();
        //Store the toggle if statement and added updaters.
        Map<ForStatement, LocationInfo> forUpdMap = new HashMap<>();

        for(Probe probe : probes) {
            if(!canEvaluateFirst(probe.getTarget(), null))
                continue;
            ASTNode loc = probe.getLocation().getLocNode();
            listRewrite = null;

            Statement parentStmt = CodeUtils.getEnclosingStatement(probe.getTarget());

            //If a body of an if and loop statements are not Block, add a block for future probing.
            loc = checkSingleStmtBody(probe, loc, parentStmt);
            boolean probeNotInBody = !isTargetInLoopBody(probe.getTarget(), parentStmt);

            //A labeled loop (label: while/do/for) has the label as its location: handle the loop itself,
            //otherwise the probe is put before the label and the loop condition is evaluated only once.
            ASTNode loopLoc = unwrapLabels(loc);
            //Maybe checking whether probe is in the condition?
            if(loopLoc instanceof WhileStatement whileStmt && probeNotInBody) {
                injectProbeInWhileStatement(probe, loopLoc, whileStmt);
            } else if(loopLoc instanceof DoStatement doStmt && probeNotInBody) {
                injectProbeInDoStatement(probe, loopLoc, doStmt);
            } else if(loopLoc instanceof ForStatement forStmt && probeNotInBody) {
                injectProbeInForStatement(probe, loopLoc, forStmt, forInitMap, forExprMap, forUpdMap, nonInitMap);
            } else {
                ListRewrite markerRewrite = listRewrite == null ? CodeUtils.getListRewrite(rewrite, loc) : listRewrite;
                addMarker(markerRewrite, loc, MARKER_START, markerStartMap);
                injectProbe(probe);
                addMarker(markerRewrite, loc, MARKER_END, markerEndMap);
            }
        }
        listRewrite = null;
        return rewriteSourceCode(outFilePath);
    }

    private static ASTNode unwrapLabels(ASTNode node) {
        while(node instanceof LabeledStatement labeled)
            node = labeled.getBody();
        return node;
    }

    /** The statement to insert before/around: the outermost label of a labeled statement, or the statement. */
    private static Statement outermostLabel(Statement stmt) {
        while(stmt.getParent() instanceof LabeledStatement labeled)
            stmt = labeled;
        return stmt;
    }

    private boolean isTargetInLoopBody(Expression target, Statement parentStmt) {
        TreePath path = CodeUtils.findTreePath(target, parentStmt);
        StructuralPropertyDescriptor desc = path.getLocation();
        return WhileStatement.BODY_PROPERTY.equals(desc) ||
            DoStatement.BODY_PROPERTY.equals(desc) ||
            ForStatement.BODY_PROPERTY.equals(desc);
    }

    private ASTNode checkSingleStmtBody(Probe probe, ASTNode loc, Statement parentStmt) {
        if(parentStmt != null && !(parentStmt instanceof Block)
            && parentStmt != loc && !relocatedNodes.containsKey(parentStmt)) {
            relocateStmtToBlock(probe, parentStmt, loc);
            if(probe.getLocation().getLocNode() != loc)
                loc = probe.getLocation().getLocNode();
        } else if(relocatedNodes.containsKey(parentStmt)) {
            //For a relocated node, need to adjust probe's location for the new block.
            listRewrite = rewrite.getListRewrite(parentStmt.getParent(), Block.STATEMENTS_PROPERTY);
            probe.getLocation().setLocNode(parentStmt);
            loc = parentStmt;
        }
        return loc;
    }

    private void injectProbeInWhileStatement(Probe probe, ASTNode loc, WhileStatement whileStmt) {
        ListRewrite markerRewrite = getMarkerRewrite(probe, loc, whileStmt.getBody());

        //Add markers before the first while body statement.
        //Markers should have lines of the while condition.
        List<Statement> bodyStmts = markerRewrite.getRewrittenList();
        Statement firstStmt = bodyStmts.size() > 0 ? bodyStmts.get(0) : null;
        Expression cond = whileStmt.getExpression();
        int markerLoc = firstStmt == null ? ProbeLocation.INSERT_LAST : ProbeLocation.INSERT_BEFORE;
        ProbeLocation pLoc = new ProbeLocation(firstStmt, markerLoc);
        int startLine = CodeUtils.getStartLine(cond, cu);
        int endLine = CodeUtils.getEndLine(cond, cu);
        addMarker(markerRewrite, pLoc, MARKER_START+startLine, startLine, endLine, markerStartMap);
        pLoc = new ProbeLocation(firstStmt, markerLoc);
        Statement endMarker = addMarker(markerRewrite, pLoc, MARKER_END+startLine, startLine, endLine, markerEndMap);

        //Add a break route between the markers.
        Expression copied = mapper.copy(cond);
        TreePath path = probe.getPath(cond);
        IfStatement ifStmt = createIfStmtWithNegatedCondition(copied, path);
        replaceWithProbeName(probe.getName(), path.getTop(), ifStmt);
        markerRewrite.insertBefore(ifStmt, endMarker, null);

        //Inject probes before the new if condition.
        probe.setLocation(new ProbeLocation(ifStmt, ProbeLocation.INSERT_BEFORE));
        listRewrite = markerRewrite;
        injectProbe(probe);

        //Replace the while condition to true.
        rewrite.replace(cond, ast.newBooleanLiteral(true), null);
    }

    private void injectProbeInDoStatement(Probe probe, ASTNode loc, DoStatement doStmt) {
        ListRewrite markerRewrite = getMarkerRewrite(probe, loc, doStmt.getBody());

        //Add markers at the beginning of the body.
        List<Statement> bodyStmts = markerRewrite.getRewrittenList();
        Statement firstStmt = bodyStmts.size() > 0 ? bodyStmts.get(0) : null;
        int startLine = CodeUtils.getStartLine(doStmt, cu);
        int endLine = CodeUtils.getEndLine(doStmt, cu);
        int markerLoc = firstStmt == null ? ProbeLocation.INSERT_LAST : ProbeLocation.INSERT_BEFORE;
        ProbeLocation pLoc = new ProbeLocation(firstStmt, markerLoc);
        Statement startMarker = addMarker(markerRewrite, pLoc, MARKER_START+startLine, startLine, endLine, markerStartMap);
        pLoc = new ProbeLocation(firstStmt, markerLoc);
        //Do statments may already have probes, so don't break the markers.
        if(!markerEndMap.containsKey(MARKER_END+startLine))
            addMarker(markerRewrite, pLoc, MARKER_END+startLine, startLine, endLine, markerEndMap);

        /*
         * do { body; } while (cond);
         * ->
         * do {
         *  boolean toggle = false;
         *  if(toggle) {
         *      if(!(cond)) break;
         *  }
         *  toggle = true;
         *  body;
         * } while (true);
         */

        //Create a toggle for the first condition check - boolean toggleName = false;
        String toggleName = DO_COND_TOGGLE + CodeUtils.getStartLine(doStmt, cu);
        createToggleDeclaration(toggleName, doStmt);
        IfStatement toggleStmt = createToggleStmt(toggleName, startMarker, markerRewrite);

        Expression cond = doStmt.getExpression();
        TreePath path = probe.getPath(cond);
        Expression copied = mapper.copy(cond);
        IfStatement ifStmt = createIfStmtWithNegatedCondition(copied, path);
        replaceWithProbeName(probe.getName(), path.getTop(), ifStmt);
        Block body = (Block)toggleStmt.getThenStatement();
        body.statements().add(ifStmt);

        //Inject probes for the new if condition.
        probe.setLocation(new ProbeLocation(ifStmt, ProbeLocation.INSERT_BEFORE));
        listRewrite = rewrite.getListRewrite(body, Block.STATEMENTS_PROPERTY);
        injectProbe(probe);

        //Replace the while condition to true.
        rewrite.replace(cond, ast.newBooleanLiteral(true), null);
    }

    private Statement createToggleDeclaration(String toggleName, Statement stmt) {
        stmt = outermostLabel(stmt);
        ListRewrite markerRewrite = CodeUtils.getListRewrite(rewrite, stmt);
        if(markerRewrite == null) {
            ASTNode copied = mapper.copy(stmt);
            Block block = ast.newBlock();
            rewrite.replace(stmt, block, null);
            block.statements().add(copied);
            markerRewrite = CodeUtils.getListRewrite(rewrite, stmt);
        }

        VariableDeclarationFragment vdf = ast.newVariableDeclarationFragment();
        vdf.setName(ast.newSimpleName(toggleName));
        mapper.addName(toggleName);
        vdf.setInitializer(ast.newBooleanLiteral(false));
        VariableDeclarationStatement vds = ast.newVariableDeclarationStatement(vdf);
        vds.setType(ast.newPrimitiveType(PrimitiveType.BOOLEAN));

        //Add markers for the previous line of the given statement.
        int startLine = CodeUtils.getStartLine(stmt, cu)-1;
        int endLine = startLine;
        ProbeLocation pLoc = new ProbeLocation(stmt, ProbeLocation.INSERT_BEFORE);
        addMarker(markerRewrite, pLoc, MARKER_START+startLine, startLine, endLine, markerStartMap);
        pLoc = new ProbeLocation(stmt, ProbeLocation.INSERT_BEFORE);
        Statement endMarker = addMarker(markerRewrite, pLoc, MARKER_END+startLine, startLine, endLine, markerEndMap);
        markerRewrite.insertBefore(vds, endMarker, null);

        return endMarker;
    }

    private IfStatement createToggleStmt(String toggleName, Statement loc, ListRewrite markerRewrite) {
        return createToggleStmt(toggleName, loc, markerRewrite, false);
    }

    private IfStatement createToggleStmt(String toggleName, Statement loc,
        ListRewrite markerRewrite, boolean toggleOn) {
        IfStatement toggleStmt = ast.newIfStatement();
        if(toggleOn) {
            //toggleName set to false first, so this will make the condition passed.
            PrefixExpression negated = ast.newPrefixExpression();
            negated.setOperator(PrefixExpression.Operator.NOT);
            negated.setOperand(ast.newSimpleName(toggleName));
            toggleStmt.setExpression(negated);
        } else {
            toggleStmt.setExpression(ast.newSimpleName(toggleName));
        }
        Block body = ast.newBlock();
        toggleStmt.setThenStatement(body);
        if(loc == null)
            markerRewrite.insertFirst(toggleStmt, null);
        else
            markerRewrite.insertAfter(toggleStmt, loc, null);

        Assignment toggle = ast.newAssignment();
        toggle.setLeftHandSide(ast.newSimpleName(toggleName));
        toggle.setRightHandSide(ast.newBooleanLiteral(true));
        ExpressionStatement exprStmt = ast.newExpressionStatement(toggle);

        //if toggle is off, the else part is the one executed only for the first time.
        if(!toggleOn) {
            body = ast.newBlock();
            toggleStmt.setElseStatement(body);
        }
        body.statements().add(exprStmt);

        return toggleStmt;
    }

    private void injectProbeInForStatement(Probe probe, ASTNode loc, ForStatement forStmt,
        Map<ForStatement, LocationInfo> forInitMap, Map<ForStatement, LocationInfo> forExprMap,
        Map<ForStatement, LocationInfo> forUpdMap, Map<Probe, VariableDeclarationFragment> nonInitMap) {
        Statement body = (Statement)rewrite.get(forStmt, ForStatement.BODY_PROPERTY);
        ListRewrite markerRewrite = getMarkerRewrite(probe, loc, body);
        TreePath path = probe.getPath(forStmt);
        if(ForStatement.INITIALIZERS_PROPERTY.equals(path.getLocation())) {
            //The variables are assigned in the loop after the relocation, so that a class or a lambda cannot use them.
            if(isUsedInLoopCode(forStmt))
                return;
            injectProbeInForInitializer(probe, forStmt, forInitMap, forExprMap,forUpdMap, markerRewrite);
        } else if(ForStatement.EXPRESSION_PROPERTY.equals(path.getLocation())) {
            injectProbeInForExpression(probe, forStmt, forExprMap, markerRewrite);
        } else if(ForStatement.UPDATERS_PROPERTY.equals(path.getLocation())) {
            injectProbeInForUpdaters(probe, forStmt, forInitMap, forUpdMap, nonInitMap, path, markerRewrite);
        } else {
            //If it's not one of the aboves, it shouldn't do anything.
            return;
        }
    }

    /** Whether a variable declared in the for statement is used in a class or a lambda in the statement. */
    private static boolean isUsedInLoopCode(ForStatement forStmt) {
        Set<IBinding> variables = new HashSet<>();
        for(Expression init : (List<Expression>)forStmt.initializers()) {
            if(init instanceof VariableDeclarationExpression vde) {
                for(VariableDeclarationFragment vdf : (List<VariableDeclarationFragment>)vde.fragments())
                    variables.add(vdf.resolveBinding());
            }
        }
        return isUsedInInnerCode(forStmt, variables);
    }

    private static boolean isUsedInInnerCode(ASTNode top, Set<? extends IBinding> variables) {
        boolean[] isUsed = { false };
        top.accept(new ASTVisitor() {
            @Override
            public boolean visit(SimpleName name) {
                if(name.resolveBinding() == null || !variables.contains(name.resolveBinding()))
                    return true;
                for(ASTNode node = name; node != top && node != null; node = node.getParent())
                    isUsed[0] |= node instanceof LambdaExpression || node instanceof AbstractTypeDeclaration
                        || node instanceof AnonymousClassDeclaration;
                return true;
            }
        });
        return isUsed[0];
    }

    private void relocateForInit(ForStatement forStmt, Statement startMarker,
        Map<ForStatement, LocationInfo> forInitMap, Map<ForStatement, LocationInfo> forExprMap,
        ListRewrite markerRewrite) {

        //Add an if statement with a toggle.
        String toggleName = FOR_STMT_TOGGLE + CodeUtils.getStartLine(forStmt, cu);
        Statement toggleEndMarker = createToggleDeclaration(toggleName, forStmt);
        IfStatement toggleStmt = createToggleStmt(toggleName, startMarker, markerRewrite, true);

        //Initializers should go to the then part.
        ListRewrite newListRewrite = rewrite.getListRewrite(toggleStmt.getThenStatement(), Block.STATEMENTS_PROPERTY);
        forInitMap.put(forStmt, new LocationInfo(toggleStmt, newListRewrite));

        //Initializers are a list of expressions or one single VDE.
        List<ExpressionStatement> copiedInitializers = forInitMap.get(forStmt).statements();
        if(forStmt.initializers().size() > 0 &&
            forStmt.initializers().get(0) instanceof VariableDeclarationExpression vde) {
            //for (final int n = size(); ...): the variable gets its value in the body.
            for(IExtendedModifier modifier : (List<IExtendedModifier>)vde.modifiers()) {
                if(modifier instanceof Modifier m && m.isFinal())
                    rewrite.remove(m, null);
            }
            ListRewrite initRewrite = rewrite.getListRewrite(toggleStmt.getThenStatement(), Block.STATEMENTS_PROPERTY);
            //For the single VDE, separate each initialization part as an assignment.
            List<VariableDeclarationFragment> orgInitializers = (List<VariableDeclarationFragment>)vde.fragments();
            for(VariableDeclarationFragment vdf : orgInitializers) {
                Expression init = vdf.getInitializer();
                if(init == null) {
                    //e.g., for (Node next, c = n.getFirstChild(); ...): nothing to relocate, but keep the
                    //list aligned with the fragment indices. Give it a default value: once the updaters are moved
                    //into the body, javac can no longer see that it is assigned before use.
                    copiedInitializers.add(null);
                    rewrite.set(vdf, VariableDeclarationFragment.INITIALIZER_PROPERTY,
                        createDefaultLiteral(vde.getType()), null);
                    continue;
                }
                Expression copied = mapper.copy(init);
                Assignment assign = ast.newAssignment();
                assign.setLeftHandSide(ast.newSimpleName(vdf.getName().getIdentifier()));
                assign.setRightHandSide(copied);
                ExpressionStatement exprStmt = ast.newExpressionStatement(assign);
                copiedInitializers.add(exprStmt);
                initRewrite.insertLast(exprStmt, null);
            }
        } else {
            //For a list of expresions, move them outside of the for statement.
            ListRewrite initRewrite = CodeUtils.getListRewrite(rewrite, forStmt);
            for(Expression init : (List<Expression>)forStmt.initializers()) {
                Expression copiedInit = mapper.copy(init);
                ExpressionStatement exprStmt = ast.newExpressionStatement(copiedInit);
                initRewrite.insertBefore(exprStmt, toggleEndMarker, null);
                copiedInitializers.add(exprStmt);
                rewrite.remove(init, null);
            }
        }
    }

    private void injectProbeInForInitializer(Probe probe, ForStatement forStmt,
        Map<ForStatement, LocationInfo> forInitMap, Map<ForStatement, LocationInfo> forExprMap,
        Map<ForStatement, LocationInfo> forUpdMap, ListRewrite markerRewrite) {

        SimpleEntry<Statement, Statement> markers = addMarkersToForBody(forStmt, markerRewrite);
        Statement startMarker = markers.getKey();
        Statement endMarker = markers.getValue();

        if(!forInitMap.containsKey(forStmt)) {
            relocateForInit(forStmt, startMarker, forInitMap, forExprMap, markerRewrite);
        }

        List<ExpressionStatement> copiedInitializers = forInitMap.get(forStmt).statements();
        if(copiedInitializers.size() > 0) {
            ListRewrite initRewrite = null;
            TreePath path = getInitPath(probe, forStmt);
            ExpressionStatement exprStmt = null;
            int index = -1;
            if(path.getLocation().equals(VariableDeclarationExpression.FRAGMENTS_PROPERTY)) {
                //The initialization part was separated as assignments.
                initRewrite = forInitMap.get(forStmt).getListRewrite();
                index = path.getIndex(); //get index from VDE's fragments.
                path = path.getChild(); //the child path is actual fragment.
                exprStmt = copiedInitializers.get(index);
                //Adjust tree path.
                TreePath newPath = new TreePath(ExpressionStatement.EXPRESSION_PROPERTY);
                TreePath assign = new TreePath(Assignment.RIGHT_HAND_SIDE_PROPERTY);
                newPath.setChild(assign);
                TreePath vdfInit = path;
                if(vdfInit.getChild() != null) {
                    assign.setChild(vdfInit.getChild());
                }
                replaceWithProbeName(probe.getName(), newPath, exprStmt);
                probe.setPath(path.getTop());
            } else {
                //Initializers are a list of expressions in this case.
                initRewrite = CodeUtils.getListRewrite(rewrite, forStmt);
                index = path.getParent().getIndex();
                exprStmt = copiedInitializers.get(index);
                replaceWithProbeName(probe.getName(), path, exprStmt.getExpression());
            }
            probe.setLocation(new ProbeLocation(exprStmt, ProbeLocation.INSERT_BEFORE));
            listRewrite = initRewrite;
            injectProbe(probe);

            if(index >= 0 && forStmt.initializers().get(0) instanceof VariableDeclarationExpression vde) {
                //Probe injection replaces for init. Reverse it back to a default literal.
                List<VariableDeclarationFragment> orgInitializers = (List<VariableDeclarationFragment>)vde.fragments();
                VariableDeclarationFragment vdf = orgInitializers.get(index);
                Expression defaultLiteral = createDefaultLiteral(vde.getType());
                rewrite.replace(vdf.getInitializer(), defaultLiteral, null);
            }
        }

        TreePath path = new TreePath();
        if(!forExprMap.containsKey(forStmt))
            relocateForExpr(forStmt, path, forExprMap, markerRewrite, endMarker);
        if(!forUpdMap.containsKey(forStmt))
            relocateUpdaters(forStmt, forInitMap, forUpdMap, markerRewrite);
    }

    private TreePath getInitPath(Probe probe, ForStatement forStmt) {
        TreePath path = probe.getPath(forStmt);
        while(path != null && !path.getLocation().equals(ForStatement.INITIALIZERS_PROPERTY))
            path = path.getChild();
        //Initializer's child path indicates the actual expression where the probe belongs.
        return path.getChild();
    }

    private IfStatement relocateForExpr(ForStatement forStmt, TreePath path,
            Map<ForStatement, LocationInfo> forExprMap, ListRewrite markerRewrite, Statement endMarker) {
        //for (...; ; ...) or for (...; true; ...): no exit through the condition. Keep the if statement as the
        //location for later probes, but without a break, otherwise the loop can complete normally for javac
        //(e.g., "missing return statement" after an endless for loop).
        Expression orgCond = forStmt.getExpression();
        boolean alwaysTrue = orgCond == null || (orgCond instanceof BooleanLiteral bl && bl.booleanValue());
        Expression copied = orgCond == null ? ast.newBooleanLiteral(true)
            : mapper.copy(orgCond);
        IfStatement ifStmt = createIfStmtWithNegatedCondition(copied, path);
        if(alwaysTrue)
            ((Block)ifStmt.getThenStatement()).statements().clear();

        //If init. was relocated, ifStmt should go after the stored toggleStmt.
        if (forExprMap.containsKey(forStmt)) {
            markerRewrite = forExprMap.get(forStmt).getListRewrite();
            markerRewrite.insertAfter(ifStmt, forExprMap.get(forStmt).getLoc(), null);
        } else {
            markerRewrite.insertBefore(ifStmt, endMarker, null);
        }
        forExprMap.put(forStmt, new LocationInfo(ifStmt, markerRewrite, path));

        return ifStmt;
    }

    private void injectProbeInForExpression(Probe probe, ForStatement forStmt,
            Map<ForStatement, LocationInfo> forExprMap, ListRewrite markerRewrite) {
        Statement endMarker = addMarkersToForBody(forStmt, markerRewrite).getValue();

        IfStatement ifStmt = null;
        TreePath path = probe.getPath(forStmt.getExpression());
        if(!forExprMap.containsKey(forStmt)) {
            ifStmt = relocateForExpr(forStmt, path, forExprMap, markerRewrite, endMarker);
        }
        ifStmt = (IfStatement)forExprMap.get(forStmt).getLoc();
        TreePath storedPath = forExprMap.get(forStmt).getPath();
        path.setParent(storedPath.getParent());

        //Inject probes before the new if condition.
        replaceWithProbeName(probe.getName(), path.getTop(), ifStmt);
        probe.setLocation(new ProbeLocation(ifStmt, ProbeLocation.INSERT_BEFORE));
        listRewrite = forExprMap.get(forStmt).getListRewrite();
        injectProbe(probe);

        //Replace the for expression to true.
        rewrite.replace(forStmt.getExpression(), ast.newBooleanLiteral(true), null);
    }

    private void relocateUpdaters(ForStatement forStmt, Map<ForStatement, LocationInfo> forInitMap,
            Map<ForStatement, LocationInfo> forUpdMap, ListRewrite markerRewrite) {
        String toggleName = FOR_STMT_TOGGLE + CodeUtils.getStartLine(forStmt, cu);
        //If forInitMap doesn't have forStmt, a toggle declaration needs to be created.
        if(!forInitMap.containsKey(forStmt))
            createToggleDeclaration(toggleName, forStmt);

        //If initializers have been relocated, updaters should go to the else part of them.
        if(forInitMap.containsKey(forStmt)) {
            IfStatement initIfStmt = (IfStatement)forInitMap.get(forStmt).getLoc();
            Block elseBody = ast.newBlock();
            initIfStmt.setElseStatement(elseBody);
            ListRewrite elseListRewrite = rewrite.getListRewrite(elseBody, Block.STATEMENTS_PROPERTY);

            IfStatement toggleStmt = createToggleStmt(toggleName, null, elseListRewrite);
            ListRewrite newListRewrite = rewrite.getListRewrite(toggleStmt.getThenStatement(), Block.STATEMENTS_PROPERTY);
            forUpdMap.put(forStmt, new LocationInfo(toggleStmt, newListRewrite));
        } else {
            //Othrewise, updaters should go to the for body.
            Statement startMarker = addMarkersToForBody(forStmt, markerRewrite).getKey();
            IfStatement toggleStmt = createToggleStmt(toggleName, startMarker, markerRewrite);
            ListRewrite newListRewrite = rewrite.getListRewrite(toggleStmt.getThenStatement(), Block.STATEMENTS_PROPERTY);
            forUpdMap.put(forStmt, new LocationInfo(toggleStmt, newListRewrite));
        }
        markerRewrite = forUpdMap.get(forStmt).getListRewrite();

        List<Expression> updaters = (List<Expression>) forStmt.updaters();
        for(Expression updater : updaters) {
            Expression copied = mapper.copy(updater);
            ExpressionStatement exprStmt = ast.newExpressionStatement(copied);
            markerRewrite.insertLast(exprStmt, null);
            forUpdMap.get(forStmt).statements().add(exprStmt);
            rewrite.remove(updater, null);
        }
    }

    private void injectProbeInForUpdaters(Probe probe, ForStatement forStmt,
            Map<ForStatement, LocationInfo> forInitMap, Map<ForStatement, LocationInfo> forUpdMap,
            Map<Probe, VariableDeclarationFragment> nonInitMap, TreePath path, ListRewrite markerRewrite) {
        List<ExpressionStatement> updaterStmts = null;
        //If updaters are not relocated to the for body, relocate them.
        ListRewrite updaterListRewrite = rewrite.getListRewrite(forStmt, ForStatement.UPDATERS_PROPERTY);
        if(updaterListRewrite.getRewrittenList().size() > 0) {
            relocateUpdaters(forStmt, forInitMap, forUpdMap, markerRewrite);
        }

        markerRewrite = forUpdMap.get(forStmt).getListRewrite();
        updaterStmts = forUpdMap.get(forStmt).statements();

        int index = path.getIndex();
        if(updaterStmts != null && index >= 0 && index < updaterStmts.size()) {
            ExpressionStatement updaterStmt = (ExpressionStatement)updaterStmts.get(index);
            path.setLocation(ExpressionStatement.EXPRESSION_PROPERTY);
            replaceWithProbeName(probe.getName(), path, updaterStmt);
            probe.setLocation(new ProbeLocation(updaterStmt, ProbeLocation.INSERT_BEFORE));
            listRewrite = markerRewrite;
            injectProbe(probe);
        }
    }

    private SimpleEntry<Statement, Statement> addMarkersToForBody(ForStatement forStmt, ListRewrite markerRewrite) {
        List<Statement> bodyStmts = markerRewrite.getRewrittenList();
        Statement firstStmt = bodyStmts.size() > 0 ? bodyStmts.get(0) : null;
        if(firstStmt != null && isMarker(firstStmt, MARKER_START)) {
            for(Statement stmt : bodyStmts.subList(1, bodyStmts.size())) {
                if(isMarker(stmt, MARKER_END))
                    return new SimpleEntry<>(firstStmt, stmt);
            }
        }
        Statement startMarker = null;
        Statement endMarker = null;
        if(firstStmt == null) {
            int startLine = CodeUtils.getStartLine(forStmt.getBody(), cu);
            int endLine = CodeUtils.getEndLine(forStmt.getBody(), cu);
            ProbeLocation pLoc = new ProbeLocation(firstStmt, ProbeLocation.INSERT_LAST);
            startMarker = addMarker(markerRewrite, pLoc, MARKER_START+startLine, startLine, endLine, markerStartMap);
            pLoc = new ProbeLocation(firstStmt, ProbeLocation.INSERT_LAST);
            endMarker = addMarker(markerRewrite, pLoc, MARKER_END+startLine, startLine, endLine, markerEndMap);
        } else {
            ProbeLocation pLoc = new ProbeLocation(firstStmt, ProbeLocation.INSERT_BEFORE);
            startMarker = addMarker(markerRewrite, pLoc, MARKER_START, markerStartMap);
            pLoc = new ProbeLocation(firstStmt, ProbeLocation.INSERT_BEFORE);
            endMarker = addMarker(markerRewrite, pLoc, MARKER_END, markerEndMap);
        }
        return new SimpleEntry<>(startMarker, endMarker);
    }

    private boolean isMarker(Statement stmt, String marker) {
        if(stmt instanceof VariableDeclarationStatement vds && vds.fragments().size() == 1) {
            VariableDeclarationFragment vdf = (VariableDeclarationFragment)vds.fragments().get(0);
            return vdf.getName().toString().startsWith(marker);
        }
        return false;
    }

    private ListRewrite getMarkerRewrite(Probe probe, ASTNode loc, Statement body) {
        //listRewrite can be set for the block around the loop, if the loop itself was a body without braces
        //(e.g., if(a) while(b); ), so that it is not used here: the markers belong to the body of the loop.
        if(!(body instanceof Block)) {
            listRewrite = null;
            relocateStmtToBlock(probe, body, loc);
            return listRewrite;
        }
        return rewrite.getListRewrite(body, Block.STATEMENTS_PROPERTY);
    }

    private IfStatement createIfStmtWithNegatedCondition(Expression cond, TreePath path) {
        ParenthesizedExpression parenthesizedCond = ast.newParenthesizedExpression();
        parenthesizedCond.setExpression(cond);
        PrefixExpression negated = ast.newPrefixExpression();
        negated.setOperator(PrefixExpression.Operator.NOT);
        negated.setOperand(parenthesizedCond);
        IfStatement ifStmt = ast.newIfStatement();
        Block body = ast.newBlock();
        ifStmt.setThenStatement(body);
        ifStmt.setExpression(negated);
        body.statements().add(ast.newBreakStatement());

        path = updateTreePath(path, ParenthesizedExpression.EXPRESSION_PROPERTY);
        path = updateTreePath(path, PrefixExpression.OPERAND_PROPERTY);
        path = updateTreePath(path, IfStatement.EXPRESSION_PROPERTY);

        return ifStmt;
    }

    private TreePath updateTreePath(TreePath curr, StructuralPropertyDescriptor desc) {
        return updateTreePath(curr, desc, -1);
    }

    private TreePath updateTreePath(TreePath curr, StructuralPropertyDescriptor desc, int index) {
        TreePath parent = new TreePath(desc, index);
        curr.setParent(parent);
        return parent;
    }

    private ASTNode relocateStmtToBlock(Probe p, Statement parentStmt, ASTNode loc) {
        ASTNode newStmt = null;
        if(loc != null &&
            ((loc instanceof IfStatement ifStmt && !p.getTarget().equals(ifStmt.getExpression())) ||
            loc.getNodeType() == ASTNode.WHILE_STATEMENT ||
            loc.getNodeType() == ASTNode.DO_STATEMENT ||
            loc.getNodeType() == ASTNode.FOR_STATEMENT ||
            loc.getNodeType() == ASTNode.ENHANCED_FOR_STATEMENT)) {
            newStmt = addBlock(parentStmt, p);
        }
        if(newStmt != null) {
            listRewrite = rewrite.getListRewrite(newStmt.getParent(), Block.STATEMENTS_PROPERTY);
            p.getLocation().setLocNode(newStmt);
            relocatedNodes.put(parentStmt, newStmt);
        }
        return newStmt;
    }

    private ASTNode addBlock(Statement stmt, Probe p) {
        Block block = ast.newBlock();
        ASTNode newStmt = mapper.copy(stmt);
        replaceWithProbeName(p.getName(), p.getPath(stmt), newStmt);
        rewrite.replace(stmt, block, null);
        CodeUtils.replaceNodeInAST(stmt, block);
        block.statements().add(stmt);
        mapper.addCopied(stmt);

        return stmt;
    }

    private void injectProbe(Probe p) {
        if(p.getLocation().isField()) {
            injectProbe(p, MODE_FIELD);
        } else {
            injectProbe(p, MODE_STATEMENT);
        }
    }

    private void injectProbe(Probe p, int mode) {
        mapper.addName(p.getName());
        if(listRewrite == null)
            listRewrite = CodeUtils.getListRewrite(rewrite, p.getLocation().getLocNode());

        //If probe contains a child probe about non-initialized name, add a default init.
        if(nonInitMap.containsKey(p)) {
            addDefaultInitializer(nonInitMap.get(p));
        }

        initializeAssigned(p.getTarget());

        //Update child probes included in the expression.
        Expression newNode = mapper.copy(p.getTarget());

        //Replace the target with the new variable.
        if(p.getParent() == null)
            replaceTargetWithName(p);
        else
            replaceWithProbeName(p.getName(), p.getPath(), p.getParent().getTargetInProbe());

        //newChildLoc == null indicates the short-circuit probe w/ conditional evaluation.
        Type type = createTypeNode(p.getTarget());
        if(mode == MODE_ASSIGN_ONLY || mode == MODE_SHORT_CIRCUIT) {
            ExpressionStatement es = createAssignment(p, type, newNode);
            p.getLocation().insert(es, listRewrite);
            p.setProbeNode(es, newNode);
            mode = mode == MODE_SHORT_CIRCUIT ? MODE_STATEMENT : mode;
        } else {
            //Add new VDS before the target location.
            if(mode == MODE_FIELD) {
                FieldDeclaration fd = createFieldDeclaration(p, type, newNode);
                p.getLocation().insert(fd, listRewrite);
                p.setProbeNode(fd, newNode);
            } else {
                VariableDeclarationStatement vds = createVariableDeclaration(p, type, newNode);
                p.getLocation().insert(vds, listRewrite);
                p.setProbeNode(vds, newNode);
            }
        }

        //TODO: need to handle a case that loc is a field declaration.
        if(mode == MODE_FIELD) {
            //No statement can be used here to evaluate an operand conditionally.
            p.getChildren().removeIf(child -> isConditionalPart(getDirectChild(child.getTarget(), p.getTarget())));
            injectChildProbes(p, mode);
        } else if(isBooleanExpression(p.getTarget())) {
            injectProbeForBooleanExpr(p, (InfixExpression)p.getTarget(), mode);
        } else if(p.getTarget() instanceof ConditionalExpression) {
            injectProbeForConditionalExpr(p, mode);
        } else if(p.getTarget() instanceof LambdaExpression) {
            injectProbeForLambdaExpr(p, mode);
        } else {
            injectChildProbes(p, mode);
        }
    }

    /** Not for a variable which is used in a class or a lambda: with two values, it is not effectively final. */
    private void addDefaultInitializer(VariableDeclarationFragment vdf) {
        if(vdf.getInitializer() == null && vdf.getParent() instanceof VariableDeclarationStatement vds
            && !Modifier.isFinal(vds.getModifiers()) && vdf.resolveBinding() != null
            && !isUsedInInnerCode(vds.getParent(), Set.of(vdf.resolveBinding()))) {
            Type type = vdf.extraDimensions().isEmpty() ? vds.getType() : null;
            rewrite.set(vdf, VariableDeclarationFragment.INITIALIZER_PROPERTY, createDefaultLiteral(type), null);
        }
    }

    /**
     * Add default values to the variables without an initial value, which are assigned in the expression. After
     * a && (c = f()) > 0 && c < 9 is separated into probes, the compiler does not know that c has a value.
     */
    private void initializeAssigned(Expression target) {
        target.accept(new ASTVisitor() {
            @Override
            public boolean visit(Assignment node) {
                if(node.getLeftHandSide() instanceof SimpleName name && name.resolveBinding() instanceof IVariableBinding variable
                    && cu.findDeclaringNode(variable) instanceof VariableDeclarationFragment vdf)
                    addDefaultInitializer(vdf);
                return true;
            }
        });
    }

    private void injectChildProbes(Probe p, int mode) {
        p.getChildren().removeIf(child -> !canEvaluateFirst(child.getTarget(), p.getTarget()));
        ASTNode currBlock = getBlockNode(p.getTarget());
        ListRewrite savedListRewrite = listRewrite;
        for(Probe child : p.getChildren()) {
            ASTNode childBlock = getBlockNode(child.getTarget());
            if(childBlock != currBlock) {
                ASTNode orgNode = p.getTarget();
                ASTNode newNode = p.getTargetInProbe();
                updateChildProbe(child, orgNode, newNode);
            } else {
                //The previous child can be in another block, e.g., g() in f(new X() { ... }, g()).
                listRewrite = savedListRewrite;
                child.setLocation(new ProbeLocation(p.getProbeNode(), ProbeLocation.INSERT_BEFORE));
            }
            injectProbe(child, mode);
        }
        listRewrite = savedListRewrite;
    }

    private void updateChildProbe(Probe child, ASTNode orgNode, ASTNode newNode) {
        TreePath locPath = CodeUtils.findTreePath(child.getLocation().getLocNode(), orgNode);
        ASTNode newLoc = locPath.getBottomNode(newNode);
        ProbeLocation pLoc = new ProbeLocation(newLoc, ProbeLocation.INSERT_BEFORE);
        child.setLocation(pLoc);
        listRewrite = null;
    }

    private ASTNode getBlockNode(ASTNode node) {
        ASTNode parent = node.getParent();
        while(parent != null) {
            if(parent instanceof Block)
                return parent;
            parent = parent.getParent();
        }
        return null;
    }

    /**
     * Operands of && and || are evaluated in order, each one only if the previous one does not decide the result.
     * Probes of an operand are put in an if statement on the probe of the previous operand.
     * If there is no probe for the previous operand (e.g., its line is not covered), the condition is unknown:
     * the remaining operands stay as they are in the original expression.
     */
    private void injectProbeForBooleanExpr(Probe p, InfixExpression target, int mode) {
        List<Expression> operands = new ArrayList<>();
        operands.add(target.getLeftOperand());
        operands.add(target.getRightOperand());
        operands.addAll((List<Expression>)target.extendedOperands());
        Map<ASTNode, List<Probe>> operandProbes = new HashMap<>();
        for(Probe child : p.getChildren()) {
            if(canEvaluateFirst(child.getTarget(), target))
                operandProbes.computeIfAbsent(getDirectChild(child.getTarget(), target), k -> new ArrayList<>()).add(child);
        }

        boolean evalIfTrue = target.getOperator().equals(InfixExpression.Operator.CONDITIONAL_AND);
        ASTNode currBlock = getBlockNode(target);
        ASTNode parentProbeNode = p.getProbeNode();
        ListRewrite savedListRewrite = listRewrite;
        ListRewrite currListRewrite = listRewrite;
        //Declarations go before the outermost if statement (or the parent, if there is none).
        ASTNode declLoc = parentProbeNode;
        Block block = null;
        Probe previous = null;
        for(int i = 0; i < operands.size(); i++) {
            Expression operand = operands.get(i);
            List<Probe> children = operandProbes.getOrDefault(operand, List.of());
            if(i > 0) {
                if(previous == null)
                    break;
                if(children.isEmpty())
                    break;
                IfStatement ifStmt = createIfStatement(previous.getName(), evalIfTrue);
                if(block == null) {
                    currListRewrite.insertBefore(ifStmt, parentProbeNode, null);
                    declLoc = ifStmt;
                } else {
                    currListRewrite.insertLast(ifStmt, null);
                }
                block = (Block)ifStmt.getThenStatement();
                currListRewrite = rewrite.getListRewrite(block, Block.STATEMENTS_PROPERTY);
            }
            previous = null;
            for(Probe child : children) {
                boolean isOperand = child.getTarget() == operand;
                if(getBlockNode(child.getTarget()) != currBlock) {
                    //In a block of the operand (e.g., a lambda body), which is evaluated with the operand.
                    updateChildProbe(child, target, p.getTargetInProbe());
                    injectProbe(child, mode);
                    continue;
                }
                if(i == 0) {
                    child.setLocation(new ProbeLocation(parentProbeNode, ProbeLocation.INSERT_BEFORE));
                    listRewrite = currListRewrite;
                    injectProbe(child, mode);
                } else {
                    Type type = isOperand ? ast.newPrimitiveType(PrimitiveType.BOOLEAN) : createTypeNode(child.getTarget());
                    Expression initValue = isOperand ? ast.newBooleanLiteral(evalIfTrue) : createDefaultLiteral(type);
                    Statement decl = mode == MODE_ASSIGN_ONLY ? createAssignment(child, type, initValue)
                        : createVariableDeclaration(child, type, initValue);
                    savedListRewrite.insertBefore(decl, declLoc, null);
                    child.setLocation(new ProbeLocation(block, ProbeLocation.INSERT_LAST));
                    listRewrite = currListRewrite;
                    injectProbe(child, MODE_SHORT_CIRCUIT);
                }
                if(isOperand)
                    previous = child;
            }
        }
        listRewrite = savedListRewrite;
    }

    /** The child node of {@code top} which contains {@code node}. */
    private static ASTNode getDirectChild(ASTNode node, ASTNode top) {
        while(node != null && node.getParent() != top)
            node = node.getParent();
        return node;
    }

    /** Whether the evaluation of the node depends on the other operands of its parent expression. */
    private static boolean isConditionalPart(ASTNode node) {
        if(node == null)
            return false;
        StructuralPropertyDescriptor desc = node.getLocationInParent();
        if(node.getParent() instanceof InfixExpression infix) {
            return (infix.getOperator().equals(InfixExpression.Operator.CONDITIONAL_AND)
                || infix.getOperator().equals(InfixExpression.Operator.CONDITIONAL_OR))
                && !InfixExpression.LEFT_OPERAND_PROPERTY.equals(desc);
        }
        return ConditionalExpression.THEN_EXPRESSION_PROPERTY.equals(desc)
            || ConditionalExpression.ELSE_EXPRESSION_PROPERTY.equals(desc);
    }

    /**
     * A probe evaluates its target before the expression {@code top} (the target of the parent probe, or {@code null}
     * for the whole statement). It cannot, if an expression between them without a probe decides whether the
     * target is evaluated: a == null || a.b() would throw an exception.
     */
    private static boolean canEvaluateFirst(ASTNode target, ASTNode top) {
        for(ASTNode node = target; node.getParent() != null && node.getParent() != top; node = node.getParent()) {
            if(node instanceof Statement || node instanceof LambdaExpression || node.getParent() instanceof LambdaExpression
                || node.getParent() instanceof BodyDeclaration)
                return true;
            if(isConditionalPart(node))
                return false;
        }
        return true;
    }

    private void injectProbeForConditionalExpr(Probe p, int mode) {
        Probe condExpr = null;
        Probe thenExpr = null;
        Probe elseExpr = null;
        p.getChildren().removeIf(child -> !canEvaluateFirst(child.getTarget(), p.getTarget()));
        for(Probe child : p.getChildren()) {
            StructuralPropertyDescriptor desc = child.getPath().getLocation();
            if(desc.equals(ConditionalExpression.THEN_EXPRESSION_PROPERTY)) {
                thenExpr = child;
            } else if(desc.equals(ConditionalExpression.ELSE_EXPRESSION_PROPERTY)) {
                elseExpr = child;
            } else if(desc.equals(ConditionalExpression.EXPRESSION_PROPERTY)
                && child.getTarget() == ((ConditionalExpression)p.getTarget()).getExpression()) {
                condExpr = child;
            }
        }
        //Without the probe of the condition, it is unknown which one is evaluated.
        if(condExpr == null)
            p.getChildren().removeIf(child -> isConditionalPart(getDirectChild(child.getTarget(), p.getTarget())));
        if(condExpr != null && (thenExpr != null || elseExpr != null))
            injectProbeForConditionalExpr(condExpr, thenExpr, elseExpr, mode);
        else
            injectChildProbes(p, mode);
    }

    private void injectProbeForConditionalExpr(Probe condExpr, Probe thenExpr, Probe elseExpr, int mode) {
        ListRewrite savedListRewrite = listRewrite;

        //Insert the condition before the parent.
        ASTNode parentProbeNode = condExpr.getParent().getProbeNode();
        ProbeLocation pLoc = new ProbeLocation(parentProbeNode, ProbeLocation.INSERT_BEFORE);
        condExpr.setLocation(pLoc);
        injectProbe(condExpr, mode);

        //Add VDSs for thenExpr and elseExpr.
        if(thenExpr != null) {
            Type type = createTypeNode(thenExpr.getTarget());
            Expression initValue = createDefaultLiteral(type);
            VariableDeclarationStatement vds = createVariableDeclaration(thenExpr, type, initValue);
            listRewrite.insertBefore(vds, parentProbeNode, null);
        }

        if(elseExpr != null) {
            Type type = createTypeNode(elseExpr.getTarget());
            Expression initValue = createDefaultLiteral(type);
            VariableDeclarationStatement vds = createVariableDeclaration(elseExpr, type, initValue);
            listRewrite.insertBefore(vds, parentProbeNode, null);
        }

        //Add an if statement to inject child probes.
        IfStatement ifStmt = null;
        if(thenExpr == null && elseExpr != null) {
            ifStmt = createIfStatement(condExpr.getName(), false);
        } else {
            ifStmt = createIfStatement(condExpr.getName(), true);
        }
        Block thenBlock = (Block)ifStmt.getThenStatement();
        Block elseBlock = null;

        if(thenExpr != null && elseExpr != null) {
            elseBlock = ast.newBlock();
            ifStmt.setElseStatement(elseBlock);
        }
        listRewrite.insertBefore(ifStmt, parentProbeNode, null);

        //Add child probes of thenExpr / elseExpr to an appropriate block.
        if(thenExpr != null) {
            listRewrite = rewrite.getListRewrite(thenBlock, Block.STATEMENTS_PROPERTY);
            pLoc = new ProbeLocation(thenBlock, ProbeLocation.INSERT_LAST);
            thenExpr.setLocation(pLoc);
            injectProbe(thenExpr, MODE_SHORT_CIRCUIT);
        }

        if(elseExpr != null) {
            Block block = thenExpr == null ? thenBlock : elseBlock;
            listRewrite = rewrite.getListRewrite(block, Block.STATEMENTS_PROPERTY);
            pLoc = new ProbeLocation(block, ProbeLocation.INSERT_LAST);
            elseExpr.setLocation(pLoc);
            injectProbe(elseExpr, MODE_SHORT_CIRCUIT);
        }

        //Restore listRewrite and newChildLoc;
        listRewrite = savedListRewrite;
    }

    private void injectProbeForLambdaExpr(Probe p, int mode) {
        LambdaExpression lambda = (LambdaExpression)p.getTargetInProbe();
        ProbeLocation pLoc = null;
        if(lambda.getBody() instanceof Expression body) {
            //For an expression body, create a block for it.
            Expression newExpr = mapper.copy(body);
            Statement newBody = null;
            StructuralPropertyDescriptor desc = null;
            if(CodeUtils.isVoid((LambdaExpression)p.getTarget())) {
                newBody = ast.newExpressionStatement(newExpr);
                desc = ExpressionStatement.EXPRESSION_PROPERTY;
            } else {
                ReturnStatement returnStmt = ast.newReturnStatement();
                returnStmt.setExpression(newExpr);
                newBody = returnStmt;
                desc = ReturnStatement.EXPRESSION_PROPERTY;
            }
            Block block = ast.newBlock();
            block.statements().add(newBody);
            rewrite.replace(lambda.getBody(), block, null);
            listRewrite = rewrite.getListRewrite(block, Block.STATEMENTS_PROPERTY);

            p.setProbeNode(newBody, newBody); //update to new copied body.
            for(Probe child : p.getChildren()) {
                TreePath targetPath = CodeUtils.findTreePath(child.getTarget(), (LambdaExpression)p.getTarget());
                //If the target is the body itself, it should be matched to the expression of the statement.
                if(targetPath.getLocation().equals(LambdaExpression.BODY_PROPERTY)) {
                    targetPath.setLocation(desc);
                }
                child.setPath(targetPath);
                pLoc = new ProbeLocation(newBody, ProbeLocation.INSERT_BEFORE);
                child.setLocation(pLoc);
                injectProbe(child, mode);
            }
        } else {
            //Need to find new locations for the new lambda body.
            for(Probe child : p.getChildren()) {
                LambdaExpression orgLambda = (LambdaExpression)p.getTarget();
                updateChildProbe(child, orgLambda.getBody(), lambda.getBody());
                injectProbe(child, mode);
            }
        }
    }

    private IfStatement createIfStatement(String condVarName, boolean evalIfTrue) {
        IfStatement ifStmt = ast.newIfStatement();
        if(evalIfTrue) {
            ifStmt.setExpression(ast.newSimpleName(condVarName));
        } else {
            PrefixExpression prefix = ast.newPrefixExpression();
            prefix.setOperand(ast.newSimpleName(condVarName));
            prefix.setOperator(PrefixExpression.Operator.NOT);
            ifStmt.setExpression(prefix);
        }
        Block block = ast.newBlock();
        ifStmt.setThenStatement(block);
        return ifStmt;
    }

    private Expression createCastExpression(Type type, Expression initValue) {
        CastExpression castExpr = ast.newCastExpression();
        Type t = (Type)ASTNode.copySubtree(ast, type);
        castExpr.setType(t);
        ParenthesizedExpression expr = ast.newParenthesizedExpression();
        expr.setExpression(initValue);
        castExpr.setExpression(expr);
        return castExpr;
    }

    private <T> VariableDeclarationFragment createVariableDeclarationFragment(Probe p, Type type, Expression initValue) {
        ITypeBinding tb = p.getTarget().resolveTypeBinding();
        if(isCastRequired(tb, p.getTarget())) {
            initValue = createCastExpression(type, initValue);
        }
        VariableDeclarationFragment vdf = ast.newVariableDeclarationFragment();
        SimpleName name = ast.newSimpleName(p.getName());
        vdf.setName(name);
        vdf.setInitializer(initValue);
        return vdf;
    }

    private FieldDeclaration createFieldDeclaration(Probe p, Type type, Expression initValue) {
        VariableDeclarationFragment vdf = createVariableDeclarationFragment(p, type, initValue);
        FieldDeclaration fd = ast.newFieldDeclaration(vdf);
        fd.setType(type);
        FieldDeclaration orgFD = (FieldDeclaration)p.getLocation().getLocNode();
        fd.modifiers().addAll(ast.newModifiers(orgFD.getModifiers()));
        return fd;
    }

    private VariableDeclarationStatement createVariableDeclaration(Probe p, Type type, Expression initValue) {
        VariableDeclarationFragment vdf = createVariableDeclarationFragment(p, type, initValue);
        VariableDeclarationStatement vds = ast.newVariableDeclarationStatement(vdf);
        vds.setType(type);
        return vds;
    }

    private ExpressionStatement createAssignment(Probe p, Type type, Expression initValue) {
        ITypeBinding tb = p.getTarget().resolveTypeBinding();
        if(isCastRequired(tb, p.getTarget())) {
            initValue = createCastExpression(type, initValue);
        }
        Assignment assign = ast.newAssignment();
        SimpleName name = ast.newSimpleName(p.getName());
        assign.setLeftHandSide(name);
        assign.setRightHandSide(initValue);
        ExpressionStatement es = ast.newExpressionStatement(assign);
        return es;
    }

    private boolean isCastRequired(ITypeBinding tb, Expression expr) {
        if(expr instanceof MethodInvocation invoc) {
            //An initializer of a declared variable gets the declared type (createTypeNode), the same target
            //type as in the original code, so no cast is needed.
            if(isDeclaredInitializer(expr))
                return false;
            IMethodBinding mb = invoc.resolveMethodBinding();
            //A generic method without explicit type arguments (e.g. Maps.newHashMap()) infers its type
            //arguments from the target type. Inside a cast there is no target type, so (HashMap<N, X>)(...)
            //becomes HashMap<Object, Object> and does not compile; the declaration's type is the inferred one.
            if(mb != null && invoc.typeArguments().isEmpty() && mb.getMethodDeclaration().isGenericMethod())
                return false;
            ITypeBinding ret = mb != null ? mb.getMethodDeclaration().getReturnType() : null;
            return isCastRequired(ret, tb);
        }
        return false;
    }

    private static boolean isDeclaredInitializer(Expression expr) {
        if(expr.getParent() instanceof VariableDeclarationFragment vdf && expr.equals(vdf.getInitializer())) {
            ASTNode parent = vdf.getParent();
            return parent instanceof VariableDeclarationStatement
                || parent instanceof VariableDeclarationExpression
                || parent instanceof FieldDeclaration;
        }
        return false;
    }

    private boolean isCastRequired(ITypeBinding src, ITypeBinding dst) {
        if(src != null && dst != null
            && src.isParameterizedType() && dst.isParameterizedType()
            && src.getTypeArguments().length == dst.getTypeArguments().length) {
            for(int i=0; i < src.getTypeArguments().length; i++) {
                ITypeBinding srcArg = src.getTypeArguments()[i];
                ITypeBinding dstArg = dst.getTypeArguments()[i];
                if(srcArg.isParameterizedType() && dstArg.isParameterizedType()) {
                    return isCastRequired(srcArg, dstArg);
                } else if(srcArg.isTypeVariable() && dstArg.isTypeVariable()) {
                    ITypeBinding[] srcBounds = srcArg.getTypeBounds();
                    ITypeBinding[] dstBounds = dstArg.getTypeBounds();
                    if(srcBounds.length > 0 && dstBounds.length == 0) {
                        return true;
                    } else if(srcBounds.length > 0 && dstBounds.length > 0) {
                        //TODO: For more safe assignment, compatibility of type bounds should be checked.
                        return false;
                    }
                }
            }
        }
        return false;
    }

    private boolean isBooleanExpression(Expression target) {
        if(target instanceof InfixExpression infix &&
            (infix.getOperator().equals(InfixExpression.Operator.CONDITIONAL_AND)
                || infix.getOperator().equals(InfixExpression.Operator.CONDITIONAL_OR))) {
            return true;
        }
        return false;
    }

    private void replaceWithProbeName(String probeName, TreePath path, ASTNode newNode) {
        TreePath curr = path;
        ASTNode newParent = newNode;
        while(curr.getChild() != null
            && curr.getChild().getLocation() != null) {
            newParent = curr.getNode(newParent);
            curr = curr.getChild();
        }
        Name name = ast.newName(probeName);
        curr.setNode(name, newParent);
    }

    private void replaceTargetWithName(Probe p) {
        SimpleName name = ast.newSimpleName(p.getName());
        CodeUtils.replaceNodeWithRewrite(p.getTarget(), name, rewrite);
    }

    private String rewriteSourceCode(Path outFilePath) {
        String newSource = null;
        try {
            if(missingClasses.size() > 0) {
                addImportDeclarations();
            }
            TextEdit edits = rewrite.rewriteAST(doc, JavaCore.getDefaultOptions());
            mapper.setEdits(edits, doc.getLength());
            edits.apply(doc);
            newSource = doc.get();
            Files.writeString(outFilePath, newSource);
            matcher = mapper.createMatcher(newSource);
        } catch (MalformedTreeException | BadLocationException e) {
            e.printStackTrace();
        } catch (IOException e) {
            e.printStackTrace();
            System.err.println("Failed to rewrite code to " + outFilePath.toString());
        }
        return newSource;
    }

    private void addImportDeclarations() {
        AST ast = cu.getAST();
        ListRewrite listRewrite = rewrite.getListRewrite(cu, CompilationUnit.IMPORTS_PROPERTY);

        for(String missing : missingClasses) {
            ImportDeclaration importDeclaration = ast.newImportDeclaration();
            importDeclaration.setName(ast.newName(missing));
            listRewrite.insertLast(importDeclaration, null);
        }
    }

    private String getImportedClasses() {
        List<String> packageNames = new ArrayList<>();
        cu.accept(new ASTVisitor() {
            @Override
            public boolean visit(ImportDeclaration node) {
                importedClasses.add(node.getName().getFullyQualifiedName());
                return false;
            }

            @Override
            public boolean visit(PackageDeclaration node) {
                packageNames.add(node.getName().toString());
                return false;
            }

            //Types referred to by simple name (declared, same-package, imported): see CodeUtils.getTypeNode.
            @Override
            public boolean visit(SimpleName node) {
                if(node.getParent() instanceof org.eclipse.jdt.core.dom.QualifiedName qn && qn.getName() == node)
                    return false;
                if(node.resolveBinding() instanceof ITypeBinding tb && !tb.isRecovered() && !tb.isTypeVariable()
                    && !tb.isPrimitive() && !tb.isArray()) {
                    String qualified = tb.getErasure().getQualifiedName();
                    if(qualified != null && !qualified.isEmpty())
                        boundTypes.add(qualified);
                }
                return false;
            }
        });

        return packageNames.size() > 0 ? packageNames.get(0) : null;
    }

    private VariableDeclarationStatement addMarker(ListRewrite markerRewrite, ASTNode loc, String marker,
        Map<String, SimpleEntry<VariableDeclarationStatement, ListRewrite>> map) {
        ProbeLocation pLoc = new ProbeLocation(loc, ProbeLocation.INSERT_BEFORE);
        return addMarker(markerRewrite, pLoc, marker, map);
    }

    private VariableDeclarationStatement addMarker(ListRewrite markerRewrite, ProbeLocation pLoc, String marker,
        Map<String, SimpleEntry<VariableDeclarationStatement, ListRewrite>> map) {
        int startLine = pLoc.getStartLine(cu);
        int endLine = pLoc.getEndLine(cu);
        String markerName;
        if(pLoc.isInsertLast()) {
            //For INSERT_LAST case, use the line after the end line is the actual location.
            endLine = endLine + 1;
            markerName = marker + endLine;
        } else {
            markerName = marker + startLine;
        }
        return addMarker(markerRewrite, pLoc, markerName, startLine, endLine, map);
    }

    private VariableDeclarationStatement addMarker(ListRewrite markerRewrite, ProbeLocation pLoc, String markerName,
        int startLine, int endLine, Map<String, SimpleEntry<VariableDeclarationStatement, ListRewrite>> map) {
        if(map.containsKey(markerName)) {
            if(markerName.startsWith(MARKER_START)) {
                //Ignore duplicate start markers and return the existing one.
                return map.get(markerName).getKey();
            } else {
                //Remove duplicate end markers.
                ASTNode oldMarker = map.get(markerName).getKey();
                ListRewrite oldMarkerRewrite = map.get(markerName).getValue();
                oldMarkerRewrite.remove(oldMarker, null);
            }
        }
        SimpleName name = ast.newSimpleName(markerName);
        mapper.addName(markerName);
        VariableDeclarationFragment vdf = ast.newVariableDeclarationFragment();
        vdf.setName(name);
        vdf.setInitializer(ast.newNumberLiteral(String.valueOf(endLine)));
        VariableDeclarationStatement vds = ast.newVariableDeclarationStatement(vdf);
        PrimitiveType intType = ast.newPrimitiveType(PrimitiveType.INT);
        vds.setType(intType);

        pLoc.insert(vds, markerRewrite);
        map.put(markerName, new SimpleEntry<>(vds, markerRewrite));
        return vds;
    }

    private Type createTypeNode(Expression expr) {
        ITypeBinding tb = null;
        //For variables, need to use the variable's type binding.
        if(expr instanceof Name name) {
            IBinding binding = name.resolveBinding();
            if(binding instanceof IVariableBinding vb)
                tb = vb.getType();
        } else {
            tb = expr.resolveTypeBinding();
        }
        //For wildcard type, need to use it's bound, or Object if there is none.
        if(tb != null) {
            if(expr.getParent() instanceof VariableDeclarationFragment vdf){
                //For an initializer of VDF, use VDF's type; not for an unboxed initializer (int i = getInteger()):
                //the probe keeps the boxed value, so a null is stored and the NPE names the probe variable.
                if(expr.equals(vdf.getInitializer()) && !expr.resolveUnboxing()) {
                    ASTNode parent = vdf.getParent();
                    Type t = null;
                    if(parent instanceof VariableDeclarationStatement vds) {
                        t = vds.getType();
                    } else if(parent instanceof VariableDeclarationExpression vde) {
                        t = vde.getType();
                    } else if(parent instanceof FieldDeclaration fd) {
                        t = fd.getType();
                    }
                    if(t != null && vdf.extraDimensions().size() > 0)
                        t = createArrayType(t, vdf.extraDimensions());
                    if(t != null)
                        return (Type)ASTNode.copySubtree(ast, t);
                }
            } else if(tb.isCapture() || tb.isWildcardType()) {
                ITypeBinding[] bounds = tb.getTypeBounds();
                tb = bounds.length > 0 ? bounds[0] : null;
            }
            return CodeUtils.getTypeNode(ast, tb, packageName, importedClasses, missingClasses, boundTypes);
        } else {
            return ast.newSimpleType(ast.newName("Object"));
        }
    }

    private ArrayType createArrayType(Type t, List<Dimension> dimensions) {
        ArrayType arrayType = ast.newArrayType((Type)ASTNode.copySubtree(ast, t));
        arrayType.dimensions().clear();
        for(Dimension dimension : dimensions)
            arrayType.dimensions().add(ASTNode.copySubtree(ast, dimension));
        return arrayType;
    }

    private Expression createDefaultLiteral(Type type) {
        return createDefaultLiteral(type, false);
    }

    private Expression createDefaultLiteral(Type type, boolean defaultBoolean) {
        if(type != null && type instanceof PrimitiveType primitive) {
            PrimitiveType.Code code = primitive.getPrimitiveTypeCode();
            if(code.equals(PrimitiveType.BOOLEAN)) {
                return ast.newBooleanLiteral(defaultBoolean);
            } else if(code.equals(PrimitiveType.CHAR)) {
                CharacterLiteral literal = ast.newCharacterLiteral();
                literal.setCharValue(' ');
                return literal;
            } else if(code.equals(PrimitiveType.DOUBLE) || code.equals(PrimitiveType.FLOAT)) {
                return ast.newNumberLiteral("0.0");
            } else {
                return ast.newNumberLiteral("0");
            }
        }
        return ast.newNullLiteral();
    }

    public LineMatcher getLineMatcher() {
        return matcher;
    }

    private class LocationInfo {
        private Statement loc;
        private ListRewrite listRewrite;
        private TreePath path;
        private List<ExpressionStatement> statements;

        public LocationInfo(Statement loc, ListRewrite listRewrite, TreePath path,
                List<ExpressionStatement> statements) {
            this.loc = loc;
            this.listRewrite = listRewrite;
            this.path = path;
            this.statements = statements;
        }

        public LocationInfo(Statement loc, ListRewrite listRewrite, TreePath path) {
            this(loc, listRewrite, path, null);
        }

        public LocationInfo(Statement loc, ListRewrite listRewrite) {
            this(loc, listRewrite, null, new ArrayList<>());
        }

        public Statement getLoc() {
            return loc;
        }

        public ListRewrite getListRewrite() {
            return listRewrite;
        }

        public TreePath getPath() {
            return path;
        }

        public List<ExpressionStatement> statements() {
            if(statements == null)
                statements = new ArrayList<>();
            return statements;
        }
    }
}