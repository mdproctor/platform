---
layout: post
title: "The Chain That Decorated Itself"
date: 2026-12-25
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [chatmodel, decorator, guardrails, langchain4j, architecture]
series: issue-1205-langchain4j-alignment
---

# The Chain That Decorated Itself

Continuing the LangChain4j alignment from [the previous entry](2026-12-25-mdp01-the-timeout-that-wasnt.md).

The previous sessions migrated every consumer repo from `AgentProvider` to `ChatModel`. But the cross-cutting concerns — input guardrails, output guardrails, reflex intent routing, admission control — still lived on the old `AgentProvider` CDI decorator chain. The new `ChatModel` path bypassed all of them. That's the gap this session closes.

## The dual-concern problem

`AgentProvider` bundled two things in one interface: stateless single-turn invocation (`invoke()`) and stateful session creation (`openSession()`). Every CDI decorator had to implement both, even when only one side mattered. `InputGuardrailDecorator` validated input on `invoke()` but just passed `openSession()` through unchanged. `GatedAgentProvider` did real work on both. The decorators were coupled to both concerns whether they needed them or not.

The CDI priority chain ran outermost to innermost: InputGuardrail (1400) → Reflex (1500) → OutputGuardrail (1600) → Gate (APPLICATION) → RoutingAgentProvider. CDI managed the ordering via `@Priority` annotations. It worked, but the dual concern made each decorator bigger than its actual responsibility.

## The insight that simplified everything

`ChatMemorySession` — the new session implementation — calls `ChatModel.chat()` for every query. If the injected `ChatModel` is the fully-decorated chain, every session query automatically passes through input guardrails, reflex, gate, and output guardrails. The separate session-side decorator chain (`ReflexAgentSession`, `GatedAgentSession`) becomes unnecessary.

One decorator chain, covering both single-turn and multi-turn. The session decorators just vanish.

![Before/after decorator chain](images/2026-12-25-decorator-chain-before-after.svg)

## Manual wrapping over CDI decorators

I chose manual constructor wrapping over CDI `@Decorator` for the ChatModel chain. CDI decorators on a third-party interface (`ChatModel` from LangChain4j) are fragile — if LangChain4j adds a default method, every decorator breaks. Manual wrapping gives explicit, auditable ordering in one place per framework.

The chain is composed in `RouterBeans` (Quarkus) and `ChatModelRouterManualConfig` (Spring):

```java
ChatModel chain = new RoutingChatModel(backendMap, modelRegistry, ...);
chain = new ObservingChatModel(chain);
chain = new TimeoutChatModel(chain, timeout);
// Gate, guardrails, reflex — each conditional on classpath presence
if (gatePropertiesInstance.isResolvable()) {
    chain = new GatedChatModel(chain, gatePropertiesInstance.get());
}
// ... output guardrails, reflex, input guardrails (outermost)
```

Each decorator is independently testable with a mock delegate. `GatedChatModel` reuses the existing `AdmissionStrategy` infrastructure — `acquireAll()` before `chat()`, `releaseAll()` in a `finally` block. `OutputGuardrailChatModel` replaces the old `GuardrailStreamOperator` with a simple synchronous retry loop — `ChatModel.chat()` is blocking, so the stream-buffering machinery was dead weight.

## Guardrail SPIs stay platform-native

The guardrail interfaces (`InputGuardrail`, `OutputGuardrail`) previously took `AgentSessionConfig` — an AgentProvider type. They now take `GuardrailContext`, a purpose-built record with just what guardrails need: `systemPrompt`, `userPrompt`, `model`, `responseFormat`. No LangChain4j types leak into `agent-api`. The ChatModel decorators adapt between `ChatRequest` and `GuardrailContext` internally.

Claude caught an important gap during review: the initial `extractContext()` implementation wasn't propagating `responseFormat`, which would have silently disabled `JsonSchemaOutputGuardrail` on the ChatModel path. The fix maps LangChain4j's `ResponseFormatType.JSON` to the platform's `ResponseFormat.jsonAny()` before passing it to guardrails.

## RoutingChatModel grows up

The original `RoutingChatModel` was minimal — model name → backend key → `ChatModel`. To delete `RoutingAgentProvider`, its richer routing features had to move across: model chain retry on rate-limit and connect errors, alias expansion, `ModelQuery` and tier resolution, availability filtering. The resolution logic transferred almost verbatim — the only difference is delegating to `ChatModel.chat()` instead of `AgentBackend.invoke()`.

A second review finding: the `routeChat` method was building a new `ChatRequestParameters` with only `modelName`, dropping everything else (temperature, maxTokens, tools). The fix uses `overrideWith()` to preserve the caller's parameters while replacing just the model name.

## What's left

The decorators are built and wired. What remains is the other side of the coin: migrating the last platform consumers of `AgentProvider` (`AgentHttpService`, `AgentServiceBeans`, `CompositionBeans`, the YAML step runtime) and then deleting `AgentProvider`, the CDI decorators, the per-vendor backend modules — roughly 3,300 lines of code that no longer earn their keep.
