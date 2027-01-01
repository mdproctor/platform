# McpCatalogProjection Design — Phase 3

**Issue:** casehubio/platform#1229
**Phase:** 3 of 3 (unified typed plugin catalog)
**Scale:** M | **Complexity:** High
**Pre-condition:** Verified — `quarkus-mcp-server` `ToolManager` supports runtime tool registration (proven by `DynamicToolRegistrar`)

## Context

Phase 1 (#309) delivered `plugin-manifest-api` (PluginManifest, PluginIdentity, PluginCapabilities, CapabilityPublisher SPI) and `plugin-catalog-core` (DefaultPluginCatalog, CatalogValidator, ConflictDetector). Phase 2 (#1228) added PlaybookStore SPI, PluginSearchStrategy SPI, CDI events (PluginRegisteredEvent/PluginDeregisteredEvent), and PlaybookDomain `@McpDomain("playbook")` for agent-facing playbook management.

Phase 3 projects registered plugin manifests as individual, directly invocable MCP tools. Agents see step plugins in their tool list and can call them directly.

## Architecture

McpCatalogProjection bridges the unified typed plugin catalog with the CaseHub MCP tool surface. It integrates with both layers of the MCP architecture:

- **DomainModelRegistry** — for discovery via `casehub_model` and `casehub_search`
- **ToolManager** — for callable tool registration

### Data Flow

```
CapabilityPublishers → DefaultPluginCatalog → CatalogStartupComplete
                                                     ↓
                                           McpCatalogProjection
                                           ↙              ↘
                              DomainModelRegistry    ToolManager
                              (discovery)            (invocation)
                                                         ↓
                                                    PluginExecutor SPI
                                                    ↙           ↘
                                        StepExecutor      MvelExecutor
                                        (yaml-step-runtime)  (future)
```

### Late Registration

```
catalog.register(manifest) → PluginRegisteredEvent(LATE)
                                     ↓
                           McpCatalogProjection.onLateRegister()
                           → update DomainModel in registry
                           → ToolManager.newTool().register()
```

### Deregistration

```
catalog.remove(identity) → PluginDeregisteredEvent
                                  ↓
                        McpCatalogProjection.onDeregister()
                        → rebuild DomainModel (remove operation)
                        → ToolManager.removeTool()
```

## Module Placement

McpCatalogProjection lives in `plugin-catalog-mcp`. This module already bridges catalog and MCP via PlaybookDomain. New dependencies:

- `casehub-platform-mcp-core` — for `DomainModelRegistry`, `DomainModel`, `OperationDescriptor`
- `quarkus-mcp-server-sse` — for `ToolManager`

## New Types

### In `plugin-manifest-api`

**`PluginExecutor`** — SPI for dispatching tool invocations to the owning runtime:

```java
package io.casehub.plugin.manifest;

import java.util.Map;

public interface PluginExecutor {
    boolean supports(PluginManifest manifest);
    Object execute(PluginManifest manifest, Map<String, Object> params);
}
```

**`CatalogStartupComplete`** — CDI event fired after all CapabilityPublishers have published:

```java
package io.casehub.plugin.manifest;

public record CatalogStartupComplete(int pluginCount) {}
```

### In `plugin-catalog-core`

**`NoOpPluginExecutor`** — `@DefaultBean` implementation:

```java
@DefaultBean
@ApplicationScoped
public class NoOpPluginExecutor implements PluginExecutor {
    @Override
    public boolean supports(PluginManifest manifest) { return true; }

    @Override
    public Object execute(PluginManifest manifest, Map<String, Object> params) {
        throw new UnsupportedOperationException(
            "No executor available for format: " + manifest.content().format());
    }
}
```

### In `plugin-catalog-mcp`

**`McpCatalogProjection`** — central projection bean:

```java
@ApplicationScoped
public class McpCatalogProjection {
    @Inject PluginCatalog catalog;
    @Inject DomainModelRegistry domainModelRegistry;
    @Inject ToolManager toolManager;
    @Inject Instance<PluginExecutor> executors;

    @ConfigProperty(name = "casehub.mcp.catalog.projected-namespaces",
                    defaultValue = "step.primitive,playbook")
    List<String> projectedNamespaces;
}
```

**Startup path** (`@Observes CatalogStartupComplete`):

1. Read `catalog.all()`
2. Filter manifests whose capabilities contain at least one `provides` entry matching a projected namespace
3. Group filtered manifests by capability namespace
4. For each namespace: build a `DomainModel` with one `OperationDescriptor` per manifest, register in `DomainModelRegistry`
5. For each filtered manifest: register a flat MCP tool via `ToolManager`
6. Tool handler: resolve `PluginExecutor` via `supports()` → `execute(manifest, params)` → serialize result as JSON

**Late registration** (`@Observes PluginRegisteredEvent` where `phase == LATE`):

1. Check if manifest matches projected namespaces
2. Add operation to existing `DomainModel` (rebuild and re-register)
3. Register new tool via `ToolManager`

**Deregistration** (`@Observes PluginDeregisteredEvent`):

1. Resolve manifest from internal tracking map
2. Remove operation from `DomainModel` (rebuild and re-register)
3. `ToolManager.removeTool(toolName)`

## Changes to Existing Types

### `DefaultPluginCatalog`

Add `Event<CatalogStartupComplete>` injection. After `markStartupComplete()` in `onStartup()`:

```java
if (catalogStartupComplete != null) {
    catalogStartupComplete.fire(new CatalogStartupComplete(entries.size()));
}
```

## Tool Naming

Projected tools use `step_<sanitised_identity_name>`:

- Lowercase identity name
- Hyphens → underscores
- Non-alphanumeric characters stripped
- Examples: `step_rest_call`, `step_send_email`, `step_incident_response`

This distinguishes catalog-projected step tools from `@McpDomain` service tools (`casehub_action`, `playbook_create`, etc.) in the agent tool list.

## Tool Schema

Each projected tool's schema is derived from `PluginDiscoverability`:

| Tool property | Source |
|--------------|--------|
| Name | `step_` + sanitised `PluginIdentity.name` |
| Description | `PluginDiscoverability.description` |
| Input schema | `PluginDiscoverability.inputSchema` (Map<String,Object> — JSON Schema) |
| Annotations | `readOnlyHint=false`, `destructiveHint=false` (mutations — they execute steps) |

Output schema is not directly exposed in MCP tool definitions (MCP tools return `ToolResponse` text). The `PluginDiscoverability.outputSchema` is available for documentation but the tool handler serialises the executor result as JSON in the `ToolResponse`.

## DomainModel Structure

Projected plugins are grouped by capability namespace in `DomainModelRegistry`:

| Namespace | Domain name | App |
|-----------|------------|-----|
| `step.primitive` | `step.primitive` | `step` |
| `playbook` | `playbook` | `playbook` |

Each manifest becomes an `OperationDescriptor` within its namespace's `DomainModel`. Agents navigating `casehub_model` see `step.primitive` alongside existing domains like `clinical`, `iot`, etc.

## Projection Scope

Config property `casehub.mcp.catalog.projected-namespaces` controls which capability namespaces are projected as MCP tools:

| Namespace | Default projected? | Rationale |
|-----------|-------------------|-----------|
| `step.primitive` | Yes | Step engine primitives — directly invocable |
| `playbook` | Yes | LLM-generated MVEL playbooks — directly invocable |
| `resource.type` | No | Desiredstate resource providers — no execution path in MCP context |
| `step.custom` | No | Transition namespace — configurable if needed |
| `runtime` | No | Runtime version requirements — not invocable |

## Namespace Governance

### Reserved Namespaces

| Namespace | Owner | Purpose |
|-----------|-------|---------|
| `step.primitive` | yaml-step-runtime | Built-in step engine primitives |
| `step.custom` | yaml-step-runtime | Transition namespace for non-standard capabilities |
| `playbook` | plugin-catalog-mcp | LLM-generated MVEL playbooks |
| `resource.type` | desiredstate | Desiredstate resource type providers |
| `runtime` | platform | Runtime version requirements |

### Naming Conventions

- Namespace format: `<category>.<subcategory>` (dot-separated segments)
- Identity name within namespace: lowercase, hyphen-separated (e.g. `rest-call`, `send-email`)
- Colon separator between namespace and identity: `step.primitive:rest-call`
- New namespaces: added by convention in `CapabilityPublisher` implementations
- No central registry — namespace strings are open

### Registration Rules

- `DUPLICATE_PROVIDER` conflicts (same identity name + version) are rejected by `CatalogValidator` before MCP projection
- A manifest is projected once, using its primary capability namespace (first `provides` entry matching a projected namespace). If the same identity name appears under different namespaces (unlikely but possible), the tool name is `step_<namespace_prefix>_<name>` to disambiguate
- Namespace collision between `@McpDomain` service tools and catalog-projected tools is prevented by the `step_` prefix convention

## Executor Dispatch

The tool handler in McpCatalogProjection iterates `Instance<PluginExecutor>` to find a supporting executor:

```java
PluginExecutor executor = StreamSupport.stream(executors.spliterator(), false)
    .filter(e -> e.supports(manifest))
    .findFirst()
    .orElseThrow(() -> new UnsupportedOperationException(
        "No executor for format: " + manifest.content().format()));
return executor.execute(manifest, params);
```

### Executor Implementations (out of scope for this issue)

| Runtime | Module | Format | Status |
|---------|--------|--------|--------|
| Step engine | yaml-step-runtime | `java` | Future — requires step engine to implement PluginExecutor |
| MVEL runner | (future module) | `mvel` | Future — requires MVEL runner to implement PluginExecutor |

Phase 3 delivers the SPI and the projection infrastructure. Runtime executor implementations are separate issues — they require changes in their respective modules (yaml-step-runtime, desiredstate). With `NoOpPluginExecutor` as the default, projected tools are registered and discoverable but invocation fails with a clear error until an executor is on the classpath.

## Error Handling

| Scenario | Behaviour |
|----------|-----------|
| No executor supports the manifest | `ToolResponse.error("No executor available for format: X")` |
| Executor throws | `ToolResponse.error(exception.getMessage())` |
| Manifest has null inputSchema | Tool registered with empty input schema (no parameters) |
| Manifest has null description | Tool registered with fallback: `"[namespace] identity.name"` |
| Late-registered manifest conflicts | Rejected by CatalogValidator before projection — projection never sees it |

## Configuration

| Property | Default | Description |
|----------|---------|-------------|
| `casehub.mcp.catalog.projected-namespaces` | `step.primitive,playbook` | Comma-separated namespaces to project as MCP tools |

## References

- casehubio/casehub-desiredstate#309 — Phase 1 spec and decisions (D1-D13)
- casehubio/platform#1228 — Phase 2 spec and decisions (D1-D6)
- `DynamicToolRegistrar.java` — proven pattern for ToolManager + DomainModelRegistry integration
- `GraphQLModelScanner.java` — ModelScanComplete event pattern
- `DefaultPluginCatalog.java` — CDI event firing on register/remove
- `PlaybookDomain.java` — existing @McpDomain in plugin-catalog-mcp
- `PluginDiscoverability.java` — inputSchema/outputSchema source
- `DomainModelRegistry.java` — register() API for dynamic DomainModel entries
