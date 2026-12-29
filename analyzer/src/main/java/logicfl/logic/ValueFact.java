package logicfl.logic;

import java.util.Arrays;
import java.util.List;

import logicfl.logic.codefacts.Line;

/**
 * Values of expressions observed by {@code DynamicAnalyzer} while the failing test was running.
 * Each type of value has its own predicate, and they do not depend on the kind of failures.
 *
 * <ul>
 *  <li>{@code null_val(?expr, ?line:Line)}: {@code expr} is {@code null}.</li>
 *  <li>{@code bool_val(?expr, ?value, ?line:Line)}: the value of {@code expr} is {@code true} or {@code false}.</li>
 *  <li>{@code int_val(?expr, ?value:int, ?line:Line)}: the integer value of {@code expr} (a character is its code).</li>
 *  <li>{@code length_val(?expr, ?length:int, ?line:Line)}: the length (or the size) of the object {@code expr} refers to.</li>
 *  <li>{@code type_val(?expr, ?type, ?line:Line)}: the runtime type of the object {@code expr} refers to,
 *  when it differs from the declared type of {@code expr}.</li>
 * </ul>
 *
 * No fact means that the value was not observed: an expression without {@code null_val/2} can still be {@code null}.
 */
public class ValueFact extends Predicate {

    public static final String NULL_VAL = "null_val";
    public static final String BOOL_VAL = "bool_val";
    public static final String INT_VAL = "int_val";
    public static final String LENGTH_VAL = "length_val";
    public static final String TYPE_VAL = "type_val";

    private String name;
    private List<String> args;
    private Line line;

    private ValueFact(String name, Line line, String... args) {
        this.name = name;
        this.line = line;
        this.args = Arrays.asList(args);
    }

    public static ValueFact nullVal(String expr, Line line) {
        return new ValueFact(NULL_VAL, line, expr, line.toString());
    }

    public static ValueFact boolVal(String expr, boolean value, Line line) {
        return new ValueFact(BOOL_VAL, line, expr, String.valueOf(value), line.toString());
    }

    public static ValueFact intVal(String expr, long value, Line line) {
        return new ValueFact(INT_VAL, line, expr, String.valueOf(value), line.toString());
    }

    public static ValueFact lengthVal(String expr, int length, Line line) {
        return new ValueFact(LENGTH_VAL, line, expr, String.valueOf(length), line.toString());
    }

    public static ValueFact typeVal(String expr, String type, Line line) {
        return new ValueFact(TYPE_VAL, line, expr, FactManager.getQuotedString(type), line.toString());
    }

    @Override
    public String getPredicateName() {
        return name;
    }

    @Override
    public List<String> arguments() {
        return args;
    }

    public Line getLine() {
        return line;
    }
}
