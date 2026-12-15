---
layout: post
title: "The No-Op That Ate Templates"
date: 2026-12-15
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [variation-corpus, jpa, cdi, intent-normaliser, template-persistence]
---

# The No-Op That Ate Templates

We went looking for a persistence gap and found something worse: templates weren't being stored at all.

The issue looked straightforward — parameterised variation templates (the `{action} a {destination}` patterns learned from confirmed intents) were lost on restart because nothing persisted them. The fix seemed obvious: add a JPA entity, wire an async observer, done. But when Claude traced the write path, the actual problem surfaced. `VariationCorpus.registerTemplate()` has a default empty body in the interface. `InMemoryManagedVariationCorpus` never overrode it. Every call to `corpus.registerTemplate()` from `TemplateBackedIntentFeedback` was hitting the no-op default and silently dropping the template.

The event was being fired. The collision detection was running. The metrics were incrementing. Everything around the registration worked — except the actual storage.

![Template persistence before and after](images/2026-12-15-template-persistence-layers.svg)

## Three layers, four modules

We built the fix across the module boundaries the codebase already has:

**In-memory storage** (`variation-corpus`): `InMemoryManagedVariationCorpus` now overrides `registerTemplate`, `allTemplates`, `removeTemplate`, and `templateDetailsOf`. Templates live in a `ConcurrentHashMap<String, ConcurrentHashMap<String, Map<String, String>>>` — canonical to pattern to field types. The `removeTemplate` implementation initially cleaned up empty inner maps, but the code review caught a TOCTOU race: between the `isEmpty()` check and the `remove()`, a concurrent `registerTemplate` could add an entry that gets silently deleted. We dropped the cleanup — an empty `ConcurrentHashMap` is harmless.

**JPA entity** (`template-registry-jpa`): `LearnedTemplateEntity` mirrors the existing `LearnedVariationEntity` structure — namespace, canonical, template pattern, field types as JSON text, timestamp. The `JpaTemplateStore` does idempotent save with a SELECT-before-INSERT pattern. Under concurrent CDI async events, two threads can race past the SELECT and both attempt INSERT; the unique constraint catches the duplicate, and the observer's `catch` block logs it at WARNING. Acceptable for write-behind.

**SPI** (`template-registry-api`): A `TemplateStore` interface — `save`, `loadAll`, `delete`, `deleteAll`. The existing `VariationStore` is deprecated and unused (the JPA variation store turned out to be dead code — nobody wires it). `TemplateStore` is the clean replacement for the template side.

**CDI observer** (`intent-normaliser`): `TemplatePersistenceObserver` does two things. It observes `VariationTemplateRegisteredEvent` with `@ObservesAsync` for write-behind persistence. And it observes `StartupEvent` to load persisted templates back into every discovered namespace's corpus at boot time. The store is injected as `Instance<TemplateStore>` — when no JPA module is on the classpath, the observer is a no-op.

## The CDI guard fix

Along the way we fixed a separate CDI wiring bug. `VariationSeedingObserver` was injecting `VariationCorpus` directly in its constructor — a hard dependency that breaks any app without the `variation-corpus` module on the classpath. The rest of `intent-normaliser` already uses `Instance<VariationCorpus>` for the same reason. The fix follows the established pattern: inject `Instance<VariationCorpus>`, resolve with `isUnsatisfied()`, and skip seeding when no corpus is available.

The pattern is worth naming: in a modular platform where any subset of modules might be on the classpath, every CDI injection of an SPI type should go through `Instance<>` unless the dependency is mandatory. A direct injection is a hard compile-time-looking thing that fails at runtime with an unhelpful CDI validation error.
