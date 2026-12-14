package ch.admin.bit.jeap.governance.reportdata;

import java.util.List;

/**
 * A rule comment is plain text: its first line is the summary, every further non-blank line one item. Shared by the
 * docs API and the MCP tools, so both split a comment the same way.
 *
 * @param summary the first line, {@code null} without a comment
 * @param details the further non-blank lines
 */
public record RuleComment(String summary, List<String> details) {

    public static RuleComment of(String stateComment) {
        if (stateComment == null || stateComment.isBlank()) {
            return new RuleComment(null, List.of());
        }
        List<String> lines = stateComment.strip().lines().toList();
        List<String> details = lines.stream()
                .skip(1)
                .map(String::strip)
                .filter(line -> !line.isEmpty())
                .toList();
        return new RuleComment(lines.getFirst().strip(), details);
    }
}
