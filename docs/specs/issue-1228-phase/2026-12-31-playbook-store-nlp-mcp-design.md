# Phase 2: PlaybookStore SPI, NLP Discoverability, playbook.create MCP Tool — Design Spec

**Issue:** casehubio/platform#1228
**Branch:** issue-1228-phase
**Repo:** platform
**Scale:** L / High
**Blocked by:** — (Phase 1 complete via casehubio/casehub-desiredstate#309)
**Blocks:** casehubio/casehub-pages#844 (playbook catalog migration)

## Context

Phase 1 (casehubio/casehub-desiredstate#309) delivered the manifest model, catalog core, and runtime adapters. The catalog indexes capabilities from both runtimes (step engine, desiredstate) and resolves cross-runtime dependencies. All old types are deleted; `PluginManifest` is the single model.

Phase 2 extends the catalog with stored content — LLM-generated playbooks that persist and become discoverable — closing the agent loop: discover capabilities → compose a playbook → store it → it becomes a discoverable capability.

## Deliverables

1. **PlaybookStore SPI** — content persistence for LLM-generated playbooks
2. **PluginSearchStrategy SPI** — semantic search over catalog manifests
3. **Late registration** — CDI event and incremental validation for post-startup registration
4. **@McpDomain playbook operations** — create, list, delete, search via CaseHub MCP

## Architecture

Building on the Phase 1 three-layer architecture:

```
┌─────────────────────────────────────────────────────────────┐
│                      Consumers                              │
│  Runtimes (validation)  │  NLP (search)  │  LLMs (@McpDomain)│
└────────────────────────┬────────────────────────────────────┘
                         │
┌────────────────────────▼────────────────────────────────────┐
│   plugin-catalog-mcp (NEW)                                  │
│   @McpDomain PlaybookDomain: create, list, delete, search   │
└────────────────────────┬────────────────────────────────────┘
                         │
┌────────────────────────▼────────────────────────────────────┐
│   Catalog Core (plugin-catalog-core)                        │
│   DefaultPluginCatalog + PluginRegisteredEvent              │
│   NoOpPlaybookStore · NoOpPluginSearchStrategy              │
│   InMemoryPlaybookStore                                     │
│   Incremental CatalogValidator for late registration        │
├─────────────────────────────────────────────────────────────┤
│   plugin-catalog-jpa (NEW)                                  │
│   JpaPlaybookStore                                          │
└────────────────────────┬────────────────────────────────────┘
                         │
┌────────────────────────▼────────────────────────────────────┐
│   Manifest Model (plugin-manifest-api)                      │
│   PlaybookStore SPI (NEW)                                   │
│   PluginSearchStrategy SPI (NEW)                            │
│   PluginRegisteredEvent (NEW)                               │
│   PluginDeregisteredEvent (NEW)                             │
└─────────────────────────────────────────────────────────────┘
```

### Module dependency edges

| Module | Depends on |
|--------|-----------|
| `plugin-catalog-mcp` (NEW) | `plugin-catalog-core`, `mcp-api` |
| `plugin-catalog-jpa` (NEW) | `plugin-manifest-api`, JPA/Hibernate |
| `plugin-catalog-core` | `plugin-manifest-api` (unchanged) |
| `plugin-manifest-api` | nothing (zero-dep, unchanged) |

## New SPIs (plugin-manifest-api)

All additions are zero-dependency, defined alongside existing manifest types in package `io.casehub.plugin.manifest`.

### PlaybookStore

Content-only persistence for stored playbooks. The manifest goes into `PluginCatalog.register()` as usual; PlaybookStore holds only the script text.

```java
public interface PlaybookStore {
    void store(PluginIdentity identity, String content);
    Optional<String> load(PluginIdentity identity);
    void remove(PluginIdentity identity);
    List<PluginIdentity> list();
}
```

**Upsert contract:** `store()` is an upsert keyed on `(name, version)`. Last-write-wins — regenerating a playbook for the same identity overwrites the previous version. Matches `PluginCatalogStore.save()` semantics.

**Content format:** UTF-8 encoded MVEL script text.

### PluginSearchStrategy

Semantic search over catalog manifests. Implementations score against `PluginDiscoverability.description`, `intentPatterns`, and `tags`.

```java
@FunctionalInterface
public interface PluginSearchStrategy {
    List<PluginManifest> search(String query, List<PluginManifest> candidates);
}
```

**Contract:**
- Returns manifests matching the query, ordered by relevance (best first)
- Empty list when no matches or when the NoOp is active
- The catalog calls `search(query, all())` — it owns the manifest collection and passes it to the strategy
- The strategy is stateless from the catalog's perspective — implementations may maintain internal caches (e.g. pre-computed embeddings keyed by identity) but the catalog does not manage that lifecycle

**Adapter tiers:**
- `NoOpPluginSearchStrategy` `@DefaultBean` in `plugin-catalog-core` — returns empty list
- Embedding-backed implementation in neocortex (or other module) — embeds the query, scores via cosine similarity against pre-embedded descriptions

### PluginRegisteredEvent / PluginDeregisteredEvent

CDI events for catalog mutation notifications.

```java
public record PluginRegisteredEvent(
    PluginManifest manifest,
    RegistrationPhase phase
) {}

public record PluginDeregisteredEvent(
    PluginIdentity identity
) {}

public enum RegistrationPhase { STARTUP, LATE }
```

**Fired by:** `DefaultPluginCatalog` on `register()` and `remove()` (remove added to `PluginCatalog` interface for symmetry with `PlaybookDomain.delete`).

**Observers:** Search index re-embedding, MCP projection updates, audit logging. Observers are synchronous (Quarkus CDI default) — they complete before `register()` returns.

## Catalog Core Changes

### PluginCatalog interface

Two additions:

```java
public interface PluginCatalog {
    // existing methods unchanged...

    default List<PluginManifest> search(String query) { return List.of(); }
    void remove(PluginIdentity identity);
}
```

`search()` has a default implementation returning empty — backward compatible. `remove()` is new; `DefaultPluginCatalog` implements it by removing from the in-memory map, calling `store.remove()`, and firing `PluginDeregisteredEvent`.

### DefaultPluginCatalog changes

1. **Inject `PluginSearchStrategy`** — `search(query)` delegates to `searchStrategy.search(query, all())`

2. **Fire CDI events** — `register()` fires `PluginRegisteredEvent`. Phase tracking: a boolean `startupComplete` flag, set to `true` after `onStartup()` completes. Before that flag, phase is `STARTUP`; after, `LATE`.

3. **`remove()` implementation** — removes from `ConcurrentHashMap`, calls `store.remove()`, fires `PluginDeregisteredEvent`

4. **Incremental validation for late registration** — after the `startupComplete` flag is set, each `register()` call validates only the new manifest:
   - Required capabilities resolved against existing catalog entries
   - No `DUPLICATE_PROVIDER` conflict introduced
   - Validation failure logs a warning but does not prevent registration (same as startup — validation is advisory, not a gate)

### PlaybookStore Implementations

| Class | Module | Annotation | Backing |
|-------|--------|-----------|---------|
| `NoOpPlaybookStore` | plugin-catalog-core | `@DefaultBean` | discards writes, returns empty |
| `InMemoryPlaybookStore` | plugin-catalog-core | `@Alternative @Priority(1)` | `ConcurrentHashMap<String, String>` |
| `JpaPlaybookStore` | plugin-catalog-jpa | `@Alternative @Priority(2)` | `playbook_content` table |

**NoOpPlaybookStore:** Silently discards `store()`, returns `Optional.empty()` from `load()`, returns empty list from `list()`.

**InMemoryPlaybookStore:** `ConcurrentHashMap` keyed on `name:version` composite string. Thread-safe, no persistence across restarts.

**JpaPlaybookStore:** Entity `PlaybookContentEntity`:

```java
@Entity
@Table(name = "playbook_content")
@IdClass(PlaybookContentId.class)
public class PlaybookContentEntity {
    @Id String name;
    @Id String version;
    @Lob String content;
    Instant storedAt;
}
```

Flyway migration creates the table. Upsert via `persist` / `merge` pattern.

### NoOpPluginSearchStrategy

```java
@ApplicationScoped
@DefaultBean
public class NoOpPluginSearchStrategy implements PluginSearchStrategy {
    @Override
    public List<PluginManifest> search(String query, List<PluginManifest> candidates) {
        return List.of();
    }
}
```

## @McpDomain: PlaybookDomain (plugin-catalog-mcp)

New module `plugin-catalog-mcp`. Package `io.casehub.plugin.catalog.mcp`.

```java
@McpDomain("playbook")
@ApplicationScoped
public class PlaybookDomain {
    @Inject PluginCatalog catalog;
    @Inject PlaybookStore store;
    @Inject CatalogValidator validator;
}
```

### Operations

#### create

Accepts manifest metadata + MVEL script text. Validates, stores content, registers manifest, returns identity.

**Parameters:**
| Name | Type | Required | Description |
|------|------|----------|-------------|
| `name` | String | yes | Playbook identity name |
| `version` | String | no | Version (default `"1"`) |
| `description` | String | yes | NLP-searchable description |
| `intentPatterns` | String[] | no | Explicit patterns for precision routing |
| `tags` | String[] | no | Categorisation tags |
| `capabilities` | String | no | JSON-encoded provides/requires |
| `script` | String | yes | MVEL script content (UTF-8) |

**Constructed manifest:**
- Identity: `PluginIdentity(name, version, null)`
- Capabilities: parsed from `capabilities` JSON, plus auto-added `Capability("playbook", name, version)` in provides
- Discoverability: `PluginDiscoverability(description, intentPatterns, tags, null, null)`
- Content: `PluginContent(ContentMode.STORED, "mvel", null)`
- Lifecycle: `PluginLifecycle(LifecycleStatus.ACTIVE, null)`

**Flow:** validate manifest → `store.store(identity, script)` → `catalog.register(manifest)` → return identity + any validation warnings

**Error handling:** validation failure returns a structured error with violation details (not an exception — `@WrapBusinessError` captures `IllegalArgumentException`).

#### list

Returns all stored playbook identities. Delegates to `PlaybookStore.list()`.

#### delete

Removes playbook content and deregisters from catalog.

**Parameters:** `name` (required), `version` (required)

**Flow:** `store.remove(identity)` → `catalog.remove(identity)` (fires `PluginDeregisteredEvent`)

#### search

Semantic search across all catalog manifests (not just stored playbooks).

**Parameters:** `query` (required) — natural language search query

**Flow:** `catalog.search(query)` → return matching manifests

## NLP Discoverability

### Baseline

`PluginSearchStrategy` implementations score against `PluginDiscoverability.description` using whatever matching technique they provide. The NoOp returns empty — NLP search is opt-in via classpath.

### Enrichment path

Generated playbooks include explicit `intentPatterns` populated by the creating LLM — it captures the intent that produced the playbook. These patterns provide precision matching beyond description-level semantic search.

### Embedding-backed implementation (out of scope for this issue)

The real `PluginSearchStrategy` implementation lives in neocortex or a bridge module. It:
1. Pre-embeds all candidate descriptions using the platform's `EmbeddingModel` (LangChain4j, on classpath)
2. Embeds the query
3. Scores via `Vectors.cosineSimilarity()` from `platform-api`
4. Returns manifests above a relevance threshold, ordered by score

This implementation is not part of platform#1228. Platform delivers the SPI and NoOp; the embedding adapter is a follow-up in neocortex.

## Acceptance Criteria Mapping

| Criterion | Deliverable |
|-----------|-------------|
| PlaybookStore SPI defined in plugin-manifest-api | `PlaybookStore` interface |
| At least one PlaybookStore implementation (in-memory or JPA) | `InMemoryPlaybookStore` + `JpaPlaybookStore` |
| DefaultPluginCatalog accepts late registration via PlaybookStore | CDI event, incremental validation, `remove()` |
| Semantic search over descriptions returns relevant manifests | `PluginSearchStrategy` SPI + `PluginCatalog.search()` |
| playbook.create MCP tool generates, stores, and indexes a playbook | `PlaybookDomain.create` via `@McpDomain` |
| A generated playbook is discoverable by NLP query in a subsequent request | End-to-end: create → register → search returns it |

**Note on "discoverable by NLP query":** With only the NoOp search strategy in platform, the acceptance criterion for NLP query discovery is met when a real `PluginSearchStrategy` implementation is on the classpath. The in-platform test can verify the wiring: register a manifest, call `search()` with a strategy that does substring matching on descriptions, verify the manifest is returned.

## Testing Strategy

### Unit tests

- `PlaybookStore` implementations: store/load/remove/list, upsert semantics, concurrent access
- `PluginSearchStrategy` contract: empty candidates, no matches, ordering
- `PluginRegisteredEvent` / `PluginDeregisteredEvent`: fired on register/remove with correct phase
- `DefaultPluginCatalog.search()`: delegates to strategy, returns results
- `DefaultPluginCatalog.remove()`: removes from map and store, fires event
- Incremental validation: late-registered manifest with unsatisfied capability logged, duplicate provider detected
- `PlaybookDomain.create`: manifest construction from parameters, validation, store+register flow
- `PlaybookDomain.delete`: remove from store and catalog
- JPA entity mapping: persist, merge (upsert), query

### Integration tests

- End-to-end: `PlaybookDomain.create` → `PlaybookDomain.search` returns the created playbook (with a test `PluginSearchStrategy` that does substring matching)
- MCP tool exposure: `PlaybookDomain` operations discoverable via `casehub_model("playbook")`
- Late registration: register after startup → `PluginRegisteredEvent` observed with `LATE` phase
- JPA: round-trip through `JpaPlaybookStore` with real database

## New Modules

### plugin-catalog-mcp

```xml
<artifactId>casehub-plugin-catalog-mcp</artifactId>
<dependencies>
    <dependency>casehub-plugin-catalog-core</dependency>
    <dependency>casehub-mcp-api</dependency>
</dependencies>
```

### plugin-catalog-jpa

```xml
<artifactId>casehub-plugin-catalog-jpa</artifactId>
<dependencies>
    <dependency>casehub-plugin-manifest-api</dependency>
    <dependency>quarkus-hibernate-orm</dependency>
</dependencies>
```

Flyway migration: `V<next>__create_playbook_content_table.sql`

## Open Questions

None — all design decisions resolved.

## References

- casehubio/casehub-desiredstate#309 — Phase 1 spec (unified typed plugin catalog)
- casehubio/platform#1228 — issue body
- `plugin-manifest-api/src/main/java/io/casehub/plugin/manifest/PluginCatalogStore.java` — existing store SPI pattern
- `plugin-manifest-api/src/main/java/io/casehub/plugin/manifest/PluginCatalog.java` — catalog interface
- `plugin-catalog-core/src/main/java/io/casehub/plugin/catalog/core/DefaultPluginCatalog.java` — catalog implementation
- `plugin-catalog-core/src/main/java/io/casehub/plugin/catalog/core/NoOpPluginCatalogStore.java` — NoOp @DefaultBean pattern
- `mcp/src/main/java/io/casehub/platform/mcp/DynamicToolRegistrar.java` — ToolManager dynamic registration
- `mcp-dispatch/src/main/java/io/casehub/platform/mcp/CaseHubMcpTools.java` — @McpServer/@Tool pattern
- `mcp-api/src/main/java/io/casehub/platform/api/mcp/McpDomain.java` — @McpDomain annotation
- `platform-api/src/main/java/io/casehub/platform/api/nlp/SimilarityFunction.java` — existing similarity SPI
- `platform-api/src/main/java/io/casehub/platform/api/util/Vectors.java` — cosine similarity utility
- Decisions: D1–D6 in `specs/issue-1228-phase/decisions.md`
