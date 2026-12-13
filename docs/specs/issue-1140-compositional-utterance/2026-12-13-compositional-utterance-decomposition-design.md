# Compositional Utterance Decomposition — Design

Parent: casehubio/platform#1140
Epic: casehubio/platform#1052 (Normalisation Engine)

## 1. Problem

The intent normaliser resolves a single utterance to a single atomic intent. Users naturally compose multiple intents in one sentence:

- **Unordered (orthogonal):** "Turn on the lights and set the thermostat to 22 and lock the front door" — three independent intents, any execution order
- **Ordered (sequential dependency):** "Transfer £100 from account A to account B, then pay Expedia from account B" — ordering matters because B's balance depends on the transfer completing first

The system needs to decompose these into individual clauses, match each independently via the existing pipeline, and compose the results with ordering constraints.

The existing composition pipeline (#1083–#1086) works bottom-up — observing co-occurring intents across sessions and promoting frequent combinations to atomic intents. This design adds the top-down counterpart: decomposing a single multi-intent utterance before matching.

**In scope:** Utterance decomposition, per-clause resolution, composed result type, ReflexEvaluator integration, learning loop for decomposition, cross-namespace clause resolution, promoted compound intent guard.

**Out of scope:** Composed execution orchestration (sequential data flow between tools, partial failure semantics, event model for composed actions, timeout policy). These are execution-tier concerns for a follow-up issue.

## 2. Type changes in platform-api

### 2.1 IntentResolution.Composed

A fifth permit on the existing sealed hierarchy. `Composed` is a valid epistemic state: Known-plural — the system identified multiple intents in one utterance. Follows `Ambiguous`'s pattern — a container of individual resolutions within the same sealed hierarchy.

```java
record Composed(List<ClauseResolution> clauses,
                CompositionMode mode) implements IntentResolution {
    public Composed {
        Objects.requireNonNull(clauses, "clauses");
        if (clauses.size() < 2)
            throw new IllegalArgumentException("Composed requires at least 2 clauses");
        clauses = List.copyOf(clauses);
        Objects.requireNonNull(mode, "mode");
    }
}
```

### 2.2 ClauseResolution

Pairs clause text with its `IntentResolution`. Each clause carries a full resolution — can be `Resolved`, `Ambiguous`, `Unresolved`, or `OutOfScope`. Partial matches are expressed naturally: a `Composed` where clause 1 is `Resolved` and clause 3 is `Unresolved`.

```java
record ClauseResolution(String clauseText, IntentResolution resolution) {
    public ClauseResolution {
        Objects.requireNonNull(clauseText, "clauseText");
        Objects.requireNonNull(resolution, "resolution");
    }
}
```

Nesting `Composed` inside `ClauseResolution` is structurally possible but semantically invalid — a clause is an atomic piece of text.

### 2.3 ReflexDecision.ComposedExecute

```java
record ComposedExecute(List<ClauseDecision> clauses,
                       CompositionMode mode) implements ReflexDecision {
    public ComposedExecute {
        Objects.requireNonNull(clauses, "clauses");
        if (clauses.size() < 2)
            throw new IllegalArgumentException("ComposedExecute requires at least 2 clauses");
        clauses = List.copyOf(clauses);
        Objects.requireNonNull(mode, "mode");
    }
}

record ClauseDecision(String clauseText, ReflexDecision decision) {}
```

The composed decision escalates to the most conservative band: if any clause is CONFIRM, the entire composition requires confirmation. If any clause is ESCALATE, the entire composition escalates.

### 2.4 IntentFeedback extension

```java
interface IntentFeedback {
    void confirm(IntentResolution.Resolved resolved, String originalText);

    default void confirmComposed(IntentResolution.Composed composed, String originalText) {
        for (ClauseResolution clause : composed.clauses()) {
            if (clause.resolution() instanceof IntentResolution.Resolved resolved) {
                confirm(resolved, clause.clauseText());
            }
        }
    }
}
```

## 3. DecomposingIntentNormaliser

A CDI `@Decorator` that wraps any `IntentNormaliser` implementation. The cascade:

```
resolve(text, namespace)
  │
  ├─ 1. Check PromotedIntentSourceRegistry
  │     → if full text matches a promoted compound intent, return Resolved (no decomposition)
  │
  ├─ 2. Try the wrapped normaliser on the full text
  │     → if Resolved or Ambiguous, return as-is (single intent)
  │
  ├─ 3. Syntactic split (mechanical tier)
  │     → split on conjunctions, classify ordering
  │     → resolve each clause via the wrapped normaliser
  │     → strict validation: all clauses must resolve, or reject entire split
  │     → if all resolve: return Composed
  │
  ├─ 4. LLM decomposition (fallback tier)
  │     → ask LLM to decompose with full structural understanding
  │     → LLM reconstructs elided structure, identifies clause boundaries
  │     → resolve each reconstructed clause via the wrapped normaliser
  │     → partial matches allowed: unresolved clauses flagged, not rejected
  │     → if any clauses resolve: return Composed (possibly with Unresolved clauses)
  │
  └─ 5. No decomposition possible
        → return the original resolution from step 2 (Unresolved or OutOfScope)
```

### 3.1 Step 1 — Promoted compound guard

Checks `PromotedIntentSourceRegistry` for the full text before any decomposition. If the text matches a promoted compound intent (from the bottom-up composition pipeline #1083–#1086), returns it as `Resolved` without decomposing. This prevents the top-down decomposer from splitting what the bottom-up system has deliberately unified.

### 3.2 Step 2 — Single-intent fast path

Tries the wrapped normaliser on the full text. If it resolves, decomposition is unnecessary. This is the common case — most utterances are single-intent.

### 3.3 Step 3 — Syntactic split

Splits on coordinating conjunctions at clause boundaries. Classifies ordering. Resolves each clause via the wrapped normaliser. Strict validation: if any clause is `Unresolved` or `OutOfScope`, the entire split is rejected — the clause could be a fragment from a bad split rather than a genuinely unknown intent. Detailed in §4.

### 3.4 Step 4 — LLM decomposition

Invoked only when the syntactic split fails or the text has no conjunction signals. The LLM receives the full utterance, returns reconstructed self-contained clauses. Partial matches are meaningful at this tier — the LLM understood the structure correctly, so an unresolved clause genuinely doesn't match any registered intent. Detailed in §5.

### 3.5 Step 5 — No decomposition

If neither tier produces a valid decomposition, the original resolution from step 2 is returned unchanged.

### 3.6 CDI wiring

```java
@Decorator
@Priority(Interceptor.Priority.APPLICATION)
public class DecomposingIntentNormaliser implements IntentNormaliser {

    @Inject @Delegate
    IntentNormaliser delegate;

    @Inject PromotedIntentSourceRegistry promotedRegistry;
    @Inject SyntacticClauseSplitter syntacticSplitter;
    @Inject LlmClauseDecomposer llmDecomposer;
}
```

## 4. SyntacticClauseSplitter

Pure text processing, no external calls. Handles obvious cases cheaply; everything else falls through to the LLM tier.

**Input:** Raw text string.
**Output:** `Optional<SplitResult>` — empty if no multi-intent signal detected.

```java
record SplitResult(List<String> clauses, CompositionMode mode) {}
```

### 4.1 Conjunction detection

| Pattern | Mode | Example |
|---------|------|---------|
| `and` (between clauses) | UNORDERED | "turn on lights **and** lock the door" |
| `then` | SEQUENTIAL | "transfer £100 **then** pay Expedia" |
| `after that` | SEQUENTIAL | "check balance **after that** transfer funds" |
| `and then` | SEQUENTIAL | "turn on lights **and then** lock the door" |
| `, and` | UNORDERED | "turn on lights**,** **and** lock the door" |

### 4.2 What it doesn't split on

- "and" connecting nouns: "fish and chips" — validation catches these (neither fragment matches an intent)
- "and" inside parameter values: "set temperature to 22 and a half" — heuristic: "and" followed by a non-verb/non-pronoun is likely not a clause boundary
- Commas without conjunctions: "turn on lights, set thermostat to 22" — ambiguous without structural parsing; falls to LLM

### 4.3 Splitting algorithm

1. Scan for conjunction tokens (longest match first: "and then" before "and")
2. Split at conjunction boundaries
3. Trim whitespace from each clause
4. If any clause is empty or very short (< 3 tokens), return empty — likely a bad split
5. Return clauses with inferred mode

### 4.4 Validation

Validation lives in the decorator (§3.3), not the splitter. The splitter produces candidate clauses; the decorator resolves each and applies strict validation — all clauses must resolve or the entire split is rejected.

## 5. LlmClauseDecomposer

Uses the existing `LlmInvoker` functional interface (same as `CompositionEvaluator`).

**Input:** Full utterance text.
**Output:** `Optional<LlmDecomposition>` — empty on LLM failure or timeout.

```java
record LlmDecomposition(List<ReconstructedClause> clauses, CompositionMode mode) {}

record ReconstructedClause(String originalFragment, String reconstructedText) {}
```

`originalFragment` is the substring the LLM identified. `reconstructedText` is the self-contained version with elided structure restored. For simple cases these are identical. For ellipsis cases they differ ("the bedroom to 18" → "set the bedroom to 18").

### 5.1 LLM prompt

System prompt asks the LLM to decompose a multi-intent utterance into independent commands. Returns structured JSON:

```json
{
  "clauses": [
    {"original": "Set the living room to 22", "reconstructed": "Set the living room to 22"},
    {"original": "the bedroom to 18", "reconstructed": "Set the bedroom to 18"}
  ],
  "mode": "UNORDERED"
}
```

Key constraints in the prompt:
- Each reconstructed clause must be a complete, self-contained command
- Ordering mode inferred from connective semantics, not just the word used
- If the utterance is genuinely a single intent, return empty clauses array

### 5.2 Error handling

LLM timeout, malformed JSON, or empty response → return empty. The decorator falls back to the original resolution from step 2. Same pattern as `CompositionEvaluator.evaluate()`.

### 5.3 Configuration

- `casehub.intent.decomposition.llm-timeout` — default 30 seconds, matching `CompositionEvaluator`

## 6. ReflexEvaluator changes

### 6.1 Producing ComposedExecute

New case in `evaluateResolution`:

```java
case IntentResolution.Composed composed -> evaluateComposed(composed, namespace, context, principalId);
```

`evaluateComposed` iterates clauses, evaluates each via the existing resolution logic, and applies conservative band escalation:

1. Evaluate each clause → per-clause `ReflexDecision`
2. Find the most conservative band across all clauses (ESCALATE > CONFIRM > AUTO_EXECUTE)
3. If ESCALATE → return `Fallthrough`
4. If CONFIRM → `ComposedExecute` with CONFIRM semantics
5. If AUTO_EXECUTE → `ComposedExecute` with all auto-execute

If any individual clause evaluates to `Fallthrough` (no tool mapping, missing parameters), that clause appears as `Fallthrough` in the `ClauseDecision`. The caller decides how to handle partial actionability.

### 6.2 Cross-namespace clause resolution

Today `evaluateInternal` iterates namespaces and returns at the first non-null decision. With decomposition, a `Composed` result from namespace A might have unresolved clauses that resolve in namespace B.

Updated logic:

1. Iterate namespaces, call `normaliser.resolve(text, namespace)` for each
2. If result is `Resolved`, `Ambiguous`, `Unresolved`, or `OutOfScope` — existing behavior (return first non-null decision)
3. If result is `Composed` — collect resolved clauses from this namespace, continue iterating remaining namespaces for unresolved clauses
4. After all namespaces tried, merge resolved clauses into a single `Composed` result preserving original ordering
5. Evaluate the merged composition

If a clause resolves in multiple namespaces, the highest-priority namespace (from `prioritiseByFrequency`) wins.

**Priority between Composed and Resolved:** If namespace A returns `Composed` (decomposed the utterance) and namespace B returns `Resolved` (matched the full text as a single intent), `Resolved` wins — a single-intent match in any namespace means decomposition was unnecessary. The evaluator checks for single-intent matches across all namespaces first (existing behavior), and only attempts cross-namespace clause merging if no namespace produced a `Resolved` or `Ambiguous` result for the full text. Band escalation applies to the final merged result — a clause with ESCALATE in any namespace kills the entire cross-namespace composition.

## 7. Learning loop integration

When a `Composed` resolution is confirmed correct, each clause feeds into the existing variation learning infrastructure. No new stores.

### 7.1 Per-clause variation registration

`IntentFeedback.confirmComposed()` iterates clauses and calls `confirm()` for each `Resolved` clause. This registers each clause's text as a variation for its matched intent. For LLM-decomposed clauses, the `clauseText` is the reconstructed self-contained version — so "set the bedroom to 18" gets registered as a variation for `set-thermostat`.

### 7.2 Mechanical coverage growth

After confirmation, future utterances benefit:

1. Full text doesn't match a single intent
2. Syntactic splitter splits on conjunctions
3. Each clause matches mechanically (registered variation)
4. Strict validation passes → `Composed` returned without LLM involvement

Novel combinations of known clauses work automatically. The corpus grows with use.

### 7.3 CompositionObserver integration

A confirmed `Composed` result feeds into `CompositionObserver.reportSession()` as a co-occurrence signal. A decomposed utterance is a stronger signal than separate utterances in a session — the user explicitly composed these intents in one sentence. The `CompositionMode` from the decomposition carries through to the observer.

## 8. What stays where it is

| Code | Why |
|------|-----|
| `IntentNormaliser` SPI contract | Unchanged — `resolve(text, namespace)` can now return `Composed` through the decorator |
| `TemplateBackedIntentNormaliser` | No changes — the decorator wraps it |
| `CompositionObserver`, `CompositionGraphStore` | Unchanged — decomposed results feed into the existing session reporting |
| `CompositionPromotionService`, `PromotionPipeline` | Unchanged — the guard in §3.1 consumes their output |
| `VariationCorpus` | Unchanged — per-clause learning uses existing registration |
| `AutoPromotingIntentNormaliser` | Unchanged — operates on individual resolutions, orthogonal to decomposition |

## 9. Module placement

| Component | Module |
|-----------|--------|
| `IntentResolution.Composed`, `ClauseResolution` | `platform-api` (zero-dep) |
| `ReflexDecision.ComposedExecute`, `ClauseDecision` | `intent-normaliser` |
| `IntentFeedback.confirmComposed()` | `platform-api` (default method) |
| `DecomposingIntentNormaliser` | `intent-normaliser` |
| `SyntacticClauseSplitter` | `intent-normaliser` |
| `LlmClauseDecomposer` | `intent-normaliser` |

## References

- D1–D8 in `specs/issue-1140-compositional-utterance/decisions.md`
- `IntentResolution.java` — existing sealed hierarchy (platform-api)
- `IntentNormaliser.java` — `@FunctionalInterface` SPI (platform-api)
- `TemplateBackedIntentNormaliser.java` — current normaliser implementation
- `ReflexEvaluator.java` — primary caller, namespace iteration
- `ReflexDecision.java` — sealed decision hierarchy
- `CompositionMode.java` — `SEQUENTIAL | UNORDERED` enum (platform-api)
- `CompositionEvaluator.java` — LlmInvoker pattern, JSON parsing, timeout
- `CompositionObserver.java` — session-level co-occurrence recording
- `PromotedIntentSourceRegistry.java` — promoted compound intent lookups
- `TemplateBackedIntentFeedback.java` — existing confirmation feedback loop
- `AutoPromotingIntentNormaliser.java` — learning loop pattern
- `VariationCorpus` SPI — per-clause variation registration
- casehubio/platform#1140 — issue
- casehubio/platform#1052 — parent epic
- casehubio/platform#1083–#1086 — composition pipeline (bottom-up)
- `2026-12-08-intent-normaliser-design.md` — parent design spec
