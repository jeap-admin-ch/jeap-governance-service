package ch.admin.bit.jeap.governance.mcp.tools;

import java.time.OffsetDateTime;

/**
 * Where a tool result comes from and how current it is.
 *
 * @param name        name of the governance service instance (its MCP server name)
 * @param retrievedAt when the data was read
 * @param scoredAt    when the last scoring run completed; {@code null} if none has completed yet
 */
public record Source(String name, OffsetDateTime retrievedAt, OffsetDateTime scoredAt) {
}
