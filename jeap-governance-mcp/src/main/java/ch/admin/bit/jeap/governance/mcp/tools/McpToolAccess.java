package ch.admin.bit.jeap.governance.mcp.tools;

import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The authorization rule of every tool of the module, in one place: open to every caller while
 * {@code jeap.mcp.security.anonymous-access} is on (see {@link McpAccess}), else the semantic role
 * {@code <system-name>_@governance-documentation_#read} of the docs API.
 * <p>
 * Put it on each tool class. The jEAP MCP starter fails the startup for a tool without an effective
 * {@code @PreAuthorize}, and accepts it as a meta-annotation.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
@PreAuthorize("@" + McpAccess.BEAN_NAME + ".anonymous or hasRole('governance-documentation', 'read')")
public @interface McpToolAccess {
}
