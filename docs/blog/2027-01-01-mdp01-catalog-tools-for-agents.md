---
layout: post
title: "Catalog Tools for Agents"
date: 2027-01-01
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [mcp, plugin-catalog, agents, spi]
---

# Catalog Tools for Agents

The unified typed plugin catalog has been indexing step plugins since Phase 1. Agents could browse it through the playbook management tools we added in Phase 2. But they couldn't call the plugins directly — the catalog was a phone book with no dial tone.

Phase 3 gives it a dial tone. Every step plugin registered in the catalog now appears as an individual MCP tool in the agent's tool list. An agent sees `step_rest_call`, calls it with parameters, and the step executes.

## The Two-Layer Problem

CaseHub's MCP architecture has two layers that serve different purposes. `DomainModelRegistry` powers discovery — it's what `casehub_model` and `casehub_search` read from when an agent is browsing available operations. `ToolManager` handles the actual tool registration — making something callable. The existing `@McpDomain` infrastructure bridges both: `GraphQLModelScanner` populates the registry, `DynamicToolRegistrar` registers the tools.

Catalog-projected tools need both layers too. An agent that can call `step_rest_call` but can't find it through `casehub_model` has a usability gap. An agent that can browse step plugins in the tree but can't invoke them has a capability gap.

`McpCatalogProjection` bridges both. It registers `DomainModel` entries grouped by capability namespace — `step.primitive` appears in the tree alongside `clinical` and `iot` — and registers each plugin as a flat callable tool via `ToolManager`.

![McpCatalogProjection Architecture](images/mcp-catalog-projection-architecture.svg)

## The Pre-Condition That Wasn't

The issue flagged a pre-condition: verify that `quarkus-mcp-server` supports dynamic (runtime) tool registration, not just build-time. If it didn't, we'd need a design spike.

It took about thirty seconds to find `DynamicToolRegistrar` already using `ToolManager.newTool().setDescription().setHandler().register()` — a fluent runtime API. The platform had been doing dynamic registration since the first MCP integration. The `casehub_activate` command even demonstrates lazy on-demand registration, adding tools to the tool list mid-session.

The pre-condition was already proven by the codebase.

## Lifecycle: Three Paths In, One Way Out

![Tool Registration Lifecycle](images/mcp-catalog-projection-lifecycle.svg)

Tools enter through three paths. At startup, `CatalogStartupComplete` fires after all `CapabilityPublisher`s have published — the projection reads `catalog.all()`, filters by configured namespaces, and registers everything in bulk. Late registrations (an LLM-authored playbook created mid-session) arrive as `PluginRegisteredEvent` with `LATE` phase — filtered and registered incrementally. Deregistration removes the tool and rebuilds the namespace's `DomainModel`.

The namespace filter is the gatekeeper. Step primitives and playbooks are projected by default — they have execution paths. Resource types (desiredstate infrastructure providers) are not — calling them would fail. A config property makes this extensible without code changes.

## The Execution Gap

Here's the honest part: the projected tools are registered and discoverable, but most of them can't actually execute yet. The `PluginExecutor` SPI defines the contract — `supports()` and `execute()` — and `NoOpPluginExecutor` sits as the `@DefaultBean`, throwing "no executor available for format: java" on invocation.

This is deliberate, not unfinished. Step plugin execution requires the step engine (in `yaml-step-runtime`) to implement `PluginExecutor`, translating MCP tool parameters into step inputs and step outputs into tool responses. That's a separate concern in a separate module — it shouldn't be coupled to the projection infrastructure.

The same pattern runs through the platform. `NoOpCaseMemoryStore` returns empty for all reads until a real backend is on the classpath. `NoOpPluginSearchStrategy` returns no results until an embedding backend arrives. The catalog projection follows this model: the infrastructure is ready, the runtimes wire in when they're ready.

## What This Changes

An agent working with CaseHub can now browse step plugins through `casehub_model`, search for them through `casehub_search`, and — once runtimes implement `PluginExecutor` — invoke them directly. The catalog is no longer a passive index. It's an active capability surface.

This also closes the loop for LLM-authored playbooks. Phase 2 let agents create playbooks via `@McpDomain` service tools. Phase 3 makes those playbooks callable as first-class MCP tools the moment they're registered. The agent creates a playbook, the catalog indexes it, the projection registers it as a tool, and any agent in the session can invoke it immediately.
