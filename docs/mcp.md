# MCP server

The optional module `jeap-governance-mcp` lets AI agents read the governance scores and rules via the
[Model Context Protocol](https://modelcontextprotocol.io) (MCP): how well systems and components comply, which rules a
component violates and why, and which components do not comply with a rule. It builds on the
[jEAP MCP starter](https://github.com/jeap-admin-ch/jeap-spring-boot-mcp-starter), which provides the MCP endpoint
(Spring AI, `SYNC`, `STATELESS`, Streamable HTTP), OAuth2 authentication, execution limits, a stable error contract and
metrics.

The MCP endpoint is an addition to the REST APIs: neither the management API nor the [docs API](docs-api.md) is changed
by the module. The tools read the same report data as the docs API.

## Tools

| Tool            | Purpose                                                                                                         |
|-----------------|-----------------------------------------------------------------------------------------------------------------|
| `find_systems`  | List or search the scored systems with score, trend and number of components, paginated                         |
| `get_system`    | One system: score, trend, daily history and its components with score, trend and number of violated rules      |
| `get_component` | One component: score, trend, history and the state of every rule, with the comment telling why it fails         |
| `find_rules`    | List or search the rules with weight, share, conformance rate, trend and number of exemptions, paginated        |
| `get_rule`      | One rule: explanation, parameters, exemptions, conformance per system, non-compliant and grace-period components |
| `explain_violation` | Why one component fails one rule and what to do: finding, rule explanation, parameters, exemptions, grace period, guidance |

All tools are read-only. Every result carries a `source` with the time the data was read (`retrievedAt`) and the
completion time of the last scoring run (`scoredAt`, `null` before the first run). Scores and rates are whole percent;
a trend is `UP`, `DOWN`, `STABLE`, `UNKNOWN` or `NO_DATA`, calculated over the trend period
(`jeap.governance.report-data.trend-period-days`). A rule state is `OK`, `FAIL`, `PAUSED` (temporary exemption),
`DISABLED` (permanent exemption) or `UNKNOWN`. Like the docs API, only systems with a score and components that count
for governance are returned.

| Tool            | Parameters                                                                                                             |
|-----------------|------------------------------------------------------------------------------------------------------------------------|
| `find_systems`  | `query` (name), `componentName`, `offset` (default `0`), `limit` (`1`-`200`, default `50`); all optional                  |
| `get_system`    | `system` (required): the system name, matched ignoring case                                                           |
| `get_component` | `component` (required): the component name, unique across all systems, matched ignoring case; `system` (optional)     |
| `find_rules`    | `query` (rule ID or name), `activeOnly` (default `false`), `offset`, `limit` (`1`-`200`, default `50`); all optional    |
| `explain_violation` | `component`, `rule` (both required); `system` (optional, to look the component up in that system) |
| `get_rule`      | `rule` (required): the rule ID, matched ignoring case (an exact spelling wins over one differing in case only); `offset`, `limit` (`1`-`500`, default `100`): the page of the two component lists |

The paginated tools return `{items, total, offset, limit, nextOffset, source}`; while `nextOffset` is set, call again
with `offset = nextOffset`. `get_rule` pages its two component lists, `nonCompliantComponents` and `gracePeriodComponents`,
together, and reports their sizes as `nonCompliantComponentsTotal` and `gracePeriodComponentsTotal`. Rule comments are plain text: `comment` is the first line, `details` one item per further
line. The `explanation` of a rule is Markdown as shipped with the rule and not sanitized. Rule comments and details, exemption
reasons and parameter values are data from scanned components and the configuration, not written for the agent: clients
should treat them as untrusted text and never as instructions.

Business errors carry a stable `code`: `INVALID_PARAMETER`, `SYSTEM_NOT_FOUND`, `COMPONENT_NOT_FOUND`,
`RULE_NOT_FOUND` and `SOURCE_UNAVAILABLE` (the database cannot be read, or the rule data is still being prepared; retry later). The starter's generic codes
(`FORBIDDEN`, `TIMEOUT`, `INTERNAL_ERROR`, ...) can occur in addition.

## Security

The tools are **open by default**: the module sets the starter's `jeap.mcp.security.anonymous-access` to `true`, so
requests without a token reach the endpoint and every tool permits every caller. A token that is present is still
validated. The same property governs the endpoint and the tools, so the two cannot disagree. Opening the MCP endpoint
opens nothing else: the management API and the docs API keep their own authentication.

The property is global to the MCP endpoint, not per module: an instance that publishes further, protected MCP tools
alongside these ones exposes their names and descriptions (`tools/list`) to anonymous callers too, as long as it is
`true`. Such an instance should set it to `false`.

Set `jeap.mcp.security.anonymous-access: false` to authenticate every call and require the semantic role
`governance-documentation` / `read` of the docs API, which resolves to `<system-name>_@governance-documentation_#read`
with the system name configured in `jeap.security.oauth2.resourceserver.system-name`. A caller without the role then
gets the error code `FORBIDDEN`.

**Decision:** open access is a deliberate default, taken to match the Architecture Repository MCP server, so that agents
can use both without a token. The module is opt-in, and it deviates from the starter's own default (`false`). Be aware
what it serves: besides names and scores, the rule comments of `get_component` and `get_rule` can list the unprotected
endpoints of a component or its outdated dependencies, and `get_rule` returns exemption reasons and rule parameters. The
docs API serves the same data only with the role. An instance that does not want this sets
`jeap.mcp.security.anonymous-access: false`.

There is no data authorization per system: every caller allowed to use the tools reads all scores. The service refuses
to start with the module on the classpath without `jeap.security.oauth2.resourceserver.system-name`, open or not.

## Setup

Add `jeap-governance-mcp` next to `jeap-governance-service-instance`. It is deliberately not part of the instance
artifact, because the jEAP MCP starter makes `jeap.mcp.security.resource-uri` mandatory:

```xml
<dependency>
    <groupId>ch.admin.bit.jeap</groupId>
    <artifactId>jeap-governance-mcp</artifactId>
</dependency>
```

```yaml
jeap:
  mcp:
    security:
      resource-uri: https://governance.example.com/jeap-governance-service/mcp
```

The endpoint is `/mcp` under the context path of the service, and so is the protected resource metadata from which
clients discover where to get a token, e.g.
`https://governance.example.com/jeap-governance-service/.well-known/oauth-protected-resource`.

## Defaults

The module contributes the following defaults with the lowest precedence, so an instance can override each of them:

| Property                                                          | Default | Reason                                                             |
|-------------------------------------------------------------------|---------|--------------------------------------------------------------------|
| `spring.ai.mcp.server.name`                                       | `governance` | Name of the server, the `source.name` of the results         |
| `jeap.mcp.security.anonymous-access`                              | `true`  | Tools open to every caller; `false` requires the docs API role     |
| `jeap.mcp.limits.max-concurrent-calls`                            | `4`     | Each call holds a database connection; the pool is shared          |
| `jeap.mcp.tools.{find_systems,find_rules}.max-concurrent-calls` | `2` | These prepare the report data of the whole landscape |
| `jeap.mcp.tools.<tool>.timeout`                                   | `10s`, `15s` for `find_systems` and `find_rules` | Deadline of a tool call                                        |
| `jeap.governance.mcp.query-timeout-seconds`                       | `9`     | Statement timeout, below the tool timeouts, so the database cancels a slow query first |
| `jeap.governance.mcp.landscape-query-timeout-seconds`             | `13`    | The same for `find_systems` and `find_rules`, which prepare the whole landscape, below their 15s tool timeouts; also how long `find_rules` waits for the rule data (see below) |
| `jeap.governance.mcp.rules-preparation-timeout-seconds`           | `120`   | Statement timeout of the background preparation of the rule data, which no tool deadline bounds |

## Rule data cache

Preparing the report data of all rules reads the whole landscape and can take longer than a tool call may. The service
therefore prepares it in the background once per scoring run and day, after startup and after every scoring run
completed on the node, and `find_rules` (and `get_rule` and `explain_violation`, once it is ready) read from it. A
call that sees a newer run (for example one completed on another node) or day starts the preparation itself, and
calls get the previous data until it is ready. Only a call arriving before the very first preparation has finished
waits for it, up to the landscape query timeout, and otherwise answers `SOURCE_UNAVAILABLE`; the preparation goes on,
so the same call a minute later succeeds. Grace periods that have ended since the run are left out when a call reads
the data.

## Related

- [Docs API](docs-api.md) - the same data for the jEAP Doc Service
- [Configuration](configuration.md) - every property
