# LLM-to-Mechanical Promotion

Parent: casehubio/platform#1077
Design: `docs/specs/issue-1052-normalisation-engine/2026-12-08-intent-normaliser-design.md` §5.2

## Problem

High-confidence LLM resolutions should automatically register as variations so the mechanical tier handles them next time. Without this, callers must explicitly call `IntentFeedback.confirm()` for every resolution — the system only learns from manual confirmations.

## Design

### AutoPromotingIntentNormaliser (intent-normaliser)

CDI `@Decorator @Priority(APPLICATION + 100)` on `IntentNormaliser`:

```java
@Decorator
@Priority(Interceptor.Priority.APPLICATION + 100)
public class AutoPromotingIntentNormaliser implements IntentNormaliser {

    @Inject @Delegate
    IntentNormaliser delegate;

    @Inject
    IntentFeedback feedback;

    @ConfigProperty(name = "casehub.intent.auto-promote.enabled", defaultValue = "true")
    boolean enabled;

    @ConfigProperty(name = "casehub.intent.auto-promote.min-band", defaultValue = "AUTO_EXECUTE")
    ConfidenceScore.ConfidenceBand minBand;

    @Override
    public IntentResolution resolve(String text, String namespace) {
        IntentResolution result = delegate.resolve(text, namespace);
        if (enabled && result instanceof IntentResolution.Resolved resolved
                && resolved.confidence().band().ordinal() <= minBand.ordinal()) {
            feedback.confirm(resolved, text);
        }
        return result;
    }
}
```

Auto-promotes ALL high-confidence resolutions regardless of which tier produced them. If the mechanical tier already matched, re-registering is a harmless merge (VariationCorpus.register merges into existing sets).

### Configuration

| Property | Default | Effect |
|----------|---------|--------|
| `casehub.intent.auto-promote.enabled` | `true` | Master switch for auto-promotion |
| `casehub.intent.auto-promote.min-band` | `AUTO_EXECUTE` | Minimum confidence band; `CONFIRM` widens to include CONFIRM-band resolutions |

### Band ordering

`ConfidenceBand` ordinals: AUTO_EXECUTE(0) > CONFIRM(1) > ESCALATE(2). The comparison `band.ordinal() <= minBand.ordinal()` means:
- minBand=AUTO_EXECUTE → only AUTO_EXECUTE promoted
- minBand=CONFIRM → AUTO_EXECUTE and CONFIRM promoted

## What this does NOT include

- **Collision detection** (#1078) — will wrap `IntentFeedback.confirm()`. This decorator calls confirm() without collision checks; #1078 adds the safety check.

## Acceptance criteria

1. High-confidence LLM resolutions auto-registered as variations
2. Configurable confidence threshold for auto-promotion
3. Tests proving progressive mechanical coverage growth (via auto-promotion)

## References

- `IntentFeedback.java` (platform-api) — confirm() SPI from #1076
- `TemplateBackedIntentFeedback.java` (intent-normaliser) — implementation from #1076
- `ConfidenceScore.java` (platform-api) — ConfidenceBand enum with AUTO_EXECUTE/CONFIRM/ESCALATE
- `2026-12-08-intent-normaliser-design.md` §5.2 — parent design for auto-promotion
- D1 in `specs/issue-1076-confirmation-feedback-loop/decisions.md` — IntentFeedback as separate SPI
