# Decisions — #1132 Cross-namespace variation sharing

## D1: Structural similarity metric

**Choice:** TemplateSchema.StructuralSummary comparison
**Alternatives:**
- Verb prefix + parameter arity — brittle heuristic; "sign-up-for-newsletter" false-matches "sign-document"; multi-word verbs break single-hyphen split
- Parameter arity only — too noisy (check-balance matches cancel-appointment)
- Name pattern + param arity via TemplateSchema — StructuralSummary subsumes this
- Template embedding cosine similarity via DenseEmbedder — measures semantic proximity, not structural transferability; "schedule my appointment" and "cancel my appointment" would score high despite having incompatible verb frames
**Rationale:** `TemplateSchema.StructuralSummary` decomposes each pattern into `ElementSummary` entries carrying kind (literal/slot/verb_form), lemma, and POS tag. Two templates are structurally similar when their element-kind sequences match (same literal/slot ordering), their verb lemmas match, and their slot counts agree. This is deterministic, available through the public `UnifiedTemplateRegistry.schema()`/`schemas()` API, and captures pattern-structure transferability — which is what cross-namespace sharing requires — rather than keyword-level semantic similarity.
**Trade-offs:** Requires the NLP matching strategy to be active (StructuralSummary is populated by `NlpTemplateCompiler` and `SvoMatchingStrategy`). Templates registered without NLP compilation will have empty summaries and won't participate in cross-namespace sharing.
**Sources:** `TemplateSchema.StructuralSummary`, `TemplateSchema.ElementSummary`, `NlpTemplateCompiler.compile()`, `SvoMatchingStrategy.compileTemplate()`, `NlpTemplateRegistry.buildSchema()`, `UnifiedTemplateRegistry.schema()`
**Exploration:** quick
**Status:** revised
**Revised:** R1 — original verb-prefix + arity heuristic was brittle (R1-02), insufficient without semantic structure (R1-03), and ignored existing StructuralSummary infrastructure. Embedding-based similarity (R1-04) considered but declined — it measures semantic proximity, not structural transferability.

## D2: Transfer mechanism

**Choice:** CDI @ObservesAsync event on confirm
**Alternatives:**
- Synchronous push on confirm — adds latency to the intent resolution hot path; latency proportional to namespace count × template count
- Lazy candidate pool — check cross-namespace pool at Unresolved time; conservative but adds latency to the resolution failure path and delays availability of transferred patterns
- Background batch sync — periodic scan; decoupled but introduces eventual consistency and a scheduler
- Standalone sharing service with CDI @ObservesAsync — this IS the chosen approach (previously dismissed as "more moving parts", but @ObservesAsync is the established platform pattern)
**Rationale:** `TemplateBackedIntentFeedback.confirm()` fires a `VariationConfirmedEvent` CDI event. A `CrossNamespaceTransferObserver` observes it via `@ObservesAsync`, decoupling the feedback hot path from the cross-namespace transfer work. This follows the established platform pattern used by `CamelStreamProcessor.onEndpointRegistered()`, `DataSourceRouter.onDataSourceRegistered()`, and other reactive cross-cutting observers. The push-on-confirm directionality (vs pull-on-unresolved) is explicitly chosen: transferred patterns are available immediately for future matches rather than only when an Unresolved event triggers a pool lookup.
**Trade-offs:** @ObservesAsync runs on a managed thread pool without @RequestScoped context propagation — the observer must not inject @RequestScoped beans. Eventually consistent: a briefly delayed registration is acceptable since the source namespace just handled the input successfully.
**Sources:** `TemplateBackedIntentFeedback.confirm()`, `AutoPromotingIntentNormaliser.resolve()` (confirms confirm() is on the hot path), CDI event patterns: `CamelStreamProcessor`, `DataSourceRouter`, `McpResourceRegistryBridge`
**Exploration:** quick
**Status:** revised
**Revised:** R1 — original design incorrectly claimed confirm() was off the hot path (R1-06), dismissed @ObservesAsync without recognising it as the established platform pattern (R1-07), and left push-vs-pull directionality as an implicit choice (R1-24).

## D3: Namespace rejection tracking

**Choice:** Per-namespace rejection set keyed by templatised pattern string, stored via corpus registry convention
**Alternatives:**
- Transfer log with status — richer audit trail but heavier for a boolean decision
- Collision detector only — catches collisions but not explicit user rejections
- Extend ManagedVariationCorpus SPI with rejection concept — SPI change for a cross-cutting concern that doesn't belong in the variation corpus interface
**Rationale:** Each namespace maintains a `Set<String>` of rejected templatised patterns (e.g. "cancel my ${subscriptionId}"). The key is the pattern string after variable remapping to the target namespace — this means rejecting a pattern blocks it regardless of which source namespace proposed it, because the rejection is about the pattern's fit in the target, not its origin. Storage follows the existing corpus registry convention: `corpusRegistry.resolve(namespace + ":rejections")` — the same pattern used for synonym storage (`namespace + ":synonyms"`) in `AdaptiveTemplateRegistry`. No SPI changes to `ManagedVariationCorpus` required.
**Trade-offs:** No audit trail of when/why a rejection happened. Rejection by pattern string means the same frame from a different source is also blocked — this is intentional (the pattern doesn't fit the target regardless of source).
**Sources:** `ManagedVariationCorpus` interface (no rejection concept — confirmed), `VariationCorpusRegistry.resolve()`, `AdaptiveTemplateRegistry` synonym storage convention (`namespace + ":synonyms"`)
**Exploration:** quick
**Status:** revised
**Revised:** R1 — original did not specify key semantics for the rejection set (R1-10) and did not acknowledge that ManagedVariationCorpus lacks a rejection concept (R1-11). Corpus registry convention pattern avoids SPI changes.

## D4: Variation transformation

**Choice:** Pattern reconstruction from originalText + extractedFields with StructuralSummary-based variable remapping
**Alternatives:**
- Verbatim transfer — semantically wrong ("cancel my dentist appointment" as a variation of cancel-subscription)
- Verb-frame extraction via PatternElement types — references types from rule-language-api (the YAML admission layer), not the template matching engine which works with plain `List<String>` patterns
- Verb-frame only as LLM seed — seeds generation instead of direct registration; requires LLM calls
**Rationale:** When confirm() fires with `extractedFields = {appointmentId: "dentist appointment"}` and `originalText = "cancel my dentist appointment"`, the templatised pattern is reconstructed by replacing each extracted field value with its `${variableName}` placeholder → `"cancel my ${appointmentId}"`. Variable remapping to the target template uses `TemplateSchema.StructuralSummary` positional mapping: if the source template's first slot is `appointmentId` and the target template's first slot is `subscriptionId`, the transferred pattern becomes `"cancel my ${subscriptionId}"`. No "verb frame extraction" concept needed — the pattern already exists as a string in `TemplateDefinition.patterns` and can be equivalently reconstructed from the confirm data.
**Trade-offs:** Reconstruction from extractedFields assumes field values don't overlap in the original text. Positional slot mapping assumes structurally similar templates have slots in corresponding positions (enforced by the D1 element-kind-sequence matching).
**Sources:** `IntentResolution.Resolved.extractedFields()`, `TemplateSchema.StructuralSummary`, `TemplateSchema.ElementSummary.variableName`, `TemplateDefinition` (patterns as `List<String>`)
**Exploration:** quick
**Status:** revised
**Revised:** R1 — original "verb frame extraction" concept was redundant with existing pattern strings (R1-13), referenced types from the wrong architectural layer (R1-15, `Variation`/`PatternElement` from `rule-language-api`), and left variable name remapping unaddressed (R1-14).

## D5: Transfer destination layer

**Choice:** String-based pattern registration via registerLearnedVariation equivalent, with dual corpus+registry persistence
**Alternatives:**
- Template-level variation with PatternElement.Slot — API does not exist in `UnifiedTemplateRegistry`; `Variation`/`PatternElement` types are from `rule-language-api`, not the template matching engine
- LLM-seeded generation — feed frame to VariationGenerator for concrete variations; higher quality but requires LLM calls
- Both layers — template pattern + LLM generation; belt and suspenders but complex
- VariationCorpus only (surface-form lookup) — insufficient; patterns must also be registered in the template registry for NLP/structural matching
- TemplateRegistry only (pattern matching) — insufficient; must also persist to corpus for reload on restart
**Rationale:** `AdaptiveTemplateRegistry.registerLearnedVariation(String namespaceName, String templateName, String variation)` does exactly what cross-namespace transfer needs: takes a plain string pattern, adds it to the `TemplateDefinition`'s pattern list, and atomically calls `replaceOrRegister()`. The same dual-write pattern used by the existing adaptive layer must be followed: register the pattern string in both the template registry (for NLP matching) and the variation corpus (for persistence and reload). This method is currently private — it should be exposed as package-private or via a `VariationRegistrationService` within `template-registry-llm`.
**Trade-offs:** Exposing `registerLearnedVariation` or its equivalent creates an internal contract within `template-registry-llm`. Dual-write to corpus and registry must be atomic-enough (corpus write failure should not block registry registration).
**Sources:** `AdaptiveTemplateRegistry.registerLearnedVariation()` (private, takes String parameters), `AdaptiveTemplateRegistry.tryRegisterVariation()` (dual-write pattern: registry + corpus), `TemplateDefinition` (`List<String> patterns`), `UnifiedTemplateRegistry.replaceOrRegister()`
**Exploration:** quick
**Status:** revised
**Revised:** R1 — original referenced non-existent API (R1-17, `Variation with PatternElement.Slot` not accepted by `UnifiedTemplateRegistry`), failed to reference the existing `registerLearnedVariation` mechanism (R1-18), and conflated VariationCorpus (surface-form lookup) with TemplateRegistry (pattern matching) (R1-19).

## D6: Architecture — CDI event observer in template-registry-llm

**Choice:** CrossNamespaceTransferObserver in template-registry-llm, CDI event fired from TemplateBackedIntentFeedback
**Alternatives:**
- IntentFeedback decorator — confirm() doesn't expose patternIndex (lost between TemplateMatch.Matched and IntentResolution.Resolved), and decorating IntentFeedback has no precedent (AutoPromotingIntentNormaliser decorates IntentNormaliser, not IntentFeedback)
- VariationCorpus-level sharing layer — changes resolution hot path; mixes concerns
**Rationale:** `TemplateBackedIntentFeedback.confirm()` fires a `VariationConfirmedEvent(namespace, templateName, originalText, extractedFields)` via `jakarta.enterprise.event.Event.fireAsync()`. `CrossNamespaceTransferObserver` in `template-registry-llm` observes via `@ObservesAsync` and has direct access to `AdaptiveTemplateRegistry.registerLearnedVariation()` (same module — no cross-module coupling). The event type (`VariationConfirmedEvent`) lives in `template-registry-api` as a plain record with no implementation dependency. The observer injects `UnifiedTemplateRegistry` to query schemas for structural similarity and find target namespaces. This eliminates the coupling concern (R1-28): the intent-normaliser module fires a CDI event using an API-tier event type; the template-registry-llm module observes it.
**Trade-offs:** @ObservesAsync does not propagate @RequestScoped context. The event type in template-registry-api adds a type to the API surface. The observer lives alongside the adaptive registry, which is architecturally correct (it uses the same registration mechanism) but means cross-namespace transfer is only active when the LLM-backed adaptive registry is on the classpath.
**Sources:** `TemplateBackedIntentFeedback.confirm()`, `AutoPromotingIntentNormaliser` (decorates `IntentNormaliser`, not `IntentFeedback` — R1-21), `IntentResolution.Resolved` (no `patternIndex` — R1-22), `AdaptiveTemplateRegistry.registerLearnedVariation()`, CDI `@ObservesAsync` platform pattern
**Exploration:** quick
**Depends on:** D1 (structural similarity for target discovery), D2 (CDI event mechanism), D4 (pattern reconstruction), D5 (registration target)
**Status:** revised
**Revised:** R1 — original decorator approach was based on a misleading analogy (R1-21, AutoPromoting decorates IntentNormaliser not IntentFeedback), confirm() lacks the context needed for transfer (R1-22, no patternIndex), and created module coupling from intent-normaliser to template-registry-llm (R1-28). All three dependency chain breaks (R1-30, R1-31, R1-32) are resolved by the CDI event architecture.

## D7: Governance exclusion for cross-namespace transfers

**Choice:** Governed namespaces do not participate in automatic cross-namespace transfers
**Alternatives:**
- Governed namespaces receive transfers through governance pipeline (staged → reviewed → approved) — respects governance but adds complexity; deferred to a future iteration
- No governance check — violates the existing governance invariant established by issue #971's adaptive variation system
**Rationale:** `AdaptiveTemplateRegistry.tryRegisterVariation()` already checks `ns.config().governance()` and returns early for governed namespaces — governed namespaces do not accept auto-registered variations. Cross-namespace transfers must respect the same invariant. The `CrossNamespaceTransferObserver` checks `NamespaceMatchConfig.governance()` on each target namespace before attempting registration.
**Trade-offs:** Governed namespaces miss out on cross-namespace learning entirely. A future enhancement could route transfer candidates through the governance pipeline instead of silently skipping.
**Sources:** `AdaptiveTemplateRegistry.tryRegisterVariation()` (governance check), `NamespaceMatchConfig.governance()`, `TemplateNamespace.config()`
**Exploration:** quick (surfaced by review)
**Status:** captured

## D8: Persistence boundary for cross-namespace transfers

**Choice:** Transfers persisted via target namespace's variation corpus, following the existing adaptive layer model
**Alternatives:**
- In-memory only — lost on restart; original confirm event doesn't re-fire so transfers can't be re-learned
- Separate persistence store — new SPI; unnecessary when the existing variation corpus provides the mechanism
**Rationale:** The existing adaptive layer's `tryRegisterVariation()` follows a dual-write pattern: register the pattern in the template registry (in-memory, for immediate matching) and persist to the variation corpus (for reload on restart). Cross-namespace transfers follow the same model — the observer persists to the target namespace's corpus via `corpusRegistry.resolve(targetNamespace)`. On restart, `AdaptiveTemplateRegistry.register()` reloads all corpus entries including transferred patterns.
**Trade-offs:** Transferred patterns are indistinguishable from locally learned patterns after persistence. Origin tracking (which source namespace contributed the pattern) is not preserved — this is acceptable for the initial design.
**Sources:** `AdaptiveTemplateRegistry.register()` (corpus reload on namespace registration), `AdaptiveTemplateRegistry.tryRegisterVariation()` (dual-write pattern), `VariationCorpusRegistry`
**Exploration:** quick (surfaced by review)
**Status:** captured

## D9: Collision handling scope for cross-namespace transfers

**Choice:** Collision in target namespace skips that specific namespace/template pair only
**Alternatives:**
- Collision blocks transfer to all namespaces — overly conservative; a collision in one target is unrelated to fit in another
- Skip the variation globally (all namespaces, all templates) — same problem; collisions are namespace-local
**Rationale:** `CollisionDetector.detect()` checks whether a candidate pattern matches a different template in the target namespace's registry. A collision means the pattern is ambiguous in THAT namespace — it says nothing about other namespaces. The observer iterates target namespaces independently: collision check → skip on collision, register on clear. `CollisionDetector.detect()` uses `matchStructural()` which is already cross-namespace aware.
**Trade-offs:** Per-namespace collision checking means the observer processes each namespace independently, even if the same pattern is unambiguous in most of them. This is correct — collision is a namespace-local property.
**Sources:** `CollisionDetector.detect()`, `UnifiedTemplateRegistry.matchStructural()`
**Exploration:** quick (surfaced by review)
**Status:** captured
