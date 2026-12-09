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
  │ 3. Validation (collision + namespace + safety + coherence)
  │ 4. Approval gate (default: approval-required)
  ▼
Registration (three targets — all required)
  ├─ IntentRegistry.register(promotedAtomicIntent)
  ├─ VariationCorpus.register(intentName, generatedVariations)
  └─ UnifiedTemplateRegistry.replaceOrRegister(expandedNamespace)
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

`NoOpIntentSessionReporter @DefaultBean` in `platform/` silently discards sessions when `intent-normaliser` is not on the classpath. Per ARC42STORIES §2: every SPI in `platform-api/` gets a `@DefaultBean` implementation in `platform/`.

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

**SEQUENTIAL** — ordering is part of the intent's meaning. "Check balance then transfer" — the check must precede the transfer. Component intents form an ordered list. Parameter composition between steps (whether parameters are disjoint, shared, or in conflict) is validated by the LLM during promotion (§5.4 step 3).

**UNORDERED** — components are independent. "Check balance and check credit" — both are lookups, execution order doesn't matter. The compound's value is grouping, not sequencing.

The caller decides the mode based on the session's semantics. A session may contain a mix of sequential and unordered sub-groups, reported as separate `reportSession()` calls.

## 4. Implementation Types (intent-normaliser)

All types in `io.casehub.platform.nlp.intent`. These are internal to the composition pipeline — not exposed as platform-api SPIs.

### 4.1 CompoundCandidate

```java
record CompoundCandidate(String id, String namespace, String tenancyId,
                         List<ComponentRef> components, CompositionMode mode,
                         CandidateScores scores, CandidateState state,
                         int evaluationAttempts,
                         Instant firstObserved, Instant lastObserved) {}
```

A compound intent pattern observed in the composition graph. Created on the first observation, updated incrementally on subsequent observations. The id is a deterministic hash of (namespace, tenancyId, component names, mode) — same co-occurrence within the same tenant always maps to the same candidate. Including tenancyId in the hash ensures tenant isolation: two tenants observing the same compound produce separate candidates with independent scores and promotion lifecycles.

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
- **Parameter compatibility** — how cleanly component parameters compose. High when parameters are disjoint (no naming conflicts). Low when parameter names overlap — a name collision may indicate a genuine conflict (both steps expect different values for the same field) or a valid data dependency (step N's result feeds step N+1's input). The mechanical score uses name disjointness as a heuristic; the LLM evaluation (§5.3) resolves ambiguous cases semantically.

**LLM-scored (on-demand)** — computed when mechanical composite score crosses the evaluation threshold (`casehub.intent.composition.evaluation-threshold`, default 0.5):
- **Coherence** — can this compound be expressed naturally as a single utterance? LLM-scored 0.0–1.0. "Check balance then transfer" → high. "Check balance then set notification preferences" → low.
- **Distinctiveness** — does this compound express something meaningfully different from its components used separately? LLM-scored 0.0–1.0. High for compounds where the combination creates emergent meaning; low for incidental co-occurrence.

**Post-promotion feedback:**
- **Confirmation rate** — once promoted, how often do users confirm the promoted intent? Fed back via the promoted intent source registry (§5.7), which observes `IntentFeedback.confirm()` calls for promoted intents and links them to their source CompoundCandidate.

LLM scores are cached with a configurable TTL (default 7 days). The composite score weights all available dimensions; null LLM dimensions are excluded from the weighted average rather than treated as zero.

**Default composite score weights** (configurable via `casehub.intent.composition.weights.*`):

| Dimension | Weight | Rationale |
|-----------|--------|-----------|
| decayedFrequency | 0.30 | Recurrent usage is the primary promotion signal |
| complexity | 0.10 | Simpler compounds are safer to promote |
| parameterCompatibility | 0.15 | Clean parameter composition reduces runtime risk |
| coherence (LLM) | 0.25 | Must sound natural as a single utterance |
| distinctiveness (LLM) | 0.20 | Compound must add meaning beyond its parts |

Weights are normalised across available dimensions — when LLM dimensions are null, the mechanical weights are scaled proportionally to sum to 1.0.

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

**State transitions:**

| From | To | Trigger | Reversible? |
|------|----|---------|-------------|
| ACTIVE | EVALUATING | Mechanical composite score crosses `evaluation-threshold` | Yes |
| EVALUATING | ACTIVE | LLM scores return below `promotion-threshold` | Yes |
| EVALUATING | ACTIVE | Evaluation fails (timeout, error, parse failure) | Yes |
| EVALUATING | PROMOTABLE | Composite score (with LLM dims) exceeds `promotion-threshold` | Yes |
| PROMOTABLE | ACTIVE | Composite score decays below `promotion-threshold` during scheduled decay | Yes |
| PROMOTABLE | PROMOTED | Human approves or auto-promote enabled | No |
| PROMOTABLE | REJECTED | Human explicitly rejects | No |
| ACTIVE | ARCHIVED | Composite score decays below `archival-threshold` | Yes |
| ARCHIVED | ACTIVE | New observations push composite score above `archival-threshold` | Yes |

PROMOTED and REJECTED are terminal states. A rejected candidate cannot be reconsidered — if the same compound pattern should be evaluated again, the human must reset the state via admin tooling (not part of this design).

**Evaluation failure handling:** When LLM evaluation fails (timeout, `AgentTimeoutException`, parse failure, `NoOpAgentProvider` returning empty text), the candidate transitions back to ACTIVE. An `evaluationAttempts` counter on the candidate tracks consecutive failures. The evaluation trigger skips candidates where `evaluationAttempts` exceeds a configurable limit (`casehub.intent.composition.max-evaluation-attempts`, default 3). The counter resets on any successful evaluation or when the mechanical composite score changes (new observations arrive).

### 4.5 CompositionGraphStore

```java
interface CompositionGraphStore {

    String recordObservation(String namespace, String tenancyId,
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

The persistence SPI for the composition graph. `recordObservation` returns the candidate id (created or existing) so the caller can pass it directly to the scorer without recomputing the hash. `findByComponent` is the reverse index — given an atomic intent, find all compounds it appears in. This is what enables shared component analysis.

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
        String candidateId = graphStore.recordObservation(namespace, tenancyId, components, mode);
        mechanicalScorer.updateScores(candidateId);
        evaluationTrigger.checkThreshold(candidateId);
    }
}
```

Receives session reports, records observations in the graph, updates mechanical scores incrementally, and checks whether any candidate has crossed the LLM evaluation threshold. Sessions with fewer than 2 steps are silently ignored — a single intent is already atomic and recording it as a compound candidate is nonsensical.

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
   
3. Validation (all six must pass)
   ├─ Collision detection: CollisionDetector.detect() on all variations
   ├─ Namespace scope: all components in same namespace
   ├─ Parameter safety: LLM evaluates semantic parameter conflicts and
   │   dependency wiring (result of step A feeds parameter of step B)
   ├─ Coherence gate: LLM coherence score ≥ minimum threshold (default 0.7)
   ├─ Authority check: the mechanical tier has execution authority for every
   │   component intent (all components are PROMOTED or manually registered;
   │   none are LLM-only unresolved intents)
   └─ Boundedness check: LLM evaluates whether the composition creates
       unbounded side effects ("transfer all then close account" is unbounded;
       "transfer £50 then notify" is bounded)
   
4. Approval gate
   ├─ Default: queue for human approval (cross-tenant impact — see §7)
   ├─ Authorization: requires AclAction.ADMIN on the namespace resource
   │   via AccessControlProvider. Composition promotion is an administrative
   │   operation on the namespace — no new AclAction value needed.
   │   The approval surface must present: candidate components, scores,
   │   the cross-tenant impact statement ("this intent will be matchable
   │   for all tenants in namespace X"), and generated variations for review.
   ├─ Config: casehub.intent.composition.auto-promote.<namespace>=true
   │   (bypasses approval gate entirely — namespace admin responsibility)
   └─ If approval-required: candidate stays PROMOTABLE until approved
   
5. Registration (idempotent — safe for concurrent cross-tenant promotion)
   ├─ Check IntentRegistry.resolve(intentName, namespace):
   │   ├─ EXISTS: intent already promoted by another tenant's candidate.
   │   │   Merge new variations into existing TemplateDefinition via
   │   │   replaceOrRegister(). Skip IntentRegistry.register().
   │   │   PromotedIntentSourceRegistry keeps the original source (no overwrite).
   │   └─ NOT EXISTS: full registration path:
   │       ├─ IntentRegistry.register(promotedAtomicIntent)
   │       ├─ Build TemplateDefinition with generated variations as patterns,
   │       │   add to target TemplateNamespace, register via
   │       │   UnifiedTemplateRegistry.replaceOrRegister(expandedNamespace)
   │       └─ Record promoted intent source in PromotedIntentSourceRegistry (§5.7)
   ├─ VariationCorpus.register(intentName, generatedVariations) — always
   │   (merge-safe: new variations are added to the existing set)
   └─ CandidateState → PROMOTED
   
6. Cascade collapse
   ├─ Find parent compounds containing promoted components (reverse index)
   ├─ Replace sub-sequence with promoted intent reference
   ├─ Create a NEW candidate with the collapsed component list,
   │   inheriting the predecessor's observation count (not scores —
   │   the composition is semantically different after collapse)
   ├─ Record lineage in composition_promotion_history
   │   (predecessor_id → successor_id)
   ├─ Archive the original parent candidate
   ├─ Re-validate each new candidate (re-enters step 3)
   ├─ Cascade depth limit: configurable, default 3
   └─ Dry-run mode: show effects before committing
```

The validation checks align with the epic's (#1052) four safety boundary conditions: unambiguous dependency wiring (parameter safety), bounded composition (boundedness check), no unvalidated parameters (parameter safety), and mechanical authority for every step (authority check).

### 5.5 Decay and Eviction

A scheduled process (`@Scheduled`, configurable interval, default daily):

1. Apply exponential decay to all non-terminal candidates' frequency scores (ACTIVE, EVALUATING, PROMOTABLE — not PROMOTED, REJECTED, or ARCHIVED)
2. Recompute composite scores
3. Archive candidates below the archival threshold (configurable, default 0.1)
4. Enforce per-namespace cardinality limit (configurable, default 1000 active candidates) — lowest-scoring candidates are archived first
5. Archived candidates are not deleted — they retain their observation history and can be reactivated if new observations push their scores above the archival threshold

### 5.6 Shared Component Analysis

The reverse index (`findByComponent`) enables corpus-wide analysis without a separate data structure:

- **Component hub score** — `componentFrequency` in CompoundCandidateStats. High values indicate common preparatory/concluding steps.
- **Shared component detection** — two candidates containing the same component (e.g., both containing `notify`) are detected by intersecting the compound sets from `findByComponent("notify", ...)`. This finds candidates with shared membership, not shared ordered sub-sequences — identifying common suffixes or prefixes requires comparing the ordered component lists of the matched candidates.
- **Promotion priority heuristic** — when a component appears in many candidates (high hub score), it may be more valuable to promote smaller compounds containing it first (as higher-quality atoms) before attempting larger compounds. The scoring model naturally favours this: smaller compounds have higher complexity scores and high-hub components have higher effective frequency across candidates.

### 5.7 Post-Promotion Feedback Loop

After promotion, the promoted compound becomes an ordinary AtomicIntent. `IntentFeedback.confirm()` sees just an intent name — there is no inherent link back to the CompoundCandidate.

```java
@ApplicationScoped
class PromotedIntentSourceRegistry {

    void recordSource(String promotedIntentName, String namespace, String candidateId);

    Optional<String> candidateIdFor(String intentName, String namespace);
}
```

The composition pipeline registers each promoted intent's source candidate at promotion time (§5.4 step 5). An observer on `IntentFeedback.confirm()` checks whether the confirmed intent has a source candidate and, if so, updates the candidate's `confirmationRate` in the composition graph.

Persistence: the mapping is stored in `composition_promoted_intent_source` (§6.2). The table is small (one row per promoted intent) and append-only after promotion.

### 5.8 Startup Recovery

Promoted intent templates are registered in `UnifiedTemplateRegistry` at promotion time (§5.4 step 5) but `UnifiedTemplateRegistry` is an in-memory data structure rebuilt from design-time YAML on each restart. Promoted intents have no YAML definition — without a startup recovery mechanism, they are unmatchable after every application restart.

The existing Phase 1–2 learning loop self-heals: when a previously-learned phrasing arrives, the LLM re-resolves it, auto-promotion triggers, and the variation is re-registered. But promoted compound intents have NO self-healing path — candidates are in terminal PROMOTED state, the promotion pipeline won't run again, and the LLM can't resolve a compound utterance without a template to match against.

**API requirement:** `UnifiedTemplateRegistry` has no public method to add a single template to an existing namespace. `register()` throws `IllegalArgumentException` on duplicate namespace names. `getNamespaceFromSnapshot()` is `protected` on `InMemoryTemplateRegistry`, inaccessible from outside the class hierarchy. The existing internal workaround (`registerLearnedVariation()` on `AdaptiveTemplateRegistry`) uses `protected` access to get-expand-replace.

The composition pipeline requires a new public method on `AdaptiveTemplateRegistry`:

```java
public void registerPromotedTemplate(String namespaceName, TemplateDefinition template) {
    TemplateNamespace ns = getNamespaceFromSnapshot(namespaceName);
    if (ns == null) return;
    Map<String, TemplateDefinition> expanded = new LinkedHashMap<>(ns.templates());
    expanded.put(template.name(), template);
    TemplateNamespace expandedNs = new TemplateNamespace(
        ns.name(), expanded, ns.language(), ns.version(), ns.config());
    snapshotReplaceNamespace(namespaceName, expandedNs);
    compileAndStore(expandedNs);
    computeTemplateEmbeddings(expandedNs);
}
```

This follows the same get-expand-replace pattern as `registerLearnedVariation()` but (a) can CREATE a new template, not just expand an existing one, and (b) uses `snapshotReplaceNamespace()` instead of `replaceOrRegister()` to avoid triggering the async VariationCorpus clearing. The method is on the implementation class (`AdaptiveTemplateRegistry` in `template-registry-llm`), not the SPI — no `UnifiedTemplateRegistry` interface change needed. The composition pipeline in `intent-normaliser` already depends on `template-registry-llm`.

**Self-contained recovery data:** The recovery hook reads variation data from `composition_promoted_intent_source`, NOT from VariationCorpus. `AdaptiveTemplateRegistry.replaceOrRegister()` asynchronously clears VariationCorpus entries for the namespace — so variations registered at promotion time may be absent from VariationCorpus on subsequent restarts. Storing the generated variations directly in `composition_promoted_intent_source` makes recovery entirely self-contained.

**Recovery hook** — `CompositionStartupRecovery @Startup @ApplicationScoped`:

```
1. Read all promoted intents from composition_promoted_intent_source
   (promoted_intent_name, namespace, parameters, variations)
2. For each, build a TemplateDefinition with the stored variations
   as patterns and the stored parameters as variables
3. Call adaptiveTemplateRegistry.registerPromotedTemplate(
       namespaceName, templateDefinition)
4. Register the AtomicIntent in IntentRegistry
```

**Ordering:** This hook runs AFTER `AdaptiveTemplateRegistry.register()` has processed all design-time namespaces. The `@Startup` annotation with `@Priority(APPLICATION + 200)` ensures correct sequencing after namespace registration but before consumers start resolving.

**Persistence requirement:** `composition_promoted_intent_source` (§6.2) stores `parameters` (`JSONB`, `Set<String>`) and `variations` (`JSONB`, `List<String>`) alongside the source mapping. Without these, the startup hook cannot reconstruct the `AtomicIntent` or `TemplateDefinition`.

## 6. Persistence

### 6.1 In-Memory Implementation

`@Alternative @Priority(100)` volatile `InMemoryCompositionGraphStore`. ConcurrentHashMap-backed. For testing and ephemeral installs. Data lost on restart.

### 6.2 JPA Implementation

`@ApplicationScoped` JPA `JpaCompositionGraphStore`. PostgreSQL with Flyway migrations. Tables:

- `composition_candidate` — id, namespace, tenancy_id, mode, state, scores (JSONB), first_observed, last_observed
- `composition_component` — candidate_id (FK), intent_name, position
- `composition_promotion_history` — id, candidate_id, promoted_intent_name, promoted_at, promoted_by (actor or "auto"), reshaped (boolean), predecessor_id (nullable — for cascade-collapsed candidates)
- `composition_promoted_intent_source` — promoted_intent_name, namespace, candidate_id (FK), parameters (JSONB, `Set<String>`), variations (JSONB, `List<String>`) — maps promoted intents back to their source candidate for confirmation rate feedback (§5.7) and provides self-contained data for startup recovery (§5.8). Variations are stored here rather than read from VariationCorpus at recovery time because `AdaptiveTemplateRegistry.replaceOrRegister()` asynchronously clears VariationCorpus entries

Indexes on (namespace, tenancy_id, state) and (intent_name, namespace, tenancy_id) for the reverse lookup. Unique index on (promoted_intent_name, namespace) in `composition_promoted_intent_source`.

### 6.3 Mutual Exclusivity

Same pattern as other platform persistence modules. Do NOT combine in-memory and JPA in the same scope.

## 7. Multi-Tenancy

Tenant isolation is unconditional for the **observation and scoring pipeline**:

- `IntentSessionReporter.reportSession()` resolves tenancy from `CurrentPrincipal.tenancyId()`
- All graph store operations are scoped to a single tenant
- Candidates, scores, and promotion decisions are per-tenant
- The reverse index (findByComponent) is tenant-scoped
- Two tenants observing the same compound produce separate candidates (tenancyId is part of the candidate id hash — §4.1)

The **registration targets** are namespace-global, not tenant-scoped — by design:

- `IntentRegistry` indexes intents by (name, namespace) — intents are semantic concepts shared across tenants
- `VariationCorpus` indexes phrasings by canonical name — linguistic patterns are tenant-agnostic
- `UnifiedTemplateRegistry` indexes templates by namespace — the matching cascade is shared

This means that when tenant A's compound is promoted, the resulting AtomicIntent becomes matchable for ALL tenants in that namespace. This is intentional: a "check-balance-then-transfer" intent is semantically identical regardless of which tenant's users first triggered enough observations. The approval gate (§5.4 step 4, default: approval-required) is the safety net — promotion is a namespace-level decision with cross-tenant impact, so it defaults to human approval rather than auto-promote.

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
| `casehub.intent.composition.max-evaluation-attempts` | `3` | Consecutive LLM evaluation failures before skipping candidate |
| `casehub.intent.composition.weights.decayed-frequency` | `0.30` | Composite score weight for decayed frequency |
| `casehub.intent.composition.weights.complexity` | `0.10` | Composite score weight for complexity |
| `casehub.intent.composition.weights.parameter-compatibility` | `0.15` | Composite score weight for parameter compatibility |
| `casehub.intent.composition.weights.coherence` | `0.25` | Composite score weight for LLM coherence |
| `casehub.intent.composition.weights.distinctiveness` | `0.20` | Composite score weight for LLM distinctiveness |

## 10. What Stays Where It Is

| Code | Why it stays |
|------|-------------|
| `IntentNormaliser` | Stays stateless — resolve(text, namespace) with no session context |
| `AutoPromotingIntentNormaliser` | Governs individual variation learning, not composition promotion |
| `TemplateBackedIntentFeedback` | Confirm() for individual intent feedback, not compound sessions |
| `CollisionDetector` | Reused by composition validation (§5.4 step 3), not duplicated |
| `VariationCorpus` / `VariationCorpusRegistry` | Promoted intents register variations through the existing SPI |
| `CorpusVariationGenerator` / `LlmVariationSeeder` | Design-time variation generation — composition adds runtime generation |

**Caller contract for promoted intents:** After promotion, promoted intents are matchable via `IntentNormaliser.resolve()` only when the caller submits the FULL compound utterance. Callers that split compound utterances before resolving will match individual components, not the promoted compound. The Phase 4 integration (§11) must establish the following caller pattern: submit the full utterance to `IntentNormaliser.resolve()` first; if the result is `Unresolved` or `OutOfScope`, then split and resolve components individually. This "try compound first, then split" strategy is the mechanism by which promoted intents produce value.

## 11. Not In Scope

**Cross-repo integration (Phase 4):** Wiring IntentSessionReporter into life, agency, and governance. The SPI is designed here; the callers are wired in Phase 4. The caller contract for promoted intents (§10) must be established during Phase 4 integration.

**Corpus-wide co-occurrence (platform#1091):** Session-scoped observation may miss patterns that span users/sessions but correlate at the namespace level. Corpus-wide statistical co-occurrence (PMI, log-likelihood ratio) is a future extension, not Phase 3.

**Conditional dependencies (platform#1092):** "Transfer if balance sufficient" — a conditional relationship between components. The current model (SEQUENTIAL, UNORDERED) can be extended with composition annotations without redesigning the data model.

**Design decision — session reporting vs co-occurrence mining:** This design uses explicit session reporting (callers report ordered intent sessions) rather than automatic co-occurrence mining from IntentNormaliser usage logs. Session reporting is preferred because: (1) it captures ordering and mode (SEQUENTIAL vs UNORDERED), which usage logs do not; (2) it makes the observation channel explicit and auditable; (3) it avoids mining noise from temporally adjacent but semantically unrelated resolve() calls. Automatic co-occurrence mining (CloSpan/BIDE sequence mining) is deferred to platform#1091 as a complementary observation source.

## 12. Implementation Issues

| # | Title | Scale | Complexity |
|---|-------|-------|------------|
| platform#1083 | Design: Composition promotion (this spec) | S | Med |
| platform#1084 | Co-occurrence detection — IntentSessionReporter SPI and CompositionObserver | M | Med |
| platform#1085 | Composition validator — validation pipeline (collision + namespace + parameter + coherence) | S | Med |
| platform#1086 | Promotion pipeline — LLM boundary, variation gen, approval gate, registration, cascade | M | Med |

Dependency order: #1083 (design) → #1084 (observation) → {#1085, #1086} (validator and promotion can be parallel, but both depend on the graph being populated)

## References

- D1–D14 in `docs/specs/issue-1052-normalisation-engine/decisions.md`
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
