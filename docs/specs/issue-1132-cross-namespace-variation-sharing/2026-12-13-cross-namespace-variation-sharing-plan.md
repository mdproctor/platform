# Cross-Namespace Variation Sharing Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use
> subagent-driven-development (recommended) or executing-plans to
> implement this plan task-by-task. Each task follows TDD
> (test-driven-development) and uses ide-tooling for structural
> editing. Steps use checkbox (`- [ ]`) syntax for tracking.

**Spec:** `docs/specs/issue-1132-cross-namespace-variation-sharing/2026-12-13-cross-namespace-variation-sharing-design.md`
**Focal issue:** #1132 — Cross-namespace variation sharing
**Issue group:** #1132

**Goal:** When a variation is confirmed in one namespace, transfer the templatised pattern to structurally similar intents in other namespaces at CONFIRM band.

**Architecture:** CDI `@ObservesAsync` event observer in `template-registry-llm` receives `VariationConfirmedEvent` fired from `TemplateBackedIntentFeedback.confirm()`. The observer finds structurally similar templates across namespaces using `TemplateSchema.StructuralSummary`, reconstructs the pattern with variable remapping, and registers it via `AdaptiveTemplateRegistry.registerLearnedVariationAndPersist()`. A `TransferredPatternBandAdjuster` caps transferred patterns at CONFIRM band until locally confirmed.

**Tech Stack:** Java 21, Quarkus 3.39.3, CDI events, `template-registry-api`, `template-registry-llm`, `intent-normaliser`, `platform-api`

## Global Constraints

- `platform-api` must remain zero-dependency — no Quarkus, no JPA, no casehubio imports
- `template-registry-api` has no CDI/Quarkus dependencies — event types are plain records
- All new SPIs in `platform-api` get `@DefaultBean` implementations
- Tests follow TDD: write failing test → verify fail → implement → verify pass → commit
- Use IntelliJ MCP (`ide_insert_member`, `ide_replace_member`, `ide_find_references`) for structural edits

---

## Batch 1: API Foundation — SPI types and interface changes

After this batch: all new types and interface changes compile, existing tests pass, no behaviour changes yet.

### Task 1: BandAdjustmentContext and BandAdjuster redesign

**Files:**
- Create: `platform-api/src/main/java/io/casehub/platform/api/nlp/BandAdjustmentContext.java`
- Modify: `platform-api/src/main/java/io/casehub/platform/api/nlp/BandAdjuster.java`
- Modify: `intent-normaliser/src/main/java/io/casehub/platform/nlp/intent/ConfirmationBasedBandAdjuster.java`
- Modify: `intent-normaliser/src/main/java/io/casehub/platform/nlp/intent/ReflexEvaluator.java:113-136`
- Modify: `intent-normaliser/src/test/java/io/casehub/platform/nlp/intent/ConfirmationBasedBandAdjusterTest.java`
- Modify: `intent-normaliser/src/test/java/io/casehub/platform/nlp/intent/ReflexEvaluatorTest.java`
- Modify: `intent-normaliser/src/test/java/io/casehub/platform/nlp/intent/ReflexEvaluatorBandAdjusterTest.java`

**Interfaces:**
- Produces: `BandAdjustmentContext(String principalId, String intentName, String namespace, int patternIndex)` with secondary constructor defaulting `patternIndex` to `-1`
- Produces: `BandAdjuster.adjust(ConfidenceBand baseBand, BandAdjustmentContext context)` — single method, `@FunctionalInterface`
- Produces: `BandAdjuster.andThen(BandAdjuster after)` — default method for composition

- [ ] **Step 1: Write BandAdjustmentContext record**

```java
package io.casehub.platform.api.nlp;

import java.util.Objects;

public record BandAdjustmentContext(
    String principalId,
    String intentName,
    String namespace,
    int patternIndex
) {
    public BandAdjustmentContext {
        Objects.requireNonNull(principalId, "principalId");
        Objects.requireNonNull(intentName, "intentName");
        Objects.requireNonNull(namespace, "namespace");
    }

    public BandAdjustmentContext(String principalId, String intentName, String namespace) {
        this(principalId, intentName, namespace, -1);
    }
}
```

- [ ] **Step 2: Update BandAdjuster interface**

Replace the existing `adjust(ConfidenceBand, String, String, String)` method with `adjust(ConfidenceBand, BandAdjustmentContext)`. Add `andThen()` default method:

```java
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

- [ ] **Step 3: Update ConfirmationBasedBandAdjuster to new signature**

Change method signature from `adjust(ConfidenceBand, String, String, String)` to `adjust(ConfidenceBand, BandAdjustmentContext)`. Extract fields from context:

```java
@Override
public ConfidenceBand adjust(ConfidenceBand baseBand, BandAdjustmentContext context) {
    var config     = configByNamespace.apply(context.namespace());
    int windowSize = Math.max(config.promotionThreshold(), config.escalationThreshold());
    List<ConfirmationRecord> decisions = historyStore.lastDecisions(
            context.principalId(), context.intentName(), context.namespace(), windowSize);
    // ... rest unchanged, just replace principalId/intentName/namespace references
    // with context.principalId()/context.intentName()/context.namespace()
}
```

- [ ] **Step 4: Update ReflexEvaluator.evaluateResolved() call site**

Change line 127-128 from:
```java
effectiveBand = bandAdjuster.adjust(
        effectiveBand, principalId, resolved.intent().name(), namespace);
```
to:
```java
effectiveBand = bandAdjuster.adjust(
        effectiveBand, new BandAdjustmentContext(principalId, resolved.intent().name(), namespace));
```

Note: `patternIndex` will be added in Task 2 when `IntentResolution.Resolved` gains the field.

- [ ] **Step 5: Use `ide_find_references` to find all BandAdjuster callers**

Search for all callers of the old `adjust(ConfidenceBand, String, String, String)` and update each one. Also update all test files that construct `BandAdjuster` lambdas or call `adjust()` directly.

- [ ] **Step 6: Run tests to verify existing behaviour preserved**

Run: `mvn -pl platform-api,intent-normaliser test --batch-mode`
Expected: All existing tests pass with new context-based signatures.

- [ ] **Step 7: Commit**

```
feat(api): redesign BandAdjuster with BandAdjustmentContext

Replace 4-arg adjust() with single BandAdjustmentContext record.
Add andThen() for safe composition. Prepares for patternIndex-aware
band adjustment in cross-namespace transfer.

Refs #1132
```

### Task 2: patternIndex flow through IntentResolution.Resolved

**Files:**
- Modify: `platform-api/src/main/java/io/casehub/platform/api/nlp/IntentResolution.java:21-29` (Resolved record)
- Modify: `intent-normaliser/src/main/java/io/casehub/platform/nlp/intent/TemplateBackedIntentNormaliser.java:64-89` (resolveMatched)
- Modify: `intent-normaliser/src/main/java/io/casehub/platform/nlp/intent/ReflexEvaluator.java:127-128` (pass patternIndex to context)
- Test: `intent-normaliser/src/test/java/io/casehub/platform/nlp/intent/TemplateBackedIntentNormaliserTest.java`

**Interfaces:**
- Consumes: `TemplateMatch.Matched.patternIndex()` (existing, returns `int`)
- Produces: `IntentResolution.Resolved.patternIndex()` — new field, `-1` for LLM-fallback

- [ ] **Step 1: Write failing test for patternIndex in Resolved**

Add test to `TemplateBackedIntentNormaliserTest` that verifies `patternIndex` is populated from the matched template:

```java
@Test
void resolve_populatesPatternIndexFromMatch() {
    // Set up registry to return a Matched with patternIndex = 2
    // Resolve text
    // Assert resolved.patternIndex() == 2
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -pl intent-normaliser test -Dtest=TemplateBackedIntentNormaliserTest#resolve_populatesPatternIndexFromMatch --batch-mode`
Expected: Compilation error — `patternIndex()` does not exist on Resolved.

- [ ] **Step 3: Add patternIndex to IntentResolution.Resolved**

```java
record Resolved(AtomicIntent intent, ConfidenceScore confidence,
                Map<String, String> extractedFields, int patternIndex) implements IntentResolution {

    public Resolved {
        Objects.requireNonNull(intent, "intent");
        Objects.requireNonNull(confidence, "confidence");
        extractedFields = extractedFields == null ? Map.of() : Map.copyOf(extractedFields);
    }

    public Resolved(AtomicIntent intent, ConfidenceScore confidence,
                    Map<String, String> extractedFields) {
        this(intent, confidence, extractedFields, -1);
    }
}
```

- [ ] **Step 4: Use `ide_find_references` on Resolved constructor to update all callers**

The existing 3-arg constructor preserves backward compat. Find callers of Resolved that need patternIndex and update them — specifically `TemplateBackedIntentNormaliser.resolveMatched()` to pass `best.patternIndex()`.

- [ ] **Step 5: Populate patternIndex in resolveMatched()**

In `TemplateBackedIntentNormaliser.resolveMatched()`, pass `best.patternIndex()` to the Resolved constructor:

```java
return new IntentResolution.Resolved(
        toIntent(best.templateName(), namespace, best.fields().keySet()),
        ConfidenceScore.of(best.score(), state.autoThreshold(), state.confirmThreshold()),
        best.fields(),
        best.patternIndex());
```

For the Ambiguous branch, each candidate gets its patternIndex from the competing CandidateTrace — but CandidateTrace doesn't directly carry patternIndex. Use the existing `c.score()` matching to identify patternIndex, or default to `-1` for ambiguous candidates.

- [ ] **Step 6: Pass patternIndex through to BandAdjustmentContext**

In `ReflexEvaluator.evaluateResolved()`, update the BandAdjustmentContext construction:

```java
effectiveBand = bandAdjuster.adjust(
        effectiveBand, new BandAdjustmentContext(
                principalId, resolved.intent().name(), namespace, resolved.patternIndex()));
```

- [ ] **Step 7: Run test to verify it passes**

Run: `mvn -pl platform-api,intent-normaliser test --batch-mode`
Expected: All tests pass.

- [ ] **Step 8: Commit**

```
feat(api): add patternIndex to IntentResolution.Resolved

Flows from TemplateMatch.Matched.patternIndex() through the resolution
to BandAdjustmentContext. Required for pattern-level band capping in
cross-namespace transfers. Secondary constructor defaults to -1 for
backward source compatibility.

Refs #1132
```

### Task 3: IntentStructure, VariationConfirmedEvent, and interface additions

**Files:**
- Create: `template-registry-api/src/main/java/io/casehub/template/registry/IntentStructure.java`
- Create: `template-registry-api/src/main/java/io/casehub/template/registry/VariationConfirmedEvent.java`
- Create: `template-registry-api/src/main/java/io/casehub/template/registry/VariationRejectedEvent.java`
- Modify: `template-registry-api/src/main/java/io/casehub/template/registry/UnifiedTemplateRegistry.java` (add `namespaceConfig()`)
- Modify: `platform-api/src/main/java/io/casehub/platform/api/nlp/IntentFeedback.java` (add `reject()` default)
- Modify: `platform-api/src/main/java/io/casehub/platform/api/nlp/VariationCorpusRegistry.java` (add `resolveOrCreate()`)
- Modify: `variation-corpus/src/main/java/io/casehub/platform/nlp/DefaultVariationCorpusRegistry.java` (implement `resolveOrCreate()`)
- Test: `template-registry-api/src/test/java/io/casehub/template/registry/IntentStructureTest.java`
- Test: `variation-corpus/src/test/java/io/casehub/platform/nlp/DefaultVariationCorpusRegistryTest.java`

**Interfaces:**
- Consumes: `TemplateSchema.StructuralSummary`, `ElementSummary`, `ElementKind`
- Produces: `IntentStructure(List<ElementKind>, List<String>, int)` with `of(StructuralSummary)` and `matches(IntentStructure)`
- Produces: `VariationConfirmedEvent(String namespace, String templateName, int patternIndex, String originalText, Map<String, String> extractedFields)`
- Produces: `VariationRejectedEvent(String namespace, String templateName, int patternIndex, String originalText)`
- Produces: `UnifiedTemplateRegistry.namespaceConfig(String namespaceName) → Optional<NamespaceMatchConfig>`
- Produces: `IntentFeedback.reject(Resolved, String)` — default no-op
- Produces: `VariationCorpusRegistry.resolveOrCreate(String, Supplier<ManagedVariationCorpus>) → ManagedVariationCorpus`

- [ ] **Step 1: Write IntentStructure test**

```java
@Test
void of_extractsElementKindsVerbsAndSlotCount() {
    var summary = new TemplateSchema.StructuralSummary("cancel my ${appointmentId}", List.of(
        new TemplateSchema.ElementSummary("LITERAL", "cancel", "cancel", "VB", null),
        new TemplateSchema.ElementSummary("LITERAL", "my", "my", "PRP$", null),
        new TemplateSchema.ElementSummary("CLAUSE", "appointmentId", null, null, "appointmentId")
    ));
    IntentStructure structure = IntentStructure.of(summary);
    assertEquals(List.of(ElementKind.LITERAL, ElementKind.LITERAL, ElementKind.CLAUSE), structure.elementKinds());
    assertEquals(List.of("cancel"), structure.verbLemmas());
    assertEquals(1, structure.slotCount());
}

@Test
void matches_returnsTrueForStructurallySimilar() {
    // source: "cancel my ${appointmentId}"
    // target: "cancel my ${subscriptionId}"
    // Same element-kind sequence, same verb, same slot count
    assertTrue(source.matches(target));
}

@Test
void matches_returnsFalseForDifferentVerb() {
    // "cancel my ${x}" vs "book my ${x}"
    assertFalse(cancelStructure.matches(bookStructure));
}

@Test
void matches_returnsFalseForDifferentArity() {
    // 1-slot vs 2-slot
    assertFalse(oneSlot.matches(twoSlot));
}
```

- [ ] **Step 2: Run test to verify it fails**

Expected: Compilation error — `IntentStructure` does not exist.

- [ ] **Step 3: Implement IntentStructure**

```java
package io.casehub.template.registry;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public record IntentStructure(
    List<ElementKind> elementKinds,
    List<String> verbLemmas,
    int slotCount
) {
    public IntentStructure {
        elementKinds = List.copyOf(elementKinds);
        verbLemmas = List.copyOf(verbLemmas);
    }

    public static IntentStructure of(TemplateSchema.StructuralSummary summary) {
        Objects.requireNonNull(summary, "summary");
        List<ElementKind> kinds = new ArrayList<>();
        List<String> verbs = new ArrayList<>();
        int slots = 0;
        for (var e : summary.elements()) {
            ElementKind kind = ElementKind.valueOf(e.kind());
            kinds.add(kind);
            if (e.pos() != null && e.pos().startsWith("VB") && e.lemma() != null) {
                verbs.add(e.lemma());
            }
            if (kind == ElementKind.CLAUSE || kind == ElementKind.VARIABLE) {
                slots++;
            }
        }
        return new IntentStructure(kinds, verbs, slots);
    }

    public boolean matches(IntentStructure other) {
        return elementKinds.equals(other.elementKinds)
            && verbLemmas.equals(other.verbLemmas)
            && slotCount == other.slotCount;
    }
}
```

- [ ] **Step 4: Run IntentStructure tests to verify pass**

Run: `mvn -pl template-registry-api test -Dtest=IntentStructureTest --batch-mode`

- [ ] **Step 5: Create VariationConfirmedEvent and VariationRejectedEvent**

```java
package io.casehub.template.registry;

import java.util.Map;
import java.util.Objects;

public record VariationConfirmedEvent(
    String namespace,
    String templateName,
    int patternIndex,
    String originalText,
    Map<String, String> extractedFields
) {
    public VariationConfirmedEvent {
        Objects.requireNonNull(namespace);
        Objects.requireNonNull(templateName);
        Objects.requireNonNull(originalText);
        extractedFields = extractedFields != null ? Map.copyOf(extractedFields) : Map.of();
    }
}
```

```java
package io.casehub.template.registry;

import java.util.Objects;

public record VariationRejectedEvent(
    String namespace,
    String templateName,
    int patternIndex,
    String originalText
) {
    public VariationRejectedEvent {
        Objects.requireNonNull(namespace);
        Objects.requireNonNull(templateName);
        Objects.requireNonNull(originalText);
    }
}
```

- [ ] **Step 6: Add namespaceConfig() to UnifiedTemplateRegistry**

```java
default Optional<NamespaceMatchConfig> namespaceConfig(String namespaceName) {
    return Optional.empty();
}
```

- [ ] **Step 7: Add reject() default to IntentFeedback**

```java
default void reject(IntentResolution.Resolved resolved, String originalText) {}
```

- [ ] **Step 8: Add resolveOrCreate() to VariationCorpusRegistry and implement in DefaultVariationCorpusRegistry**

Add to `VariationCorpusRegistry`:
```java
default ManagedVariationCorpus resolveOrCreate(String name,
        java.util.function.Supplier<ManagedVariationCorpus> factory) {
    return resolve(name).orElseGet(() -> {
        ManagedVariationCorpus corpus = factory.get();
        register(name, corpus);
        return corpus;
    });
}
```

Override in `DefaultVariationCorpusRegistry` using `ConcurrentHashMap.computeIfAbsent()`:
```java
@Override
public ManagedVariationCorpus resolveOrCreate(String name,
        java.util.function.Supplier<ManagedVariationCorpus> factory) {
    return corpora.computeIfAbsent(name, k -> factory.get());
}
```

- [ ] **Step 9: Write test for resolveOrCreate()**

```java
@Test
void resolveOrCreate_createsOnFirstCall() {
    var corpus = registry.resolveOrCreate("test:transferred", InMemoryManagedVariationCorpus::new);
    assertNotNull(corpus);
    assertTrue(registry.resolve("test:transferred").isPresent());
}

@Test
void resolveOrCreate_returnsSameOnSecondCall() {
    var first = registry.resolveOrCreate("test:transferred", InMemoryManagedVariationCorpus::new);
    var second = registry.resolveOrCreate("test:transferred", InMemoryManagedVariationCorpus::new);
    assertSame(first, second);
}
```

- [ ] **Step 10: Run all tests**

Run: `mvn -pl platform-api,template-registry-api,variation-corpus test --batch-mode`
Expected: All tests pass.

- [ ] **Step 11: Commit**

```
feat(api): add IntentStructure, event types, and interface extensions

IntentStructure compares StructuralSummary entries for cross-namespace
structural similarity. VariationConfirmedEvent/VariationRejectedEvent
are CDI event records. UnifiedTemplateRegistry gains namespaceConfig(),
IntentFeedback gains reject(), VariationCorpusRegistry gains
resolveOrCreate().

Refs #1132
```

---

## Batch 2: Transfer Observer — the core mechanism

After this batch: confirming a variation in one namespace registers templatised patterns in structurally similar templates in other namespaces.

### Task 4: VariationConfirmedEvent firing from TemplateBackedIntentFeedback

**Files:**
- Modify: `intent-normaliser/src/main/java/io/casehub/platform/nlp/intent/TemplateBackedIntentFeedback.java`
- Test: `intent-normaliser/src/test/java/io/casehub/platform/nlp/intent/TemplateBackedIntentFeedbackTest.java`

**Interfaces:**
- Consumes: `VariationConfirmedEvent(namespace, templateName, patternIndex, originalText, extractedFields)`, `IntentResolution.Resolved.patternIndex()`
- Produces: CDI `Event.fireAsync(VariationConfirmedEvent)` on successful confirm when `patternIndex >= 0`

- [ ] **Step 1: Write failing test — event fired on structural confirm**

```java
@Test
void confirm_firesVariationConfirmedEventForStructuralMatch() {
    // resolved with patternIndex = 1
    // confirm succeeds (no collision)
    // verify event.fireAsync() called with correct VariationConfirmedEvent
}

@Test
void confirm_doesNotFireEventForLlmFallback() {
    // resolved with patternIndex = -1 (LLM fallback)
    // confirm succeeds
    // verify event.fireAsync() NOT called
}
```

- [ ] **Step 2: Run tests to verify they fail**

Expected: Tests fail — no event injection in `TemplateBackedIntentFeedback`.

- [ ] **Step 3: Implement event firing in confirm()**

Add `@Inject Event<VariationConfirmedEvent> confirmedEvent` field. After successful corpus registration (after the existing `corpus.register()` call), fire async if `patternIndex >= 0`:

```java
if (resolved.patternIndex() >= 0) {
    confirmedEvent.fireAsync(new VariationConfirmedEvent(
            namespace, intentName, resolved.patternIndex(),
            originalText, resolved.extractedFields()));
}
```

- [ ] **Step 4: Run tests to verify pass**

Run: `mvn -pl intent-normaliser test -Dtest=TemplateBackedIntentFeedbackTest --batch-mode`

- [ ] **Step 5: Commit**

```
feat: fire VariationConfirmedEvent on structural confirm

Only fires when patternIndex >= 0 (structural match, not LLM fallback).
Enables cross-namespace transfer observer to receive confirmations.

Refs #1132
```

### Task 5: CrossNamespaceTransferObserver

**Files:**
- Create: `template-registry-llm/src/main/java/io/casehub/template/registry/llm/CrossNamespaceTransferObserver.java`
- Modify: `template-registry-llm/src/main/java/io/casehub/template/registry/llm/AdaptiveTemplateRegistry.java` (expose `registerLearnedVariationAndPersist`, implement `namespaceConfig()`)
- Test: `template-registry-llm/src/test/java/io/casehub/template/registry/llm/CrossNamespaceTransferObserverTest.java`

**Interfaces:**
- Consumes: `VariationConfirmedEvent`, `IntentStructure.of()`, `IntentStructure.matches()`, `UnifiedTemplateRegistry.schemas()`, `UnifiedTemplateRegistry.namespaceConfig()`, `CollisionDetector.detect()`, `VariationCorpusRegistry.resolveOrCreate()`, `AdaptiveTemplateRegistry.registerLearnedVariationAndPersist()`
- Produces: Registered transferred patterns in target namespaces; `:transferred` and `:rejections` corpus entries

- [ ] **Step 1: Write failing test — basic cross-namespace transfer**

```java
@Test
void onVariationConfirmed_transfersToStructurallySimilarTemplate() {
    // Register two namespaces: "household" with cancel-appointment, "billing" with cancel-subscription
    // Both have matching StructuralSummary (same verb "cancel", same slot count)
    // Fire VariationConfirmedEvent for "cancel my dentist appointment" in household
    // Assert: "cancel my ${subscriptionId}" registered in billing namespace
}
```

- [ ] **Step 2: Write failing test — governance exclusion**

```java
@Test
void onVariationConfirmed_skipsGovernedNamespaces() {
    // Target namespace has governance=true in NamespaceMatchConfig
    // Fire event
    // Assert: no pattern registered in governed namespace
}
```

- [ ] **Step 3: Write failing test — rejection set**

```java
@Test
void onVariationConfirmed_skipsRejectedPatterns() {
    // Pre-populate ":rejections" corpus with the pattern
    // Fire event
    // Assert: no pattern registered
}
```

- [ ] **Step 4: Write failing test — collision detection**

```java
@Test
void onVariationConfirmed_skipsOnCollision() {
    // Target namespace has another template that collides with the transferred pattern
    // Fire event
    // Assert: pattern not registered in colliding target, but registered in non-colliding target
}
```

- [ ] **Step 5: Run tests to verify they fail**

Expected: Compilation error — `CrossNamespaceTransferObserver` does not exist.

- [ ] **Step 6: Expose registerLearnedVariationAndPersist in AdaptiveTemplateRegistry**

Add package-private method combining `registerLearnedVariation()` with FIFO-ordered `asyncStore()` corpus write:

```java
void registerLearnedVariationAndPersist(String namespaceName, String templateName, String variation) {
    registerLearnedVariation(namespaceName, templateName, variation);
    if (corpusRegistry != null) {
        asyncStore(() -> corpusRegistry.resolve(namespaceName).ifPresent(corpus ->
            corpus.register(templateName, Set.of(variation))));
    }
}
```

- [ ] **Step 7: Implement namespaceConfig() in AdaptiveTemplateRegistry**

```java
@Override
public Optional<NamespaceMatchConfig> namespaceConfig(String namespaceName) {
    TemplateNamespace ns = getNamespaceFromSnapshot(namespaceName);
    return ns != null ? Optional.ofNullable(ns.config()) : Optional.empty();
}
```

- [ ] **Step 8: Implement CrossNamespaceTransferObserver**

The observer is `@ApplicationScoped`, receives events via `@ObservesAsync`. Core logic:

1. Get source template's `StructuralSummary` at the confirmed `patternIndex`
2. Compute `IntentStructure.of(sourceSummary)`
3. Iterate all namespaces (excluding source) via `registry.namespaces()`
4. For each target namespace: check governance via `registry.namespaceConfig()`
5. For each target template: check structural similarity via `IntentStructure.matches()`
6. Reconstruct pattern: replace extracted field values (longest first) with `${variableName}`, then remap variables positionally from source to target StructuralSummary
7. Validate reconstruction: verify all expected variables present
8. Check rejection set: `corpusRegistry.resolveOrCreate(targetNs + ":rejections", ...)` → lookup pattern
9. Check collision: `CollisionDetector.detect()` with target template's variables
10. Register: `adaptiveRegistry.registerLearnedVariationAndPersist(targetNs, targetTemplate, remappedPattern)`
11. Track: `corpusRegistry.resolveOrCreate(targetNs + ":transferred", ...).register(targetTemplate, Set.of(remappedPattern))`

- [ ] **Step 9: Run tests to verify pass**

Run: `mvn -pl template-registry-llm test -Dtest=CrossNamespaceTransferObserverTest --batch-mode`

- [ ] **Step 10: Write failing test — patternIndex selects correct StructuralSummary**

```java
@Test
void onVariationConfirmed_usesCorrectStructuralSummaryForPatternIndex() {
    // Template with 2 patterns, different variable orderings
    // Fire event with patternIndex=1
    // Assert: remapping uses summary[1], not summary[0]
}
```

- [ ] **Step 11: Implement and verify**

- [ ] **Step 12: Commit**

```
feat: implement CrossNamespaceTransferObserver

Observes VariationConfirmedEvent via @ObservesAsync. Finds structurally
similar templates across namespaces, reconstructs patterns with variable
remapping, and registers via registerLearnedVariationAndPersist(). Checks
governance, rejection set, and collision before each transfer.

Refs #1132
```

---

## Batch 3: CONFIRM Band Enforcement — safety boundary

After this batch: transferred patterns match at CONFIRM band until locally confirmed, completing the safety loop.

### Task 6: TransferredPatternBandAdjuster

**Files:**
- Create: `intent-normaliser/src/main/java/io/casehub/platform/nlp/intent/TransferredPatternBandAdjuster.java`
- Modify: `intent-normaliser/src/main/java/io/casehub/platform/nlp/intent/ReflexEvaluator.java` (wire composition)
- Test: `intent-normaliser/src/test/java/io/casehub/platform/nlp/intent/TransferredPatternBandAdjusterTest.java`

**Interfaces:**
- Consumes: `BandAdjuster.adjust(ConfidenceBand, BandAdjustmentContext)`, `BandAdjustmentContext.patternIndex()`, `UnifiedTemplateRegistry.schema()`, `VariationCorpusRegistry.resolve()`
- Produces: Band capped at CONFIRM when matched pattern exists in `:transferred` corpus

- [ ] **Step 1: Write failing test — caps transferred pattern at CONFIRM**

```java
@Test
void adjust_capsTransferredPatternAtConfirm() {
    // Pattern "cancel my ${subscriptionId}" in ":transferred" corpus for "billing"
    // Template schema has this pattern at index 2
    // BandAdjustmentContext with patternIndex=2
    // baseBand = AUTO_EXECUTE
    // Assert: returns CONFIRM
}

@Test
void adjust_doesNotCapLocalPattern() {
    // Pattern at index 0 is NOT in ":transferred"
    // baseBand = AUTO_EXECUTE
    // Assert: returns AUTO_EXECUTE (unchanged)
}

@Test
void adjust_passesThrough_whenPatternIndexNegative() {
    // patternIndex = -1 (LLM fallback)
    // Assert: returns baseBand unchanged
}
```

- [ ] **Step 2: Run tests to verify they fail**

- [ ] **Step 3: Implement TransferredPatternBandAdjuster**

```java
@ApplicationScoped
public class TransferredPatternBandAdjuster implements BandAdjuster {

    private final UnifiedTemplateRegistry templateRegistry;
    private final VariationCorpusRegistry corpusRegistry;

    @Inject
    public TransferredPatternBandAdjuster(UnifiedTemplateRegistry templateRegistry,
                                           VariationCorpusRegistry corpusRegistry) {
        this.templateRegistry = templateRegistry;
        this.corpusRegistry = corpusRegistry;
    }

    @Override
    public ConfidenceBand adjust(ConfidenceBand baseBand, BandAdjustmentContext context) {
        if (context.patternIndex() < 0) return baseBand;
        if (baseBand != ConfidenceBand.AUTO_EXECUTE) return baseBand;

        return corpusRegistry.resolve(context.namespace() + ":transferred")
            .flatMap(corpus -> templateRegistry.schema(context.namespace(), context.intentName())
                .filter(schema -> context.patternIndex() < schema.patterns().size())
                .map(schema -> schema.patterns().get(context.patternIndex()))
                .flatMap(pattern -> corpus.lookup(pattern).or(() -> {
                    // Check if this pattern is a variation of the template name
                    if (corpus.variationsOf(context.intentName()).contains(pattern)) {
                        return Optional.of(pattern);
                    }
                    return Optional.empty();
                })))
            .map(found -> ConfidenceBand.CONFIRM)
            .orElse(baseBand);
    }
}
```

- [ ] **Step 4: Run tests to verify pass**

Run: `mvn -pl intent-normaliser test -Dtest=TransferredPatternBandAdjusterTest --batch-mode`

- [ ] **Step 5: Wire composition in ReflexEvaluator**

Add `TransferredPatternBandAdjuster` to the constructor and compose with existing `bandAdjuster`:

```java
// In constructor or wiring:
this.bandAdjuster = confirmationBasedAdjuster.andThen(transferredPatternAdjuster);
```

The composed adjuster runs confirmation-based promotion first, then the transfer cap applies.

- [ ] **Step 6: Write test for andThen composition order**

```java
@Test
void composedAdjuster_confirmationRunsFirst_thenTransferCap() {
    // confirmationBased promotes to AUTO_EXECUTE (sufficient confirmations)
    // transferredPattern caps back to CONFIRM (pattern in :transferred)
    // Assert: final band = CONFIRM
}
```

- [ ] **Step 7: Run all tests**

Run: `mvn -pl intent-normaliser test --batch-mode`

- [ ] **Step 8: Commit**

```
feat: implement TransferredPatternBandAdjuster

Caps transferred patterns at CONFIRM band until locally confirmed.
Uses BandAdjuster.andThen() for composition with existing
ConfirmationBasedBandAdjuster. Pattern-level check via :transferred
corpus — only specific transferred patterns are capped.

Refs #1132
```

### Task 7: Confirm-time :transferred cleanup and reject() flow

**Files:**
- Modify: `intent-normaliser/src/main/java/io/casehub/platform/nlp/intent/TemplateBackedIntentFeedback.java` (add `:transferred` cleanup on confirm, implement `reject()`)
- Modify: `template-registry-llm/src/main/java/io/casehub/template/registry/llm/CrossNamespaceTransferObserver.java` (handle `VariationRejectedEvent`)
- Modify: `template-registry-llm/src/main/java/io/casehub/template/registry/llm/AdaptiveTemplateRegistry.java:199-213` (deregister cleanup for `:rejections` and `:transferred`)
- Test: `intent-normaliser/src/test/java/io/casehub/platform/nlp/intent/TemplateBackedIntentFeedbackTest.java`
- Test: `template-registry-llm/src/test/java/io/casehub/template/registry/llm/CrossNamespaceTransferObserverTest.java`

**Interfaces:**
- Consumes: `VariationCorpusRegistry.resolve()`, `VariationRejectedEvent`, `IntentResolution.Resolved.patternIndex()`
- Produces: Cleaned `:transferred` entries on confirm; populated `:rejections` on reject

- [ ] **Step 1: Write failing test — :transferred cleanup on confirm**

```java
@Test
void confirm_removesPatternFromTransferredCorpus() {
    // Pre-populate ":transferred" corpus with the confirmed pattern
    // Call confirm() with patternIndex >= 0
    // Assert: pattern removed from ":transferred"
}

@Test
void confirm_doesNotCheckTransferred_whenPatternIndexNegative() {
    // patternIndex = -1
    // ":transferred" has entries
    // Call confirm()
    // Assert: ":transferred" unchanged
}
```

- [ ] **Step 2: Write failing test — reject() fires VariationRejectedEvent**

```java
@Test
void reject_firesVariationRejectedEvent_whenPatternIndexPositive() {
    // resolved with patternIndex = 1
    // call reject()
    // verify rejectedEvent.fireAsync() called
}

@Test
void reject_doesNotFireEvent_whenPatternIndexNegative() {
    // patternIndex = -1
    // call reject()
    // verify rejectedEvent.fireAsync() NOT called
}
```

- [ ] **Step 3: Run tests to verify they fail**

- [ ] **Step 4: Implement :transferred cleanup in confirm()**

After the existing corpus registration, add:
```java
if (resolved.patternIndex() >= 0 && corpusRegistry != null) {
    corpusRegistry.resolve(namespace + ":transferred").ifPresent(corpus -> {
        // Look up the specific matched pattern from the template schema
        // and remove it from :transferred
    });
}
```

- [ ] **Step 5: Implement reject() in TemplateBackedIntentFeedback**

```java
@Override
public void reject(IntentResolution.Resolved resolved, String originalText) {
    if (resolved.patternIndex() >= 0) {
        rejectedEvent.fireAsync(new VariationRejectedEvent(
                resolved.intent().namespace(),
                resolved.intent().name(),
                resolved.patternIndex(),
                originalText));
    }
}
```

- [ ] **Step 6: Handle VariationRejectedEvent in CrossNamespaceTransferObserver**

Add `@ObservesAsync` handler for `VariationRejectedEvent`:
1. Look up the rejected pattern string from the template schema
2. Add to `:rejections` corpus
3. Remove from `:transferred` corpus

- [ ] **Step 7: Add deregistration cleanup to AdaptiveTemplateRegistry.deregister()**

Add cleanup for `:rejections` and `:transferred` alongside existing `:synonyms`:

```java
if (corpusRegistry != null) {
    asyncStore(() -> {
        corpusRegistry.deregister(namespaceName);
        corpusRegistry.deregister(namespaceName + ":synonyms");
        corpusRegistry.deregister(namespaceName + ":rejections");
        corpusRegistry.deregister(namespaceName + ":transferred");
    });
}
```

- [ ] **Step 8: Run all tests**

Run: `mvn -pl intent-normaliser,template-registry-llm test --batch-mode`

- [ ] **Step 9: Run full project build**

Run: `mvn clean install --batch-mode`
Expected: All modules compile and all tests pass.

- [ ] **Step 10: Commit**

```
feat: complete cross-namespace variation sharing safety loop

Confirm removes patterns from :transferred corpus. Reject fires
VariationRejectedEvent, populating :rejections to block future
transfers. Deregistration cleans up :rejections and :transferred
alongside :synonyms.

Refs #1132
```

---

## References

- `docs/specs/issue-1132-cross-namespace-variation-sharing/2026-12-13-cross-namespace-variation-sharing-design.md` — design spec
- `docs/specs/issue-1132-cross-namespace-variation-sharing/decisions.md` — D1-D9
- `platform-api/.../BandAdjuster.java:6-14` — current interface (to be redesigned)
- `platform-api/.../IntentResolution.java:21-29` — Resolved record (to gain patternIndex)
- `platform-api/.../IntentFeedback.java:8-11` — current interface (to gain reject())
- `platform-api/.../VariationCorpusRegistry.java:6-15` — current interface (to gain resolveOrCreate())
- `template-registry-api/.../TemplateSchema.java:39-59` — StructuralSummary, ElementSummary
- `template-registry-api/.../ElementKind.java:3-7` — LITERAL, VARIABLE, CLAUSE
- `template-registry-api/.../UnifiedTemplateRegistry.java:8-52` — current interface (to gain namespaceConfig())
- `template-registry-api/.../CollisionDetector.java:19-40` — detect() signature
- `template-registry-api/.../TemplateMatch.java:10-35` — Matched record with patternIndex
- `template-registry-llm/.../AdaptiveTemplateRegistry.java:772-790` — registerLearnedVariation() (private)
- `template-registry-llm/.../AdaptiveTemplateRegistry.java:730-759` — tryRegisterVariation() (dual-write pattern)
- `template-registry-llm/.../AdaptiveTemplateRegistry.java:199-213` — deregister() (cleanup)
- `intent-normaliser/.../TemplateBackedIntentFeedback.java:36-64` — confirm() (event source)
- `intent-normaliser/.../TemplateBackedIntentNormaliser.java:64-89` — resolveMatched() (patternIndex flow)
- `intent-normaliser/.../ReflexEvaluator.java:113-136` — evaluateResolved() (band adjuster call site)
- `intent-normaliser/.../ConfirmationBasedBandAdjuster.java` — existing adjuster (signature update)
- casehubio/platform#1132 — focal issue
- casehubio/platform#1052 — IntentNormaliser epic
