package logicfl.probe;

/**
 * Consecutive lines of a probed class, from {@code startLine} to the line before the next range.
 * Either each line is the next line of the original class, or all lines belong to one line of the original class.
 */
public record LineRange(int startLine, int orgLine, boolean sameLine) {
    public static final String K_START_LINE = "startLine";
    public static final String K_ORG_LINE = "orgLine";
    public static final String K_SAME_LINE = "sameLine";

    public int getOriginalLine(int line) {
        return sameLine ? orgLine : orgLine + line - startLine;
    }
}
