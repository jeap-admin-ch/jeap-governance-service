package ch.admin.bit.jeap.governance.mcp.tools;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Whether the tools are open to every caller, decided by the property of the jEAP MCP starter that also lets requests
 * without a token reach the endpoint at all: {@code jeap.mcp.security.anonymous-access}. One switch for both, so the
 * endpoint and the tools can never disagree. The module turns it on by default (see
 * {@code GovernanceMcpEnvironmentPostProcessor}); with it off, the tools require the role of the docs API.
 * <p>
 * Referenced by name from the {@code @PreAuthorize} rule of {@link McpToolAccess}.
 */
@Component(McpAccess.BEAN_NAME)
@Slf4j
public class McpAccess {

    static final String BEAN_NAME = "governanceMcpAccess";
    static final String ANONYMOUS_ACCESS_PROPERTY = "jeap.mcp.security.anonymous-access";

    private final boolean anonymous;

    public McpAccess(@Value("${" + ANONYMOUS_ACCESS_PROPERTY + ":false}") boolean anonymous) {
        this.anonymous = anonymous;
        if (anonymous) {
            log.info("The MCP tools are open to every caller, no token required ({}=true)", ANONYMOUS_ACCESS_PROPERTY);
        } else {
            log.info("The MCP tools require the role <system-name>_@governance-documentation_#read ({}=false)",
                    ANONYMOUS_ACCESS_PROPERTY);
        }
    }

    public boolean isAnonymous() {
        return anonymous;
    }
}
