package logicfl.coverage;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.AbstractTypeDeclaration;
import org.eclipse.jdt.core.dom.AnonymousClassDeclaration;
import org.eclipse.jdt.core.dom.Block;
import org.eclipse.jdt.core.dom.CatchClause;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.DoStatement;
import org.eclipse.jdt.core.dom.EnhancedForStatement;
import org.eclipse.jdt.core.dom.Expression;
import org.eclipse.jdt.core.dom.ForStatement;
import org.eclipse.jdt.core.dom.IfStatement;
import org.eclipse.jdt.core.dom.Initializer;
import org.eclipse.jdt.core.dom.LambdaExpression;
import org.eclipse.jdt.core.dom.LabeledStatement;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.Statement;
import org.eclipse.jdt.core.dom.SwitchCase;
import org.eclipse.jdt.core.dom.SwitchStatement;
import org.eclipse.jdt.core.dom.SynchronizedStatement;
import org.eclipse.jdt.core.dom.TryStatement;
import org.eclipse.jdt.core.dom.WhileStatement;

/**
 * Lines that must have been executed when a line of a stack trace was executed, found from the AST.
 *
 * <p>JaCoCo marks a line covered only when a probe placed after it runs. A method left by an exception
 * (every method on a failure trace) can therefore have executed lines reported as not covered: the lines
 * between its last probe and the line in the trace. Lines without bytecode (e.g., case labels) are never covered.
 * For each trace line, this class takes the statements which dominate it in the AST of its method:
 * the statements before it in each enclosing block (only their headers for compound statements, since
 * their bodies may be skipped), the headers of enclosing statements, and the case label which leads to it
 * in an enclosing switch.</p>
 */
public class TraceDominators {

    private final CompilationUnit cu;
    private final Set<Integer> lines = new TreeSet<>();

    private TraceDominators(CompilationUnit cu) {
        this.cu = cu;
    }

    public static Set<Integer> collect(CompilationUnit cu, Set<Integer> traceLines) {
        TraceDominators d = new TraceDominators(cu);
        for(int line : traceLines) {
            Statement s = d.innermostStatement(line);
            if(s != null)
                d.coverDominators(s, line);
        }
        return d.lines;
    }

    private Statement innermostStatement(int line) {
        List<Statement> found = new ArrayList<>();
        cu.accept(new ASTVisitor() {
            @Override
            public void preVisit(ASTNode node) {
                if(node instanceof Statement s && !(node instanceof Block)
                    && start(s) <= line && line <= end(s))
                    found.add(s);
            }
        });
        //The last statement visited is the innermost one.
        return found.isEmpty() ? null : found.get(found.size() - 1);
    }

    private void coverDominators(Statement stmt, int line) {
        cover(start(stmt), line);
        ASTNode node = stmt;
        while(node.getParent() != null && !isBoundary(node.getParent())) {
            ASTNode parent = node.getParent();
            if(parent instanceof Block block) {
                for(Object o : block.statements()) {
                    if(o == node) break;
                    coverStatement((Statement)o);
                }
            } else if(parent instanceof SwitchStatement sw) {
                cover(sw.getExpression());
                SwitchCase label = null;
                for(Object o : sw.statements()) {
                    if(o == node) break;
                    if(o instanceof SwitchCase sc) label = sc;
                }
                if(label != null)
                    cover(start(label), end(label));
            } else if(parent instanceof Statement s) {
                coverHeader(s, node);
            } else if(parent instanceof CatchClause cc) {
                cover(start(cc), start(cc.getBody()));
            }
            node = parent;
        }
    }

    private boolean isBoundary(ASTNode node) {
        return node instanceof MethodDeclaration || node instanceof Initializer
            || node instanceof LambdaExpression || node instanceof AnonymousClassDeclaration
            || node instanceof AbstractTypeDeclaration;
    }

    /** A statement before the trace line in the same block: all of a simple statement, the header of a compound one. */
    private void coverStatement(Statement s) {
        if(s instanceof IfStatement || s instanceof WhileStatement || s instanceof ForStatement
            || s instanceof EnhancedForStatement || s instanceof DoStatement || s instanceof SwitchStatement
            || s instanceof TryStatement || s instanceof SynchronizedStatement || s instanceof LabeledStatement
            || s instanceof Block) {
            coverHeader(s, null);
        } else {
            cover(start(s), end(s));
        }
    }

    /** The part of a compound statement which runs before its child (or before any child, if child is null). */
    private void coverHeader(Statement s, ASTNode child) {
        if(s instanceof IfStatement is) {
            cover(is.getExpression());
        } else if(s instanceof WhileStatement ws) {
            cover(ws.getExpression());
        } else if(s instanceof ForStatement fs) {
            for(Object o : fs.initializers()) cover((Expression)o);
            if(fs.getExpression() != null) cover(fs.getExpression());
        } else if(s instanceof EnhancedForStatement es) {
            cover(es.getExpression());
        } else if(s instanceof SwitchStatement ss) {
            cover(ss.getExpression());
        } else if(s instanceof SynchronizedStatement ss) {
            cover(ss.getExpression());
        } else if(s instanceof DoStatement ds && child == ds.getExpression()) {
            cover(ds.getBody());
        } else {
            cover(start(s), start(s));
        }
    }

    private void cover(ASTNode node) {
        cover(start(node), end(node));
    }

    private void cover(int from, int to) {
        for(int l = from; l <= to; l++)
            lines.add(l);
    }

    private int start(ASTNode node) {
        return cu.getLineNumber(node.getStartPosition());
    }

    private int end(ASTNode node) {
        return cu.getLineNumber(node.getStartPosition() + node.getLength() - 1);
    }
}
