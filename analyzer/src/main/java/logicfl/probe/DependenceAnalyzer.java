package logicfl.probe;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.TypeDeclarationStatement;
import org.eclipse.jdt.core.dom.AnonymousClassDeclaration;
import org.eclipse.jdt.core.dom.Assignment;
import org.eclipse.jdt.core.dom.Block;
import org.eclipse.jdt.core.dom.BreakStatement;
import org.eclipse.jdt.core.dom.CatchClause;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.ContinueStatement;
import org.eclipse.jdt.core.dom.DoStatement;
import org.eclipse.jdt.core.dom.EnhancedForStatement;
import org.eclipse.jdt.core.dom.Expression;
import org.eclipse.jdt.core.dom.ForStatement;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.IfStatement;
import org.eclipse.jdt.core.dom.LabeledStatement;
import org.eclipse.jdt.core.dom.LambdaExpression;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.PostfixExpression;
import org.eclipse.jdt.core.dom.PrefixExpression;
import org.eclipse.jdt.core.dom.ReturnStatement;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.SingleVariableDeclaration;
import org.eclipse.jdt.core.dom.Statement;
import org.eclipse.jdt.core.dom.SwitchCase;
import org.eclipse.jdt.core.dom.SwitchStatement;
import org.eclipse.jdt.core.dom.SynchronizedStatement;
import org.eclipse.jdt.core.dom.ThrowStatement;
import org.eclipse.jdt.core.dom.TryStatement;
import org.eclipse.jdt.core.dom.VariableDeclarationExpression;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;
import org.eclipse.jdt.core.dom.VariableDeclarationStatement;
import org.eclipse.jdt.core.dom.WhileStatement;

import logicfl.logic.DependenceFact;
import logicfl.logic.Facts;
import logicfl.logic.codefacts.CodeEntity;
import logicfl.logic.codefacts.MethodDecl;
import logicfl.logic.codefacts.NameRef;
import logicfl.utils.CodeUtils;

/**
 * Intra-procedural dependence analysis on a statement-level control flow graph.
 *
 * <p>For each method body, it builds a control flow graph whose nodes are statements
 * (with the parts of a {@code for} statement as separate nodes), and computes</p>
 * <ul>
 *  <li>control dependences, with post-dominators, and</li>
 *  <li>def-use pairs of local variables and parameters, with reaching definitions.</li>
 * </ul>
 * <p>Only direct dependences are exported, so the number of facts is linear in practice.
 * Nodes without identifiers in the code facts (e.g., not covered) are skipped.</p>
 */
public class DependenceAnalyzer {

    private static final String TRUE = "true";
    private static final String FALSE = "false";
    private static final String CASE = "case";
    private static final String EXCEPTION = "exception";

    private final CompilationUnit cu;
    private final Facts facts;
    private final String classId;

    //CFG of the current method.
    private List<ASTNode> nodes;
    private Map<ASTNode, Integer> index;
    private List<Map<Integer, String>> succ;
    private int entry;
    private int exit;

    //Targets of break and continue.
    private Deque<Jump> jumps;

    private record Jump(String label, ASTNode stmt, int breakTarget, int continueTarget) {}

    public DependenceAnalyzer(CompilationUnit cu, Facts facts, String classId) {
        this.cu = cu;
        this.facts = facts;
        this.classId = classId;
    }

    public void run() {
        cu.accept(new ASTVisitor() {
            @Override
            public boolean visit(MethodDeclaration node) {
                if(node.getBody() != null)
                    analyze(node);
                return true;
            }
        });
    }

    private void analyze(MethodDeclaration method) {
        nodes = new ArrayList<>();
        index = new HashMap<>();
        succ = new ArrayList<>();
        jumps = new ArrayDeque<>();
        entry = addNode(method);
        exit = addNode(null);
        int bodyEntry = build(method.getBody(), exit);
        addEdge(entry, bodyEntry, null);

        exportControlDependences(method);
        exportDefUses(method);
    }

    // ---------- CFG construction ----------

    private int addNode(ASTNode node) {
        int i = nodes.size();
        nodes.add(node);
        succ.add(new LinkedHashMap<>());
        if(node != null)
            index.put(node, i);
        return i;
    }

    private void addEdge(int from, int to, String label) {
        Map<Integer, String> s = succ.get(from);
        if(!s.containsKey(to) || s.get(to) == null)
            s.put(to, label);
    }

    /** Builds the CFG of a statement whose normal successor is next, and returns its entry node. */
    @SuppressWarnings("unchecked")
    private int build(Statement stmt, int next) {
        if(stmt == null)
            return next;
        if(stmt instanceof Block block) {
            int n = next;
            List<Statement> stmts = block.statements();
            for(int i = stmts.size()-1; i >= 0; i--)
                n = build(stmts.get(i), n);
            return n;
        } else if(stmt instanceof IfStatement s) {
            int cond = addNode(s);
            addEdge(cond, build(s.getThenStatement(), next), TRUE);
            addEdge(cond, s.getElseStatement() == null ? next : build(s.getElseStatement(), next), FALSE);
            return cond;
        } else if(stmt instanceof WhileStatement s) {
            int cond = addNode(s);
            jumps.push(new Jump(label(s), s, next, cond));
            int body = build(s.getBody(), cond);
            jumps.pop();
            addEdge(cond, body, TRUE);
            addEdge(cond, next, FALSE);
            return cond;
        } else if(stmt instanceof DoStatement s) {
            int cond = addNode(s);
            jumps.push(new Jump(label(s), s, next, cond));
            int body = build(s.getBody(), cond);
            jumps.pop();
            addEdge(cond, body, TRUE);
            addEdge(cond, next, FALSE);
            return body;
        } else if(stmt instanceof ForStatement s) {
            Expression condExpr = s.getExpression();
            int cond = addNode(condExpr != null ? condExpr : s);
            List<Expression> updaters = s.updaters();
            int update = cond;
            for(int i = updaters.size()-1; i >= 0; i--) {
                int u = addNode(updaters.get(i));
                addEdge(u, update, null);
                update = u;
            }
            jumps.push(new Jump(label(s), s, next, update));
            int body = build(s.getBody(), update);
            jumps.pop();
            addEdge(cond, body, TRUE);
            if(condExpr != null)
                addEdge(cond, next, FALSE);
            int n = cond;
            List<Expression> inits = s.initializers();
            for(int i = inits.size()-1; i >= 0; i--) {
                int init = addNode(inits.get(i));
                addEdge(init, n, null);
                n = init;
            }
            return n;
        } else if(stmt instanceof EnhancedForStatement s) {
            int header = addNode(s);
            jumps.push(new Jump(label(s), s, next, header));
            int body = build(s.getBody(), header);
            jumps.pop();
            addEdge(header, body, TRUE);
            addEdge(header, next, FALSE);
            return header;
        } else if(stmt instanceof SwitchStatement s) {
            int sw = addNode(s);
            jumps.push(new Jump(label(s), s, next, -1));
            List<Statement> stmts = s.statements();
            int n = next;
            boolean hasDefault = false;
            for(int i = stmts.size()-1; i >= 0; i--) {
                Statement child = stmts.get(i);
                if(child instanceof SwitchCase sc) {
                    int c = addNode(sc);
                    addEdge(c, n, null);
                    addEdge(sw, c, CASE);
                    if(sc.isDefault())
                        hasDefault = true;
                    n = c;
                } else {
                    n = build(child, n);
                }
            }
            jumps.pop();
            if(!hasDefault)
                addEdge(sw, next, FALSE);
            return sw;
        } else if(stmt instanceof LabeledStatement s) {
            return build(s.getBody(), next);
        } else if(stmt instanceof TryStatement s) {
            int after = s.getFinally() != null ? build(s.getFinally(), next) : next;
            int body = build(s.getBody(), after);
            int t = addNode(s);
            addEdge(t, body, null);
            for(Object o : s.catchClauses()) {
                CatchClause cc = (CatchClause)o;
                addEdge(t, build(cc.getBody(), after), EXCEPTION);
            }
            return t;
        } else if(stmt instanceof SynchronizedStatement s) {
            int sync = addNode(s);
            addEdge(sync, build(s.getBody(), next), null);
            return sync;
        } else if(stmt instanceof ReturnStatement || stmt instanceof ThrowStatement) {
            int n = addNode(stmt);
            addEdge(n, exit, null);
            return n;
        } else if(stmt instanceof BreakStatement s) {
            int n = addNode(s);
            addEdge(n, jumpTarget(s.getLabel() == null ? null : s.getLabel().getIdentifier(), true, next), null);
            return n;
        } else if(stmt instanceof ContinueStatement s) {
            int n = addNode(s);
            addEdge(n, jumpTarget(s.getLabel() == null ? null : s.getLabel().getIdentifier(), false, next), null);
            return n;
        } else {
            int n = addNode(stmt);
            addEdge(n, next, null);
            return n;
        }
    }

    private String label(Statement s) {
        return s.getParent() instanceof LabeledStatement ls ? ls.getLabel().getIdentifier() : null;
    }

    private int jumpTarget(String label, boolean isBreak, int fallback) {
        for(Jump j : jumps) {
            if(label != null && !label.equals(j.label()))
                continue;
            int target = isBreak ? j.breakTarget() : j.continueTarget();
            if(target >= 0)
                return target;
            if(label != null)
                break;
        }
        return fallback;
    }

    // ---------- Control dependence ----------

    private void exportControlDependences(MethodDeclaration method) {
        int n = nodes.size();
        //Post-dominators with an iterative data flow analysis on the reverse CFG.
        BitSet all = new BitSet(n);
        all.set(0, n);
        BitSet[] pdom = new BitSet[n];
        for(int i = 0; i < n; i++) {
            pdom[i] = (BitSet)all.clone();
        }
        pdom[exit] = new BitSet(n);
        pdom[exit].set(exit);
        boolean changed = true;
        while(changed) {
            changed = false;
            for(int i = 0; i < n; i++) {
                if(i == exit)
                    continue;
                BitSet b = null;
                for(int s : succ.get(i).keySet()) {
                    if(b == null)
                        b = (BitSet)pdom[s].clone();
                    else
                        b.and(pdom[s]);
                }
                if(b == null)
                    b = new BitSet(n);
                b.set(i);
                if(!b.equals(pdom[i])) {
                    pdom[i] = b;
                    changed = true;
                }
            }
        }
        //Ferrante et al.: for an edge (a, b) where b does not post-dominate a,
        //nodes post-dominating b but not a are control dependent on a.
        Set<String> exported = new HashSet<>();
        for(int a = 0; a < n; a++) {
            Map<Integer, String> s = succ.get(a);
            if(s.size() < 2)
                continue;
            for(Map.Entry<Integer, String> e : s.entrySet()) {
                int b = e.getKey();
                if(pdom[a].get(b))
                    continue;
                for(int x = pdom[b].nextSetBit(0); x >= 0; x = pdom[b].nextSetBit(x+1)) {
                    if(x == exit || (pdom[a].get(x) && x != a))
                        continue;
                    String dependent = nodeId(x);
                    String controller = nodeId(a);
                    String label = e.getValue() == null ? CASE : e.getValue();
                    if(dependent != null && controller != null
                        && exported.add(dependent + "," + controller + "," + label))
                        facts.getPredicates(classId).add(DependenceFact.controlDep(dependent, controller, label));
                }
            }
        }
    }

    // ---------- Def-use ----------

    private void exportDefUses(MethodDeclaration method) {
        int n = nodes.size();
        //Definitions: (variable key, node).
        List<String> defVars = new ArrayList<>();
        List<Integer> defNodes = new ArrayList<>();
        List<Set<String>> defsOf = new ArrayList<>();
        List<Set<String>> usesOf = new ArrayList<>();
        Map<String, String> varIds = new HashMap<>();
        for(int i = 0; i < n; i++) {
            Set<String> defs = new LinkedHashSet<>();
            Set<String> uses = new LinkedHashSet<>();
            if(i == entry) {
                for(Object o : method.parameters()) {
                    SingleVariableDeclaration p = (SingleVariableDeclaration)o;
                    addVar(p.getName(), defs, varIds);
                }
            } else if(nodes.get(i) != null) {
                collect(nodes.get(i), defs, uses, varIds);
            }
            defsOf.add(defs);
            usesOf.add(uses);
            for(String d : defs) {
                defVars.add(d);
                defNodes.add(i);
            }
        }
        //Reaching definitions.
        int m = defVars.size();
        BitSet[] gen = new BitSet[n];
        BitSet[] kill = new BitSet[n];
        for(int i = 0; i < n; i++) {
            gen[i] = new BitSet(m);
            kill[i] = new BitSet(m);
            for(int d = 0; d < m; d++) {
                if(defsOf.get(i).contains(defVars.get(d))) {
                    if(defNodes.get(d) == i)
                        gen[i].set(d);
                    else
                        kill[i].set(d);
                }
            }
        }
        List<List<Integer>> pred = new ArrayList<>();
        for(int i = 0; i < n; i++)
            pred.add(new ArrayList<>());
        for(int i = 0; i < n; i++)
            for(int s : succ.get(i).keySet())
                pred.get(s).add(i);
        BitSet[] in = new BitSet[n];
        BitSet[] out = new BitSet[n];
        for(int i = 0; i < n; i++) {
            in[i] = new BitSet(m);
            out[i] = (BitSet)gen[i].clone();
        }
        boolean changed = true;
        while(changed) {
            changed = false;
            for(int i = 0; i < n; i++) {
                BitSet b = new BitSet(m);
                for(int p : pred.get(i))
                    b.or(out[p]);
                in[i] = b;
                BitSet o = (BitSet)b.clone();
                o.andNot(kill[i]);
                o.or(gen[i]);
                if(!o.equals(out[i])) {
                    out[i] = o;
                    changed = true;
                }
            }
        }
        Set<String> exported = new HashSet<>();
        for(int i = 0; i < n; i++) {
            String useNode = nodeId(i);
            if(useNode == null)
                continue;
            for(String var : usesOf.get(i)) {
                for(int d = in[i].nextSetBit(0); d >= 0; d = in[i].nextSetBit(d+1)) {
                    if(!defVars.get(d).equals(var))
                        continue;
                    String defNode = nodeId(defNodes.get(d));
                    String varId = varIds.get(var);
                    if(defNode != null && varId != null
                        && exported.add(varId + "," + defNode + "," + useNode))
                        facts.getPredicates(classId).add(DependenceFact.defUse(varId, defNode, useNode));
                }
            }
        }
    }

    /** Collects local variables (and parameters) defined and used in the own part of a CFG node. */
    private void collect(ASTNode node, Set<String> defs, Set<String> uses, Map<String, String> varIds) {
        List<ASTNode> parts = ownParts(node);
        for(ASTNode part : parts) {
            part.accept(new ASTVisitor() {
                @Override
                public boolean visit(AnonymousClassDeclaration n) { return false; }
                @Override
                public boolean visit(LambdaExpression n) { return false; }
                @Override
                public boolean visit(TypeDeclarationStatement n) { return false; }
                @Override
                public boolean visit(SimpleName name) {
                    String key = localKey(name);
                    if(key == null)
                        return false;
                    varIds.computeIfAbsent(key, k -> varId(name));
                    ASTNode parent = name.getParent();
                    if(parent instanceof VariableDeclarationFragment f && f.getName() == name) {
                        if(f.getInitializer() != null || f.getParent() instanceof VariableDeclarationExpression)
                            defs.add(key);
                    } else if(parent instanceof SingleVariableDeclaration sv && sv.getName() == name) {
                        defs.add(key);
                    } else if(parent instanceof Assignment a && a.getLeftHandSide() == name) {
                        defs.add(key);
                        if(a.getOperator() != Assignment.Operator.ASSIGN)
                            uses.add(key);
                    } else if((parent instanceof PostfixExpression)
                        || (parent instanceof PrefixExpression pe
                            && (pe.getOperator() == PrefixExpression.Operator.INCREMENT
                                || pe.getOperator() == PrefixExpression.Operator.DECREMENT))) {
                        defs.add(key);
                        uses.add(key);
                    } else {
                        uses.add(key);
                    }
                    return false;
                }
            });
        }
    }

    /** The parts of a CFG node which are evaluated at the node (not nested statements). */
    private List<ASTNode> ownParts(ASTNode node) {
        List<ASTNode> parts = new ArrayList<>();
        if(node instanceof IfStatement s) {
            parts.add(s.getExpression());
        } else if(node instanceof WhileStatement s) {
            parts.add(s.getExpression());
        } else if(node instanceof DoStatement s) {
            parts.add(s.getExpression());
        } else if(node instanceof ForStatement) {
            //A for statement without a condition: nothing evaluated.
        } else if(node instanceof EnhancedForStatement s) {
            parts.add(s.getParameter());
            parts.add(s.getExpression());
        } else if(node instanceof SwitchStatement s) {
            parts.add(s.getExpression());
        } else if(node instanceof SynchronizedStatement s) {
            parts.add(s.getExpression());
        } else if(node instanceof TryStatement s) {
            parts.addAll(s.resources());
        } else if(node instanceof SwitchCase || node instanceof BreakStatement || node instanceof ContinueStatement) {
            //Nothing to evaluate for variables.
        } else if(node instanceof VariableDeclarationStatement
            || node instanceof Statement || node instanceof Expression) {
            parts.add(node);
        }
        return parts;
    }

    private void addVar(SimpleName name, Set<String> defs, Map<String, String> varIds) {
        String key = localKey(name);
        if(key != null) {
            defs.add(key);
            varIds.computeIfAbsent(key, k -> varId(name));
        }
    }

    private String localKey(SimpleName name) {
        IBinding b = name.resolveBinding();
        if(b instanceof IVariableBinding vb && !vb.isField())
            return vb.getKey();
        return null;
    }

    private String varId(SimpleName name) {
        IBinding b = name.resolveBinding();
        Map<String, NameRef> map = facts.getNameRefMap().get(b.getKind());
        NameRef ref = map != null ? map.get(b.getKey()) : null;
        return ref != null ? ref.getId() : null;
    }

    /** Identifier of a CFG node in code facts: statements, for statement parts, and the method itself for entry. */
    private String nodeId(int i) {
        ASTNode node = nodes.get(i);
        if(node == null)
            return null;
        if(i == entry) {
            int startLine = CodeUtils.getStartLine(node, cu);
            MethodDecl m = facts.getMethods(classId).get(startLine);
            return m != null ? m.getId() : null;
        }
        CodeEntity ce = facts.getStmtMap(classId).get(node);
        if(ce == null)
            ce = facts.getExprMap(classId).get(node);
        if(ce == null)
            ce = facts.getNameMap(classId).get(node);
        if(ce == null)
            ce = facts.getLiteralMap(classId).get(node);
        return ce != null ? ce.getId() : null;
    }
}
