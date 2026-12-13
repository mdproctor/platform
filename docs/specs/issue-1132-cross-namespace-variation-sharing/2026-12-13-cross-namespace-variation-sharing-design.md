# Cross-Namespace Variation Sharing

Parent: casehubio/platform#1132
Epic: casehubio/platform#1052 (IntentNormaliser)

## 1. Problem

Variation corpora are entirely namespace-siloed. When a user confirms "cancel my dentist appointment" as a variation of `cancel-appointment` in the `household` namespace, the system learns nothing about structurally identical intents in other namespaces. `cancel-subscription` in `billing` has the same verb+parameter structure — the confirmed phrasing pattern ("cancel my {param}") would transfer — but the current feedback loop registers variations only within the confirming namespace's corpus.

This means every namespace must independently learn the same phrasings for structurally identical intents. In a system with N namespaces and M structurally similar intent families, the total learning effort is O(N×M) instead of O(M).

## 2. Design

### 2.1 Structural Similarity

Two templates are structurally similar when their `TemplateSchema.StructuralSummary` entries match on three criteria:

1. **Element-kind sequence** — the ordered list of `ElementKind` values (LITERAL, CLAUSE, VARIABLE) must be identical
2. **Verb lemma match** — `ElementSummary` entries where `pos` starts with "VB" must have matching `lemma` values
3. **CLAUSE+VARIABLE count** — the number of CLAUSE and VARIABLE elements must agree

Each template may have multiple `StructuralSummary` entries (one per pattern). Pairwise comparison across source and target summaries is used — any matching pair is sufficient. The transfer applies to the specific matching source pattern.

`ElementSummary` does not carry optionality (the `optional` flag on `StructuralMatcher.Element` is not propagated to summaries), so comparisons are against the full element sequence including elements from optional `[...]` segments. This is conservative — optional richness is not transferable without further analysis.

New type in `template-registry-api`:

```java
record IntentStructure(
    List<ElementKind> elementKinds,
    List<String> verbLemmas,
    int slotCount
) {
    static IntentStructure of(TemplateSchema.StructuralSummary summary) {
        List<ElementKind> kinds = new ArrayList<>();
        List<String> verbs = new ArrayList<>();
        int slots = 0;
        for (var e : summary.elements()) {
            ElementKind kind = ElementKind.valueOf(e.kind());
            kinds.add(kind);
            if (e.pos() != null && e.pos().startsWith("VB")) {
                verbs.add(e.lemma());
            }
            if (kind == ElementKind.CLAUSE || kind == ElementKind.VARIABLE) {
                slots++;
            }
        }
        return new IntentStructure(List.copyOf(kinds), List.copyOf(verbs), slots);
    }

    boolean matches(IntentStructure other) {
        return elementKinds.equals(other.elementKinds)
            && verbLemmas.equals(other.verbLemmas)
            && slotCount == other.slotCount;
    }
}
```

**Note on ElementKind usage:** `NlpTemplateCompiler.compileSegment()` uses `ElementKind.CLAUSE` for all `${variable}` placeholders and `ElementKind.LITERAL` for literal tokens — it never creates `ElementKind.VARIABLE`. The VARIABLE handling in `IntentStructure.of()` and `slotCount` is defensive: a future compiler may distinguish single-token variables (VARIABLE) from multi-token clauses (CLAUSE), and `IntentStructure` will handle both without change.

### 2.2 Event Flow

```
TemplateBackedIntentFeedback.confirm()
  │
  ├─ collision detection (existing)
  ├─ variation registration in source namespace (existing)
  │
  ├─ [patternIndex >= 0] `:transferred` cleanup for confirmed pattern
  │
  └─ [patternIndex >= 0] Event.fireAsync(VariationConfirmedEvent)
       │
       └─ CrossNamespaceTransferObserver (@ObservesAsync)
            │
            ├─ query schemas across all namespaces
            ├─ find structurally similar templates (§2.1)
            │
            └─ for each similar target:
                 ├─ check governance → skip if governed
                 ├─ check rejection set → skip if rejected
                 ├─ reconstruct pattern with variable remapping (§2.3)
                 ├─ check collision → skip on collision
                 └─ register via registerLearnedVariationAndPersist (§2.5)
```

The event type lives in `template-registry-api` as a plain record:

```java
public record VariationConfirmedEvent(
    String namespace,
    String templateName,
    int patternIndex,
    String originalText,
    Map<String, String> extractedFields
) {}
```

`patternIndex` identifies which source pattern was matched. This is critical for correct variable remapping (§2.3): a template with multiple patterns may have different variable orderings per pattern, and the observer must use the StructuralSummary corresponding to the matched pattern for positional slot mapping. `patternIndex` flows from `TemplateMatch.Matched.patternIndex()` through `IntentResolution.Resolved.patternIndex()` (new field — see §3) to the event.

**LLM-fallback guard:** `AdaptiveTemplateRegistry.adaptiveFallback()` creates `TemplateMatch.Matched` with `patternIndex = -1` (the LLM classifier doesn't select a specific structural pattern). `AutoPromotingIntentNormaliser.resolve()` calls `confirm()` for ALL high-confidence resolutions including LLM-fallback matches. `TemplateBackedIntentFeedback.confirm()` must guard: **only fire `VariationConfirmedEvent` when `resolved.patternIndex() >= 0`**. LLM-fallback resolutions are handled by the existing local learning path (`tryRegisterVariation()`) — cross-namespace transfer requires a structural match to perform variable remapping.

The observer lives in `template-registry-llm` alongside `AdaptiveTemplateRegistry`, giving it direct access to `registerLearnedVariation()` and the existing dual-write pattern.

### 2.3 Pattern Reconstruction and Variable Remapping

Given `originalText = "cancel my dentist appointment"` and `extractedFields = {appointmentId: "dentist appointment"}`:

**Step 1 — Reconstruct templatised pattern:**
Replace each extracted field value with its `${variableName}` placeholder. When multiple fields exist, replace in decreasing order of value length (longest first) to prevent substring ambiguity.

Result: `"cancel my ${appointmentId}"`

**Step 2 — Validate reconstruction:**
After replacement, verify the reconstructed pattern contains all expected `${variableName}` placeholders from the matched source template. The expected variable set comes from `TemplateSchema.patterns().get(event.patternIndex())` — the original templatised pattern of the matched source template. If the reconstructed pattern does not contain all expected variables, the reconstruction failed (likely due to extracted field values not being literal substrings of `originalText`) and the transfer is skipped for this target.

This validation catches edge cases where `StructuralMatcher.captureClause()` joins token surfaces with explicit spaces that differ from the original text's whitespace (e.g., "dentist's appointment" tokenised as ["dentist", "'s", "appointment"] rejoins as "dentist 's appointment"), or where enum-constrained captures return canonical enum values not literally present in the input. These cases are uncommon — `captureClause()` extracts by surface form, not lemma — but the validation ensures incorrect patterns are never registered.

**Step 3 — Remap variables to target template:**
Use `StructuralSummary` positional mapping from the MATCHED source pattern (identified by `event.patternIndex()`, not an arbitrary pattern). The source pattern's StructuralSummary is `sourceSchema.structuralSummaries().get(event.patternIndex())`. The source CLAUSE/VARIABLE elements are paired positionally with the target template's CLAUSE/VARIABLE elements. If the source's first variable element has `variableName = "appointmentId"` and the target's first variable element has `variableName = "subscriptionId"`, the transferred pattern replaces `${appointmentId}` with `${subscriptionId}`.

Result: `"cancel my ${subscriptionId}"` registered in the target namespace.

**Edge case — identical variable names:** If source and target happen to use the same variable names, the remapped pattern is identical to the reconstructed pattern. No special handling needed.

**Edge case — multiple variables:** Each variable is remapped independently by position. The element-kind-sequence match (from §2.1) guarantees the same number of CLAUSE/VARIABLE elements in both templates.

### 2.4 Safety Boundaries

**Governance exclusion (D7):** Governed namespaces do not participate in automatic transfers. `AdaptiveTemplateRegistry.tryRegisterVariation()` already checks `ns.config().governance()` — the observer applies the same check via `UnifiedTemplateRegistry.namespaceConfig(targetNamespace)` (new API — see §3). `UnifiedTemplateRegistry` currently exposes `schema()`, `schemas()`, and `namespaces()` but not `NamespaceMatchConfig`. Adding `Optional<NamespaceMatchConfig> namespaceConfig(String namespaceName)` to the interface avoids coupling the observer to `AdaptiveTemplateRegistry` internals.

**Collision detection (D9):** Each transfer candidate is checked via `CollisionDetector.detect()` using the global `matchStructural(input)` overload — consistent with the existing adaptive layer. A collision for one target does not block other targets. The collision test uses the remapped pattern with variable placeholders stripped (the same `computeHypothesis()` transformation the adaptive layer uses for NLI hypotheses). The observer passes the **target** template's `VariableConstraint` map (from `TemplateSchema.variables()`) to `CollisionDetector.detect()` — after variable remapping, the pattern uses target variable names (e.g., `${subscriptionId}`), so `substituteTestValues()` needs the target's constraints to generate correct test values for collision testing.

**Rejection set (D3):** Per-namespace `Set<String>` of rejected templatised patterns, stored via `corpusRegistry.resolveOrCreate(namespace + ":rejections", InMemoryManagedVariationCorpus::new)` (new default method on `VariationCorpusRegistry` — see §3). The key is the remapped pattern string — rejecting a pattern blocks it regardless of which source namespace proposed it. The observer checks the rejection set before collision detection (cheaper check first).

**Rejection population:** When a user rejects a CONFIRM-band resolution for a transferred pattern and `resolved.patternIndex() >= 0`, `TemplateBackedIntentFeedback.reject()` (new default method on `IntentFeedback` — see §3) fires a `VariationRejectedEvent(namespace, templateName, patternIndex, originalText)`. When `patternIndex < 0` (LLM-fallback), no `VariationRejectedEvent` is fired — LLM-fallback rejections are still recorded in `ConfirmationHistoryStore` for per-principal band adjustment but don't trigger the cross-namespace rejection mechanism (which requires a structural pattern to identify what to block).

The `CrossNamespaceTransferObserver` handles rejection by: (1) looking up the rejected pattern string via `registry.schema(event.namespace(), event.templateName()).patterns().get(event.patternIndex())` — the pattern is already registered in the target template, so no §2.3 reconstruction is needed, (2) adding the pattern string to the target namespace's `:rejections` corpus, and (3) removing it from the `:transferred` corpus. The rejected pattern remains mechanically matchable (it's still in the template's pattern list), but future transfer attempts of the same pattern frame are blocked, and existing per-principal band adjustment via `ConfirmationBasedBandAdjuster` handles escalation after repeated rejections.

**Auxiliary corpus creation:** The `:transferred` and `:rejections` corpora are created on-demand by the observer via `VariationCorpusRegistry.resolveOrCreate()` using `InMemoryManagedVariationCorpus`. Unlike the base variation corpus and `:synonyms` (which are pre-registered by the JPA persistence layer for durability), the auxiliary corpora are volatile — lost on restart. For `:transferred`, this means patterns resume normal band treatment after restart (they remain in the main corpus and continue to match, but are no longer capped at CONFIRM — a reasonable default for patterns that survived restart without rejection). For `:rejections`, loss on restart means previously rejected patterns can be re-transferred — acceptable for v1; JPA-backed rejection storage is a deferred item (see §5).

**Confidence band (CONFIRM start):** Transferred patterns must start at CONFIRM band, not AUTO_EXECUTE. The observer registers the transferred pattern via `registerLearnedVariationAndPersist()` (see §2.5) AND records it in a `:transferred` corpus keyed by `namespace + ":transferred"` (canonical = template name, variation = pattern string).

A `TransferredPatternBandAdjuster` implementing `BandAdjuster` checks this corpus at the **specific matched pattern** level, not the intent level. `BandAdjuster.adjust()` receives a `BandAdjustmentContext` (see below) carrying `patternIndex`. When `patternIndex >= 0`, `TransferredPatternBandAdjuster` looks up the matched pattern string via `UnifiedTemplateRegistry.schema(namespace, intentName).patterns().get(patternIndex)` and checks if that specific pattern exists as a variation in the `:transferred` corpus. When `patternIndex < 0` (LLM-fallback resolutions), `TransferredPatternBandAdjuster` returns `baseBand` unchanged — LLM-fallback matches have no structural pattern to check. Only the specific transferred pattern is capped at CONFIRM — locally learned patterns for the same intent are unaffected.

**BandAdjuster redesign — `BandAdjustmentContext`:** The existing `BandAdjuster` interface (`adjust(ConfidenceBand, String, String, String)`) is replaced with a single-method design using a context record:

```java
public record BandAdjustmentContext(
    String principalId,
    String intentName,
    String namespace,
    int patternIndex
) {
    public BandAdjustmentContext(String principalId, String intentName, String namespace) {
        this(principalId, intentName, namespace, -1);
    }
}

@FunctionalInterface
public interface BandAdjuster {
    ConfidenceBand adjust(ConfidenceBand baseBand, BandAdjustmentContext context);

    static BandAdjuster identity() {
        return (band, ctx) -> band;
    }

    default BandAdjuster andThen(BandAdjuster after) {
        return (band, ctx) -> after.adjust(this.adjust(band, ctx), ctx);
    }
}
```

This eliminates the dual-overload design from R1-03 (`adjust(4-arg)` + `adjust(5-arg)`) which had a correctness trap: a lambda-based `andThen()` would only implement the SAM, silently bypassing the `patternIndex`-aware overload. With `BandAdjustmentContext`, there is exactly one method to override and `andThen()` is a safe lambda. `ConfirmationBasedBandAdjuster` extracts `context.principalId()`, `context.intentName()`, `context.namespace()`. `TransferredPatternBandAdjuster` additionally uses `context.patternIndex()`. Both implement the same single `adjust(ConfidenceBand, BandAdjustmentContext)` method.

**Band adjuster composition:** `BandAdjuster.andThen()` returns a lambda that chains `this.adjust()` and `after.adjust()` with the same `BandAdjustmentContext`. Wiring order: `confirmationBasedAdjuster.andThen(transferredPatternAdjuster)` — confirmation-based promotion runs first, then the transfer cap applies. After local confirmation removes the pattern from `:transferred`, the transfer cap no longer fires.

**Confirm-time `:transferred` cleanup:** When `TemplateBackedIntentFeedback.confirm()` processes a confirmation and `resolved.patternIndex() >= 0`, it checks whether the specific matched pattern (via `TemplateSchema.patterns().get(patternIndex)`) exists in the `:transferred` corpus. If so, it removes that entry — subsequent matches of the same pattern use normal band logic. When `patternIndex < 0` (LLM-fallback), no `:transferred` check is performed.

### 2.5 Persistence

The observer uses a new package-private `AdaptiveTemplateRegistry.registerLearnedVariationAndPersist(String namespaceName, String templateName, String variation)` that combines in-memory registration with FIFO-ordered corpus persistence:

1. `registerLearnedVariation()` — adds the pattern to the in-memory `TemplateDefinition`, calls `replaceOrRegister()` for immediate matching (schedules async corpus wipe via `asyncStore()`)
2. `asyncStore(() -> corpusRegistry.resolve(targetNamespace).register(templateName, Set.of(pattern)))` — submits corpus write to the same executor, AFTER the wipe

Both operations go through the same single-threaded `asyncStore()` executor, guaranteeing FIFO ordering: the wipe from `replaceOrRegister()` executes first, then the corpus write. This matches the ordering in the existing `tryRegisterVariation()` and prevents the race where a synchronous corpus write completes before the async wipe, causing the wipe to delete the just-written pattern.

The observer must NOT perform its own synchronous corpus write — `corpusRegistry.resolve(targetNamespace).register(...)` outside of `asyncStore()` would complete before the async wipe from step 1, and the wipe would remove the transferred pattern from the persistent corpus.

Each call to `registerLearnedVariationAndPersist()` triggers a full `replaceOrRegister()` cycle (NLP recompilation, embedding recomputation, cache invalidation). This is the same behaviour as the existing `tryRegisterVariation()` for locally learned variations. Cross-namespace transfers run on the `@ObservesAsync` thread pool — off the resolution hot path — so the recompilation cost is acceptable for v1. The observer processes target namespaces sequentially within a single event; with typical namespace counts (<10), the total cost is bounded. Incremental pattern registration (adding a pattern without full recompilation) is a pre-existing architectural limitation tracked separately (see §5).

On restart, `AdaptiveTemplateRegistry.register()` reloads all corpus entries including transferred patterns. The `:transferred` and `:rejections` corpora (in-memory, volatile) are NOT reloaded — patterns resume normal band treatment, and previously rejected patterns can be re-transferred. This is acceptable for v1. Origin tracking (which source namespace contributed the pattern) is not preserved in v1.

### 2.6 Deregistration Cleanup

When a namespace is deregistered, `AdaptiveTemplateRegistry.deregister()` currently cleans up base namespace and `:synonyms` entries. The `CrossNamespaceTransferObserver` must also observe namespace deregistration events and clean up the `:rejections` and `:transferred` corpus entries for the deregistered namespace.

### 2.7 Module Placement

| New type | Module | Why |
|----------|--------|-----|
| `IntentStructure` | `template-registry-api` | Value type for structural comparison — no implementation deps |
| `VariationConfirmedEvent` | `template-registry-api` | Plain record event type — no implementation deps |
| `VariationRejectedEvent` | `template-registry-api` | Plain record event type for rejection flow — no implementation deps |
| `BandAdjustmentContext` | `platform-api` | Value record carrying band adjustment parameters — same module as `BandAdjuster` |
| `CrossNamespaceTransferObserver` | `template-registry-llm` | Needs access to `AdaptiveTemplateRegistry.registerLearnedVariation()` and `VariationCorpusRegistry` — same module as the adaptive layer |
| `TransferredPatternBandAdjuster` | `intent-normaliser` | Implements `BandAdjuster`, checks `:transferred` corpus to cap band at CONFIRM for specific matched patterns |

No new modules.

## 3. What Changes

| File | Change |
|------|--------|
| `IntentResolution.Resolved` | Add `int patternIndex` field (secondary constructor with default `-1` for backward source compat). `TemplateBackedIntentNormaliser.resolveMatched()` populates from `TemplateMatch.Matched.patternIndex()`. |
| `BandAdjuster` | Replace `adjust(ConfidenceBand, String, String, String)` with `adjust(ConfidenceBand, BandAdjustmentContext)`. Add `andThen(BandAdjuster)` default method. Remains `@FunctionalInterface`. |
| `BandAdjustmentContext` (new) | Record in `platform-api`: `(String principalId, String intentName, String namespace, int patternIndex)` with secondary constructor defaulting `patternIndex` to `-1`. |
| `UnifiedTemplateRegistry` | Add `Optional<NamespaceMatchConfig> namespaceConfig(String namespaceName)` for governance config access without internal coupling. |
| `IntentFeedback` | Add `default void reject(IntentResolution.Resolved resolved, String originalText) {}`. Remains `@FunctionalInterface` (default method). |
| `VariationCorpusRegistry` | Add `default ManagedVariationCorpus resolveOrCreate(String name, Supplier<ManagedVariationCorpus> factory)` with `computeIfAbsent` semantics. `DefaultVariationCorpusRegistry` implements using `ConcurrentHashMap.computeIfAbsent()`. |
| `TemplateBackedIntentNormaliser` | Populate `IntentResolution.Resolved.patternIndex` from `TemplateMatch.Matched.patternIndex()`. |
| `TemplateBackedIntentFeedback` | Inject `Event<VariationConfirmedEvent>` and `Event<VariationRejectedEvent>`. On confirm: fire `VariationConfirmedEvent` only when `resolved.patternIndex() >= 0` (structural match); check `:transferred` cleanup only when `patternIndex >= 0`. On reject: fire `VariationRejectedEvent` only when `resolved.patternIndex() >= 0`; LLM-fallback rejections are recorded in `ConfirmationHistoryStore` only. |
| `AdaptiveTemplateRegistry` | Expose `registerLearnedVariationAndPersist(String, String, String)` as package-private — combines `registerLearnedVariation()` + FIFO-ordered `asyncStore()` corpus write. Implement `namespaceConfig()` returning `NamespaceMatchConfig` from the namespace snapshot. |
| `AdaptiveTemplateRegistry.deregister()` | Add `:rejections` and `:transferred` cleanup alongside existing `:synonyms` cleanup |
| `ReflexEvaluator.evaluateResolved()` | Construct `BandAdjustmentContext(principalId, resolved.intent().name(), namespace, resolved.patternIndex())` and call `bandAdjuster.adjust(effectiveBand, context)`. Wire composition via `confirmationBased.andThen(transferredPattern)`. |
| `ConfirmationBasedBandAdjuster` | Change signature from `adjust(ConfidenceBand, String, String, String)` to `adjust(ConfidenceBand, BandAdjustmentContext)`. Extract `principalId`, `intentName`, `namespace` from context. |

## 4. What Stays

| Code | Why |
|------|-----|
| `VariationCorpus` / `ManagedVariationCorpus` SPI | No changes — transfers use existing registration API |
| `CollisionDetector` | Reused as-is for transfer collision checking |
| `AutoPromotingIntentNormaliser` | Unaffected — it decorates `IntentNormaliser`, not `IntentFeedback` |

## 5. Not in Scope

Each deferred item is captured as a GitHub issue:

- **Origin tracking** (casehubio/platform#TBD-origin): Knowing which source namespace contributed a transferred pattern. Useful for debugging but not needed for v1 — can be added by extending `VariationEntry` with metadata fields.
- **Governed namespace transfers via governance pipeline** (casehubio/platform#TBD-governed): Governed namespaces are excluded entirely in v1. A future enhancement could route transfer candidates through the governance review pipeline instead of silently skipping.
- **Cross-language transfers** (casehubio/platform#TBD-crosslang): Structural similarity assumes shared language (tokenizer, lemmatiser). Cross-language transfer would require translation — a separate feature.
- **Transfer rate limiting** (casehubio/platform#TBD-ratelimit): No throttle on how many transfers a single confirm can trigger. With small namespace counts this is bounded; if namespace proliferation becomes an issue, add a configurable limit.
- **Incremental pattern registration** (casehubio/platform#TBD-incremental): `registerLearnedVariation()` triggers a full `replaceOrRegister()` cycle (NLP recompilation, embedding recomputation, cache invalidation, async corpus wipe). An incremental `addPattern()` method that compiles only the new pattern would reduce per-transfer cost and eliminate the async corpus wipe race condition. This is a pre-existing limitation of `AdaptiveTemplateRegistry` that cross-namespace transfers amplify.
- **Durable rejection storage** (casehubio/platform#TBD-durablerejection): The `:rejections` corpus uses `InMemoryManagedVariationCorpus` and is lost on restart. A JPA-backed implementation would make rejections persistent across restarts.
- **Token-alignment pattern reconstruction** (casehubio/platform#TBD-tokenalign): Pattern reconstruction (§2.3) uses substring replacement, which is fragile for inputs with contractions/possessives and enum-constrained captures. A token-alignment approach that reconstructs from the structural matcher's element sequence would be more robust.

## 6. Testing Strategy

| Test | Type | What it verifies |
|------|------|-----------------|
| `IntentStructure.matches()` unit tests | Unit | Element-kind sequence, verb lemma, and slot count comparison |
| `CrossNamespaceTransferObserver` unit tests | Unit | Pattern reconstruction, variable remapping, governance skip, rejection skip, collision skip, target variable constraints for collision detection |
| `Pattern reconstruction` edge cases | Unit | Longest-first replacement, multi-variable remapping, identical variable names, validation rejects incomplete reconstructions |
| `Pattern reconstruction with patternIndex` | Unit | Correct StructuralSummary selected via patternIndex, not defaulting to first pattern |
| `Rejection set` integration | Integration | Store rejection via `IntentFeedback.reject()`, verify subsequent transfer skipped, verify source namespace unaffected |
| `End-to-end transfer` | Integration | Confirm variation in namespace A, verify pattern appears in structurally similar namespace B, verify it matches input in B |
| `Governance exclusion` | Integration | Governed namespace does not receive transfers. Governance accessed via `UnifiedTemplateRegistry.namespaceConfig()`. |
| `CONFIRM band enforcement` | Integration | Transferred pattern matches at CONFIRM band, not AUTO_EXECUTE. Locally learned patterns for the same intent are unaffected. After local confirmation of the transferred pattern, it matches at normal band. |
| `TransferredPatternBandAdjuster` unit tests | Unit | Band capping for specific matched pattern only (not all patterns for intent), no capping when pattern not in `:transferred`, removal on confirmation |
| `BandAdjuster.andThen()` composition | Unit | Composition order: confirmation-based runs first, then transfer cap overrides. Transfer cap does not affect locally confirmed patterns. `andThen()` correctly propagates `BandAdjustmentContext` through the chain. |
| `patternIndex == -1` guard | Unit | LLM-fallback resolutions (`patternIndex == -1`): no `VariationConfirmedEvent` fired, no `VariationRejectedEvent` fired, no `:transferred` check, `TransferredPatternBandAdjuster` returns baseBand unchanged. |
| `registerLearnedVariationAndPersist()` ordering | Unit | Corpus write survives the `replaceOrRegister()` async wipe — both operations ordered through `asyncStore()` executor. |
| `Auxiliary corpus on-demand creation` | Unit | `:transferred` and `:rejections` corpora created via `resolveOrCreate()` on first use |
| `Deregistration cleanup` | Integration | Deregister namespace, verify `:rejections` and `:transferred` corpora cleaned up |

## References

- D1–D9 in `decisions.md` (this directory)
- `TemplateSchema.java:39-59` — `StructuralSummary`, `ElementSummary` records
- `ElementKind.java` — LITERAL, VARIABLE, CLAUSE enum
- `NamespaceMatchConfig.java` — `governance()` flag
- `UnifiedTemplateRegistry.java` — `schema()`, `schemas()`, `namespaces()` API (to gain `namespaceConfig()`)
- `BandAdjuster.java` — `@FunctionalInterface` with `adjust()`, `identity()` (redesigned to use `BandAdjustmentContext`, gains `andThen()`)
- `IntentFeedback.java` — `@FunctionalInterface` with `confirm()` (to gain default `reject()`)
- `VariationCorpusRegistry.java` — `register()`, `resolve()`, `deregister()` (to gain `resolveOrCreate()`)
- `IntentResolution.Resolved` — `intent`, `confidence`, `extractedFields` (to gain `patternIndex`)
- `TemplateMatch.Matched.patternIndex()` — source of patternIndex flow
- `TemplateBackedIntentNormaliser.java:67-82` — `resolveMatched()` (patternIndex → Resolved)
- `AdaptiveTemplateRegistry.java:660-728` — `adaptiveFallback()` (creates `TemplateMatch.Matched` with `patternIndex = -1`)
- `AdaptiveTemplateRegistry.java:165-171` — `asyncStore()` (private, single-threaded executor for FIFO corpus ordering)
- `AdaptiveTemplateRegistry.java:772-790` — `registerLearnedVariation()` (private, combined with `asyncStore` write in new `registerLearnedVariationAndPersist()`)
- `AdaptiveTemplateRegistry.java:730-759` — `tryRegisterVariation()` (dual-write pattern, governance check, collision check)
- `AdaptiveTemplateRegistry.java:199-213` — `deregister()` (cleanup pattern for `:synonyms`)
- `TemplateBackedIntentFeedback.java:36-64` — `confirm()` (event source)
- `CollisionDetector.detect()` — global collision detection (uses `sourceVariables` for test value substitution)
- `NlpTemplateCompiler.compileSegment()` — creates LITERAL and CLAUSE elements (never VARIABLE)
- `StructuralMatcher.captureClause()` — extracts field values by surface form, not lemma
- `InMemoryManagedVariationCorpus` — in `variation-corpus` module, used for volatile auxiliary corpora
- `ConfirmationBasedBandAdjuster` — existing band adjuster, chained via `andThen()` with new `TransferredPatternBandAdjuster`
- `ReflexEvaluator.evaluateResolved()` — constructs `BandAdjustmentContext` and calls `bandAdjuster.adjust()`
- casehubio/platform#1052 — IntentNormaliser epic
- `2026-12-08-intent-normaliser-design.md` — parent design spec §5 (learning loop)
