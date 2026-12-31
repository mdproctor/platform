---
layout: post
title: "The Store That Emerged"
date: 2026-12-31
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [plugin-catalog, spi-design, mcp, playbook, semantic-search]
series: issue-1228-phase
---

# The Store That Emerged

Phase 1 gave us a catalog that indexes capabilities from both runtimes — step engine and desiredstate — with a uniform manifest model, namespaced capabilities, and dependency resolution. What it didn't do was store anything. Every manifest was classpath-discovered at boot: Java plugins, YAML resources, all `ContentMode.REFERENCED`. The catalog was a read-only index of things that already existed.

Phase 2 makes the catalog writable. An LLM agent can now compose a playbook, hand it to the catalog, and that playbook becomes a discoverable capability — available to the next agent that asks "what can I do about incident response?"

That's the design loop the original spec described: discover → compose → store → discover. This session built the infrastructure to close it.

## Three SPIs, Not One

The issue body described PlaybookStore as a combined store with `save(PluginManifest)`, `loadAll()`, and `search(query)`. The spec from Phase 1 described it as a content-only store: `store(identity, content)`, `load(identity)`. These are different designs, and the distinction matters.

![SPI boundary — PlaybookStore owns content, PluginCatalog owns manifests, PluginSearchStrategy owns search](images/spi-boundary.svg)

A combined store owns both the manifest metadata and the script content. That creates dual ownership — the catalog already manages manifests uniformly across content modes. If PlaybookStore also manages manifests, which is authoritative? Who resolves conflicts?

The answer was to keep PlaybookStore as a content store. It holds MVEL script text keyed by identity. The manifest goes into `PluginCatalog.register()` as usual. Callers coordinate two calls instead of one, but there's exactly one owner for each concern.

Search became a separate SPI: `PluginSearchStrategy`. A functional interface that takes a query and a list of candidate manifests, returns the matches ordered by relevance. The catalog calls `search(query, all())` — it owns the candidates, the strategy scores them. A `NoOpPluginSearchStrategy` returns empty; the real embedding-backed implementation lives in neocortex.

That last point was the session's one genuine surprise.

## CaseRetriever Doesn't Live Here

The issue says "semantic search over descriptions via platform's CaseRetriever SPI." I went looking for `CaseRetriever` in platform. It doesn't exist. It's in neocortex — a separate repo, same foundation tier. Platform has `SimilarityFunction` (string-level scoring) and `Vectors.cosineSimilarity` (float-array math), but no vector search infrastructure.

![Search SPI boundary — platform defines the contract, neocortex implements it](images/search-spi-boundary.svg)

The fix follows the established SPI-adapter pattern: define `PluginSearchStrategy` in `plugin-manifest-api` (zero-dep), provide a `NoOpPluginSearchStrategy` @DefaultBean in catalog-core, and let neocortex (or any embedding module) implement it with real vector search when it's on the classpath. Platform defines the contract. Neocortex fulfils it. The dependency points the right way.

## Late Registration Needs a Signal

`DefaultPluginCatalog.register()` already works post-startup — it's a `ConcurrentHashMap.put`. But downstream consumers that cached catalog state at boot have no way to know a new playbook appeared. The design question was whether to use a callback SPI or a CDI event.

CDI events won. `PluginRegisteredEvent` carries the manifest and a `RegistrationPhase` — `STARTUP` during the boot publisher scan, `LATE` afterward. A `volatile boolean startupComplete` flag in `DefaultPluginCatalog` tracks the transition. The event fires synchronously, which means observers that need to re-embed a description or update an MCP projection complete before `register()` returns.

Late-registered manifests also get incremental validation — are its required capabilities satisfied? Does it introduce a duplicate provider? — but validation is advisory, not a gate. The manifest registers regardless, with warnings logged. Same as startup.

The review caught a gap: `markStartupComplete()` was never called. I'd written the method but not wired it. Added a `@Observes StartupEvent` observer that iterates `CapabilityPublisher` instances, runs `validateAll`, then sets the flag. The startup observer also closes a Phase 1 gap — the spec described it, but it hadn't been implemented.

## The Playbook Domain

![Playbook domain — agents call @McpDomain operations, which coordinate PlaybookStore and PluginCatalog](images/playbook-domain.svg)

Playbook operations — create, list, delete, search — are exposed via `@McpDomain("playbook")` in a new `plugin-catalog-mcp` module. Agents discover them through `casehub_model` and `casehub_search`, same as every other CaseHub service operation. No special MCP surface, no standalone `@Tool` annotation.

The `create` operation validates input, stores the MVEL script via `PlaybookStore`, constructs a manifest with `ContentMode.STORED` and an auto-added `Capability("playbook", name, version)` in provides, then registers it in the catalog. The registration fires `PluginRegisteredEvent` with `LATE` phase, and the playbook is immediately searchable.

Three persistence tiers ship: `NoOpPlaybookStore` (@DefaultBean, discards), `InMemoryPlaybookStore` (@Alternative @Priority(1), ConcurrentHashMap), and `JpaPlaybookStore` (@Alternative @Priority(2), composite-key entity with `@Lob` content). The JPA store uses the find-then-merge upsert pattern and a Flyway migration for the `playbook_content` table.

## What This Opens

The catalog is now a read-write capability registry. Static plugins from the classpath coexist with dynamic playbooks from LLM agents, indexed uniformly, searchable through the same SPI. The `PluginSearchStrategy` contract is deliberately minimal — candidates-in, results-out — which means the first real search implementation (embedding-backed, in neocortex) can maintain its own internal index without the catalog needing to know about it.

Pages integration via #844 connects this to the frontend catalog view. Phase 3 adds `McpCatalogProjection` for step plugins — projecting catalog entries as callable MCP tools. Each phase extends the surface without changing the model underneath.





