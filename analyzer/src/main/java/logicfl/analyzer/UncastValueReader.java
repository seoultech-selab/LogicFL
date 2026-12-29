package logicfl.analyzer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.Assignment;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;

import com.sun.jdi.IncompatibleThreadStateException;
import com.sun.jdi.Location;
import com.sun.jdi.Method;
import com.sun.jdi.ReferenceType;
import com.sun.jdi.ThreadReference;
import com.sun.jdi.Value;
import com.sun.jdi.event.BreakpointEvent;
import com.sun.jdi.event.MethodExitEvent;
import com.sun.jdi.request.BreakpointRequest;
import com.sun.jdi.request.EventRequest;
import com.sun.jdi.request.EventRequestManager;
import com.sun.jdi.request.MethodExitRequest;

import logicfl.probe.NodeVisitor;
import logicfl.utils.CodeUtils;

/**
 * Reads a returned value which fails in an implicit cast, e.g., {@code String s = list.get(0)} with an Integer in the
 * list. The exception is thrown before the value is stored in the probe of the call, so that no variable has it.
 * The code is {@code invoke, checkcast, store}: the return of the invoked method is observed, without any change
 * of the program.
 */
class UncastValueReader {
    private static final int ASTORE = 0x3a;
    private static final int ASTORE_0 = 0x4b;
    private static final int ASTORE_3 = 0x4e;
    private static final int INVOKE_FIRST = 0xb6;
    private static final int INVOKE_LAST = 0xba;
    private static final int CHECKCAST = 0xc0;
    private static final int WIDE = 0xc4;

    /** A value returned by a call, and the probe variable of the call. */
    record UncastValue(String probe, Value value) {}

    /** The call which is running in a thread. */
    private static class Call {
        private final Location cast;
        private final int depth;
        private final MethodExitRequest request;
        private Value value;
        private boolean returned;

        Call(Location cast, int depth, MethodExitRequest request) {
            this.cast = cast;
            this.depth = depth;
            this.request = request;
        }
    }

    private final Path srcDir;
    private final EventRequestManager requests;
    /** Lines of the probed classes where the analyzed exceptions are thrown. */
    private final Map<String, Set<Integer>> lines = new HashMap<>();
    private final Map<Location, Location> castOfCall = new HashMap<>();
    private final Map<ThreadReference, Call> calls = new HashMap<>();

    UncastValueReader(Path srcDir, EventRequestManager requests) {
        this.srcDir = srcDir;
        this.requests = requests;
    }

    void addLine(String className, int line) {
        lines.computeIfAbsent(className, k -> new HashSet<>()).add(line);
    }

    Set<String> getClasses() {
        return lines.keySet();
    }

    /** Stop at the calls whose returned value is cast to the type of its probe, in the lines of the class. */
    void prepare(ReferenceType type) {
        Set<Integer> targetLines = lines.get(type.name());
        if(targetLines == null || !requests.virtualMachine().canGetMethodReturnValues() || !requests.virtualMachine().canGetBytecodes())
            return;
        for(Method method : type.methods()) {
            if(method.isAbstract() || method.isNative())
                continue;
            byte[] code = method.bytecodes();
            int call = -1;
            for(int i = 0; i < code.length; i += instructionLength(code, i)) {
                int op = code[i] & 0xff;
                if(op == CHECKCAST && call >= 0 && isStore(code, i + 3)) {
                    Location cast = method.locationOfCodeIndex(i);
                    if(cast != null && targetLines.contains(cast.lineNumber()) && findProbe(cast) != null) {
                        castOfCall.put(method.locationOfCodeIndex(call), cast);
                        BreakpointRequest request = requests.createBreakpointRequest(method.locationOfCodeIndex(call));
                        request.setSuspendPolicy(EventRequest.SUSPEND_EVENT_THREAD);
                        request.enable();
                        request = requests.createBreakpointRequest(cast);
                        request.setSuspendPolicy(EventRequest.SUSPEND_EVENT_THREAD);
                        request.enable();
                    }
                }
                call = op >= INVOKE_FIRST && op <= INVOKE_LAST ? i : -1;
            }
        }
    }

    /** @return {@code false} if the breakpoint is not from this reader. */
    boolean handleBreakpoint(BreakpointEvent event) throws IncompatibleThreadStateException {
        ThreadReference thread = event.thread();
        Location cast = castOfCall.get(event.location());
        if(cast == null) {
            if(!castOfCall.containsValue(event.location()))
                return false;
            Call call = calls.get(thread);
            if(call != null)
                call.request.disable();
            return true;
        }
        removeCall(thread);
        MethodExitRequest request = requests.createMethodExitRequest();
        request.addThreadFilter(thread);
        request.setSuspendPolicy(EventRequest.SUSPEND_EVENT_THREAD);
        calls.put(thread, new Call(cast, thread.frameCount(), request));
        request.enable();
        return true;
    }

    void handleMethodExit(MethodExitEvent event) throws IncompatibleThreadStateException {
        Call call = calls.get(event.thread());
        if(call == null || !event.request().equals(call.request))
            return;
        int depth = event.thread().frameCount();
        if(depth == call.depth + 1) {
            call.value = event.returnValue();
            call.returned = true;
        } else if(depth <= call.depth) {
            //The call was left with an exception.
            removeCall(event.thread());
        }
    }

    /** The value which cannot be cast at the location, or {@code null} if it is not such a cast. */
    UncastValue read(ThreadReference thread, Location location) {
        Call call = calls.get(thread);
        if(call == null || !call.returned || !call.cast.equals(location))
            return null;
        return new UncastValue(findProbe(location), call.value);
    }

    private void removeCall(ThreadReference thread) {
        Call call = calls.remove(thread);
        if(call != null)
            requests.deleteEventRequest(call.request);
    }

    /** The probe declared or assigned in the line of the probed class. */
    private String findProbe(Location location) {
        String className = CodeUtils.getIncludingClass(location.declaringType().name());
        Path file = srcDir.resolve(CodeUtils.qualifiedToPath(className, ".java"));
        if(!Files.exists(file))
            return null;
        CompilationUnit cu;
        try {
            cu = CodeUtils.getCompilationUnit(Files.readString(file));
        } catch (IOException e) {
            return null;
        }
        int line = location.lineNumber();
        List<String> found = new ArrayList<>();
        //Inner nodes are visited later, so that the last one is the innermost one.
        cu.accept(new ASTVisitor() {
            @Override
            public boolean visit(VariableDeclarationFragment node) {
                add(node.getName(), node.getParent());
                return true;
            }

            @Override
            public boolean visit(Assignment node) {
                if(node.getLeftHandSide() instanceof SimpleName name)
                    add(name, node.getParent());
                return true;
            }

            private void add(SimpleName name, ASTNode statement) {
                if(cu.getLineNumber(statement.getStartPosition()) <= line
                    && line <= cu.getLineNumber(statement.getStartPosition() + statement.getLength() - 1))
                    found.add(name.getIdentifier());
            }
        });
        String probe = found.isEmpty() ? null : found.get(found.size() - 1);
        return probe != null && probe.contains(NodeVisitor.LINE_SEP) ? probe : null;
    }

    private static boolean isStore(byte[] code, int index) {
        if(index + 1 >= code.length)
            return false;
        int op = code[index] & 0xff;
        return op == ASTORE || (op >= ASTORE_0 && op <= ASTORE_3) || (op == WIDE && (code[index + 1] & 0xff) == ASTORE);
    }

    /** The length of a JVM instruction, with its operands. */
    static int instructionLength(byte[] code, int index) {
        int op = code[index] & 0xff;
        if(op == 0xaa || op == 0xab) {
            int start = (index + 4) & ~3;
            if(op == 0xab)
                return start + 8 + 8 * readInt(code, start + 4) - index;
            return start + 12 + 4 * (readInt(code, start + 8) - readInt(code, start + 4) + 1) - index;
        }
        if(op == WIDE)
            return (code[index + 1] & 0xff) == 0x84 ? 6 : 4;
        if(op == 0x10 || op == 0x12 || (op >= 0x15 && op <= 0x19) || (op >= 0x36 && op <= ASTORE) || op == 0xa9 || op == 0xbc)
            return 2;
        if(op == 0x11 || op == 0x13 || op == 0x14 || op == 0x84 || (op >= 0x99 && op <= 0xa8) || (op >= 0xb2 && op <= 0xb8)
            || op == 0xbb || op == 0xbd || op == CHECKCAST || op == 0xc1 || op == 0xc6 || op == 0xc7)
            return 3;
        if(op == 0xc5)
            return 4;
        if(op == 0xb9 || op == INVOKE_LAST || op == 0xc8 || op == 0xc9)
            return 5;
        return 1;
    }

    private static int readInt(byte[] code, int index) {
        return (code[index] & 0xff) << 24 | (code[index + 1] & 0xff) << 16 | (code[index + 2] & 0xff) << 8 | (code[index + 3] & 0xff);
    }
}
