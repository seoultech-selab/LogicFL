package logicfl.probe;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.Block;
import org.eclipse.jdt.core.dom.BodyDeclaration;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.Expression;
import org.eclipse.jdt.core.dom.Statement;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;

import logicfl.utils.CodeUtils;

/**
 * The probes of a class by their positions in the source code. {@link ProbeInjector} changes the AST and the probes,
 * so that this record is needed to inject the probes again without the ones which cannot be compiled.
 */
public class ProbeRecord {

    private record Position(int start, int length, int nodeType) {
        static Position of(ASTNode node) {
            return node == null ? null : new Position(node.getStartPosition(), node.getLength(), node.getNodeType());
        }
    }

    /** @param declaration the declaration without an initial value of the probed variable, or {@code null}. */
    private record Entry(String name, Position target, Position location, Position declaration, List<Entry> children) {}

    private List<Entry> entries;

    /** This should be created before the probes are injected. */
    public ProbeRecord(List<Probe> probes, Map<Probe, VariableDeclarationFragment> nonInitMap) {
        entries = record(probes, nonInitMap);
    }

    private static List<Entry> record(List<Probe> probes, Map<Probe, VariableDeclarationFragment> nonInitMap) {
        List<Entry> entries = new ArrayList<>();
        for(Probe p : probes)
            entries.add(new Entry(p.getName(), Position.of(p.getTarget()), Position.of(p.getLocation().getLocNode()),
                Position.of(nonInitMap.get(p)), record(p.getChildren(), nonInitMap)));
        return entries;
    }

    /**
     * Remove the probes of the statements at the given lines. All probes of a statement are removed together,
     * so that its expressions are evaluated as in the original code. If statements with probes are nested,
     * the innermost one is taken first.
     *
     * @param lines the lines of the original source code.
     * @param cu a new AST of the source code.
     * @return whether a probe was removed.
     */
    public boolean removeProbes(Set<Integer> lines, CompilationUnit cu) {
        Map<Position, ASTNode> nodes = findNodes(cu);
        Set<ASTNode> removed = new HashSet<>();
        for(int line : lines) {
            ASTNode innermost = null;
            for(ASTNode owner : getOwners(entries, nodes, new HashSet<>())) {
                if(CodeUtils.getStartLine(owner, cu) <= line && line <= CodeUtils.getEndLine(owner, cu)
                    && (innermost == null || owner.getLength() < innermost.getLength()))
                    innermost = owner;
            }
            if(innermost != null)
                removed.add(innermost);
        }
        entries = remove(entries, nodes, removed);
        return !removed.isEmpty();
    }

    private static Set<ASTNode> getOwners(List<Entry> entries, Map<Position, ASTNode> nodes, Set<ASTNode> owners) {
        for(Entry e : entries) {
            owners.add(getOwner(nodes.get(e.target)));
            getOwners(e.children, nodes, owners);
        }
        return owners;
    }

    /** The probes in a removed probe, but in another statement (e.g., in the body of a lambda), are kept. */
    private static List<Entry> remove(List<Entry> entries, Map<Position, ASTNode> nodes, Set<ASTNode> removed) {
        List<Entry> kept = new ArrayList<>();
        for(Entry e : entries) {
            List<Entry> children = remove(e.children, nodes, removed);
            if(removed.contains(getOwner(nodes.get(e.target))))
                kept.addAll(children);
            else
                kept.add(new Entry(e.name, e.target, e.location, e.declaration, children));
        }
        return kept;
    }

    /** The statement, or the declaration of a field, which evaluates the node. */
    private static ASTNode getOwner(ASTNode node) {
        while(!(node instanceof Statement && !(node instanceof Block)) && !(node instanceof BodyDeclaration)
            && node.getParent() != null)
            node = node.getParent();
        return node;
    }

    /** Create the probes for a new AST of the source code. */
    public List<Probe> createProbes(CompilationUnit cu, Map<Probe, VariableDeclarationFragment> nonInitMap) {
        return createProbes(entries, findNodes(cu), nonInitMap);
    }

    private static List<Probe> createProbes(List<Entry> entries, Map<Position, ASTNode> nodes,
        Map<Probe, VariableDeclarationFragment> nonInitMap) {
        List<Probe> probes = new ArrayList<>();
        for(Entry e : entries) {
            Probe probe = new Probe(e.name, (Expression)nodes.get(e.target), new ProbeLocation(nodes.get(e.location)));
            if(e.declaration != null)
                nonInitMap.put(probe, (VariableDeclarationFragment)nodes.get(e.declaration));
            createProbes(e.children, nodes, nonInitMap).forEach(probe::addChild);
            probes.add(probe);
        }
        return probes;
    }

    public Set<String> getNames() {
        Set<String> names = new HashSet<>();
        addNames(entries, names);
        return names;
    }

    private static void addNames(List<Entry> entries, Set<String> names) {
        for(Entry e : entries) {
            names.add(e.name);
            addNames(e.children, names);
        }
    }

    private static Map<Position, ASTNode> findNodes(CompilationUnit cu) {
        Map<Position, ASTNode> nodes = new HashMap<>();
        cu.accept(new ASTVisitor() {
            @Override
            public void preVisit(ASTNode node) {
                nodes.putIfAbsent(Position.of(node), node);
            }
        });
        return nodes;
    }
}
