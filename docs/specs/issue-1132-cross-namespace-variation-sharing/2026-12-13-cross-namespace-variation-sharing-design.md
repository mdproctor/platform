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

### 2.2 Event Flow

```
TemplateBackedIntentFeedback.confirm()
  │
  ├─ collision detection (existing)
  ├─ variation registration in source namespace (existing)
  │
  └─ Event.fireAsync(VariationConfirmedEvent)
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
                 └─ register via registerLearnedVariation + corpus persist
```

The event type lives in `template-registry-api` as a plain record:

```java
public record VariationConfirmedEvent(
    String namespace,
    String templateName,
    String originalText,
    Map<String, String> extractedFields
) {}
```

The observer lives in `template-registry-llm` alongside `AdaptiveTemplateRegistry`, giving it direct access to `registerLearnedVariation()` and the existing dual-write pattern.

### 2.3 Pattern Reconstruction and Variable Remapping

Given `originalText = "cancel my dentist appointment"` and `extractedFields = {appointmentId: "dentist appointment"}`:

**Step 1 — Reconstruct templatised pattern:**
Replace each extracted field value with its `${variableName}` placeholder. When multiple fields exist, replace in decreasing order of value length (longest first) to prevent substring ambiguity.

Result: `"cancel my ${appointmentId}"`

**Step 2 — Remap variables to target template:**
Use `StructuralSummary` positional mapping. The source template's CLAUSE/VARIABLE elements are paired positionally with the target template's CLAUSE/VARIABLE elements. If the source's first variable element has `variableName = "appointmentId"` and the target's first variable element has `variableName = "subscriptionId"`, the transferred pattern replaces `${appointmentId}` with `${subscriptionId}`.

Result: `"cancel my ${subscriptionId}"` registered in the target namespace.

**Edge case — identical variable names:** If source and target happen to use the same variable names, the remapped pattern is identical to the reconstructed pattern. No special handling needed.

**Edge case — multiple variables:** Each variable is remapped independently by position. The element-kind-sequence match (from §2.1) guarantees the same number of CLAUSE/VARIABLE elements in both templates.

### 2.4 Safety Boundaries

**Governance exclusion (D7):** Governed namespaces do not participate in automatic transfers. `AdaptiveTemplateRegistry.tryRegisterVariation()` already checks `ns.config().governance()` — the observer applies the same check on each target namespace via `TemplateNamespace.config().governance()`.

**Collision detection (D9):** Each transfer candidate is checked via `CollisionDetector.detect()` using the global `matchStructural(input)` overload — consistent with the existing adaptive layer. A collision for one target does not block other targets. The collision test uses the remapped pattern with variable placeholders stripped (the same `computeHypothesis()` transformation the adaptive layer uses for NLI hypotheses).

**Rejection set (D3):** Per-namespace `Set<String>` of rejected templatised patterns, stored via `corpusRegistry.resolve(namespace + ":rejections")`. The key is the remapped pattern string — rejecting a pattern blocks it regardless of which source namespace proposed it. The observer checks the rejection set before collision detection (cheaper check first).

**Confidence band (CONFIRM start):** Transferred patterns must start at CONFIRM band, not AUTO_EXECUTE. The observer registers the transferred pattern via `registerLearnedVariation()` (for immediate mechanical matching) AND records it in a `:transferred` corpus keyed by `namespace + ":transferred"` (canonical = template name, variation = pattern string). A `TransferredPatternBandAdjuster` implementing `BandAdjuster` checks this corpus: if the resolved intent name exists as a canonical in the namespace's `:transferred` corpus, the adjuster caps the band at CONFIRM regardless of mechanical match score. When `TemplateBackedIntentFeedback.confirm()` processes a confirmation for a template that has `:transferred` entries, it removes the confirmed entry — subsequent matches use normal band logic and may graduate to AUTO_EXECUTE through the existing `ConfirmationBasedBandAdjuster`.

### 2.5 Persistence

Follows the existing adaptive layer dual-write pattern:

1. `registerLearnedVariation()` — adds the pattern to the in-memory `TemplateDefinition`, calls `replaceOrRegister()` for immediate matching
2. `corpusRegistry.resolve(targetNamespace).register(templateName, Set.of(pattern))` — persists to the variation corpus for reload on restart

On restart, `AdaptiveTemplateRegistry.register()` reloads all corpus entries including transferred patterns. The `:transferred` corpus is also reloaded — unconfirmed transferred patterns continue to be capped at CONFIRM band after restart. Origin tracking (which source namespace contributed the pattern) is not preserved in v1.

### 2.6 Deregistration Cleanup

When a namespace is deregistered, `AdaptiveTemplateRegistry.deregister()` currently cleans up base namespace and `:synonyms` entries. The `CrossNamespaceTransferObserver` must also observe namespace deregistration events and clean up the `:rejections` and `:transferred` corpus entries for the deregistered namespace.

### 2.7 Module Placement

| New type | Module | Why |
|----------|--------|-----|
| `IntentStructure` | `template-registry-api` | Value type for structural comparison — no implementation deps |
| `VariationConfirmedEvent` | `template-registry-api` | Plain record event type — no implementation deps |
| `CrossNamespaceTransferObserver` | `template-registry-llm` | Needs access to `AdaptiveTemplateRegistry.registerLearnedVariation()` and `VariationCorpusRegistry` — same module as the adaptive layer |
| `TransferredPatternBandAdjuster` | `intent-normaliser` | Implements `BandAdjuster`, checks `:transferred` corpus to cap band at CONFIRM |

No new modules. No SPI changes to `VariationCorpus`, `ManagedVariationCorpus`, or `IntentFeedback`.

## 3. What Changes

| File | Change |
|------|--------|
| `TemplateBackedIntentFeedback` | Inject `Event<VariationConfirmedEvent>`, fire async after successful registration. On confirm, check `:transferred` corpus and remove confirmed entries. |
| `AdaptiveTemplateRegistry` | Expose `registerLearnedVariation()` as package-private (currently private) |
| `AdaptiveTemplateRegistry.deregister()` | Add `:rejections` and `:transferred` cleanup alongside existing `:synonyms` cleanup |
| `ReflexEvaluator` or band adjustment composition | Wire `TransferredPatternBandAdjuster` into the band adjuster chain |

## 4. What Stays

| Code | Why |
|------|-----|
| `VariationCorpus` / `ManagedVariationCorpus` SPI | No changes — transfers use existing registration API |
| `IntentFeedback` interface | No changes — the event is an implementation detail of `TemplateBackedIntentFeedback` |
| `CollisionDetector` | Reused as-is for transfer collision checking |
| `AutoPromotingIntentNormaliser` | Unaffected — it decorates `IntentNormaliser`, not `IntentFeedback` |

## 5. Not in Scope

- **Origin tracking:** Knowing which source namespace contributed a transferred pattern. Useful for debugging but not needed for v1 — can be added by extending `VariationEntry` with metadata fields.
- **Governed namespace transfers via governance pipeline:** Governed namespaces are excluded entirely in v1. A future enhancement could route transfer candidates through the governance review pipeline instead of silently skipping.
- **Cross-language transfers:** Structural similarity assumes shared language (tokenizer, lemmatiser). Cross-language transfer would require translation — a separate feature.
- **Transfer rate limiting:** No throttle on how many transfers a single confirm can trigger. With small namespace counts this is bounded; if namespace proliferation becomes an issue, add a configurable limit.

## 6. Testing Strategy

| Test | Type | What it verifies |
|------|------|-----------------|
| `IntentStructure.matches()` unit tests | Unit | Element-kind sequence, verb lemma, and slot count comparison |
| `CrossNamespaceTransferObserver` unit tests | Unit | Pattern reconstruction, variable remapping, governance skip, rejection skip, collision skip |
| `Pattern reconstruction` edge cases | Unit | Longest-first replacement, multi-variable remapping, identical variable names |
| `Rejection set` integration | Integration | Store rejection, verify subsequent transfer skipped, verify source namespace unaffected |
| `End-to-end transfer` | Integration | Confirm variation in namespace A, verify pattern appears in structurally similar namespace B, verify it matches input in B |
| `Governance exclusion` | Integration | Governed namespace does not receive transfers |
| `CONFIRM band enforcement` | Integration | Transferred pattern matches at CONFIRM band, not AUTO_EXECUTE. After local confirmation, matches at normal band. |
| `TransferredPatternBandAdjuster` unit tests | Unit | Band capping when `:transferred` entries exist, no capping when empty, removal on confirmation |
| `Deregistration cleanup` | Integration | Deregister namespace, verify `:rejections` and `:transferred` corpora cleaned up |

## References

- D1–D9 in `decisions.md` (this directory)
- `TemplateSchema.java:39-59` — `StructuralSummary`, `ElementSummary` records
- `ElementKind.java` — LITERAL, VARIABLE, CLAUSE enum
- `NamespaceMatchConfig.java` — `governance()` flag
- `AdaptiveTemplateRegistry.java:772-790` — `registerLearnedVariation()` (private, to be exposed package-private)
- `AdaptiveTemplateRegistry.java:730-759` — `tryRegisterVariation()` (dual-write pattern, governance check, collision check)
- `AdaptiveTemplateRegistry.java:199-213` — `deregister()` (cleanup pattern for `:synonyms`)
- `TemplateBackedIntentFeedback.java:36-64` — `confirm()` (event source)
- `CollisionDetector.detect()` — global collision detection
- `IntentResolution.Resolved.extractedFields()` — parameter values for pattern reconstruction
- casehubio/platform#1052 — IntentNormaliser epic
- `2026-12-08-intent-normaliser-design.md` — parent design spec §5 (learning loop)
