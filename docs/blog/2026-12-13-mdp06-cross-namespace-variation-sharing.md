---
layout: post
title: "When One Namespace Learns, They All Do"
date: 2026-12-13
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [intent-normaliser, variation-corpus, nlp, learning-loop]
---

# When One Namespace Learns, They All Do

The IntentNormaliser's learning loop has had a blind spot since the start: every namespace learns in isolation. When a user confirms "cancel my dentist appointment" as a variation of `cancel-appointment` in `household`, that phrasing pattern — "cancel my {thing}" — is locked inside the household corpus. The `billing` namespace, which has a structurally identical `cancel-subscription` intent, has to independently discover the same verb frame. With N namespaces and M similar intent families, the total learning cost is O(N×M) instead of O(M).

The fix is cross-namespace variation sharing: when a variation is confirmed, the system finds structurally similar intents in other namespaces and transfers the pattern — templatised, with variables remapped to the target's parameter names.

## Structural Similarity via StructuralSummary

The first question was what "structurally similar" means. Intent names like `cancel-appointment` bake the verb into the name, but extracting it via string splitting is brittle — "sign-up-for-newsletter" false-matches "sign-document." We already had the right infrastructure: `TemplateSchema.StructuralSummary`, populated by `NlpTemplateCompiler`, decomposes each pattern into element summaries with kind (LITERAL, CLAUSE, VARIABLE), lemma, and POS tag.

A new `IntentStructure` record wraps the comparison: same element-kind sequence, same verb lemmas (entries where POS starts with "VB"), same CLAUSE+VARIABLE count. Two templates match when any pair of their structural summaries satisfies all three criteria. The comparison is deterministic and already available through the public `UnifiedTemplateRegistry.schema()` API.

## The Transfer Mechanism

The design went through a thorough review process that significantly revised the original approach. The initial idea — a synchronous `IntentFeedback` decorator — turned out to be on the resolution hot path (the review caught that `AutoPromotingIntentNormaliser` calls `confirm()` for every high-confidence resolution, not just explicit user confirmations). We landed on CDI `@ObservesAsync`: `TemplateBackedIntentFeedback.confirm()` fires a `VariationConfirmedEvent`, and a `CrossNamespaceTransferObserver` handles the cross-namespace work off the hot path.

![Cross-namespace transfer flow](images/2026-12-13-cross-namespace-transfer-flow.svg)

Pattern reconstruction is the interesting part. Given `originalText = "cancel my dentist appointment"` and `extractedFields = {appointmentId: "dentist appointment"}`, we replace field values with their `${variableName}` placeholders (longest first, to avoid substring collisions), producing `"cancel my ${appointmentId}"`. Then positional variable remapping from the source StructuralSummary to the target's: `appointmentId` → `subscriptionId`. The target namespace receives `"cancel my ${subscriptionId}"`.

## The CONFIRM Band Safety Net

Transferred patterns need to prove themselves before running autonomously. The acceptance criteria require CONFIRM band — not AUTO_EXECUTE — for every transferred pattern until a user in the target namespace explicitly confirms it.

This required a `BandAdjuster` redesign. The old interface took four loose string parameters; we replaced it with a `BandAdjustmentContext` record carrying `principalId`, `intentName`, `namespace`, and the new `patternIndex`. The `andThen()` default method lets adjusters compose safely — `confirmationBasedAdjuster.andThen(transferredPatternAdjuster)` runs confirmation-based promotion first, then the transfer cap applies. After local confirmation removes the pattern from the `:transferred` corpus, subsequent matches use normal band logic.

The `patternIndex` field flows all the way from `TemplateMatch.Matched` through `IntentResolution.Resolved` to the band adjuster. LLM-fallback resolutions get `-1` (they have no structural pattern to check), and the entire cross-namespace mechanism gracefully skips them.

## The Safety Stack

Three independent checks before any transfer lands: governance exclusion (governed namespaces don't participate — matching the existing adaptive layer invariant), a per-namespace rejection set (stored via the `:rejections` corpus convention), and global collision detection via `CollisionDetector.detect()`. A collision for one target doesn't block other targets — each is evaluated independently.

The `:transferred` and `:rejections` corpora are volatile (in-memory, lost on restart). After restart, transferred patterns resume normal band treatment — they're still in the main corpus and continue to match, just without the CONFIRM cap. Rejections can be re-proposed. Both are acceptable for v1; durable storage is a known deferral.

This is a property of the adaptive pipeline, not a shortcut: the existing variation corpus persistence handles durability for the patterns themselves. The auxiliary corpora are governance metadata, not data.
