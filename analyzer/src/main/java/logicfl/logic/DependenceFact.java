package logicfl.logic;

import java.util.Arrays;
import java.util.List;

/**
 * Intra-procedural dependence facts, computed from a statement-level control flow graph of each method.
 * They describe code in general, independent of the kind of failures.
 *
 * <ul>
 *  <li>{@code control_dep(?node, ?condition_node, ?branch)}: {@code node} is executed (directly) depending on
 *      the outcome {@code branch} ({@code true}, {@code false}, {@code case} or {@code exception}) of
 *      {@code condition_node}. Nodes are statements, or parts of a {@code for} statement (initializers,
 *      the condition and updaters) as expressions.</li>
 *  <li>{@code def_use(?var, ?def_node, ?use_node)}: the value of a local variable or a parameter {@code var}
 *      defined at {@code def_node} can reach its use at {@code use_node} (reaching definitions).
 *      A parameter is defined at the method itself ({@code def_node} is the method).</li>
 * </ul>
 */
public class DependenceFact extends Predicate {

    public static final String CONTROL_DEP = "control_dep";
    public static final String DEF_USE = "def_use";

    private final String name;
    private final List<String> args;

    private DependenceFact(String name, String... args) {
        this.name = name;
        this.args = Arrays.asList(args);
    }

    public static DependenceFact controlDep(String node, String conditionNode, String branch) {
        return new DependenceFact(CONTROL_DEP, node, conditionNode, branch);
    }

    public static DependenceFact defUse(String var, String defNode, String useNode) {
        return new DependenceFact(DEF_USE, var, defNode, useNode);
    }

    @Override
    public String getPredicateName() {
        return name;
    }

    @Override
    public List<String> arguments() {
        return args;
    }
}
