# Multi-Turn Parameter Resolution from Trace Context

Parent: casehubio/platform#1122 (Phase 2 — Context-Aware Evaluation)
Issue: casehubio/platform#1126

## 1. Problem

The `ParameterResolver` SPI (#1125) is wired into `ReflexEvaluator` with a no-op default that returns fields unchanged. Multi-turn sequences like "check my balance" → "transfer half to savings" still fall through to the LLM because no resolver enriches "half" to a computed value or carries forward the source account from the prior turn.

This issue builds the mechanical `TraceParameterResolver` that handles the common resolution patterns without an LLM call.

## 2. TraceParameterResolver

A single class in `intent-normaliser` implementing `ParameterResolver`. Three resolution phases run in sequence, each enriching the fields further:

### 2.1 Phase 1: Fraction Resolution

Scan each extracted field value for fraction keywords. When found, locate a numeric value from prior traces and compute the result.

**Supported keywords:**

| Keyword | Operation |
|---------|-----------|
| `half` | value / 2 |
| `double`, `twice` | value * 2 |
| `third`, `a third` | value / 3 |
| `quarter`, `a quarter` | value / 4 |

**Numeric value selection:** Walk traces in reverse order (most recent first). For each trace, find fields whose values parse as a number. Use the largest numeric value from the most recent trace that has any numeric field. This heuristic handles the common case ("half" after a balance check targets the balance amount).

**Output:** The fraction keyword in the field value is replaced with the computed integer result (integer division, truncated). Fields whose values don't match a fraction keyword are unchanged.

### 2.2 Phase 2: Pronoun Resolution

Scan each extracted field value for pronoun patterns. When found, look up a matching field from prior traces.

**Supported patterns:**

| Pattern | Matching strategy |
|---------|------------------|
| `same` (prefix: "the same", "same") | Find a prior trace field with the same field name |
| `that` (prefix: "that") | Find a prior trace field with the same field name |

**Matching:** For a field like `accountId: "the same account"`, strip the pronoun prefix, then look for a field named `accountId` in prior traces (most recent first). If found, replace the value with the prior field's value.

**Output:** Pronoun-matched fields are replaced with the resolved value. Non-matching fields are unchanged.

### 2.3 Phase 3: Field Carryover

For fields that are still absent (not present in `extractedFields` at all), carry forward from prior traces.

**Exact match:** If a prior trace (most recent first) has a field whose name matches a required but missing field, carry it forward.

**Alias match:** If no exact match is found, consult a configurable alias map. The alias map is per-namespace: `Map<String, Map<String, String>>` where the outer key is namespace, inner key is source field name, inner value is target field name. Example: namespace `banking` maps `accountId → fromAccountId`.

**Note:** This phase fills in fields that the normaliser didn't extract from the current utterance — it doesn't overwrite fields that were extracted. The completeness check in `ReflexEvaluator` runs after this, so a field carried forward from context counts as present.

## 3. Alias Configuration

The alias map is injected via a `FieldAliasProvider` SPI:

```java
package io.casehub.platform.nlp.intent;

interface FieldAliasProvider {
    Map<String, String> aliasesFor(String namespace);
}
```

Returns a map from source field name to target field name for a given namespace. The default implementation returns an empty map (no aliases configured). Consumers register aliases programmatically or via configuration.

This is a module-internal interface (not in `platform-api`) — it's an implementation detail of `TraceParameterResolver`, not a platform SPI.

## 4. CDI Wiring

`TraceParameterResolver` is `@ApplicationScoped` and `@Alternative @Priority(100)` — it displaces the `NoOpParameterResolver` `@DefaultBean` when `intent-normaliser` is on the classpath.

Constructor injection:

```java
@Alternative
@Priority(100)
@ApplicationScoped
public class TraceParameterResolver implements ParameterResolver {

    private final FieldAliasProvider aliasProvider;

    @Inject
    TraceParameterResolver(Instance<FieldAliasProvider> aliasProviderInstance) {
        this.aliasProvider = aliasProviderInstance.isResolvable()
                ? aliasProviderInstance.get()
                : namespace -> Map.of();
    }
}
```

## 5. Resolution Flow

```
extractedFields + context
    │
    ▼
Phase 1: Fraction Resolution
    │  "half" → 2115 (from prior balance 4230)
    ▼
Phase 2: Pronoun Resolution
    │  "the same account" → "savings-001" (from prior accountId)
    ▼
Phase 3: Field Carryover
    │  missing fromAccountId → "123" (from prior accountId via alias)
    ▼
enrichedFields
```

Each phase operates on the output of the previous. A field resolved in Phase 1 is not re-processed by Phase 2.

## 6. End-to-End Integration Test

A test proving the full pipeline — `ReflexEvaluator` with `TraceParameterResolver` wired in, exercising the demo scenario:

1. Turn 1: "check my balance" → resolves to `check-balance` intent, executes, returns `{accountId: "123", balance: "4230"}`, injected as `ResolutionTrace`
2. Turn 2: "transfer half to savings" → resolves to `transfer` intent with `{toAccountId: "savings"}`, `TraceParameterResolver` enriches:
   - `amount: "half"` → `amount: "2115"` (fraction from prior balance)
   - `fromAccountId` → `"123"` (field carryover via alias `accountId → fromAccountId`)
3. `ReflexEvaluator` checks completeness: `{amount, toAccountId, fromAccountId}` all present → `Execute`

This test runs at the unit level (no CDI container) with a stub normaliser, the real `TraceParameterResolver`, and a configured alias map.

## 7. Scope Boundaries

### In scope (#1126)

- `TraceParameterResolver` implementing `ParameterResolver` with three phases
- `FieldAliasProvider` module-internal SPI
- `@Alternative @Priority(100)` wiring to displace `NoOpParameterResolver`
- Fraction keyword recognition (half, double, third, quarter, twice)
- Pronoun pattern recognition (same, that)
- Field carryover with exact match + alias map
- End-to-end integration test for the demo scenario
- Unit tests for each resolution phase

### Out of scope

- LLM-backed parameter resolution → agency#613
- Alias map promotion from observed LLM resolutions → future work
- Semantic field matching via embeddings → agency#614
- Fraction keywords in languages other than English
- Floating-point arithmetic (integer division only)

## 8. Testing Strategy

- **Fraction resolution tests:** "half" with prior balance → computed value; "double" → 2x; "third" → /3; no prior numeric value → field unchanged; multiple numeric fields → largest used
- **Pronoun resolution tests:** "the same account" with prior matching field → resolved; "that amount" → resolved; no prior match → field unchanged
- **Field carryover tests:** missing field with exact name in prior → carried; missing field with alias → carried; field already present → not overwritten; no match → field stays missing
- **No context tests:** empty context list → fields unchanged (all three phases no-op)
- **Integration test:** full two-turn scenario through `ReflexEvaluator` as described in §6

## References

- `platform-api/.../ParameterResolver.java` — SPI being implemented
- `platform-api/.../ResolutionTrace.java` — trace record type
- `intent-normaliser/.../ReflexEvaluator.java` — consumer of ParameterResolver
- `intent-normaliser/.../ReflexAgentSession.java` — trace accumulation
- `platform/.../NoOpParameterResolver.java` — @DefaultBean being displaced
- casehubio/platform#1125 — companion issue (SPI + wiring)
- casehubio/platform#1122 — parent epic
- casehubio/agency#613 — LLM-backed ParameterResolver (out of scope)
