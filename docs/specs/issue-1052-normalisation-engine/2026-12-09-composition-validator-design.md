# Composition Validator — Safety Boundary Checking

Parent: casehubio/platform#1085
Depends: Phase 3 design (#1083), Co-occurrence detection (#1084)

## 1. Problem

`CompositionValidator` currently implements 3 of the 6 validation checks specified in the Phase 3 design (§5.4 step 3): component registration, coherence gate, and collision detection. The remaining 3 checks require LLM access (parameter safety, boundedness) and a refinement of the authority check. The validator also lacks CDI wiring — it is a plain POJO instantiated manually in tests.

## 2. Existing State

```java
public class CompositionValidator {
    // Constructor: IntentRegistry, UnifiedTemplateRegistry, double minCoherence
    // validate(CompoundCandidate, CompoundEvaluation, List<String> variations) → ValidationResult
    //   1. checkComponentsRegistered — verifies all components exist in IntentRegistry
    //   2. checkCoherence — evaluation.coherence() ≥ minCoherence
    //   3. checkCollisions — CollisionDetector.detect() on variations
}
```

## 3. Changes

### 3.1 New Constructor Parameter

Add `CompositionEvaluator.LlmInvoker llmInvoker` (nullable). When null, LLM-assisted checks fail with "LLM unavailable" — the pipeline never makes a promotion decision without an LLM (§8 of Phase 3 spec).

### 3.2 Parameter Safety Check (LLM-assisted)

Resolves each component's `AtomicIntent` from `IntentRegistry` to get parameter sets. Builds an LLM prompt asking:

- Do any components have parameter name conflicts (same name, different semantics)?
- For SEQUENTIAL compounds: does any step's output need to feed another step's input (dependency wiring)?
- Are all parameters disjoint, shared, or in conflict?

Returns JSON: `{"safe": true/false, "reason": "..."}`. Failure adds the reason to `ValidationResult.failures()`.

### 3.3 Boundedness Check (LLM-assisted)

Builds an LLM prompt asking whether the composition creates unbounded side effects. Examples from spec: "transfer all then close account" is unbounded; "transfer £50 then notify" is bounded.

Returns JSON: `{"bounded": true/false, "reason": "..."}`. Failure adds the reason to `ValidationResult.failures()`.

### 3.4 Authority Check (no change needed)

The existing `checkComponentsRegistered` verifies all components exist in `IntentRegistry.resolve()`. Since `IntentRegistry` only contains explicitly registered intents (PROMOTED or manually registered), not LLM-only unresolved intents, the current check already satisfies the spec's authority requirement. No change needed.

### 3.5 CDI Wiring

A `@Produces @ApplicationScoped` method in a configuration bean creates the `CompositionValidator` with:
- `IntentRegistry` — injected
- `UnifiedTemplateRegistry` — injected (as `AdaptiveTemplateRegistry` since that's what `intent-normaliser` depends on)
- `minCoherence` — from `@ConfigProperty(name = "casehub.intent.composition.coherence-min", defaultValue = "0.7")`
- `LlmInvoker` — adapted from `AgentProvider.invokeBlocking()`

### 3.6 Validation Order

All six checks run, collecting all failures (not short-circuiting):

1. Component registration (namespace scope + authority) — mechanical
2. Coherence gate — mechanical (from `CompoundEvaluation`)
3. Collision detection — mechanical (via `CollisionDetector`)
4. Parameter safety — LLM-assisted
5. Boundedness — LLM-assisted

LLM checks run after mechanical checks to avoid unnecessary LLM calls when mechanical checks already fail. If `llmInvoker` is null, checks 4–5 add "LLM unavailable" failures.

## 4. Test Plan

- Existing tests continue to pass (no breaking changes)
- Parameter safety: test with conflicting parameters, disjoint parameters, dependency wiring
- Boundedness: test with bounded and unbounded compositions
- LLM unavailable: test that null LlmInvoker produces appropriate failures
- LLM parse failure: test that malformed LLM response produces appropriate failure
- CDI integration: test that the producer creates a correctly-wired validator

## References

- Phase 3 design spec §5.4 step 3: `docs/specs/issue-1052-normalisation-engine/2026-12-09-composition-promotion-design.md`
- D1 in `specs/issue-1085-composition-validator/decisions.md`
- `CompositionValidator.java` — existing implementation
- `CompositionEvaluator.java` — LlmInvoker pattern
- `CollisionDetector.java` — reused for collision checking
