package logicfl.logic;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Facts about a test failure converted from its exception.
 * {@code exception(?failure_id, ?exception_class)}: the class name of the analyzed exception.
 * The message of the exception is not used: its format is not a property of the program.
 */
public class FailureFact extends Predicate {

    public static final String EXCEPTION = "exception";

    private String name;
    private List<String> arguments;

    public FailureFact(String name, String failureId, String... values) {
        this.name = name;
        this.arguments = new ArrayList<>();
        this.arguments.add(failureId);
        this.arguments.addAll(Arrays.asList(values));
    }

    @Override
    public String getPredicateName() {
        return name;
    }

    @Override
    public List<String> arguments() {
        return arguments;
    }
}
