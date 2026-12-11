---
layout: post
title: "Abstracting the Reflex — Why Three Copies of the Same Logic Was the Real Problem"
date: 2026-12-12
entry_type: note
subtype: diary
projects: [casehubio/platform, casehubio/life, casehubio/agency]
tags: [intent-normaliser, agent-reflex, architecture, agency, design]
series: issue-1088-life-integration
---

# Abstracting the Reflex — Why Three Copies of the Same Logic Was the Real Problem

Continues from [Agent Reflex — The Full Pipeline](2026-12-11-mdp07-reflex-implementation.md).

I started this session expecting to wire IntentNormaliser into agency's speech pipeline. What actually happened was discovering that the platform has two completely separate LLM abstraction layers — and that the reflex integration I'd built for life couldn't reach either of agency's paths.

## The assumption that broke

The cross-repo design spec (#1087 §6) described the agency integration as a "TurnExecutor hook." I assumed TurnExecutor was a general agent execution entry point. It's not. It's a speech pipeline component — it handles TTS segmentation, floor state management, cancellation tokens, and audio frame encoding. The actual LLM call is buried inside a lambda that calls `AgentProvider.invoke()`.

Meanwhile, `ReflexChatModel` wraps langchain4j's `ChatModel`. Agency doesn't use `ChatModel`. Agency uses `AgentProvider`, which goes through a completely different call chain: `RoutingAgentProvider` → `AgentBackend` → native SDK subprocess. The `ChatModel` path and the `AgentProvider` path are produced by the same CDI class (`RouterBeans`) from the same backend pool — but they're parallel abstractions that never intersect.

![Platform's two LLM abstraction layers](images/reflex-dual-llm-paths.svg)

We traced all three of agency's LLM paths. The speech pipeline goes through `SpeechWebSocket` → `AgentProvider.invoke()`. Channel dispatch goes through `ChannelAgentDispatcher` → `Function<AgentTask, String>` backed by `AgentProvider`. Internal reasoning calls go through `StructuredAgentInvoker` → `AgentProvider.invoke()`. Zero langchain4j, though `ChatModel` is on agency's classpath transitively via `agent-api`.

## The dataflow insight

Once I stopped thinking about which transport to hook and started thinking about what the reflex actually does, the right abstraction became obvious. The reflex evaluates text: resolve it, check the confidence band, verify parameter completeness, return a decision. That dataflow is identical whether you're wrapping a `ChatModel` or an `AgentProvider` or a life `ReflexDispatcher`. The only thing that changes is what you do with the decision — how you shape the response for your transport.

Three independent implementations of the same evaluation logic had already shipped in #1088. `ReflexChatModel` has its own namespace iteration loop. `ReflexDispatcher` has its own. The qhorus extraction layer has its own. Adding agency would be a fourth copy.

## ReflexEvaluator

The extraction is clean. `ReflexEvaluator` takes text and a namespace list, returns a sealed `ReflexDecision`:

```java
public sealed interface ReflexDecision {
    record Execute(Resolved resolved, ToolMapping mapping)
            implements ReflexDecision {}
    record Confirm(Resolved resolved) implements ReflexDecision {}
    record Ambiguous(List<Resolved> candidates) implements ReflexDecision {}
    record Fallthrough() implements ReflexDecision {}
}
```

Each transport adapter is about 20 lines of switch-on-decision. `ReflexChatModel` maps `Execute` to a synthesized `ToolExecutionRequest`. `ReflexAgentProvider` maps it to `AgentEvent.ReflexResolved` + `TextDelta`. Life's `ReflexDispatcher` maps it with a risk classification overlay — high-risk `Execute` promotes to `Confirm`.

![ReflexEvaluator architecture](images/reflex-evaluator-architecture.svg)

Risk classification stays outside the evaluator. Life has `HouseholdActionType.gatePolicy()`. Agency will eventually have `DecisionScope`. The evaluator returns the mechanical decision; consumers overlay their own policy. Parameter completeness is in the evaluator though — AUTO_EXECUTE with missing params produces `Fallthrough`, not `Confirm`. Confirming an action with incomplete parameters is meaningless; the user needs the LLM to ask "which bill?"

## AgentEvent.ReflexResolved

The spec review pushed back hard on my original proposal to synthesize `ToolCallComplete` events — making reflex-resolved calls look like LLM calls. The argument: reflex calls are semantically different. Zero tokens, no model, template-matched confidence. Consumers need to distinguish them for audit trails, budget tracking, rate limiting, and telemetry. The sealed interface forces every `AgentEvent` consumer to handle `ReflexResolved` explicitly — the breakage is the point.

I was wrong about this one. Hiding provenance behind existing event types felt like less churn, but it creates a provenance gap that would haunt every downstream consumer trying to understand where a resolution came from.

## What the qhorus extraction layer taught us

An interesting scope clarification: the qhorus `IntentNormaliserExtractionLayer` does NOT use the evaluator. It converts any resolved match into a `DispatchAdvisory` regardless of confidence band — it's a governance audit mechanism, not an execution short-circuit. Forcing it through `ReflexEvaluator` would either leak qhorus governance concerns into the platform evaluator or require a meaningless wrapper around five lines of iteration.

The evaluator's scope is narrower than I first thought: execution-path adapters where user text enters the system and can be short-circuited before the LLM. The extraction layer, `ChannelAgentDispatcher` (predicate-based handler routing, not intent resolution) — these are different concerns that happen to touch the same IntentNormaliser API.

## What's next

The plan is 6 tasks across 4 batches. Platform core first (evaluator, sealed variant, refactored ChatModel adapter, new AgentProvider adapter). Then life's ReflexDispatcher refactoring. Then agency wiring — which is now straightforward because `ReflexAgentProvider` decorates `AgentProvider` via CDI, and the speech pipeline gets reflex capability with zero code changes to `SpeechWebSocket`. It just injects `AgentProvider` and gets the decorated version.

The CDI decorator chain matters: input guardrails at priority 1400 (content safety regardless of resolution method), reflex at 1500 (mechanical short-circuit), output guardrails at 1600 (only when the LLM produced output), gating at 2000 (only when LLM resources are consumed). Reflex-resolved calls pass through input guardrails but skip everything downstream.
