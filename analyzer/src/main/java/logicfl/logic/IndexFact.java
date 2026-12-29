package logicfl.logic;

import java.util.Arrays;
import java.util.List;

import logicfl.logic.codefacts.Line;

/**
 * Semantic facts describing how index values are used and computed.
 * They are collected from source code only, without monitoring values.
 *
 * <ul>
 *  <li>{@code array_access(?access_expr, ?array_expr, ?index_expr, ?line:Line)}: {@code array_expr[index_expr]}.</li>
 *  <li>{@code array_creation(?creation_expr, ?dimension_expr, ?line:Line)}: {@code new T[dimension_expr]}, one fact per dimension.</li>
 *  <li>{@code binop(?expr, ?operator, ?left_expr, ?right_expr, ?line:Line)}: an infix expression {@code left_expr operator right_expr}.</li>
 *  <li>{@code operand(?expr, ?i:int, ?operand_expr)}: the i-th operand (from 1) of an infix expression, including extended operands.</li>
 *  <li>{@code unary(?expr, ?operator, ?operand_expr, ?line:Line)}: a prefix expression such as {@code -x}.</li>
 * </ul>
 */
public class IndexFact extends Predicate {

    public static final String ARRAY_ACCESS = "array_access";
    public static final String ARRAY_CREATION = "array_creation";
    public static final String BINOP = "binop";
    public static final String OPERAND = "operand";
    public static final String UNARY = "unary";

    private String name;
    private List<String> args;

    private IndexFact(String name, String... args) {
        this.name = name;
        this.args = Arrays.asList(args);
    }

    public static IndexFact arrayAccess(String accessExpr, String arrayExpr, String indexExpr, Line line) {
        return new IndexFact(ARRAY_ACCESS, accessExpr, arrayExpr, indexExpr, line.toString());
    }

    public static IndexFact arrayCreation(String creationExpr, String dimExpr, Line line) {
        return new IndexFact(ARRAY_CREATION, creationExpr, dimExpr, line.toString());
    }

    public static IndexFact binop(String expr, String operator, String left, String right, Line line) {
        return new IndexFact(BINOP, expr, FactManager.getQuotedString(operator), left, right, line.toString());
    }

    public static IndexFact operand(String expr, int index, String operandExpr) {
        return new IndexFact(OPERAND, expr, String.valueOf(index), operandExpr);
    }

    public static IndexFact unary(String expr, String operator, String operandExpr, Line line) {
        return new IndexFact(UNARY, expr, FactManager.getQuotedString(operator), operandExpr, line.toString());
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
