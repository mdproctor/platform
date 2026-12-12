---
title: "Governance meets the reflex — wiring IntentNormaliser into qhorus act detection"
date: 2026-12-12
entry_type: diary
projects:
  - casehubio/platform
  - casehubio/qhorus
---

Qhorus already detects governance acts — votes, approvals, assignments, escalations — from agent prose via corpus matching against YAML pattern files. That machinery works. But it's a closed loop: patterns are hand-authored, scoring is binary (matched or not), and there's no mechanism for the system to learn from confirmed resolutions.

IntentNormaliser brings exactly what's missing: confidence bands (AUTO_EXECUTE / CONFIRM / ESCALATE), a four-state resolution model (Resolved / Ambiguous / Unresolved / OutOfScope), and the feedback loop that grows mechanical coverage over time. The question was how to wire it into the existing detection pipeline without breaking what already works.

## The extraction layer slot

Qhorus's `GovernanceExtractionLayer` enum already had an `NLP_AUDIT` slot — declared but behaviour-deferred. The `IntentNormaliserExtractionLayer` fills that slot. It resolves each dispatched message against the governance namespaces returned by `GovernanceActCatalogue`, and maps the resolution to `DispatchAdvisory` objects — the same advisory currency the whole pipeline speaks.

The interesting bit is what happens with the four resolution states. `Resolved` produces a standard advisory with confidence band and score. `Ambiguous` produces a WARNING with the competing candidates listed — a signal to the enforcement layer that the message matched multiple governance acts and needs disambiguation. `Unresolved` and `OutOfScope` produce nothing; other layers (CORPUS_MATCH, MCP_STRUCTURED) may still handle the message.

Parameter completeness also gets a check. If an `AtomicIntent` declares required parameters (`assignee`, `task`) but the extraction only found some of them, the layer produces a WARNING advisory with the missing parameters named. The dispatcher-side guard from the cross-repo design — don't execute what you can't fully parameterise.

![Governance extraction layer pipeline](images/2026-12-12-governance-extraction-layers.svg)

## Additive, not replacement

Both extraction paths run in parallel. CORPUS_MATCH continues matching against `InMemoryTemplateRegistry`. IntentNormaliser resolves the same message through the full NLP cascade (template matching, NLI scoring, embedding rescue, variation corpus). When both resolve, their results can be compared — mismatch detection already exists between CORPUS_MATCH and MCP_STRUCTURED declarations, and IntentNormaliser results feed the same comparison.

This is Stage 1 of the migration path from the cross-repo design. Stage 2 makes IntentNormaliser primary with CORPUS_MATCH in shadow mode. Stage 3 removes CORPUS_MATCH entirely. The additive stage lets us measure agreement rates before trusting the new path.

The CDI wiring uses `Instance<IntentNormaliser>` for optional injection. When the intent-normaliser module isn't on the classpath, the extraction layer simply isn't created — `GovernanceActDetector` falls back to its existing three-argument constructor. No conditional logic, no feature flags.

## The feedback loop and session reporting

Two smaller pieces complete the governance integration. `GovernanceFeedbackAdapter` wraps `IntentFeedback.confirm()` for governance-specific use: when the governance pipeline confirms an act (via LLM fallback or structured declaration), the adapter registers the original phrasing as a variation for that governance intent. Next time the same phrasing arrives, the reflex handles it mechanically.

`GovernanceSessionReporter` watches for messages that resolve to multiple governance acts — "approve the review and assign the follow-up task" hitting both `governance:review` and `governance:task` namespaces. When two or more intents resolve from a single message, the reporter calls `IntentSessionReporter.reportSession()`, feeding the composition promotion pipeline. Governance act compounds that recur become candidates for first-class compound intents.

## The DefaultBean gap

An unexpected side-effect of wiring IntentNormaliser into qhorus: consumer repos that add `casehub-platform-intent-normaliser` to their classpath now need CDI beans for `UnifiedTemplateRegistry`, `VariationCorpusRegistry`, and `CompositionGraphStore`. These had no `@DefaultBean` stubs — violating the platform rule that every SPI gets a no-op default. Three stubs added, each returning empty collections. The pattern is consistent: `NoOp*` POJO in `platform-core`, `@DefaultBean @Produces` method in `DefaultBeans.java`.

The governance reflex isn't just wiring. It's the first consumer of IntentNormaliser outside the platform itself — the proof that the SPI boundary between platform-api and the resolution engine is clean enough for a separate repo to build on.
