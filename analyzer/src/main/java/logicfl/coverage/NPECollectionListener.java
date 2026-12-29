package logicfl.coverage;

import java.util.ArrayList;
import java.util.List;

import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;

import logicfl.utils.Configuration;

public class NPECollectionListener implements TestExecutionListener {

    private String targetPrefix;
    private String faultKind;
    private List<NPETrace> traces;

    public NPECollectionListener(String targetPrefix) {
        this(targetPrefix, Configuration.FAULT_NPE);
    }

    public NPECollectionListener(String targetPrefix, String faultKind) {
        this.targetPrefix = targetPrefix;
        this.faultKind = faultKind;
        this.traces = new ArrayList<>();
    }

    @Override
    public void executionFinished(TestIdentifier testIdentifier, TestExecutionResult testExecutionResult) {
        if(testExecutionResult.getThrowable().isPresent()) {
            TestId info = new TestId(testIdentifier.getUniqueIdObject());
            NPETrace npeTrace = new NPETrace(info);
            traces.add(npeTrace);

            Throwable throwable = testExecutionResult.getThrowable().get();
            Throwable target = NPETrace.findTargetThrowable(throwable, faultKind);
            if(target != null) {
                npeTrace.addTraces(target, targetPrefix);
            }
        }
    }

    public List<NPETrace> getTraces() {
        return this.traces;
    }
}
