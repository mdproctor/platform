# Compositional Utterance Decomposition — Decisions

Parent spec: `2026-12-13-compositional-utterance-decomposition-design.md`

## D1: Composed as sealed hierarchy permit

`Composed` is a fifth epistemic state (Known-plural) on `IntentResolution`, not a wrapper or external type. This keeps exhaustive pattern matching intact and forces every consumer to handle the new state at compile time.

Alternative considered: a wrapper type outside the sealed hierarchy. Rejected because it would bypass the compiler's exhaustiveness check and silently fall through at existing switch sites.

## D2: ClauseResolution carries full IntentResolution

Each clause can be `Resolved`, `Ambiguous`, `Unresolved`, or `OutOfScope`, enabling partial match expression within a single `Composed` result. `Composed` itself is rejected at construction time — nesting is semantically invalid and enforced by the compact constructor.

## D3: CDI decorator pattern

Decomposition wraps the normaliser via `@Decorator` rather than being a pipeline stage or replacement. This preserves the existing normaliser's contract and makes decomposition transparently layerable. The decorator sits inside the auto-promoter (higher `@Priority` value) so per-clause resolutions bypass auto-confirmation.

## D4: Two-tier decomposition (syntactic + LLM)

Syntactic splitting handles obvious conjunction-based cases cheaply (no external calls). LLM fallback handles ellipsis, implicit structure, and ambiguous boundaries. This minimizes LLM calls while maintaining coverage for complex cases.

## D5: Strict syntactic / partial LLM validation

Syntactic splits require all clauses to resolve — a bad split produces fragments, not intents, so fragments indicate the split itself was wrong. LLM splits allow partial resolution — the LLM understood the structure correctly, so an unresolved clause genuinely doesn't match any registered intent. `Ambiguous` clauses pass syntactic validation (the clause matched real intents — the split is structurally valid).

## D6: Conservative band escalation with Ambiguous fallthrough

The composed decision escalates to the most conservative band across all clauses. A single ESCALATE clause kills the entire composition. `Ambiguous` clauses cause the entire composition to fall through — the system cannot autonomously execute when a clause's intent is undetermined.

## D7: Existing stores for per-clause learning

Clause variations feed into the existing `VariationCorpus` via `confirmComposed()`. No new stores needed. The `CompositionObserver` receives composed utterances as co-occurrence signals through the existing `reportSession()` interface, mapped via `Composed` → `List<ResolvedStep>`.

## D8: Decomposer inside auto-promoter (decorator priority)

The decomposer decorator sits at `APPLICATION + 200` (inside the auto-promoter at `APPLICATION + 100`). Per-clause resolutions bypass auto-confirmation. Composed results are confirmed through `confirmComposed()` on the auto-promoter's outer layer, only when ALL clauses are `Resolved` and all are within the auto-execute confidence band. Partially-resolved compositions are never auto-confirmed — they wait for explicit caller action.

## D9: Per-clause namespace in composed evaluation

`evaluateComposed` extracts each clause's namespace from `resolved.intent().namespace()` rather than accepting a single namespace parameter. This is essential for cross-namespace compositions where clauses from different namespaces carry different tool mappings, parameter schemas, calibration states, and band adjustments.

## D10: LlmClauseDecomposer is @RequestScoped

The LLM decomposer is `@RequestScoped` with an internal text-keyed cache. The `@RequestScoped` lifecycle (not `@Dependent` or `@ApplicationScoped`) is correct because: (a) clause boundaries must be consistent across namespace iterations within a single request, requiring a per-request cache; (b) the cache must not leak across requests, ruling out `@ApplicationScoped`; (c) `@Dependent` would create per-injection-point instances with no shared cache, defeating the purpose.
