# Confirmation Feedback Loop

Parent: casehubio/platform#1076
Design: `docs/specs/issue-1052-normalisation-engine/2026-12-08-intent-normaliser-design.md` §5.1

## Problem

When a Resolved intent is confirmed by the caller (user executes without correction, or LLM validates), the phrasing that produced the resolution should be registered as a variation in the VariationCorpus. This enables the mechanical tier to match it directly on subsequent encounters, eliminating the LLM call. Without this feedback loop, every novel phrasing that reaches the LLM tier stays there permanently — cost never drops.

## Design

### IntentFeedback SPI (platform-api)

New `@FunctionalInterface` in `io.casehub.platform.api.nlp`:

```java
@FunctionalInterface
public interface IntentFeedback {
    void confirm(IntentResolution.Resolved resolved, String originalText);
}
```

Takes the `Resolved` resolution and the original text that produced it. The original text is a parameter because `Resolved` carries the intent identity and confidence but not the raw input — that's the caller's context.

The SPI is intentionally minimal: one method, one concern. Negative feedback (rejection), batch confirmation, and confirmation-with-metadata are not in scope — they can be added as default methods if future issues require them.

### TemplateBackedIntentFeedback (intent-normaliser)

`@ApplicationScoped` implementation:

```java
@ApplicationScoped
class TemplateBackedIntentFeedback implements IntentFeedback {

    private final VariationCorpusRegistry corpusRegistry;

    @Inject
    TemplateBackedIntentFeedback(VariationCorpusRegistry corpusRegistry) {
        this.corpusRegistry = corpusRegistry;
    }

    @Override
    public void confirm(IntentResolution.Resolved resolved, String originalText) {
        String namespace = resolved.intent().namespace();
        corpusRegistry.resolve(namespace)
            .ifPresentOrElse(
                corpus -> corpus.register(resolved.intent().name(), Set.of(originalText)),
                () -> LOG.warn("No variation corpus for namespace '{}' — skipping confirmation", namespace)
            );
    }
}
```

Corpus lookup is by namespace: each namespace maps to a named corpus in the VariationCorpusRegistry. If no corpus is registered for the namespace, the confirmation is silently skipped with a warning log. This is not an error — the namespace might not have learning enabled, or the corpus might be registered later.

### How re-resolution works

The VariationCorpus is already consulted during template matching in the mechanical tier. When a surface form is registered as a variation of a canonical intent name, subsequent calls to `UnifiedTemplateRegistry.matchWithTrace()` will match it mechanically (regex or structural NLP tier) without reaching the LLM tier. No additional wiring is needed — the registration path is the only new code.

## What this does NOT include

- **Collision detection** (#1078) — before registering, test the variation against all intents in the namespace. Deferred; will wrap the registration call.
- **Auto-promotion** (#1077) — LLM resolutions with AUTO_EXECUTE confidence auto-confirm. Deferred; will call `IntentFeedback.confirm()`.
- **Confidence calibration** (#1079) — dynamic threshold adjustment from outcome tracking. Orthogonal.

## Acceptance criteria

1. Confirmed phrasings are registered in the VariationCorpus under the correct intent name and namespace
2. Re-resolution of confirmed phrasings returns `Resolved` from the mechanical tier (no LLM call)
3. Tests proving cost reduction: first call → LLM tier, confirm, second call → mechanical tier

## References

- `IntentNormaliser.java` (platform-api) — @FunctionalInterface, resolve() only
- `IntentResolution.java` (platform-api) — Resolved record carries intent + confidence but not original text
- `VariationCorpus.java` (platform-api) — register(canonical, variations) merges into existing set
- `VariationCorpusRegistry.java` (platform-api) — named corpus discovery
- `TemplateBackedIntentNormaliser.java` (intent-normaliser) — delegates to UnifiedTemplateRegistry.matchWithTrace()
- `2026-12-08-intent-normaliser-design.md` §5.1 — parent design for confirmation feedback
- D1 in `specs/issue-1076-confirmation-feedback-loop/decisions.md` — IntentFeedback as separate SPI
