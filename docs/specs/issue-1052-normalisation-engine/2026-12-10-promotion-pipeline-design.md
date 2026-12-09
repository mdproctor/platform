# Promotion Pipeline — Register Promoted Compound Intents as Atoms

Parent: casehubio/platform#1086
Depends: Phase 3 design (#1083), Co-occurrence detection (#1084), Composition validator (#1085)

## 1. Problem

The composition pipeline observes compound intent patterns, scores them, and validates candidates for promotion. But there is no orchestrator that sequences the final promotion steps: LLM boundary determination, variation generation, validation, approval, registration, and cascade collapse. PROMOTABLE candidates sit in the graph with no path to becoming first-class AtomicIntents.

## 2. Architecture Overview

```
CompoundCandidate (PROMOTABLE)
  │
  ▼
PromotionPipeline.promote(candidateId)
  │
  │ 1. Load candidate + evaluation from graph store
  │ 2. LLM variation generation (VariationGenerator.llmGenerate)
  │ 3. Combinatorial variation generation (VariationGenerator.combinatorial)
  │ 4. Merge + deduplicate variations
  │ 5. Validate (CompositionValidator.validate)
  │    └─ Fails → return PromotionResult.validationFailed(failures)
  │ 6. Register:
  │    ├─ IntentRegistry.register(promotedAtomicIntent)
  │    ├─ VariationCorpus.register(intentName, variations)
  │    └─ PromotedIntentSourceRegistry.recordSource(...)
  │ 7. CandidateState → PROMOTED
  │ 8. Cascade collapse (depth-limited)
  │
  ▼
PromotionResult (success / validationFailed / alreadyPromoted)
```

The pipeline does NOT decide when to promote — that is the approval gate's job. The pipeline executes the mechanical promotion sequence when told to proceed.

## 3. New Types

### 3.1 PromotionPipeline

```java
public class PromotionPipeline {

    PromotionPipeline(CompositionGraphStore graphStore,
                       CompositionEvaluator evaluator,
                       VariationGenerator variationGenerator,
                       CompositionValidator validator,
                       IntentRegistry intentRegistry,
                       VariationCorpus variationCorpus,
                       PromotedIntentSourceRegistry sourceRegistry,
                       int cascadeDepthLimit);

    PromotionResult promote(String candidateId);
}
```

Constructor-injected POJO. CDI wiring in `CompositionBeans`.

The `promote()` method:
1. Loads the candidate from `graphStore.findCandidate(candidateId)`. Fails if not found or not PROMOTABLE.
2. Loads the evaluation (the candidate's LLM scores were computed by `CompositionEvaluator` during the EVALUATING → PROMOTABLE transition).
3. Uses `evaluator.evaluate()` to get the `CompoundEvaluation` (suggestedName, suggestedBoundary) if not already cached. The evaluation is the LLM's recommendation for how the promoted intent should look.
4. Generates variations via `variationGenerator.llmGenerate()` (5–10 natural phrasings) and `variationGenerator.combinatorial()` (connector-based cross-product from component variations).
5. Merges and deduplicates all variations (case-insensitive).
6. Validates via `validator.validate()`. If validation fails, returns `PromotionResult.validationFailed(failures)` and transitions candidate back to ACTIVE.
7. Checks idempotency: if `intentRegistry.resolve(suggestedName, namespace)` already exists (another tenant promoted the same compound), merge new variations via `variationCorpus.register()` and record source. Skip `intentRegistry.register()`. Return `PromotionResult.alreadyPromoted()`.
8. Registers: `IntentRegistry.register(promotedAtomicIntent)`, `variationCorpus.register(intentName, mergedVariations)`, `sourceRegistry.recordSource(...)`.
9. Transitions candidate to PROMOTED.
10. Runs cascade collapse.
11. Returns `PromotionResult.success(promotedIntentName, variationCount)`.

### 3.2 PromotionResult

```java
public sealed interface PromotionResult {
    record Success(String intentName, int variationCount, List<CascadeEffect> cascadeEffects) implements PromotionResult {}
    record ValidationFailed(List<String> failures) implements PromotionResult {}
    record AlreadyPromoted(String intentName) implements PromotionResult {}
    record NotFound(String candidateId) implements PromotionResult {}
    record NotPromotable(String candidateId, CandidateState actualState) implements PromotionResult {}
}
```

### 3.3 CascadeEffect

```java
public record CascadeEffect(String originalCandidateId, String newCandidateId,
                              List<ComponentRef> collapsedComponents, boolean archived) {}
```

Records what happened to each parent compound during cascade collapse.

### 3.4 CascadeCollapser

```java
public class CascadeCollapser {

    CascadeCollapser(CompositionGraphStore graphStore, int depthLimit);

    List<CascadeEffect> collapse(String promotedIntentName, String namespace,
                                  String tenancyId, List<ComponentRef> promotedComponents);
}
```

Separate class from the pipeline — cascade logic is complex enough to warrant its own unit.

The collapse algorithm:
1. For each component in the promoted compound, call `graphStore.findByComponent(componentName, namespace, tenancyId)` to find parent compounds.
2. For each parent compound: check if it contains the promoted components as a contiguous sub-sequence (SEQUENTIAL) or subset (UNORDERED).
3. If match: create a new candidate with the promoted sub-sequence replaced by a single `ComponentRef(promotedIntentName, position)`. Inherit the predecessor's observation count.
4. Record lineage (predecessor → successor) via the `CascadeEffect`.
5. Archive the original parent candidate.
6. Depth limit: if the new candidate itself contains other promoted intents, recursion stops at `depthLimit` (default 3).

### 3.5 Approval Gate

#### CDI Event

```java
public record CandidatePromotableEvent(String candidateId, String namespace,
                                        String tenancyId, String suggestedName,
                                        double compositeScore) {}
```

Fired when a candidate transitions to PROMOTABLE state. The `EvaluationTrigger` already manages this transition — the event is fired from `CompositionBeans` or from a new `PromotionGateObserver` that watches state transitions.

#### MCP Tool

A `CompositionPromotionApi` with `@McpDomain("composition-promotion")`:

```java
@McpDomain("composition-promotion")
public class CompositionPromotionService {

    @PlatformQuery
    List<PromotableCandidate> listPromotable(String namespace);

    @PlatformMutation
    PromotionResult approve(String candidateId);

    @PlatformMutation
    void reject(String candidateId);
}
```

`listPromotable` returns candidates in PROMOTABLE state with their scores, component names, and suggested name. `approve` calls `PromotionPipeline.promote()`. `reject` transitions the candidate to REJECTED.

Authorization: requires `AclAction.ADMIN` on the namespace resource via `AccessControlProvider`. The service checks authorization before executing.

#### Auto-Promote Config

When `casehub.intent.composition.auto-promote.<namespace>=true`, the `PromotionGateObserver` calls `PromotionPipeline.promote()` directly when a candidate enters PROMOTABLE state, bypassing the approval queue.

## 4. VariationGenerator Extension

Add to existing `VariationGenerator`:

```java
private final CompositionEvaluator.LlmInvoker llmInvoker; // nullable

public VariationGenerator(CompositionEvaluator.LlmInvoker llmInvoker) {
    this.llmInvoker = llmInvoker;
}

public VariationGenerator() {
    this(null);
}

public List<String> llmGenerate(CompoundCandidate candidate, String suggestedName) {
    if (llmInvoker == null) return List.of();
    // Prompt LLM for 5-10 natural compound phrasings
    // Parse JSON array response
    // Return generated variations
}
```

The no-arg constructor preserves backward compatibility for existing tests.

## 5. Registration

The registration step calls three targets:

1. **IntentRegistry.register()** — creates the `AtomicIntent` with the suggested name, namespace, and merged parameter set from all components.
2. **VariationCorpus.register()** — registers all generated variations (LLM + combinatorial) under the promoted intent name. Uses the corpus for the candidate's namespace via `VariationCorpusRegistry`.
3. **PromotedIntentSourceRegistry.recordSource()** — records the mapping with parameters and variations for startup recovery (§5.8 of Phase 3 spec).

Template registration (`registerPromotedTemplate` on `AdaptiveTemplateRegistry`) is blocked by #1093 and not in scope for this issue. Without it, promoted intents are registered in `IntentRegistry` and `VariationCorpus` but NOT matchable via template-based resolution. They become matchable after #1093 is implemented and `CompositionStartupRecovery` is extended to handle templates.

## 6. CDI Wiring Updates

Add to `CompositionBeans`:

```java
@Produces @ApplicationScoped
PromotionPipeline promotionPipeline(...) { ... }

@Produces @ApplicationScoped
CascadeCollapser cascadeCollapser(...) { ... }

@Produces @ApplicationScoped
CompositionPromotionService compositionPromotionService(...) { ... }
```

Update existing `VariationGenerator` producer to pass `LlmInvoker`.

## 7. Configuration

| Config key | Default | Description |
|------------|---------|-------------|
| `casehub.intent.composition.auto-promote.<ns>` | `false` | Per-namespace auto-promotion |
| `casehub.intent.composition.cascade-depth-limit` | `3` | Maximum cascade depth |

Both already defined in Phase 3 spec §9.

## 8. What's NOT in Scope

- **Template registration** — blocked by #1093 (`registerPromotedTemplate` on `AdaptiveTemplateRegistry`). Without it, promoted intents exist in IntentRegistry but are not matchable via `IntentNormaliser.resolve()`.
- **PromotableCandidate DTO** — the `listPromotable` MCP tool returns a lightweight DTO, not `CompoundCandidate` directly. This is a simple record mapping.
- **Persistence for promotion history** — `composition_promotion_history` table is a JPA concern (future JPA implementation of `CompositionGraphStore`). The in-memory store doesn't track promotion history beyond `CascadeEffect`.

## References

- Phase 3 spec §5.4: `docs/specs/issue-1052-normalisation-engine/2026-12-09-composition-promotion-design.md`
- D1–D3 in `specs/issue-1086-promotion-pipeline/decisions.md`
- `CompositionValidator.java` — validation checks (enhanced in #1085)
- `CompositionEvaluator.java` — LLM evaluation
- `VariationGenerator.java` — combinatorial generation
- `PromotedIntentSourceRegistry.java` — source tracking + startup recovery data
- `CompositionStartupRecovery.java` — restart recovery
- `CompositionGraphStore.java` — findByComponent() reverse index
- `CompositionBeans.java` — existing CDI wiring
- casehubio/platform#1086 — focal issue
- casehubio/platform#1093 — registerPromotedTemplate blocker
