# Context-Enriched ReflexEvaluator — Trace-Aware Parameter Resolution

Parent: casehubio/platform#1122 (Phase 2 — Context-Aware Evaluation)
Issue: casehubio/platform#1125

## 1. Problem

`ReflexEvaluator.evaluate(text, namespaces)` is stateless — it sees one utterance with no memory of prior turns. Multi-turn sequences like "check my balance" → "transfer half to savings" fall through to the LLM because the evaluator cannot resolve "half" without the prior turn's result.

`ReflexAgentSession` already injects trace records after reflex execution, recording intent name, namespace, extracted fields, and result summary. This data is available but not consumed by the evaluator.

## 2. Design Principle — The Learning Flywheel

The normalisation engine's core value proposition is that LLM resolutions feed back into mechanical coverage over time. This design extends that flywheel to parameter resolution:

1. **Session level** — LLM-backed resolver handles relative references ("half", "that account")
2. **Aggregate level** — the system observes that "half" after a balance check always means balance/2
3. **Enterprise level** — that resolution pattern gets promoted to the mechanical tier

Over time, the mechanical `ParameterResolver` default grows from pass-through to handling common patterns, reducing LLM calls. The same architecture as LLM-to-mechanical promotion (#1077) applies — this issue ships the SPI and wiring; promotion infrastructure is future work.

## 3. New Types (platform-api)

All types in `io.casehub.platform.api.nlp`. Zero new dependencies.

### 3.1 ResolutionTrace

Generalised from `TraceRecord` (agent-api). Records the outcome of a resolved action — not coupled to intents specifically.

```java
package io.casehub.platform.api.nlp;

public record ResolutionTrace(String action, String namespace,
                              Map<String, String> fields, String outcome) {
    public ResolutionTrace {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(namespace, "namespace");
        fields = fields == null ? Map.of() : Map.copyOf(fields);
    }
}
```

| Field | Was (TraceRecord) | Meaning |
|-------|-------------------|---------|
| `action` | `intentName` | What was resolved — intent name, governance act, case operation |
| `namespace` | `namespace` | Scoping domain |
| `fields` | `parameters` | Extracted data from the resolution |
| `outcome` | `resultSummary` | What happened when the action executed (nullable) |

### 3.2 ParameterResolver

```java
package io.casehub.platform.api.nlp;

@FunctionalInterface
public interface ParameterResolver {
    Map<String, String> resolve(Map<String, String> extractedFields,
                                List<ResolutionTrace> context);
}
```

Takes the current turn's extracted fields and prior resolution traces. Returns enriched fields with resolved values.

The mechanical default returns `extractedFields` unchanged. The LLM-backed implementation (agency#613) resolves fractions ("half" → balance/2), pronoun references ("that account" → accountId from prior trace), and implicit context ("transfer to savings" after balance check → infer source account).

## 4. Migration: TraceRecord → ResolutionTrace

`TraceRecord` in `agent-api` is replaced by `ResolutionTrace` in `platform-api`.

### 4.1 AgentSession

```java
// agent-api: AgentSession.java
// Before:
default void inject(TraceRecord trace) {}

// After:
default void inject(ResolutionTrace trace) {}
```

`agent-api` already depends on `platform-api`, so this compiles without new dependencies.

### 4.2 TraceRecord removal

Delete `TraceRecord.java` from `agent-api`. All consumers (`ReflexAgentSession`, `ReflexAgentProvider`, tests) migrate to `ResolutionTrace` with field name changes:

| TraceRecord call | ResolutionTrace call |
|------------------|---------------------|
| `new TraceRecord(intentName, namespace, parameters, resultSummary)` | `new ResolutionTrace(intentName, namespace, parameters, resultSummary)` |
| `trace.intentName()` | `trace.action()` |
| `trace.parameters()` | `trace.fields()` |
| `trace.resultSummary()` | `trace.outcome()` |
| `trace.toCompactForm()` | Removed — callers format directly if needed |

## 5. ReflexEvaluator Changes

### 5.1 New constructor

```java
public ReflexEvaluator(IntentNormaliser normaliser,
                       ToolMappingRegistry toolMappingRegistry,
                       IntentRegistry intentRegistry,
                       ParameterResolver parameterResolver) {
    // existing fields + this.parameterResolver
}
```

The existing 3-arg constructor remains for backward compatibility, using a pass-through `ParameterResolver` (returns fields unchanged).

### 5.2 Context-aware evaluate

```java
public ReflexDecision evaluate(String text, List<String> namespaces,
                               List<ResolutionTrace> context) {
    // Same namespace iteration as today
    // On Resolved + AUTO_EXECUTE:
    //   1. parameterResolver.resolve(extractedFields, context)
    //   2. Check parameter completeness against enriched fields
    //   3. Build Execute decision with enriched Resolved
}
```

The stateless `evaluate(text, namespaces)` delegates to the new overload with `List.of()`.

### 5.3 Parameter enrichment flow

Parameter resolution applies only to `AUTO_EXECUTE` band resolutions that have a tool mapping. The flow:

1. `normaliser.resolve(text, namespace)` → determines *which* intent (stateless, unchanged)
2. `parameterResolver.resolve(resolved.extractedFields(), context)` → determines *what values* the fields contain
3. Build a new `IntentResolution.Resolved` with the enriched fields
4. `parametersComplete(enrichedResolved, namespace)` → check completeness against enriched fields
5. Return `Execute` with the enriched resolution, or `Fallthrough` if still incomplete

`CONFIRM` band resolutions are not enriched — the user sees the original text for confirmation. `ESCALATE` band returns `null` as today (falls through to next namespace).

## 6. ReflexAgentSession Changes

### 6.1 Trace accumulation

```java
class ReflexAgentSession implements AgentSession {
    private final List<ResolutionTrace> traces = new ArrayList<>();
    // ... existing fields
}
```

The list grows with each successful reflex execution in `executeAndTrace()`. It is passed to `evaluator.evaluate(prompt, namespaces, traces)` on each turn.

### 6.2 Modified query flow

```java
@Override
public Multi<AgentEvent> query(String prompt) {
    ReflexDecision decision = evaluator.evaluate(prompt, namespaces, traces);
    // ... same switch as today
}
```

### 6.3 Trace injection

After successful reflex execution, `executeAndTrace()` builds a `ResolutionTrace` and both:
- Adds it to the local `traces` list (for subsequent turns in this session)
- Calls `delegate.inject(trace)` (for the underlying session's context)

### 6.4 Clear

`clear()` resets `traces` alongside delegating to the underlying session.

## 7. ReflexAgentProvider Changes

### 7.1 Single-shot invoke()

No change to the single-shot path — `evaluator.evaluate(userText, namespaces)` delegates internally with an empty context list. Single-shot invocations have no prior context by definition.

### 7.2 Session creation

No change — `ReflexAgentSession` construction is unchanged. The trace list is initialised empty and grows within the session.

## 8. DefaultBean Stub

A `@DefaultBean` no-op `ParameterResolver` in the `platform` module:

```java
@DefaultBean
@ApplicationScoped
public class NoOpParameterResolver implements ParameterResolver {
    @Override
    public Map<String, String> resolve(Map<String, String> extractedFields,
                                       List<ResolutionTrace> context) {
        return extractedFields;
    }
}
```

Displaced by agency's LLM-backed implementation when agency is on the classpath.

## 9. Scope Boundaries

### In scope (#1125)

- `ResolutionTrace` record in `platform-api`
- `ParameterResolver` SPI in `platform-api`
- `TraceRecord` → `ResolutionTrace` migration in `agent-api`
- Context-aware `evaluate` overload on `ReflexEvaluator`
- Trace accumulation in `ReflexAgentSession`
- `NoOpParameterResolver` `@DefaultBean`
- Tests for the new overload and trace accumulation

### Out of scope

- `TraceParameterResolver` implementation (fractional, pronoun, implicit resolution) → #1126
- LLM-backed `ParameterResolver` → agency#613
- Parameter resolution pattern promotion (mechanical learning from aggregated LLM outcomes) → future work following #1077 architecture
- Session-scoped frequency tracking for disambiguation → #1127

## 10. Testing Strategy

- **ReflexEvaluatorTest**: new tests for `evaluate(text, namespaces, context)` — verify that `ParameterResolver` enriches fields before completeness check; verify enriched fields flow through to `Execute` decision; verify empty context behaves identically to stateless path
- **ReflexAgentSessionTest**: verify trace accumulation across turns; verify traces passed to evaluator; verify `clear()` resets traces
- **Migration tests**: verify `ResolutionTrace` has the same defensive copy semantics as `TraceRecord`

## References

- `ReflexEvaluator.java` (intent-normaliser) — current stateless evaluator
- `ReflexAgentSession.java` (intent-normaliser) — current trace injection
- `TraceRecord.java` (agent-api) — type being generalised
- `AgentSession.java` (agent-api) — `inject()` method
- `IntentNormaliser.java` (platform-api) — `@FunctionalInterface`, not modified
- casehubio/platform#1122 — parent epic, SPI table
- casehubio/platform#1126 — companion issue (TraceParameterResolver)
- casehubio/platform#1077 — LLM-to-mechanical promotion architecture (flywheel pattern)
