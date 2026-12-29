package logicfl.coverage;

import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import logicfl.utils.Configuration;

public class NPETrace {

    public String testClass;
    public String testMethod;
    public List<StackTrace> traces;
    /** Class name of the analyzed exception (null if not recorded). */
    public String exception;
    /** Message of the analyzed exception (null if not recorded). */
    public String message;

    public NPETrace(String jsonString) {
        loadFromJSON(jsonString);
    }

    public NPETrace(String testClass, String testMethod) {
        this.testClass = testClass;
        this.testMethod = testMethod;
        this.traces = new ArrayList<>();
    }

    public NPETrace(TestId info) {
        this(info.getClassName(), info.getMethodName());
    }

    public NPETrace(JSONObject jsonObject) {
        updateTraces(jsonObject);
    }

    public void addTrace(StackTrace trace) {
        this.traces.add(trace);
    }

    /**
     * Find the throwable to analyze for the given fault kind.
     * Checks the throwable itself first, then the exceptions in its cause chain, as FailureTraceImporter does.
     *
     * @return the matching throwable, or {@code null} if none matches.
     */
    public static Throwable findTargetThrowable(Throwable throwable, String faultKind) {
        //The innermost matching exception is the one thrown by the check for precond, and the outermost for the others.
        boolean innermost = Configuration.FAULT_PRECOND.equals(faultKind);
        Throwable found = null;
        for(Throwable t = throwable; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if(isTargetException(t, faultKind)) {
                found = t;
                if(!innermost)
                    break;
            }
        }
        return found;
    }

    public static boolean isTargetException(Throwable t, String faultKind) {
        if(t == null)
            return false;
        if(Configuration.FAULT_OOB.equals(faultKind)) {
            return t instanceof IndexOutOfBoundsException
                || t instanceof NegativeArraySizeException;
        }
        if(Configuration.FAULT_PRECOND.equals(faultKind)) {
            for(Class<?> c = t.getClass(); c != null; c = c.getSuperclass()) {
                if(Configuration.PRECOND_EXCEPTIONS.contains(c.getSimpleName()))
                    return true;
            }
            return false;
        }
        if(Configuration.FAULT_CAST.equals(faultKind)) {
            return t instanceof ClassCastException
                || t instanceof ArrayStoreException;
        }
        return t instanceof NullPointerException;
    }

    public void addTraces(Throwable throwable, String targetPrefix) {
        this.exception = throwable.getClass().getName();
        this.message = throwable.getMessage();
        for(StackTraceElement e : throwable.getStackTrace()) {
            this.addTrace(new StackTrace(e.getClassName(), e.getMethodName(), e.getLineNumber(), Configuration.isTarget(e.getClassName(), targetPrefix)));
        }
    }

    public JSONObject getJSONObject(boolean targetOnly) {
        JSONObject test = new JSONObject();
        test.put("test.class", testClass);
        test.put("test.method", testMethod);
        JSONArray traceArray = new JSONArray();
        test.put("traces", traceArray);
        if(exception != null)
            test.put("exception", exception);
        if(message != null)
            test.put("message", message);
        for (StackTrace trace : traces) {
            if (targetOnly && !trace.isTarget)
                continue;
            traceArray.put(trace.getJSONObject());
        }
        return test;
    }

    public void loadFromJSON(String jsonString) {
        try {
            JSONObject jsonObject = new JSONObject(jsonString);
            updateTraces(jsonObject);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void updateTraces(JSONObject jsonObject) {
        testClass = jsonObject.getString("test.class");
        testMethod = jsonObject.getString("test.method");
        exception = jsonObject.optString("exception", null);
        message = jsonObject.optString("message", null);
        traces = new ArrayList<>();
        JSONArray tracesArray = jsonObject.getJSONArray("traces");
        for (int i = 0; i < tracesArray.length(); i++) {
            JSONObject traceObject = tracesArray.getJSONObject(i);
            StackTrace trace = new StackTrace(
                traceObject.getString("class"),
                traceObject.getString("method"),
                traceObject.getInt("line"),
                traceObject.optBoolean("is_target", true));
            traces.add(trace);
        }
    }

}
