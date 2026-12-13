# Session-Scoped Intent Frequency Tracking for Disambiguation

Parent: casehubio/platform#1122 (Phase 2 — Context-Aware Evaluation)
Issue: casehubio/platform#1127

## 1. Problem

`ReflexEvaluator.evaluate(text, namespaces, context)` iterates namespaces in list order and returns the first match. When an utterance resolves in multiple namespaces, the winner is determined by iteration order — which is static configuration, not user behaviour.

Session context already flows to the evaluator via `List<ResolutionTrace>` (each trace records its namespace). This data can inform disambiguation by preferring the namespace the user has been actively working in.

## 2. Design

Reorder the namespace list by decay-weighted frequency before the existing iteration loop. No new types, no new state, no new parameters.

### 2.1 Algorithm

Before iterating namespaces, compute a score per namespace from the trace list using exponential decay over position:

```
score(namespace) = Σ  DECAY^(n - i - 1)   for each trace i belonging to that namespace
```

Where `n` is the total trace count and `i` is the trace's zero-based index. `DECAY = 0.5`.

Effect: the most recent trace contributes 1.0, the previous 0.5, then 0.25, etc. A namespace used heavily early but not recently scores near zero. A namespace used recently dominates even with fewer total uses.

Namespaces with no traces retain their original relative order (stable sort). When context is empty, the original order is returned unchanged.

### 2.2 ReflexEvaluator changes

One new private method, one changed line:

```java
private static final double DECAY = 0.5;

public ReflexDecision evaluate(String text, List<String> namespaces,
                               List<ResolutionTrace> context) {
    Objects.requireNonNull(text, "text");
    Objects.requireNonNull(namespaces, "namespaces");
    Objects.requireNonNull(context, "context");

    for (String namespace : prioritiseByFrequency(namespaces, context)) {
        // ... existing logic unchanged
    }
    return new ReflexDecision.Fallthrough();
}

private List<String> prioritiseByFrequency(List<String> namespaces,
                                            List<ResolutionTrace> context) {
    if (context.isEmpty()) return namespaces;

    Map<String, Double> scores = new HashMap<>();
    int n = context.size();
    for (int i = 0; i < n; i++) {
        String ns = context.get(i).namespace();
        scores.merge(ns, Math.pow(DECAY, n - i - 1), Double::sum);
    }

    List<String> sorted = new ArrayList<>(namespaces);
    sorted.sort(Comparator.comparingDouble(
            (String ns) -> scores.getOrDefault(ns, 0.0)).reversed());
    return sorted;
}
```

### 2.3 What does NOT change

- **`ReflexAgentSession`** — no new fields. Traces already carry namespace data.
- **`ReflexDecision`** — no new variants.
- **`ReflexConfig`** — decay factor is a constant, not configurable.
- **`ReflexAgentProvider`** — no wiring changes.
- **`platform-api`** — no new SPIs.

## 3. Why no separate counter

The issue's acceptance criteria mentions a "per-session intent frequency counter". This is unnecessary — `ReflexAgentSession.traces` already records every resolved intent with its namespace. Computing the score is one pass over a list bounded by session length (tens of entries). A separate `Map<String, Integer>` counter would be redundant state that could drift from traces.

## 4. Testing Strategy

All tests in `ReflexEvaluatorTest`:

- **Empty context** — original namespace order preserved
- **Single namespace dominant** — namespace with recent traces moves to front
- **Context switch** — namespace A used 5 times early, B used 2 times recently → B wins (decay makes recency dominate)
- **Equal scores** — original order preserved (stable sort)
- **Namespace in traces but not in provided list** — harmlessly ignored, no error
- **Decay verification** — exact score calculation matches expected values

## 5. Scope Boundaries

### In scope (#1127)

- `prioritiseByFrequency` method in `ReflexEvaluator`
- Decay-weighted namespace reordering before iteration
- Tests for all cases above

### Out of scope

- Configurable decay factor (future if tuning needed)
- Cross-session frequency persistence
- Namespace preference as a standalone SPI

## References

- `ReflexEvaluator.java` (intent-normaliser) — namespace iteration loop (lines 50-56)
- `ReflexAgentSession.java` (intent-normaliser) — trace accumulation (line 26, 80-81)
- `ResolutionTrace.java` (platform-api) — `namespace()` accessor
- casehubio/platform#1122 — parent epic (Phase 2 context-aware evaluation)
- casehubio/platform#1125 — context-enriched evaluator (traces infrastructure)
