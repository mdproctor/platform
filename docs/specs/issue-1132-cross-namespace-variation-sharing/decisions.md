# Decisions — #1132 Cross-namespace variation sharing

## D1: Structural similarity metric

**Choice:** TemplateSchema.StructuralSummary comparison
**Alternatives:**
- Verb prefix + parameter arity — brittle heuristic; "sign-up-for-newsletter" false-matches "sign-document"; multi-word verbs break single-hyphen split
- Parameter arity only — too noisy (check-balance matches cancel-appointment)
- Name pattern + param arity via TemplateSchema — StructuralSummary subsumes this
- Template embedding cosine similarity via DenseEmbedder — measures semantic proximity, not structural transferability; "schedule my appointment" and "cancel my appointment" would score high despite having incompatible verb frames
**Rationale:** `TemplateSchema.StructuralSummary` decomposes each pattern into `ElementSummary` entries carrying kind (`ElementKind`: LITERAL, CLAUSE, VARIABLE), lemma, and POS tag. `NlpTemplateCompiler.compileSegment()` compiles `${variable}` patterns as CLAUSE elements and literal tokens as LITERAL elements. Two templates are structurally similar when their element-kind sequences match (same LITERAL/CLAUSE/VARIABLE ordering), their verb lemmas match (ElementSummary entries where `pos` starts with "VB"), and their CLAUSE+VARIABLE counts agree. Each template may have multiple StructuralSummaries (one per pattern); pairwise comparison across source and target summaries is used — ANY matching pair is sufficient, and the transfer applies to the specific matching source pattern. `ElementSummary` does not carry optionality (the `optional` flag on `StructuralMatcher.Element` is not propagated), so summaries include all elements including those from optional `[...]` segments — comparison is against the full element sequence, which is conservative. This is deterministic, available through the public `UnifiedTemplateRegistry.schema()`/`schemas()` API, and captures pattern-structure transferability — which is what cross-namespace sharing requires — rather than keyword-level semantic similarity.
**Trade-offs:** Requires the NLP matching strategy to be active (StructuralSummary is populated by `NlpTemplateCompiler` and `SvoMatchingStrategy`). Templates registered without NLP compilation will have empty summaries and won't participate in cross-namespace sharing. Patterns with optional segments produce longer element sequences that may not match simpler patterns — this is conservative and correct (optional richness is not transferable without further analysis).
**Sources:** `TemplateSchema.StructuralSummary`, `TemplateSchema.ElementSummary`, `ElementKind` (LITERAL, VARIABLE, CLAUSE), `NlpTemplateCompiler.compile()`, `StructuralMatcher.compileSegment()`, `SvoMatchingStrategy.compileTemplate()`, `NlpTemplateRegistry.buildSchema()`, `UnifiedTemplateRegistry.schema()`
**Exploration:** quick
**Status:** revised
**Revised:** R1 — original verb-prefix + arity heuristic was brittle (R1-02), insufficient without semantic structure (R1-03), and ignored existing StructuralSummary infrastructure. Embedding-based similarity (R1-04) considered but declined — it measures semantic proximity, not structural transferability. R2 — corrected element kind terminology from "literal/slot/verb_form" to actual `ElementKind` enum values LITERAL/CLAUSE/VARIABLE (R2-02); specified matching criteria for multiple summaries, optionality handling, and verb identification (R2-03).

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
**Trade-offs:** No audit trail of when/why a rejection happened. Rejection by pattern string means the same frame from a different source is also blocked — this is intentional (the pattern doesn't fit the target regardless of source). The `:rejections` suffix is not covered by `AdaptiveTemplateRegistry.deregister()` (which cleans up base and `:synonyms` only) — the `CrossNamespaceTransferObserver` must observe namespace deregistration events and clean up its own `:rejections` corpus entries, following the same CDI event observation pattern used for the transfer itself.
**Sources:** `ManagedVariationCorpus` interface (no rejection concept — confirmed), `VariationCorpusRegistry.resolve()`, `AdaptiveTemplateRegistry` synonym storage convention (`namespace + ":synonyms"`), `AdaptiveTemplateRegistry.deregister()` (cleans base + `:synonyms` only)
**Exploration:** quick
**Status:** revised
**Revised:** R1 — original did not specify key semantics for the rejection set (R1-10) and did not acknowledge that ManagedVariationCorpus lacks a rejection concept (R1-11). Corpus registry convention pattern avoids SPI changes. R2 — added deregistration cleanup responsibility for `:rejections` suffix (R2-06).

## D4: Variation transformation

**Choice:** Pattern reconstruction from originalText + extractedFields with StructuralSummary-based variable remapping
**Alternatives:**
- Verbatim transfer — semantically wrong ("cancel my dentist appointment" as a variation of cancel-subscription)
- Verb-frame extraction via PatternElement types — references types from rule-language-api (the YAML admission layer), not the template matching engine which works with plain `List<String>` patterns
- Verb-frame only as LLM seed — seeds generation instead of direct registration; requires LLM calls
**Rationale:** When confirm() fires with `extractedFields = {appointmentId: "dentist appointment"}` and `originalText = "cancel my dentist appointment"`, the templatised pattern is reconstructed by replacing each extracted field value with its `${variableName}` placeholder → `"cancel my ${appointmentId}"`. Replacement order for multi-field templates: replace extracted field values in decreasing order of value length (longest first) to prevent substring ambiguity — e.g., given extractedFields = {a: "my account", b: "account balance"}, "account balance" (13 chars) is replaced before "my account" (10 chars). Variable remapping to the target template uses `TemplateSchema.StructuralSummary` positional mapping: if the source template's first CLAUSE/VARIABLE element is `appointmentId` and the target template's first CLAUSE/VARIABLE element is `subscriptionId`, the transferred pattern becomes `"cancel my ${subscriptionId}"`. No "verb frame extraction" concept needed — the pattern already exists as a string in `TemplateDefinition.patterns` and can be equivalently reconstructed from the confirm data.
**Trade-offs:** Longest-first replacement handles most substring conflicts but cannot resolve fully overlapping field values (e.g., both fields extract the exact same substring). Positional slot mapping assumes structurally similar templates have slots in corresponding positions (enforced by the D1 element-kind-sequence matching).
**Sources:** `IntentResolution.Resolved.extractedFields()`, `TemplateSchema.StructuralSummary`, `TemplateSchema.ElementSummary.variableName`, `TemplateDefinition` (patterns as `List<String>`)
**Exploration:** quick
**Status:** revised
**Revised:** R1 — original "verb frame extraction" concept was redundant with existing pattern strings (R1-13), referenced types from the wrong architectural layer (R1-15, `Variation`/`PatternElement` from `rule-language-api`), and left variable name remapping unaddressed (R1-14). R2 — specified longest-first replacement ordering for multi-field pattern reconstruction (R2-05).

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

**Choice:** Global collision detection per transfer candidate, skip the specific target namespace/template pair on collision
**Alternatives:**
- Namespace-scoped collision detection via `matchStructural(namespaceName, testInput)` — would detect only within-namespace ambiguity, missing cross-namespace collisions where the transferred pattern matches an unrelated template in a third namespace
- Collision blocks transfer to all namespaces — overly conservative; a collision for one target is unrelated to fit in another
- Skip the variation globally (all namespaces, all templates) — same problem
**Rationale:** `CollisionDetector.detect()` calls `registry.matchStructural(testInput)` — the GLOBAL overload without namespace scope (verified: `CollisionDetector.java` line 29). This is intentional and consistent with the existing adaptive layer: `AdaptiveTemplateRegistry.tryRegisterVariation()` uses the same global collision check for locally learned variations. Global checking is correct because a variation registered in target namespace T2 becomes matchable globally — if it also matches template T3 in namespace N3, the registration would create ambiguity beyond the target namespace. The observer iterates candidate target namespaces independently: for each target, it constructs the remapped pattern, runs `CollisionDetector.detect()` with the target namespace/template as "self" (excluded from collision), and skips registration on collision. A collision for one target does not block other targets.
**Trade-offs:** Global collision detection is more conservative than namespace-scoped — a pattern that is unambiguous within the target namespace may still be blocked if it collides with a template in a third namespace. This matches the existing adaptive layer's behaviour and prevents cross-namespace ambiguity.
**Sources:** `CollisionDetector.detect()` (uses global `matchStructural(testInput)`), `AdaptiveTemplateRegistry.tryRegisterVariation()` (same global check for local variations), `UnifiedTemplateRegistry.matchStructural(String)` (global), `UnifiedTemplateRegistry.matchStructural(String, String)` (namespace-scoped — exists but not used by CollisionDetector)
**Exploration:** quick (surfaced by review)
**Status:** revised
**Revised:** R2 — original D9 incorrectly claimed "collision is a namespace-local property" when `CollisionDetector.detect()` uses global `matchStructural()` (R1-27, R2-04). Updated to reflect the actual global collision detection scope, consistent with the existing adaptive layer's behaviour.
