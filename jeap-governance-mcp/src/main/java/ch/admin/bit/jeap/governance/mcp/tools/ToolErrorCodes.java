package ch.admin.bit.jeap.governance.mcp.tools;

/**
 * Stable business error codes of the governance MCP tools, returned in the {@code code} of a failed tool call. The
 * generic codes of the jEAP MCP starter ({@code FORBIDDEN}, {@code TIMEOUT}, {@code INTERNAL_ERROR}, ...) can occur in
 * addition.
 */
public final class ToolErrorCodes {

    /** A parameter is missing, blank, too long or out of range. */
    public static final String INVALID_PARAMETER = "INVALID_PARAMETER";
    /** No scored system with the given name. */
    public static final String SYSTEM_NOT_FOUND = "SYSTEM_NOT_FOUND";
    /** No scored component with the given name (in the given system). */
    public static final String COMPONENT_NOT_FOUND = "COMPONENT_NOT_FOUND";
    /** No rule with the given ID. */
    public static final String RULE_NOT_FOUND = "RULE_NOT_FOUND";
    /** The governance data could not be read from the database, or is still being prepared; the call can be retried later. */
    public static final String SOURCE_UNAVAILABLE = "SOURCE_UNAVAILABLE";

    private ToolErrorCodes() {
    }
}
