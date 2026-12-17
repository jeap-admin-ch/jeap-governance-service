package ch.admin.bit.jeap.governance.mcp.tools;

/**
 * Transaction timeout of the tool queries. The transaction timeout becomes the statement timeout of the queries, so
 * the database cancels a slow query itself. Otherwise the query would keep running, and keep its connection from the
 * pool, after the MCP starter has given up on the tool call at its deadline. Keep it below the tool timeouts
 * ({@code jeap.mcp.tools.<name>.timeout}). The queries preparing the data of the whole landscape get a longer one, and the background preparation of all
 * rules a longer one still, as it is not bound by a tool deadline.
 */
public final class QueryTimeouts {

    public static final String PROPERTY = "jeap.governance.mcp.query-timeout-seconds";
    public static final String DEFAULT_SECONDS = "9";
    public static final String LANDSCAPE_PROPERTY = "jeap.governance.mcp.landscape-query-timeout-seconds";
    public static final String LANDSCAPE_DEFAULT_SECONDS = "13";
    public static final String PREPARATION_PROPERTY = "jeap.governance.mcp.rules-preparation-timeout-seconds";
    public static final String PREPARATION_DEFAULT_SECONDS = "120";
    static final String PREPARATION_READ_TIMEOUT_SECONDS = "${" + PREPARATION_PROPERTY + ":" + PREPARATION_DEFAULT_SECONDS + "}";
    static final String LANDSCAPE_READ_TIMEOUT_SECONDS = "${" + LANDSCAPE_PROPERTY + ":" + LANDSCAPE_DEFAULT_SECONDS + "}";
    static final String READ_TIMEOUT_SECONDS = "${" + PROPERTY + ":" + DEFAULT_SECONDS + "}";

    private QueryTimeouts() {
    }
}
