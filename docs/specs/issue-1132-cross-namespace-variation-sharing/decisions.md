# Decisions — #1132 Cross-namespace variation sharing

## D1: Structural similarity metric

**Choice:** Verb prefix + parameter arity
**Alternatives:**
- Parameter arity only — broader matching but too noisy (check-balance matches cancel-appointment)
- Name pattern + param arity via TemplateSchema — richer but couples to template internals
**Rationale:** Intent names follow verb-noun convention (cancel-appointment, check-balance). Extracting the verb prefix (split on first hyphen) and comparing with parameter count captures the intuition from the issue: "cancel my X" intents are structurally similar regardless of domain.
**Trade-offs:** Verb extraction assumes consistent naming convention; intents not following verb-noun won't participate in sharing.
**Sources:** `AtomicIntent.java` (name, namespace, parameters fields), issue #1132 acceptance criteria
**Exploration:** quick
**Status:** captured

## D2: Transfer mechanism

**Choice:** Event-driven push on confirm
**Alternatives:**
- Lazy candidate pool — check cross-namespace pool at Unresolved time; conservative but adds resolution-path latency
- Background batch sync — periodic scan; decoupled but introduces eventual consistency and a scheduler
**Rationale:** When a variation is confirmed, we have all the context (the matched intent, the verb frame, the extracted fields). Pushing immediately to structurally similar intents in other namespaces is simple and leverages the existing feedback loop.
**Trade-offs:** Synchronous push during confirm adds latency proportional to namespace count; bounded and off the hot path.
**Sources:** `TemplateBackedIntentFeedback.confirm()`, `AutoPromotingIntentNormaliser` (decorator pattern)
**Exploration:** quick
**Status:** captured

## D3: Namespace rejection tracking

**Choice:** Per-namespace rejection set
**Alternatives:**
- Transfer log with status — richer audit trail but heavier for a boolean decision
- Collision detector only — catches collisions but not explicit user rejections
**Rationale:** Each namespace maintains a Set<String> of rejected transferred variations. On push, skip if already rejected. Lightweight O(1) check stored alongside the corpus.
**Trade-offs:** No audit trail of when/why a rejection happened; sufficient for the use case.
**Sources:** `ManagedVariationCorpus` interface, `VariationCorpusRegistry`
**Exploration:** quick
**Status:** captured

## D4: Variation transformation

**Choice:** Templatised transfer via verb frame extraction
**Alternatives:**
- Verbatim transfer — semantically wrong ("cancel my dentist appointment" as a variation of cancel-subscription)
- Verb-frame only as LLM seed — seeds generation instead of direct registration; requires LLM calls
**Rationale:** When "cancel my dentist appointment" matches cancel-appointment with extractedFields={appointmentId: "dentist appointment"}, the fixed frame is "cancel my {param}". Transfer the structural pattern, not the domain-specific concrete text.
**Trade-offs:** Requires verb frame extraction logic; depends on the template match providing extractedFields to identify parameter boundaries.
**Sources:** `Variation` record, `PatternElement` (Literal, Slot, VerbForm), `VariationParser`, `BindingTemplate`
**Exploration:** quick
**Status:** captured

## D5: Transfer destination layer

**Choice:** Template-level variation with PatternElement.Slot
**Alternatives:**
- LLM-seeded generation — feed frame to VariationGenerator for concrete variations; higher quality but requires LLM calls
- Both layers — template pattern + LLM generation; belt and suspenders but complex
**Rationale:** Register the verb frame as a Variation with PatternElement.Slot elements in the target namespace's TemplateRegistry. The existing pattern matching engine handles "cancel my <param:THING>" matching any fill. No LLM call needed.
**Trade-offs:** Template-level variations may be less precise than LLM-generated domain-specific concrete examples.
**Sources:** `VariationParser.parsePattern()`, `PatternElement.Slot`, `TemplateSchema`, `Variation.shapeId`
**Exploration:** quick
**Status:** captured

## D6: Architecture — IntentFeedback decorator

**Choice:** CrossNamespaceTransferDecorator wrapping IntentFeedback
**Alternatives:**
- Standalone sharing service with CDI @ObservesAsync — decoupled, async, but eventual consistency and more moving parts
- VariationCorpus-level sharing layer — conflicts with event-driven push decision; changes resolution hot path
**Rationale:** Decorator pattern proven by AutoPromotingIntentNormaliser. Hooks into the natural confirm() flow. Synchronous cost bounded — confirm() is already off the hot path and namespace counts are small.
**Trade-offs:** Synchronous during confirm; refactorable to async later if needed since decorator boundary is clean.
**Sources:** `AutoPromotingIntentNormaliser` (CDI @Decorator pattern), `TemplateBackedIntentFeedback`
**Exploration:** quick
**Depends on:** D2 (event-driven push), D4 (templatised transfer), D5 (template-level destination)
**Status:** captured
