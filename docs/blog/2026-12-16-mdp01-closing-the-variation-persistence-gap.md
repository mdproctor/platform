---
layout: post
title: "Closing the Variation Persistence Gap"
date: 2026-12-16
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [variation-corpus, jpa, cdi, intent-normaliser, persistence, learning-loop]
---

# Closing the Variation Persistence Gap

Yesterday's session built template persistence — the `{action} a {destination}` patterns learned from confirmed intents. But we left a gap: literal variations (the exact phrases users confirm, like "show me my balance" for `check-balance`) were still heap-only. Restart the app and every learned paraphrase vanishes.

The irony was that the infrastructure already existed. `VariationStore`, `JpaVariationStore`, `LearnedVariationEntity` — all present, all tested, all deprecated with `forRemoval = true` and wired to nothing. The `VariationStore` SPI had the right signature. The JPA store handled idempotent save, namespace-scoped load, and single-variation delete. Somebody built it, marked it deprecated, and moved on.

![Variation persistence write and read paths](images/2026-12-16-variation-persistence-wiring.svg)

## Two paths through one observer

We followed the template persistence pattern exactly: a CDI observer that bridges the module gap between `intent-normaliser` (has CDI, no JPA) and `template-registry-jpa` (has JPA, no CDI).

The write path starts in `TemplateBackedIntentFeedback.confirm()`. When a user confirms a resolution and the variation registers into the corpus, the feedback class now fires a `VariationLiteralRegisteredEvent`. The `VariationPersistenceObserver` picks it up with `@ObservesAsync` and writes to whichever `VariationStore` implementation is on the classpath — JPA in production, nothing in a test app that doesn't need persistence.

The read path runs at startup. The same observer watches `StartupEvent`, iterates every discovered namespace in the corpus registry, and bulk-loads persisted variations back into the in-memory corpus. Same approach as `TemplatePersistenceObserver`, same timing caveat: corpora registered after startup don't get loaded.

## The event distinction matters

`VariationConfirmedEvent` already existed, and at first glance it seems like the right trigger. It isn't. That event fires when a user confirms a *match* — it carries a `patternIndex` and `extractedFields`, metadata about how the resolution was achieved. It fires even when the variation already exists in the corpus.

What we needed was an event for a new literal being *registered* — the moment a previously unknown phrase enters the corpus. `VariationLiteralRegisteredEvent` carries just `namespace`, `intentName`, and `pattern`. It fires only on the non-approval path (approval-required namespaces route through the pending handler, and those variations get persisted when they're approved, not when they're submitted).

## The un-deprecation

Removing `@Deprecated(forRemoval = true)` from `VariationStore` felt strange — usually you're adding that annotation, not removing it. But the interface does exactly what the persistence layer needs, the JPA implementation is tested and correct, and writing a replacement would produce identical code with a different name. The deprecation was aspirational: the old code was marked for removal because nobody had built the wiring to make it useful. Now that the wiring exists, the deprecation is the thing that's obsolete.
