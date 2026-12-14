package ch.admin.bit.jeap.governance.mcp;

import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

/**
 * The tools are authorized with the semantic role {@code <system-name>_@governance-documentation_#read}, the role of
 * the docs API. The jEAP security starter only supports the two-argument {@code hasRole(resource, operation)} once a
 * system name is configured; without it every tool call would fail at runtime instead of being authorized. Fail the
 * startup instead.
 */
final class SemanticAuthorizationCheck {

    static final String SYSTEM_NAME_PROPERTY = "jeap.security.oauth2.resourceserver.system-name";

    private SemanticAuthorizationCheck() {
    }

    static void verify(Environment environment) {
        if (!StringUtils.hasText(environment.getProperty(SYSTEM_NAME_PROPERTY))) {
            throw new IllegalStateException("jeap-governance-mcp authorizes its MCP tools with the semantic role "
                    + "'<system-name>_@governance-documentation_#read', which requires " + SYSTEM_NAME_PROPERTY
                    + " to be set to the system name used in the roles of the access tokens.");
        }
    }
}
