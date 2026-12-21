# AGENTS.md

Guidance for coding agents working on this repository. To *use* the library in a consuming service, read
[README.md](README.md) and [docs/](docs/) instead.

jEAP Governance Service is a service template. Downstream projects build an instance on
`jeap-governance-service-instance` and extend it through the plugin API. The instance imports data from external
sources on a schedule, evaluates governance rules per component, stores scores in PostgreSQL and serves them to the
jEAP Doc Service. [docs/architecture.md](docs/architecture.md) has the module overview, the domain model and the
database schema.

## Build and test

```bash
./mvnw verify    # full build with all tests; needs Docker (Testcontainers PostgreSQL)
```

Domain tests are plain unit tests and need no Docker. Persistence tests and ITs start PostgreSQL in Testcontainers.

## Architecture

- **Hexagonal.** `jeap-governance-domain` holds the domain model, the repository ports, the plugin interfaces
  (package `domain.plugin`), the rule engine and the scoring model. Other modules depend on it, never the other
  way around. `jeap-governance-persistence` implements the ports with JPA.
- **One adapter module per data source** (archrepo, deploymentlog, prometheus, secscan, reactionobserver,
  messagecontract). Each one brings its own auto-configuration (`META-INF/spring/...AutoConfiguration.imports`), its
  own Flyway range and its own table prefix. Most can be turned off with an `enabled` property
  (e.g. `jeap.governance.deploymentlog.enabled`). A new adapter follows the same pattern.
- **`jeap-governance-web`** is the application: management API, docs API, security.
- **`jeap-governance-mcp`** is opt-in and not part of `jeap-governance-service-instance`, because the jEAP MCP
  starter makes `jeap.mcp.security.resource-uri` mandatory.

## Database

- Flyway runs with out-of-order migrations. Each module owns a version range:

  | Range     | Module                                 | Table prefix |
  |-----------|----------------------------------------|--------------|
  | `V1_*`    | persistence (core schema, ShedLock)    | -            |
  | `V1000_*` | archrepo                               | `ar_`        |
  | `V1100_*` | deploymentlog                          | `dl_`        |
  | `V1200_*` | prometheus                             | `prom_`      |
  | `V1300_*` | secscan                                | `secscan_`   |
  | `V1400_*` | reactionobserver                       | `ro_`        |
  | `V1500_*` | messagecontract                        | `mc_`        |

  A new module takes the next free `V1x00` range. `V2000_*` and higher are reserved for downstream instances.
- Name migrations `V{range}_{sequence}__{description-with-hyphens}.sql`.
- Entities use `@GeneratedValue(strategy = SEQUENCE)`. Create their sequences with `INCREMENT BY 50`, which matches
  Hibernate's default allocation size.
- `SystemComponent`s are managed through their `System` (cascade with orphan removal).

## Plugin API and jobs

The interfaces are documented in [docs/plugin-mechanism.md](docs/plugin-mechanism.md) and
[docs/rules.md](docs/rules.md). When changing them:

- **Importers** run in `@Order` sequence. The order constants are in each adapter's `ImportOrder`. Systems must be
  imported first (`HIGHEST_PRECEDENCE`).
- **Shutdown:** the data import and the scoring stop at `JobStopSignal`. Any loop over many items in a job or
  importer must check it at a consistent point, so the job returns and ShedLock releases the lock while the database
  is still reachable (`DataImportShutdownIT`).
- **Rule comments** are plain text: the summary on the first line, one item per further line. Build them with
  `RuleResult.failed(summary, items)` or `RuleResult.summarize(summary, results)`. Never join items with `; `.
- **Rule explanations:** every rule ships `src/main/resources/jeap-governance/rules/<rule-id>.md` in its module. When
  you add a rule, add its explanation and raise the expected count in the module's `RuleExplanationsTest`.

## APIs

- **Docs API** (`/docs-api`, package `web.api.docs`, contract in [docs/docs-api.md](docs/docs-api.md)):
  - Every handler needs `@RequiresGovernanceDocumentationRead`. `DocsApiRoleCoverageTest` enforces it.
  - Payload field names are part of the Pact contract with the jEAP Doc Service. Change them only together with
    the consumer.
  - The index entries and the single resources are prepared by the same report-data code, so their payloads and
    ETags match. Keep it that way when you add a field.
- **Doc Service webhook** (`jeap-governance-docservice`) runs after the scoring transaction and outside its lock.
  It logs failures as warnings and never throws them into the scoring.
- **MCP server** (`jeap-governance-mcp`, user docs in [docs/mcp.md](docs/mcp.md)):
  - The tools are **open by default** (`jeap.mcp.security.anonymous-access: true`). This is a deliberate decision,
    including that rule comments reveal unprotected endpoints. Do not change the default without asking.
  - Every tool class carries `@McpToolAccess`.
  - All reads go through `GovernanceQueries` on the report data, so the numbers match the docs API.
  - `PreparedRulesCache` prepares the rule data once per scoring run and day. Put time-dependent filtering, such as
    ended grace periods, into `GovernanceQueries`, not into the cached data.
  - Defaults come from `GovernanceMcpEnvironmentPostProcessor` at the lowest precedence. A `@PropertySource`
    loads too late.
  - Business errors are `McpToolException`s with a code from `ToolErrorCodes`.

## Tests

- Persistence tests are `@DataJpaTest`s that extend the module's own `PostgresTestContainerBase`. Each module with
  persistence tests has a copy.
- Full-application ITs live in `jeap-governance-web` and extend `GovernanceIntegrationTestBase` (PostgreSQL plus
  WireMock stubs for ArchRepo and Deployment Log, with `stub...` helpers). The MCP ITs are the exception: they live in
  `jeap-governance-mcp` (`McpIntegrationTestBase`) and run on a fixed port, because the application serves the
  test JWKS itself.
- Docs API ITs extend `DocsApiTestBase`. It imports `DisableJeapPermitAllSecurityConfiguration`, so the role checks
  apply in the test.
- The MCP query logic has Docker-free unit tests on real report data (`GovernanceQueriesTest`, fixtures in
  `ReportDataFixtures`).

## Documentation

- User documentation lives in [docs/](docs/), one topic per file. When public behavior changes, update the matching
  page and, if needed, the link table in README.md. Keep README.md to orientation and links.
- Documentation about a single internal instance belongs neither in `docs/` nor in the rule explanations.
