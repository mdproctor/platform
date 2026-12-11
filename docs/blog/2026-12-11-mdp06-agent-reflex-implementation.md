---
layout: post
title: "Agent Reflex — From Design to Implementation Plan"
date: 2026-12-11
entry_type: note
subtype: diary
projects: [casehubio/platform, casehubio/life, casehubio/qhorus]
tags: [intent-normaliser, agent-reflex, life, governance, design]
series: issue-1088-life-integration
---

# Agent Reflex — From Design to Implementation Plan

Continues from [Agent Reflex design entry](2026-12-11-mdp05-agent-reflex.md).

The Phase 4 cross-repo design is done. This session turned it into something buildable: a gap analysis against three codebases, five design decisions, a reviewed spec, and a 13-task implementation plan.

## What the gap analysis found

I started by reading the actual code on both sides — not the design spec's aspirations, but what exists today. The life Avatar dispatch is blunt: user text goes straight from `LifeAvatarResource` to `AgentSession.query()`. Every message hits the LLM. No governance detection, no intent resolution, no mechanical fast-path. The `AvatarEvent.ConfirmationRequired` permit exists in the sealed interface but nothing ever produces it — it was designed for exactly this integration.

The platform side had its own gaps. `CalibrationStore` and `InMemoryCalibrationStore` both exist and work, but `TemplateBackedIntentNormaliser` hardcodes its thresholds at 0.95/0.80. The wiring that connects them — the whole point of per-namespace calibration — was never built.

Eleven gaps total across three repos. Two platform, nine life-side.

## The interesting design decisions

**Direct vs Mediated reflex strategy** turned into the session's sharpest question. When the reflex resolves "check my balance" mechanically, should it call the domain bean directly (zero tokens, structured response) or synthesize a tool call through the LLM (some tokens, natural-language response)?

The answer: both, configurable per-namespace. Balance lookups are Direct — there's nothing a language model adds to "your balance is £4,230." But "book a plumber for the damp in the bathroom" benefits from conversational response formatting — the agent should suggest availability, explain what to expect, maybe flag that the warranty might cover it. That's Mediated.

This created a follow-on question: where does the interception live? The `ReflexChatModel` (Mediated strategy) wraps LangChain4j's `ChatModel`, but life uses `AgentSession` — a higher-level abstraction. The two don't compose directly. Mediated strategy requires refactoring the dispatch path to use `ToolUseLoop` with `ReflexChatModel`, while Direct and LLM fallback keep using `AgentSession`. Two execution paths, same resolution logic.

![Reflex dispatch architecture](images/reflex-dispatch.svg)

## Embedded qhorus — lighter than expected

The design routes Avatar messages through governance act detection before household intent resolution. I expected this to be the heavyweight dependency. It wasn't.

Qhorus's `runtime-core` is entirely framework-neutral — plain POJOs with constructor injection. `GovernanceActDetector`, `GovernanceActMatchingService`, `DefaultGovernanceActCatalogue` — all constructable without CDI, JPA, or Quarkus. The CDI-free test `GovernanceActDetectorTest` demonstrates the exact bootstrap pattern. Life produces the detector as a CDI bean backed by `InMemoryTemplateRegistry` and a no-op `CommitmentReader`. Governance corpus patterns load from YAML on the classpath via a static method.

No Kafka. No database. No cluster. The governance detection subsystem weighs essentially nothing at runtime.

## The three-tier cost stack

The reflex composes with the existing `RoutingChatModel` to create three tiers of cost optimization that stack naturally:

1. **Mechanical reflex** — IntentNormaliser resolves, zero tokens. Handles known patterns.
2. **Fast model routing** — `RoutingChatModel` sends simple queries to a fast-tier model. Handles novel but simple queries.
3. **Full model** — flagship-tier for complex reasoning.

The reflex sits upstream of model routing. When it doesn't fire, the routing model picks the right backend. Day one, everything falls through to the LLM. The learning loop builds mechanical coverage from confirmed resolutions. Cost drops over time without any manual intervention.

## What's next

Thirteen tasks across six batches. The first batch is platform SPIs — `ToolMapping`, `TraceRecord`, CalibrationStore wiring. These are independent and parallelisable. Then `ReflexChatModel`, then qhorus extraction layer, then life integration. The plan is self-contained — a fresh session picks it up cold.

The implementation will reveal whether the `ToolUseLoop` refactoring for Mediated strategy is as clean as the design suggests. The composition between `ReflexChatModel` → `RoutingChatModel` → backend-specific `ChatModel` is three layers of wrapping, and each layer has its own conversation state management. That's where the complexity hides.
