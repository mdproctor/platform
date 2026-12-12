---
title: "Reflex at the agent layer — zero-token dispatch via decorator chain"
date: 2026-12-12
entry_type: note
subtype: diary
projects:
  - casehubio/platform
  - casehubio/life
tags: [intent-normaliser, reflex, agent-provider, cdi, decorator]
series: issue-1084-co-occurrence-detection
---

# Reflex at the agent layer — zero-token dispatch via decorator chain

The `ReflexChatModel` intercepts at the LangChain4j `ChatModel` level — stateless, single-turn, synthesises a `ToolExecutionRequest` for the caller to execute. That works for the `ToolUseLoop` path. But the speech pipeline, Avatar, and agency all go through `AgentProvider` — a streaming `Multi<AgentEvent>` with multi-turn sessions. A ChatModel-only reflex leaves half the platform uncovered.

`ReflexAgentProvider` closes that gap. It's a CDI `@Decorator @Priority(1500)` on `AgentProvider` that resolves, executes, and emits results without touching the LLM.

## Where it sits in the chain

The decorator chain, ordered by priority (lowest = called first):

| Priority | Decorator | Concern |
|----------|-----------|---------|
| 1400 | InputGuardrailDecorator | Content safety — runs regardless of resolution method |
| **1500** | **ReflexAgentProvider** | **Mechanical resolution — short-circuits LLM** |
| 1600 | OutputGuardrailDecorator | Only runs when the LLM produced output |
| 2000 | GatedAgentProvider | Rate limiting — only runs when LLM resources are consumed |

The ordering matters. Input guardrails fire before the reflex evaluator — content policy applies whether the system resolves mechanically or via the LLM. But output guardrails and the rate-limiting gate sit downstream. When the reflex short-circuits, neither is reached. No LLM output to validate, no LLM resources consumed, no token bucket debited.

![Decorator chain with reflex short-circuit](images/2026-12-12-reflex-decorator-chain.svg)

## Two execution modes

The decorator checks for a `ToolExecutor` via CDI `Instance<>`. When one is available — agency provides one backed by its MCP tool infrastructure, life could wrap `DirectInvoker` — the decorator resolves AND executes:

```java
case ReflexDecision.Execute e -> {
    if (toolExecutor != null) {
        yield Multi.createFrom().deferred(
                () -> synthesizeExecutedReflexEvents(e));
    }
    yield delegate.invoke(sessionConfig);
}
```

The emitted stream is three events: `TextDelta` with the tool result (what the user sees), `ReflexResolved` with provenance metadata (what telemetry consumers see), and `InvocationComplete` with zero tokens and sub-millisecond duration. The speech pipeline's response generators already filter for `TextDelta` — the tool result flows through TTS segmentation unchanged.

When no executor is available, the decorator recognises the intent but can't act on it — it delegates to the LLM transparently. The evaluator's work is redundant but the system functions correctly.

## Multi-turn sessions and trace injection

`ReflexAgentSession` wraps the delegate session. Each `query()` runs the evaluator before delegating. After reflex execution, a `TraceRecord` is injected into the delegate session's conversation history:

```java
delegate.inject(new TraceRecord(
        e.resolved().intent().name(),
        e.resolved().intent().namespace(),
        e.resolved().extractedFields(),
        toolResult));
```

This is the multi-turn continuity mechanism. Turn 1: "check my balance" → reflex resolves → `{balance: 4230}` injected as trace. Turn 2: "transfer half to savings" → delegates to LLM → LLM sees `[reflex: check-balance → {balance: 4230}]` in context and can reference the amount. Without the trace, the LLM has no record of what happened in the reflex turn.

The `invoke()` path — single-shot, no session — skips trace injection. There's no session to inject into.

## The ReflexDispatcher refactoring

Life's `ReflexDispatcher` had the same inline resolution logic as `ReflexChatModel` — iterate namespaces, call `IntentNormaliser.resolve()`, evaluate confidence bands, check parameters. With `ReflexEvaluator` extracted in the previous session, the dispatcher simplifies to a single `evaluator.evaluate()` call with a risk classification overlay:

```java
ReflexDecision decision = evaluator.evaluate(text, householdNamespaces);
return switch (decision) {
    case ReflexDecision.Execute e -> {
        if (isHighRisk(e.toolMapping().toolName(), e.resolved().extractedFields())) {
            yield new ReflexResult.Confirmation(e.resolved());
        }
        yield executeReflex(e.resolved(), e.toolMapping(), text);
    }
    // ...
};
```

There's a semantic correction in this refactoring that's easy to miss. The old code checked `isHighRisk()` before `hasRequiredParameters()`. With the evaluator, parameter completeness is checked first — AUTO_EXECUTE with incomplete params produces `Fallthrough` from the evaluator, so risk classification never sees an incomplete intent. You can't meaningfully classify risk on an action whose parameters you don't have.

## The responseFormat bug

The code review caught something I'd missed. `ReflexAgentSession.query(prompt, responseFormat)` was delegating to `query(prompt)` on all fallthrough paths — dropping the structured output format. Backends like Claude and Gemini override the two-arg method to pass the format to the LLM. Any caller using structured output through a reflex-wrapped session would silently lose it on every non-Execute path. Fixed by duplicating the evaluation in the two-arg override and passing `responseFormat` through to the delegate.

The kind of bug that passes every test because the test never exercises the two-arg overload.
