package logicfl.probe;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.Block;
import org.eclipse.jdt.core.dom.BodyDeclaration;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.Statement;
import org.eclipse.jdt.core.dom.Type;
import org.eclipse.jdt.core.dom.rewrite.ASTRewrite;
import org.eclipse.jdt.core.dom.rewrite.ITrackedNodePosition;
import org.eclipse.text.edits.DeleteEdit;
import org.eclipse.text.edits.InsertEdit;
import org.eclipse.text.edits.MultiTextEdit;
import org.eclipse.text.edits.RangeMarker;
import org.eclipse.text.edits.ReplaceEdit;
import org.eclipse.text.edits.TextEdit;

import logicfl.utils.CodeUtils;

/**
 * Computes the original line of every line of a probed class, from the changes made to its source code:
 * <ul>
 * <li>Text which is not changed: the line of the text.</li>
 * <li>Code copied to another place, e.g., an updater of a for statement: the line of the copied node.</li>
 * <li>Probes: the line of the probed expression, which is a part of the name of a probe.</li>
 * <li>Other new code, e.g., the end of a new block: the line of the statement it belongs to.</li>
 * </ul>
 * If a line has several of them, the first one in the line is used.
 */
class LineMapper {
    private static final Pattern IDENTIFIER = Pattern.compile("[\\p{L}_$][\\p{L}\\p{N}_$]*");
    private static final Pattern LINE_OF_NAME = Pattern.compile(".*_(?:line|LINE)_(\\d+)(?:_v\\d+)?");

    /** Text of the probed class: {@code orgOffset} is negative for new text. */
    private record Segment(int offset, int length, int orgOffset) {}

    private final CompilationUnit cu;
    private final ASTRewrite rewrite;
    private final Map<ASTNode, ITrackedNodePosition> copiedNodes = new IdentityHashMap<>();
    private final Set<String> names = new HashSet<>();
    private final List<Segment> segments = new ArrayList<>();

    LineMapper(CompilationUnit cu, ASTRewrite rewrite) {
        this.cu = cu;
        this.rewrite = rewrite;
    }

    /** Copy an original node. The copied nodes have the source ranges of the original nodes. */
    @SuppressWarnings("unchecked")
    <T extends ASTNode> T copy(T node) {
        T copied = (T)ASTNode.copySubtree(node.getAST(), node);
        addCopied(copied);
        return copied;
    }

    /** Add a node of the original class which is written again at another place. */
    void addCopied(ASTNode node) {
        node.accept(new ASTVisitor(true) {
            @Override
            public boolean preVisit2(ASTNode n) {
                //The type of new int[size][] overlaps the size, and overlapping nodes cannot be tracked.
                if(n instanceof Type)
                    return false;
                if(n.getStartPosition() >= 0)
                    copiedNodes.computeIfAbsent(n, rewrite::track);
                return true;
            }
        });
    }

    /** Add a new name with the original line, e.g., the name of a probe. */
    void addName(String name) {
        names.add(name);
    }

    /** Read the changes, before they are applied to the original source code. */
    void setEdits(TextEdit edits, int sourceLength) {
        int[] end = { 0, 0 };
        addSegments(edits, end);
        addSegment(sourceLength - end[0], end[0], end);
    }

    private void addSegments(TextEdit edit, int[] end) {
        if(edit instanceof MultiTextEdit || edit instanceof RangeMarker) {
            for(TextEdit child : edit.getChildren())
                addSegments(child, end);
            return;
        }
        String text = null;
        if(edit instanceof InsertEdit insert)
            text = insert.getText();
        else if(edit instanceof ReplaceEdit replace)
            text = replace.getText();
        else if(edit instanceof DeleteEdit)
            text = "";
        else
            throw new IllegalStateException("Unknown change of the source code: " + edit);
        addSegment(edit.getOffset() - end[0], end[0], end);
        addSegment(text.length(), -1, end);
        end[0] = edit.getExclusiveEnd();
    }

    /** @param end the end of the text read so far, in the original and in the new source code. */
    private void addSegment(int length, int orgOffset, int[] end) {
        if(length > 0)
            segments.add(new Segment(end[1], length, orgOffset));
        end[1] += length;
    }

    /** Find the original lines, after the changes have been applied. */
    LineMatcher createMatcher(String source) {
        CompilationUnit newCu = CodeUtils.getCompilationUnit(source);
        int count = newCu.getLineNumber(Math.max(0, source.length() - 1));
        int[] offsets = new int[count];
        int[] lines = new int[count];
        findUnchangedText(source, newCu, offsets, lines);
        copiedNodes.forEach((node, position) -> {
            //A copied node which is not in the new source code has no new position.
            boolean isWritten = position.getStartPosition() != node.getStartPosition() || position.getLength() != node.getLength();
            if(isWritten)
                addLine(newCu.getLineNumber(position.getStartPosition()), position.getStartPosition(),
                    cu.getLineNumber(node.getStartPosition()), offsets, lines);
        });
        findNames(source, newCu, offsets, lines);
        int[] parents = findParentLines(source, newCu);
        for(int i = 0; i < count; i++) {
            if(lines[i] == 0)
                lines[i] = parents[i] > 0 ? lines[parents[i] - 1] : i > 0 ? lines[i - 1] : 1;
        }
        return new LineMatcher(lines);
    }

    private static void addLine(int line, int offset, int orgLine, int[] offsets, int[] lines) {
        if(line > 0 && line <= lines.length && orgLine > 0 && (lines[line - 1] == 0 || offset < offsets[line - 1])) {
            offsets[line - 1] = offset;
            lines[line - 1] = orgLine;
        }
    }

    private void findUnchangedText(String source, CompilationUnit newCu, int[] offsets, int[] lines) {
        for(Segment segment : segments) {
            if(segment.orgOffset < 0)
                continue;
            int line = -1;
            for(int i = 0; i < segment.length; i++) {
                int offset = segment.offset + i;
                char c = source.charAt(offset);
                int newLine = i == 0 || source.charAt(offset - 1) == '\n' || source.charAt(offset - 1) == '\r'
                    ? newCu.getLineNumber(offset) : line;
                boolean isBlankLine = c == '\n' && newLine > 0 && source.substring(newCu.getPosition(newLine, 0), offset).isBlank();
                if(newLine != line || isBlankLine || !Character.isWhitespace(c)) {
                    if(isBlankLine || !Character.isWhitespace(c))
                        addLine(newLine, offset, cu.getLineNumber(segment.orgOffset + i), offsets, lines);
                }
                line = newLine;
            }
        }
    }

    private void findNames(String source, CompilationUnit newCu, int[] offsets, int[] lines) {
        Matcher m = IDENTIFIER.matcher(source);
        while(m.find()) {
            if(!names.contains(m.group()))
                continue;
            Matcher name = LINE_OF_NAME.matcher(m.group());
            if(name.matches())
                addLine(newCu.getLineNumber(m.start()), m.start(), Integer.parseInt(name.group(1)), offsets, lines);
        }
    }

    /** For each line, the first line of the innermost statement or declaration which starts before the line. */
    private int[] findParentLines(String source, CompilationUnit newCu) {
        int[] parents = new int[newCu.getLineNumber(Math.max(0, source.length() - 1))];
        newCu.accept(new ASTVisitor() {
            @Override
            public void preVisit(ASTNode node) {
                if(node instanceof Block || !(node instanceof Statement || node instanceof BodyDeclaration))
                    return;
                int start = newCu.getLineNumber(node.getStartPosition());
                int end = newCu.getLineNumber(node.getStartPosition() + node.getLength() - 1);
                for(int line = start + 1; line <= end; line++)
                    parents[line - 1] = start;
            }
        });
        return parents;
    }
}
