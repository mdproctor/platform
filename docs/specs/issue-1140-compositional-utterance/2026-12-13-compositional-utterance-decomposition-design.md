# Compositional Utterance Decomposition — Design

Parent: casehubio/platform#1140
Epic: casehubio/platform#1122 (Adaptive Intent Pipeline)

## 1. Problem

The intent normaliser resolves a single utterance to a single atomic intent. Users naturally compose multiple intents in one sentence:

- **Unordered (orthogonal):** "Turn on the lights and set the thermostat to 22 and lock the front door" — three independent intents, any execution order
- **Ordered (sequential dependency):** "Transfer £100 from account A to account B, then pay Expedia from account B" — ordering matters because B's balance depends on the transfer completing first

The system needs to decompose these into individual clauses, match each independently via the existing pipeline, and compose the results with ordering constraints.

The existing composition pipeline (#1083–#1086) works bottom-up — observing co-occurring intents across sessions and promoting frequent combinations to atomic intents. This design adds the top-down counterpart: decomposing a single multi-intent utterance before matching.

**In scope:** Utterance decomposition, per-clause resolution, composed result type, ReflexEvaluator integration, learning loop for decomposition, cross-namespace clause resolution, `LlmInvoker` extraction.

**Out of scope:** Composed execution orchestration (sequential data flow between tools, partial failure semantics, event model for composed actions, timeout policy). These are execution-tier concerns tracked as casehubio/platform#1155. Multi-language syntactic splitting extensibility is tracked as casehubio/platform#1156.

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
        if (resolution instanceof IntentResolution.Composed)
            throw new IllegalArgumentException("Composed cannot nest inside ClauseResolution");
    }
}
```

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

The composed decision escalates to the most conservative band: if any clause is CONFIRM, the entire composition requires confirmation. If any clause is ESCALATE, the entire composition escalates. If any clause evaluates to `Ambiguous`, the entire composition falls through — the system cannot autonomously execute when a clause's intent is undetermined. See §6.1 for the full escalation rules.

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
  ├─ 1. Try the wrapped normaliser on the full text
  │     → if Resolved or Ambiguous, return as-is (single intent)
  │     → this naturally catches promoted compound intents (§3.1)
  │
  ├─ 2. Syntactic split (mechanical tier)
  │     → split on conjunctions, classify ordering
  │     → resolve each clause via the wrapped normaliser
  │     → strict validation: all clauses must resolve, or reject entire split
  │     → if all resolve: return Composed
  │
  ├─ 3. LLM decomposition (fallback tier)
  │     → ask LLM to decompose with full structural understanding
  │     → LLM reconstructs elided structure, identifies clause boundaries
  │     → resolve each reconstructed clause via the wrapped normaliser
  │     → partial matches allowed: unresolved clauses flagged, not rejected
  │     → if any clauses resolve: return Composed (possibly with Unresolved clauses)
  │
  └─ 4. No decomposition possible
        → return the original resolution from step 1 (Unresolved or OutOfScope)
```

### 3.1 Step 1 — Single-intent fast path

Tries the wrapped normaliser on the full text. If it resolves, decomposition is unnecessary. This is the common case — most utterances are single-intent.

This step also serves as the promoted compound guard: when the bottom-up composition pipeline (#1083–#1086) promotes a compound intent via `PromotionPipeline.promote()`, it registers the promoted intent in `IntentRegistry` and its variations in `VariationCorpus`. These registered variations are matchable through the normal normaliser pipeline. A user utterance like "turn on lights and lock the door" that has been promoted to `turn-on-lights-and-lock-door` would be matched by `TemplateBackedIntentNormaliser` via its registered variations — returning `Resolved` and preventing decomposition.

No separate `PromotedIntentSourceRegistry` lookup is needed. `PromotedIntentSourceRegistry.findSource(intentName, namespace)` resolves by intent name and namespace, not by text — it cannot perform the text-matching lookup that a pre-decomposition guard would require.

### 3.2 Step 2 — Syntactic split

Splits on coordinating conjunctions at clause boundaries. Classifies ordering. Resolves each clause via the wrapped normaliser. Strict validation: if any clause is `Unresolved` or `OutOfScope`, the entire split is rejected — the clause could be a fragment from a bad split rather than a genuinely unknown intent. `Ambiguous` clauses pass strict validation — the clause text matched real intents, the split is structurally valid. Detailed in §4.

### 3.3 Step 3 — LLM decomposition

Invoked only when the syntactic split fails or the text has no conjunction signals. The LLM receives the full utterance, returns reconstructed self-contained clauses. Partial matches are meaningful at this tier — the LLM understood the structure correctly, so an unresolved clause genuinely doesn't match any registered intent. Detailed in §5.

LLM decomposition results are cached per text within a request scope. When the evaluator iterates namespaces (§6.2), the decomposer may be invoked multiple times for the same text — the cache ensures the LLM is called at most once and clause boundaries are consistent across namespaces.

**Cache mechanism:** `LlmClauseDecomposer` is `@RequestScoped` with an internal `Map<String, Optional<LlmDecomposition>>` keyed by utterance text (namespace-independent — clause boundaries are purely textual). On first invocation for a text, the LLM is called and the result (including empty) is cached. Subsequent calls for the same text return the cached result. The CDI request scope clears the cache automatically at request end — no manual invalidation needed. The `@RequestScoped` bean is injected into the `@Dependent`-scoped decorator via a CDI contextual proxy.

### 3.4 Step 4 — No decomposition

If neither tier produces a valid decomposition, the original resolution from step 1 is returned unchanged.

### 3.5 CDI wiring

```java
@Decorator
@Priority(Interceptor.Priority.APPLICATION + 200)
public class DecomposingIntentNormaliser implements IntentNormaliser {

    @Inject @Delegate
    IntentNormaliser delegate;

    @Inject SyntacticClauseSplitter syntacticSplitter;
    @Inject LlmClauseDecomposer llmDecomposer;
}
```

The priority `APPLICATION + 200` (2200) places the decomposer **inside** the existing `AutoPromotingIntentNormaliser` (priority `APPLICATION + 100` = 2100). CDI decorators with lower priority values execute first (outermost). The resulting chain:

```
AutoPromotingIntentNormaliser (2100, outer)
  → DecomposingIntentNormaliser (2200, inner)
    → TemplateBackedIntentNormaliser (bean)
```

This ordering is critical: when the decomposer resolves individual clauses via `delegate.resolve(clauseText, namespace)`, the delegate is the actual normaliser bean — the auto-promoter is not in the clause resolution path. Per-clause variations are registered only after the composed result is confirmed correct (§7.1), not prematurely during decomposition.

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

The conjunction vocabulary is English-only in this iteration. Multi-language extensibility (configurable conjunction patterns per namespace or locale) is tracked as a follow-up issue.

### 4.2 What it doesn't split on

- "and" connecting nouns: "fish and chips" — validation catches these (neither fragment matches an intent)
- "and" inside parameter values: "set temperature to 22 and a half" — heuristic: "and" followed by a non-verb/non-pronoun is likely not a clause boundary
- Commas without conjunctions: "turn on lights, set thermostat to 22" — ambiguous without structural parsing; falls to LLM

### 4.3 Splitting algorithm

1. Scan for conjunction tokens (longest match first: "and then" before "and")
2. Split at conjunction boundaries
3. Trim whitespace from each clause
4. If any clause is empty or very short (< 3 tokens), return empty — likely a bad split
5. If conjunctions indicate mixed modes (both SEQUENTIAL and UNORDERED detected), return empty — fall through to LLM decomposition (§3.3)
6. Return clauses with inferred mode

**Mixed-mode rejection (step 5):** An utterance like "transfer £100 then pay Expedia and lock the door" contains both "then" (SEQUENTIAL) and "and" (UNORDERED). `CompositionMode` is a single enum per composition — it cannot express per-edge ordering constraints (clause 1→2 sequential, clause 2∥3 unordered). The syntactic splitter rejects these cases; the LLM can reason about ordering semantics and produce a single coherent mode for the overall composition, or the execution orchestration layer (casehubio/platform#1155) can introduce a richer DAG-based ordering model if needed.

### 4.4 Validation

Validation lives in the decorator (§3.2), not the splitter. The splitter produces candidate clauses; the decorator resolves each and applies strict validation — all clauses must resolve or the entire split is rejected.

## 5. LlmClauseDecomposer

`@RequestScoped` bean that uses the `LlmInvoker` functional interface, extracted to `io.casehub.platform.api.nlp.LlmInvoker` as a top-level type. Both `CompositionEvaluator` and `LlmClauseDecomposer` depend on the shared interface — no artificial coupling between the two consumers.

```java
// platform-api: io.casehub.platform.api.nlp.LlmInvoker
@FunctionalInterface
public interface LlmInvoker {
    String invoke(String systemPrompt, String userPrompt, Duration timeout);
}
```

The `@RequestScoped` lifecycle provides the per-request LLM decomposition cache (§3.3). The internal `Map<String, Optional<LlmDecomposition>>` is keyed by utterance text, ensuring consistent clause boundaries when the evaluator iterates namespaces for the same text.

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

- **LLM timeout, malformed JSON, or empty response** → return empty (LLM failure). Same pattern as `CompositionEvaluator.evaluate()`.
- **LLM returns fewer than 2 clauses** → return empty (no multi-intent structure found). This is not an error — the LLM correctly determined the utterance has no decomposable structure. The decomposer validates `clauses.size() >= 2` before returning a result, so this never reaches the `Composed` constructor's size check.

The decorator falls back to the original resolution from step 1 in both cases. Error logging distinguishes the two: LLM failure is `WARNING` level (indicates an infrastructure or prompt problem); fewer-than-2 clauses is `FINE` level (normal outcome for single-intent utterances that reached the LLM tier).

### 5.3 Configuration

- `casehub.intent.decomposition.llm-timeout` — default 30 seconds, matching `CompositionEvaluator`

## 6. ReflexEvaluator changes

### 6.1 Producing ComposedExecute

New case in `evaluateResolution`:

```java
case IntentResolution.Composed composed -> evaluateComposed(composed, context, principalId);
```

`evaluateComposed` iterates clauses, evaluates each via the existing resolution logic using **per-clause namespaces**, and applies conservative band escalation:

1. For each clause with a `Resolved` resolution, extract the clause's namespace from `resolved.intent().namespace()` and call `evaluateResolution(clause.resolution(), clauseNamespace, context, principalId)`. This ensures tool mapping, parameter completeness, calibration, and band adjustment all use the namespace where the clause actually resolved — critical for cross-namespace compositions (§6.2) where clauses may span different namespaces.
2. Apply escalation rules to the clause decisions:
   - If any clause evaluates to `Ambiguous` → return `Fallthrough` (undetermined clause blocks composition)
   - If any clause evaluates to `Fallthrough` (no tool mapping, missing parameters) → that clause appears as `Fallthrough` in the `ClauseDecision`; the caller decides how to handle partial actionability
   - If any resolved clause has band ESCALATE → return `Fallthrough`
   - If any resolved clause has band CONFIRM → `ComposedExecute` with CONFIRM semantics
   - If all resolved clauses have band AUTO_EXECUTE → `ComposedExecute` with all auto-execute
3. Construct `ComposedExecute` with the per-clause decisions and the original `CompositionMode`

`evaluateComposed` does **not** take a namespace parameter. Each clause carries its own namespace in `IntentResolution.Resolved.intent().namespace()`. For non-Resolved clauses (Unresolved, OutOfScope), no namespace context is needed — they produce `Fallthrough` decisions.

### 6.2 Cross-namespace clause resolution

Today `evaluateInternal` iterates namespaces and returns at the first non-null decision. With decomposition, a `Composed` result from namespace A might have unresolved clauses that resolve in namespace B.

Updated algorithm (two-pass):

```
evaluateInternal(text, namespaces, context, principalId):
  prioritised = prioritiseByFrequency(namespaces, context)

  // ── Pass 1: single-intent check, collect first Composed ──
  firstComposed = null
  firstComposedNamespace = null

  for namespace in prioritised:
    resolution = normaliser.resolve(text, namespace)
    switch resolution:
      Resolved | Ambiguous →
        decision = evaluateResolution(resolution, namespace, context, principalId)
        if decision ≠ null → return decision       // single-intent match wins
      Composed →
        if firstComposed = null:
          firstComposed = resolution
          firstComposedNamespace = namespace
      Unresolved | OutOfScope → continue

  if firstComposed = null → return Fallthrough

  // ── Pass 2: cross-namespace clause merging ──
  mergedClauses = copy(firstComposed.clauses)

  for each unresolved clause in mergedClauses:
    for namespace in prioritised (excluding firstComposedNamespace):
      clauseRes = normaliser.resolve(clause.clauseText, namespace)
      if clauseRes is Resolved or Ambiguous:
        replace clause with ClauseResolution(clause.clauseText, clauseRes)
        break   // first resolving namespace wins for this clause

  merged = Composed(mergedClauses, firstComposed.mode)
  return evaluateComposed(merged, context, principalId)
  // Note: evaluateComposed extracts per-clause namespace from
  // resolved.intent().namespace() — no namespace parameter needed (§6.1)
```

**Key properties:**

- **Resolved wins over Composed:** If any namespace returns `Resolved` or `Ambiguous` for the full text in pass 1, the evaluator returns immediately — a single-intent match means decomposition was unnecessary.
- **Clause boundaries are consistent:** The syntactic splitter is text-only and namespace-independent. LLM decomposition is cached per text (§3.3), so clause boundaries are identical across namespace iterations.
- **First-namespace clause priority:** In pass 2, unresolved clauses are tried against remaining namespaces in `prioritiseByFrequency` order. The first namespace to resolve a clause wins. This ranking is deterministic for a given context — `prioritiseByFrequency` uses exponentially-decayed session frequency, which changes predictably as the conversation progresses.
- **Per-clause namespace for evaluation:** `evaluateComposed` extracts each clause's namespace from `resolved.intent().namespace()` (§6.1). Tool mapping, parameter completeness, calibration, and band adjustment all use the namespace where each clause actually resolved — not the namespace where the first decomposition occurred.
- **Band escalation on merged result:** The final merged `Composed` is evaluated by `evaluateComposed` with the full escalation rules from §6.1.

### 6.3 Sealed hierarchy consumers

Adding `Composed` to `IntentResolution` and `ComposedExecute` to `ReflexDecision` breaks exhaustive pattern matches. The compiler enforces handling of new cases; the following enumeration specifies the expected semantics at each consumer.

**IntentResolution.Composed — consumers:**

| Consumer | Current arms | Composed handling |
|----------|-------------|-------------------|
| `ReflexEvaluator.evaluateResolution()` | 4 (Resolved, Ambiguous, Unresolved, OutOfScope) | New arm: `evaluateComposed()` (§6.1) |
| `AutoPromotingIntentNormaliser.resolve()` | instanceof Resolved check | New case: confirmComposed() for auto-execute band (§7.1) |
| `IntentTypesTest.exhaustivePatternMatch()` | 4-arm switch | Add Composed case |

**ReflexDecision.ComposedExecute — consumers:**

| Consumer | Current arms | ComposedExecute handling |
|----------|-------------|-------------------------|
| `ReflexAgentProvider.invoke()` | 4 (Execute, Fallthrough, Confirm, Ambiguous) | Delegate to LLM — execution orchestration is out of scope. The decomposition feeds the learning loop via auto-promoter confirmation, but the caller delegates to the LLM for actual response generation. |
| `ReflexAgentSession.query()` (2 overloads) | 4-arm switch each | Same as ReflexAgentProvider — delegate to LLM |
| `ReflexChatModel.doChat()` | instanceof Execute check | Add instanceof ComposedExecute check: delegate to LLM. Without this, ComposedExecute silently falls through to `delegate.doChat()`, which is semantically correct (LLM handles it) but should be explicit. |

## 7. Learning loop integration

When a `Composed` resolution is confirmed correct, each clause feeds into the existing variation learning infrastructure. No new stores.

### 7.1 Per-clause variation registration

`IntentFeedback.confirmComposed()` iterates clauses and calls `confirm()` for each `Resolved` clause. This registers each clause's text as a variation for its matched intent. For LLM-decomposed clauses, the `clauseText` is the reconstructed self-contained version — so "set the bedroom to 18" gets registered as a variation for `set-thermostat`.

**Confirmation trigger:** `AutoPromotingIntentNormaliser` (priority 2100, outermost decorator). After the decorator chain returns, the auto-promoter receives the result. The auto-promoter confirms `Composed` results only when **all** clauses are `Resolved` and **all** are within the auto-execute confidence band:

```java
// In AutoPromotingIntentNormaliser.resolve():
if (enabled && result instanceof IntentResolution.Composed composed) {
    boolean allResolved = composed.clauses().stream()
        .allMatch(c -> c.resolution() instanceof IntentResolution.Resolved);
    boolean allWithinBand = allResolved && composed.clauses().stream()
        .map(c -> (IntentResolution.Resolved) c.resolution())
        .allMatch(r -> r.confidence().band().ordinal() <= minBand.ordinal());
    if (allWithinBand) {
        feedback.confirmComposed(composed, text);
    }
}
```

The `allResolved` precondition prevents two error cases:
- **Partially-resolved compositions:** A Composed with some Unresolved clauses might reflect incorrect decomposition. The auto-promoter must not confirm individual clauses from a structurally uncertain split.
- **Vacuous truth:** Without the precondition, `allMatch` on an empty filtered stream returns `true`, which would trigger `confirmComposed` on a Composed with zero Resolved clauses.

For `Composed` results where any clause is unresolved or any resolved clause is in the CONFIRM or ESCALATE band, confirmation is deferred to explicit caller action. When execution orchestration is implemented (casehubio/platform#1155), the caller will confirm after user review.

### 7.2 Mechanical coverage growth

After confirmation, future utterances benefit:

1. Full text doesn't match a single intent
2. Syntactic splitter splits on conjunctions
3. Each clause matches mechanically (registered variation)
4. Strict validation passes → `Composed` returned without LLM involvement

Novel combinations of known clauses work automatically. The corpus grows with use.

### 7.3 CompositionObserver integration

A confirmed `Composed` result feeds into `CompositionObserver.reportSession()` as a co-occurrence signal. `TemplateBackedIntentFeedback` overrides `confirmComposed()` to both register per-clause variations (via the default implementation) and report the co-occurrence:

**Mapping:** `Composed` → `List<ResolvedStep>`:

```java
List<ResolvedStep> steps = composed.clauses().stream()
    .filter(c -> c.resolution() instanceof IntentResolution.Resolved)
    .map(c -> {
        var resolved = (IntentResolution.Resolved) c.resolution();
        return new ResolvedStep(resolved.intent(), c.clauseText(), resolved.extractedFields());
    })
    .toList();
```

**Lifecycle:** Called from `TemplateBackedIntentFeedback.confirmComposed()`, which is triggered by `AutoPromotingIntentNormaliser` (§7.1) or by explicit caller confirmation.

**Namespace:** Uses the namespace from each clause's resolved intent (`resolved.intent().namespace()`). For single-namespace compositions, all clauses share one namespace. For cross-namespace compositions (§6.2), `reportSession()` is called once per namespace with that namespace's resolved clauses.

**Signal strength:** A decomposed utterance is a stronger co-occurrence signal than separate utterances in a session — the user explicitly composed these intents in one sentence. The `CompositionMode` from the decomposition carries through to the observer, and the observer uses it to weight the observation accordingly.

## 8. What stays where it is

| Code | Why |
|------|-----|
| `IntentNormaliser` SPI contract | Unchanged — `resolve(text, namespace)` can now return `Composed` through the decorator |
| `TemplateBackedIntentNormaliser` | No changes — the decorator wraps it |
| `CompositionObserver`, `CompositionGraphStore` | Unchanged — decomposed results feed into the existing session reporting |
| `CompositionPromotionService`, `PromotionPipeline` | Unchanged — promoted compounds are caught by step 1 of the cascade via their registered variations |
| `VariationCorpus` | Unchanged — per-clause learning uses existing registration |
| `AutoPromotingIntentNormaliser` | **Priority unchanged** (`APPLICATION + 100`). **Code changed:** new `instanceof Composed` case to trigger `confirmComposed()` for auto-execute band compositions and report to `CompositionObserver`. Now outermost relative to the decomposer. |

## 9. Module placement

| Component | Module |
|-----------|--------|
| `IntentResolution.Composed`, `ClauseResolution` | `platform-api` (zero-dep) |
| `LlmInvoker` (extracted from `CompositionEvaluator`) | `platform-api` (zero-dep) |
| `ReflexDecision.ComposedExecute`, `ClauseDecision` | `intent-normaliser` |
| `IntentFeedback.confirmComposed()` | `platform-api` (default method) |
| `DecomposingIntentNormaliser` | `intent-normaliser` |
| `SyntacticClauseSplitter` | `intent-normaliser` |
| `LlmClauseDecomposer` | `intent-normaliser` |

## References

- D1–D10 in `specs/issue-1140-compositional-utterance/decisions.md`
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
- `AutoPromotingIntentNormaliser.java` — learning loop pattern, composed confirmation trigger
- `VariationCorpus` SPI — per-clause variation registration
- casehubio/platform#1140 — issue
- casehubio/platform#1122 — parent epic (Adaptive Intent Pipeline)
- casehubio/platform#1083–#1086 — composition pipeline (bottom-up)
- `2026-12-08-intent-normaliser-design.md` — parent design spec
