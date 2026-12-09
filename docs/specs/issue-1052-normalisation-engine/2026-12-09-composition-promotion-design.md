# Composition Promotion — Compound Intents Becoming New Atoms

Parent: casehubio/platform#1052 (Phase 3)
Depends: Phases 1–2 (#1074–#1082) — all landed on main

## 1. Problem

The IntentNormaliser pipeline resolves individual text inputs to atomic intents. Users naturally express compound actions — "check my balance and then transfer fifty pounds" — as single utterances. Today these are resolved as separate sequential resolve() calls by the caller, with no system awareness that the combination recurs or that it might be worth treating as a first-class intent.

This design adds a composition promotion pipeline: observing recurring compound intent patterns, scoring them on multiple dimensions, and promoting the most valuable ones to first-class AtomicIntents via IntentRegistry — where they become indistinguishable from manually registered intents and gain their own phrasings through VariationCorpus.

## 2. Architecture Overview

```
Caller (life, agency, governance)
  │
  │ reportSession(namespace, steps, mode)
  ▼
IntentSessionReporter (platform-api SPI)
  │
  ▼
Composition Graph (intent-normaliser)              ← tenant-scoped adjacency-list
  │                                                   with bidirectional index
  │ mechanical scoring (incremental)
  │ LLM scoring (on-demand when threshold met)
  ▼
Promotion Pipeline (intent-normaliser)
  │
  │ 1. LLM semantic boundary determination
  │ 2. Variation generation (LLM + combinatorial)
  │ 3. Validation (collision + namespace + parameter + coherence)
  │ 4. Approval gate (default: approval-required)
  ▼
IntentRegistry.register() + VariationCorpus.register()
  │
  │ collapse promoted sub-trees in parent compounds
  ▼
Cascade (depth-limited, per-step validated)
```

## 3. SPI Types (platform-api)

All types in `io.casehub.platform.api.nlp`. Zero new dependencies. Only the session reporting contract belongs here — the composition graph, candidates, and scoring are implementation types in `intent-normaliser` (§5).

### 3.1 IntentSessionReporter

```java
interface IntentSessionReporter {

    void reportSession(String namespace, List<ResolvedStep> steps, CompositionMode mode);
}
```

Callers report ordered intent sessions after resolving each step via IntentNormaliser. The reporter is the observation channel — IntentNormaliser itself stays stateless (`resolve(text, namespace)` with no context parameter). Tenant context comes from CurrentPrincipal, consistent with platform convention.

### 3.2 ResolvedStep

```java
record ResolvedStep(AtomicIntent intent, String originalText,
                    Map<String, String> extractedFields) {}
```

A single step in a reported session. Carries the resolved intent, the original user text (for variation learning), and any extracted fields. The step is the connection between what the user said and what the system understood.

### 3.3 CompositionMode

```java
enum CompositionMode { SEQUENTIAL, UNORDERED }
```

**SEQUENTIAL** — ordering is part of the intent's meaning. "Check balance then transfer" — the check must precede the transfer. Component intents form an ordered list; parameter flow between steps is semantically significant.

**UNORDERED** — components are independent. "Check balance and check credit" — both are lookups, execution order doesn't matter. The compound's value is grouping, not sequencing.

The caller decides the mode based on the session's semantics. A session may contain a mix of sequential and unordered sub-groups, reported as separate `reportSession()` calls.

## 4. Implementation Types (intent-normaliser)

All types in `io.casehub.platform.nlp.intent`. These are internal to the composition pipeline — not exposed as platform-api SPIs.

### 4.1 CompoundCandidate

```java
record CompoundCandidate(String id, String namespace, String tenancyId,
                         List<ComponentRef> components, CompositionMode mode,
                         CandidateScores scores, CandidateState state,
                         Instant firstObserved, Instant lastObserved) {}
```

A compound intent pattern observed in the composition graph. Created on the first observation, updated incrementally on subsequent observations. The id is a deterministic hash of (namespace, component names, mode) — same co-occurrence always maps to the same candidate.

### 4.2 ComponentRef

```java
record ComponentRef(String intentName, int position) {}
```

A reference to an atomic intent within a compound. Position is meaningful for SEQUENTIAL compounds (ordering), ignored for UNORDERED.

### 4.3 CandidateScores

```java
record CandidateScores(
    int frequency,
    Instant lastObserved,
    double decayedFrequency,
    double complexity,
    double parameterCompatibility,
    Double coherence,           // null until LLM-evaluated
    Double distinctiveness,     // null until LLM-evaluated
    Double confirmationRate,    // null until post-promotion data exists
    double compositeScore) {}
```

Two tiers of scoring:

**Mechanical (incremental)** — updated on every session report:
- **Frequency** — raw observation count
- **Recency / decay** — time-weighted frequency; configurable half-life (default 30 days). `decayedFrequency = Σ frequency_i × e^(-λ × age_i)`
- **Complexity** — inverse of component count. Simpler compounds (2 components) score higher than complex ones (5 components). `complexity = 1.0 / components.size()`
- **Parameter compatibility** — how cleanly component parameters compose. High when parameters are disjoint or when sequential steps share parameter names (output of step N feeds input of step N+1). Low when parameter names conflict with different implied semantics.

**LLM-scored (on-demand)** — computed when mechanical composite score crosses the evaluation threshold (`casehub.intent.composition.evaluation-threshold`, default 0.5):
- **Coherence** — can this compound be expressed naturally as a single utterance? LLM-scored 0.0–1.0. "Check balance then transfer" → high. "Check balance then set notification preferences" → low.
- **Distinctiveness** — does this compound express something meaningfully different from its components used separately? LLM-scored 0.0–1.0. High for compounds where the combination creates emergent meaning; low for incidental co-occurrence.

**Post-promotion feedback:**
- **Confirmation rate** — once promoted, how often do users confirm the promoted intent? Fed back from IntentFeedback.confirm().

LLM scores are cached with a configurable TTL (default 7 days). The composite score weights all available dimensions; null LLM dimensions are excluded from the weighted average rather than treated as zero.

### 4.4 CandidateState

```java
enum CandidateState {
    ACTIVE,     // observing and scoring
    EVALUATING, // LLM scoring in progress
    PROMOTABLE, // scores exceed promotion threshold, awaiting approval
    PROMOTED,   // promoted to AtomicIntent
    ARCHIVED,   // decayed below archival threshold
    REJECTED    // explicitly rejected by human reviewer
}
```

### 4.5 CompositionGraphStore

```java
interface CompositionGraphStore {

    void recordObservation(String namespace, String tenancyId,
                           List<ComponentRef> components, CompositionMode mode);

    Optional<CompoundCandidate> findCandidate(String id);

    List<CompoundCandidate> findByNamespace(String namespace, String tenancyId,
                                            CandidateState state, int limit);

    List<CompoundCandidate> findByComponent(String intentName, String namespace,
                                            String tenancyId);

    void updateScores(String id, CandidateScores scores);

    void updateState(String id, CandidateState state);

    CompoundCandidateStats stats(String namespace, String tenancyId);
}
```

The persistence SPI for the composition graph. `findByComponent` is the reverse index — given an atomic intent, find all compounds it appears in. This is what enables shared sub-sequence statistics.

### 4.6 CompoundCandidateStats

```java
record CompoundCandidateStats(
    int totalCandidates,
    int activeCandidates,
    int promotableCandidates,
    int promotedCount,
    int archivedCount,
    Map<String, Integer> componentFrequency) {}
```

Corpus-wide statistics. `componentFrequency` maps each atomic intent name to the number of compounds it appears in — the hub score. High-hub intents (appearing in many compounds) are common preparatory or concluding steps.

## 5. Implementation Module (intent-normaliser)

### 5.1 CompositionObserver

```java
@ApplicationScoped
class CompositionObserver implements IntentSessionReporter {

    void reportSession(String namespace, List<ResolvedStep> steps,
                       CompositionMode mode) {
        String tenancyId = currentPrincipal.tenancyId();
        List<ComponentRef> components = toComponentRefs(steps);
        graphStore.recordObservation(namespace, tenancyId, components, mode);
        mechanicalScorer.updateScores(namespace, tenancyId, components, mode);
        evaluationTrigger.checkThreshold(namespace, tenancyId, components);
    }
}
```

Receives session reports, records observations in the graph, updates mechanical scores incrementally, and checks whether any candidate has crossed the LLM evaluation threshold.

### 5.2 Mechanical Scoring

Updated on every session report. Pure computation — no LLM calls:

1. Increment frequency counter for the candidate
2. Update lastObserved timestamp
3. Recompute decayed frequency using exponential decay
4. Compute parameter compatibility from component parameter sets
5. Compute complexity as inverse component count
6. Recompute composite score from available dimensions

### 5.3 LLM Evaluation

Triggered when a candidate's mechanical composite score crosses the evaluation threshold. Dispatched asynchronously (CDI async event or virtual thread) to avoid blocking the session reporting path.

```java
@ApplicationScoped
class CompositionEvaluator {

    CompoundEvaluation evaluate(CompoundCandidate candidate) {
        String prompt = buildEvaluationPrompt(candidate);
        AgentInvocationResult result = agentProvider.invokeBlocking(
            SYSTEM_PROMPT, prompt, Duration.ofSeconds(30));
        return parseEvaluation(result.text());
    }
}
```

The LLM evaluates:
- **Coherence** — "Can this compound be expressed as a single natural-language command?"
- **Distinctiveness** — "Does this combination express something the individual intents don't?"
- **Suggested name** — What should the promoted intent be called?
- **Suggested boundary** — Should any components be dropped or the compound reshaped?

Results are cached in the candidate's scores.

### 5.4 Promotion Pipeline

Triggered when a candidate enters PROMOTABLE state (scores exceed promotion threshold) and either auto-promote is enabled for the namespace or a human approves.

```
1. LLM boundary determination
   ├─ Input: candidate components, scores, namespace context
   ├─ Output: promoted intent name, parameters, reshaped component list
   └─ The LLM can reshape — drop components, merge adjacent steps
   
2. Variation generation
   ├─ LLM: generate 5-10 natural compound phrasings
   ├─ Mechanical: combine component variations with connectors
   │   ├─ SEQUENTIAL: "then", "after", "before", "followed by"
   │   └─ UNORDERED: "and", "plus", "also", "as well as"
   └─ Collision-filter all generated variations
   
3. Validation (all four must pass)
   ├─ Collision detection: CollisionDetector.detect() on all variations
   ├─ Namespace scope: all components in same namespace
   ├─ Parameter safety: LLM evaluates semantic parameter conflicts
   └─ Coherence gate: LLM coherence score ≥ minimum threshold (default 0.7)
   
4. Approval gate
   ├─ Default: queue for human approval
   ├─ Config: casehub.intent.composition.auto-promote.<namespace>=true
   └─ If approval-required: candidate stays PROMOTABLE until approved
   
5. Registration
   ├─ IntentRegistry.register(promotedAtomicIntent)
   ├─ VariationCorpus.register(intentName, generatedVariations)
   └─ CandidateState → PROMOTED
   
6. Cascade collapse
   ├─ Find parent compounds containing promoted components (reverse index)
   ├─ Replace sub-sequence with promoted intent reference
   ├─ Re-validate each modified parent (re-enters step 3)
   ├─ Cascade depth limit: configurable, default 3
   └─ Dry-run mode: show effects before committing
```

### 5.5 Decay and Eviction

A scheduled process (`@Scheduled`, configurable interval, default daily):

1. Apply exponential decay to all active candidates' frequency scores
2. Recompute composite scores
3. Archive candidates below the archival threshold (configurable, default 0.1)
4. Enforce per-namespace cardinality limit (configurable, default 1000 active candidates) — lowest-scoring candidates are archived first
5. Archived candidates are not deleted — they retain their observation history and can be reactivated if new observations push their scores above the archival threshold

### 5.6 Shared Sub-Sequence Analysis

The reverse index (`findByComponent`) enables corpus-wide analysis without a separate data structure:

- **Component hub score** — `componentFrequency` in CompoundCandidateStats. High values indicate common preparatory/concluding steps.
- **Shared sub-sequences** — two candidates sharing a suffix (e.g., both ending with `→ notify`) are detected by intersecting the compound sets from `findByComponent("notify", ...)`.
- **Sub-tree promotion priority** — when a shared sub-sequence appears in multiple candidates, it may be more valuable to promote the sub-sequence first (as a smaller, higher-quality atom) before attempting the larger compounds. The scoring model naturally favours this: smaller compounds have higher complexity scores and shared sub-sequences have higher effective frequency.

## 6. Persistence

### 6.1 In-Memory Implementation

`@Alternative @Priority(100)` volatile `InMemoryCompositionGraphStore`. ConcurrentHashMap-backed. For testing and ephemeral installs. Data lost on restart.

### 6.2 JPA Implementation

`@ApplicationScoped` JPA `JpaCompositionGraphStore`. PostgreSQL with Flyway migrations. Tables:

- `composition_candidate` — id, namespace, tenancy_id, mode, state, scores (JSONB), first_observed, last_observed
- `composition_component` — candidate_id (FK), intent_name, position
- `composition_promotion_history` — id, candidate_id, promoted_intent_name, promoted_at, promoted_by (actor or "auto"), reshaped (boolean)

Indexes on (namespace, tenancy_id, state) and (intent_name, namespace, tenancy_id) for the reverse lookup.

### 6.3 Mutual Exclusivity

Same pattern as other platform persistence modules. Do NOT combine in-memory and JPA in the same scope.

## 7. Multi-Tenancy

Unconditional tenant isolation throughout:

- `IntentSessionReporter.reportSession()` resolves tenancy from `CurrentPrincipal.tenancyId()`
- All graph store operations are scoped to a single tenant
- Candidates, scores, and promotions are per-tenant
- One tenant's compound patterns never affect another tenant's intent namespace
- The reverse index (findByComponent) is tenant-scoped

## 8. LLM Unavailability

When no LLM is available (`NoOpAgentProvider @DefaultBean`):

1. Session reporting and mechanical scoring continue normally
2. LLM-scored dimensions (coherence, distinctiveness) remain null
3. Composite scores are computed from mechanical dimensions only
4. Promotion is blocked — requires LLM for semantic boundary, variation generation, and parameter safety
5. Candidates accumulate in ACTIVE state, ranked by mechanical scores
6. When an LLM becomes available, evaluation triggers normally for candidates above threshold

The pipeline never makes a promotion decision without an LLM — it defers, never guesses.

## 9. Configuration

| Config key | Default | Description |
|------------|---------|-------------|
| `casehub.intent.composition.enabled` | `true` | Master switch for composition observation |
| `casehub.intent.composition.evaluation-threshold` | `0.5` | Mechanical composite score that triggers LLM evaluation |
| `casehub.intent.composition.promotion-threshold` | `0.75` | Composite score (with LLM dimensions) required for PROMOTABLE state |
| `casehub.intent.composition.coherence-min` | `0.7` | Minimum LLM coherence score for validation (hard gate) |
| `casehub.intent.composition.auto-promote.<ns>` | `false` | Per-namespace auto-promotion (default: approval-required) |
| `casehub.intent.composition.decay-half-life-days` | `30` | Exponential decay half-life for frequency scores |
| `casehub.intent.composition.max-candidates` | `1000` | Per-namespace cardinality limit for active candidates |
| `casehub.intent.composition.archival-threshold` | `0.1` | Composite score below which candidates are archived |
| `casehub.intent.composition.cascade-depth-limit` | `3` | Maximum cascade depth on sub-tree collapse |
| `casehub.intent.composition.llm-score-ttl-days` | `7` | Cache TTL for LLM-scored dimensions |
| `casehub.intent.composition.decay-interval` | `24h` | Interval for the scheduled decay/eviction pass |

## 10. What Stays Where It Is

| Code | Why it stays |
|------|-------------|
| `IntentNormaliser` | Stays stateless — resolve(text, namespace) with no session context |
| `AutoPromotingIntentNormaliser` | Governs individual variation learning, not composition promotion |
| `TemplateBackedIntentFeedback` | Confirm() for individual intent feedback, not compound sessions |
| `CollisionDetector` | Reused by composition validation (§5.4 step 3), not duplicated |
| `VariationCorpus` / `VariationCorpusRegistry` | Promoted intents register variations through the existing SPI |
| `CorpusVariationGenerator` / `LlmVariationSeeder` | Design-time variation generation — composition adds runtime generation |

## 11. Not In Scope

**Cross-repo integration (Phase 4):** Wiring IntentSessionReporter into life, agency, and governance. The SPI is designed here; the callers are wired in Phase 4.

**Corpus-wide co-occurrence:** Session-scoped observation may miss patterns that span users/sessions but correlate at the namespace level. Corpus-wide statistical co-occurrence (PMI, log-likelihood ratio) is a future extension, not Phase 3.

**Conditional dependencies:** "Transfer if balance sufficient" — a conditional relationship between components. The current model (SEQUENTIAL, UNORDERED) can be extended with composition annotations without redesigning the data model.

## 12. Implementation Issues

| # | Title | Scale | Complexity |
|---|-------|-------|------------|
| platform#1083 | Design: Composition promotion (this spec) | S | Med |
| platform#1084 | Co-occurrence detection — IntentSessionReporter SPI and CompositionObserver | M | Med |
| platform#1085 | Composition validator — validation pipeline (collision + namespace + parameter + coherence) | S | Med |
| platform#1086 | Promotion pipeline — LLM boundary, variation gen, approval gate, registration, cascade | M | Med |

Dependency order: #1083 (design) → #1084 (observation) → {#1085, #1086} (validator and promotion can be parallel, but both depend on the graph being populated)

## References

- D1–D14 in `specs/issue-1083-design-composition-promotion/decisions.md`
- Phase 1–2 spec: `docs/specs/issue-1052-normalisation-engine/2026-12-08-intent-normaliser-design.md`
- `IntentNormaliser.java`, `IntentResolution.java`, `AtomicIntent.java` — existing SPI types
- `TemplateBackedIntentNormaliser.java`, `AutoPromotingIntentNormaliser.java` — existing implementation
- `TemplateBackedIntentFeedback.java` — existing confirmation feedback
- `CollisionDetector.java` — reused for variation collision checking
- `VariationCorpus.java`, `ManagedVariationCorpus.java`, `VariationCorpusRegistry.java` — variation SPIs
- `ConfidenceScore.java` — confidence band classification
- ClauseCompose (arXiv 2603.28929) — compound utterance decomposition via clause grammar
- CloSpan/BIDE — closed sub-sequence mining for shared pattern detection
- DAWG/DAFSA literature — conceptual inspiration for shared sub-expression representation
- casehubio/platform#1052 — parent epic, phase structure
