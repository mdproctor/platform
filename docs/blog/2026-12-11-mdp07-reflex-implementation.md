---
layout: post
title: "Agent Reflex — The Full Pipeline"
date: 2026-12-11
entry_type: note
subtype: diary
projects: [casehubio/platform, casehubio/life, casehubio/qhorus]
tags: [intent-normaliser, agent-reflex, life, governance, implementation]
series: issue-1088-life-integration
---

# Agent Reflex — The Full Pipeline

Continues from [Agent Reflex implementation plan](2026-12-11-mdp06-agent-reflex-implementation.md).

The reflex pipeline is wired end to end. Every Avatar message now passes through `ReflexDispatcher` before reaching the LLM — governance acts get caught, known household intents get executed mechanically, and only genuinely novel questions make the round trip. The interesting parts were not what I expected.

## The foundation layer

Three layers of types across three repos, bottom to top.

**Platform SPIs** are the bottom. `ToolMapping` maps an intent name and namespace to a tool name with field renaming — `mapFields()` transforms extracted parameters into the tool's expected schema. `ToolMappingRegistry` is the lookup SPI; `InMemoryToolMappingRegistry` backs it with a `ConcurrentHashMap` keyed by `namespace:intentName`.

`TraceRecord` went into `agent-api` alongside a no-op default `inject()` method on `AgentSession`. The trace produces `[reflex: check-balance → {balance: 4230}]` — compact enough to inject into conversation history for multi-turn context.

The CalibrationStore wiring was the most satisfying change. `InMemoryCalibrationStore` has existed since Phase 1 — it tracks per-namespace precision and adjusts thresholds. But `TemplateBackedIntentNormaliser` was hardcoding 0.95/0.80. One constructor change and a `calibrationStore.current(namespace)` call in `resolve()` connects them.

**ReflexChatModel** wraps LangChain4j's `ChatModel` interface, runs `IntentNormaliser.resolve()` for each configured namespace, and when it gets an `AUTO_EXECUTE` band with a valid tool mapping, synthesizes a `ToolExecutionRequest` without calling the delegate. The key guard: the mapped tool name must appear in `request.toolSpecifications()`, preventing synthesis of undeclared tool calls.

**Qhorus extraction** adds `IntentNormaliserExtractionLayer` — a POJO that converts `Resolved` results into `DispatchAdvisory` records with the same evidence keys the existing corpus matching uses. `GovernanceFeedbackAdapter` closes the loop — confirmed acts feed back through `IntentFeedback.confirm()` for variation learning.

![Reflex cross-repo stack](images/reflex-cross-repo-stack.svg)

## The dispatch pipeline

`ReflexDispatcher` is a sealed-result state machine. Five possible outcomes, each with a distinct downstream path:

```java
return switch (result) {
    case ReflexResult.Executed e -> e.events();
    case ReflexResult.Confirmation c -> presentConfirmation(c.resolved());
    case ReflexResult.Ambiguous a -> presentAmbiguity(a.candidates());
    case ReflexResult.Governance g -> handleGovernance(g.advisories(), ...);
    case ReflexResult.Fallthrough f -> session.query(userMessage)...;
};
```

The three-step pipeline runs governance detection first (always), then household intent resolution (per namespace), then falls through to the LLM. The ordering matters — governance acts take absolute priority. A message that matches both a governance act and a household intent is always governance.

![ReflexDispatcher flow](images/reflex-dispatcher-flow.svg)

The risk classifier bridge was the design decision that forced the most thought. `AUTO_EXECUTE` confidence means the normaliser is sure about the intent — but sureness about *what* the user wants is not the same as permission to *do* it. A `SPEND_PURCHASE` with `GatePolicy.ALWAYS` gets promoted to `Confirmation` regardless of confidence. `AMOUNT_THRESHOLD` checks the extracted `amount` field. `NEVER` (like `HEALTH_APPOINTMENT_GP`) passes through — a GP booking doesn't need household approval.

The parameter completeness check caught a real gap during review. Without it, the dispatcher would execute an intent even when required fields were missing — "pay bill" without an amount would still fire the payment tool. Now, `AUTO_EXECUTE` with incomplete parameters falls through to the LLM, which can ask clarifying questions.

## What the review caught

Claude flagged three gaps that would have been live bugs:

The CDI producer was using the 4-arg constructor, so the `riskMap` was always empty in production — risk classification was dead code. `DirectInvoker` was registered and wired but never called from the dispatch path — `executeReflex()` was returning a placeholder `ActionCard` instead of invoking the domain bean. Both fixed by passing the full constructor args through the producer.

## The CalibrationStore ruling

The plan called for a `NoOpCalibrationStore` as a `@Default` CDI fallback. `InMemoryCalibrationStore` already returns defaults when no outcomes are recorded — adding a second `@ApplicationScoped @Default` would cause CDI ambiguity. I skipped the NoOp and wired the existing store directly.

## Two gaps remain

The intent-normaliser module's CDI beans need `@DefaultBean` stubs for `UnifiedTemplateRegistry`, `VariationCorpusRegistry`, and `CompositionGraphStore` — without them, any consumer running `@QuarkusTest` with the module on classpath gets eleven `UnsatisfiedResolutionException` errors during augmentation.

And the household intent bootstrap registers `AtomicIntent` and `ToolMapping` entries but not the template patterns that `TemplateBackedIntentNormaliser` actually matches against. The normaliser resolves text against templates, not intents — so "check my balance" won't match mechanically until patterns are registered alongside the intents. The pipeline structure is correct; the data it needs to operate on isn't populated yet.
