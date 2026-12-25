# AgentProvider Decorator Chain Redesign

**Issue:** casehubio/platform#1208
**Date:** 2026-12-25
**Status:** Design approved

## Context

CaseHub's agent infrastructure was built around `AgentProvider` — a platform SPI that bundles two concerns:

1. **Stateless single-turn invocation** — `invoke(AgentSessionConfig) → Multi<AgentEvent>`
2. **Stateful session creation** — `openSession(AgentSessionInit) → AgentSession`

Four CDI decorators wrap `AgentProvider` in priority order (lowest = outermost):

| Decorator | Priority | Concern |
|-----------|----------|---------|
| `InputGuardrailDecorator` | 1400 | Validates input against `InputGuardrail` SPIs |
| `ReflexAgentProvider` | 1500 | Intent routing — short-circuits before hitting LLM |
| `OutputGuardrailDecorator` | 1600 | Validates output, supports reprompting |
| `GatedAgentProvider` | APPLICATION | Admission control (rate limit, concurrency, sliding window) |

The innermost bean is `RoutingAgentProvider`, which resolves models and delegates to vendor `AgentBackend` implementations.

Sessions 1-5 of the #1205 LangChain4j alignment migrated all consumer repos from `AgentProvider` to LangChain4j `ChatModel`. A new ChatModel chain was established: `TimeoutChatModel → ObservingChatModel → RoutingChatModel`. However, this chain bypasses all guardrails, gates, and reflex — those only exist on the old `AgentProvider` decorator chain.

This design completes the migration by moving the decorator concerns to `ChatModel` and deleting `AgentProvider`.

## Key Insight

`ChatMemorySession` (the new multi-turn session implementation) calls `ChatModel.chat()` for every query. If the `ChatModel` is the fully-decorated chain, every session query automatically passes through input guardrails → reflex → gate → output guardrails. The separate session-side decorator chain (`ReflexAgentSession`, `GatedAgentSession`) becomes unnecessary.

This is a significant simplification: one decorator chain covers both single-turn and multi-turn interactions.

## Design

### New ChatModel Decorators

Four new types, all implementing `ChatModel` with a constructor-injected delegate:

| Type | Module | Responsibility |
|------|--------|----------------|
| `GatedChatModel` | `agent-gate-core` | Acquires admission semaphores before `chat()`, releases after return or exception. Reuses `AdmissionStrategy`, `SessionRegistry`, `AdmissionUtils`. |
| `InputGuardrailChatModel` | `guardrail` | Runs `InputGuardrail.validate(context)` before `delegate.chat()`. Throws `GuardrailException` on Fail. |
| `OutputGuardrailChatModel` | `guardrail` | Calls `delegate.chat()`, validates response text via `OutputGuardrail.validate()`. On Reprompt, builds new `ChatRequest` with reprompt message, re-calls `delegate.chat()` up to `maxReprompts`. |
| `ReflexChatModel` | `intent-normaliser` | Extracts user message text, evaluates via `ReflexEvaluator`. On Execute (with `ToolExecutor`), returns synthetic `ChatResponse`. On Fallthrough/Confirm/Ambiguous, delegates. |

Each is independently testable with a mock delegate `ChatModel`.

### Decorator Chain Order

Outermost → innermost, wired manually in `RouterBeans.routingChatModel()` (Quarkus) and `ChatModelRouterManualConfig` (Spring):

```
InputGuardrailChatModel
  → ReflexChatModel
    → OutputGuardrailChatModel
      → GatedChatModel
        → TimeoutChatModel
          → ObservingChatModel
            → RoutingChatModel
```

**Rationale for ordering:**
- Input validation first — reject bad input before any work
- Reflex next — may short-circuit without hitting the LLM
- Output guardrail outside the gate — reprompts re-enter from Gate inward, each re-acquiring admission independently
- Gate closest to the LLM — admission control on the actual API call
- Timeout/Observing/Routing innermost — existing chain unchanged

Conditional wrapping: each decorator is only added to the chain if its dependencies are available (e.g., `InputGuardrailChatModel` only wraps if `InputGuardrail` beans are present). This matches the current CDI decorator behaviour where decorators are no-ops when their `Instance<T>` is unsatisfied.

### Guardrail SPI Changes

New record in `agent-api` (zero-dependency):

```java
public record GuardrailContext(String systemPrompt, String userPrompt, String model, ResponseFormat responseFormat) {}
```

SPI signature changes:

```java
// Before
InputGuardrail.validate(AgentSessionConfig config) → GuardrailResult
OutputGuardrail.validate(String response, AgentSessionConfig originalConfig) → GuardrailResult

// After
InputGuardrail.validate(GuardrailContext context) → GuardrailResult
OutputGuardrail.validate(String response, GuardrailContext originalContext) → GuardrailResult
```

ChatModel decorators build `GuardrailContext` from `ChatRequest` internally — extracting `systemPrompt` and `userPrompt` from the messages list, `model` from `request.parameters().modelName()`.

Existing implementations change trivially:
- `MaxTokenInputGuardrail` — `config.userPrompt()` → `context.userPrompt()`
- `JsonSchemaOutputGuardrail` — same pattern

`GuardrailStreamOperator` is deleted — its stream-buffering logic is unnecessary because `ChatModel.chat()` is synchronous. The output guardrail decorator replaces it with a simple validate-and-retry loop.

### Session Story

`ChatMemorySession` calls `ChatModel.chat()` for every query. The fully-decorated ChatModel chain provides all cross-cutting concerns automatically. This eliminates:

| Deleted | Replacement |
|---------|-------------|
| `ReflexAgentSession` | `ReflexChatModel.chat()` called by `ChatMemorySession` |
| `GatedAgentSession` | `GatedChatModel.chat()` called by `ChatMemorySession` |
| `AgentProvider.openSession()` | `SessionPool` / `new ChatMemorySession(chatModel, systemPrompt)` |

`SessionPool`, `ChatMemorySession`, `AgentSession`, `AgentSessionInit` remain unchanged.

### RoutingChatModel Enhancement

`RoutingChatModel` currently handles simple model→backend resolution. Before `RoutingAgentProvider` can be deleted, its richer routing features must move to `RoutingChatModel`:

- **Model chains with retry** — resolve through aliases → chain entries → retry on rate limit/connect errors
- **ModelQuery/tier resolution** — query `ModelRegistry`, select by tier/vendor preference
- **Availability filtering** — skip unavailable models in a chain
- **Pool integration** — `SessionPoolRegistry.findPool()` for session-based invocation

The resolution logic (`resolveChain`, `resolveQuery`, `resolveTier`) transfers from `RoutingAgentProvider` as-is. The difference: instead of delegating to `AgentBackend.invoke()`, it delegates to the resolved `ChatModel.chat()`.

### AgentHttpService Migration

`AgentHttpService` changes from `AgentProvider` to `ChatModel`:

- `invoke()` — builds `ChatRequest` from HTTP request params, calls `chatModel.chat()`
- `invokeStream()` — becomes blocking with synchronous `ChatModel` (streaming deferred to #1210 `StreamingChatModel` integration)
- `openSession()` — creates `ChatMemorySession` from injected `ChatModel` + system prompt, or uses `SessionPool` via `HttpSessionManager`

HTTP API contract unchanged — only internal wiring.

### CDI/Spring Wiring Changes

**Quarkus (`RouterBeans`):**
- `routingChatModel()` method expands to compose the full chain: inject `Instance<InputGuardrail>`, `Instance<OutputGuardrail>`, `Instance<ReflexEvaluator>`, `AgentGateProperties`, etc. Conditionally wrap each decorator.
- `routingAgentProvider()` method deleted.

**Spring (`ChatModelRouterManualConfig`):**
- Same pattern — inject guardrail/gate/reflex beans, conditionally compose the chain.
- Delete `AgentGateBeanPostProcessor`, `GuardrailBeanPostProcessor`.

## Deletions

| Category | Types |
|----------|-------|
| **Core interfaces** | `AgentProvider`, `AgentBackend`, `BackendProvider` |
| **CDI decorators** | `GatedAgentProvider`, `InputGuardrailDecorator`, `OutputGuardrailDecorator`, `ReflexAgentProvider` |
| **Wrappers** | `GatedAgentProviderWrapper`, `GuardrailAgentProviderWrapper`, `AgentGateBeanPostProcessor`, `GuardrailBeanPostProcessor` |
| **Routing** | `RoutingAgentProvider` (replaced by enhanced `RoutingChatModel`) |
| **Supporting** | `NoOpAgentProvider`, `AgentProviderQN`, `ClaudeAgentProvider`, `ReflexAgentSession`, `GatedAgentSession` |
| **Stream utility** | `GuardrailStreamOperator` |
| **Per-vendor modules** | `agent-claude-core`, `agent-vertex-core`, Spring counterparts (~3,300 lines) |
| **Config types** | `AgentSessionConfig` (consumers already use `ChatRequest`) |

## What Stays

- `AgentSession`, `AgentSessionInit`, `AgentEvent` — multi-turn concern, orthogonal to decorator chain
- `SessionPool`, `ChatMemorySession`, `SessionPoolRegistry` — session lifecycle management
- `RoutingChatModel`, `ObservingChatModel`, `TimeoutChatModel` — enhanced, not replaced
- `CasehubTokenUsage`, `VendorChatModelFactory` — created in sessions 1-2, still needed
- `InputGuardrail`, `OutputGuardrail`, `GuardrailResult` — SPI interfaces updated with `GuardrailContext`
- `AdmissionStrategy`, `SessionRegistry`, `AdmissionUtils` — reused by `GatedChatModel`
- `ReflexEvaluator`, `ReflexConfig`, `ReflexDecision` — reused by `ReflexChatModel`

## Testing Strategy

Each new ChatModel decorator gets its own unit test with a mock delegate:
- `GatedChatModelTest` — verify acquire/release, timeout, exception cleanup
- `InputGuardrailChatModelTest` — verify pass/fail/reprompt for each `GuardrailResult` variant
- `OutputGuardrailChatModelTest` — verify pass/fail/reprompt with retry counting
- `ReflexChatModelTest` — verify Execute short-circuit, Fallthrough delegation, no-evaluator passthrough

Integration: existing `RoutingAgentProviderChainTest` transforms into a ChatModel chain integration test verifying the full decorator composition.

## References

- `AgentProvider.java:26` — interface being replaced
- `GatedAgentProviderWrapper.java:15` — gate decorator pattern
- `InputGuardrailDecorator.java:18` — input guardrail CDI decorator
- `OutputGuardrailDecorator.java:21` — output guardrail CDI decorator
- `ReflexAgentProvider.java:25` — reflex CDI decorator
- `RoutingAgentProvider.java:28` — routing logic to transfer
- `RoutingChatModel.java:14` — routing target to enhance
- `RouterBeans.java:68-78` — existing ChatModel chain composition
- `ChatMemorySession.java:40` — session uses ChatModel.chat() internally
- `GuardrailStreamOperator.java:10` — stream buffering utility being deleted
- casehubio/platform#1205 — parent investigation
- casehubio/platform#1210 — StreamingChatModel integration (deferred)
