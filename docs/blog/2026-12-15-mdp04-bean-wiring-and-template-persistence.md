---
layout: post
title: "Compile-Scope Leaks, Optional Beans, and Teaching the Platform to Remember"
date: 2026-12-15
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [cdi, spi, jpa, variation-corpus, authn]
---

# Compile-Scope Leaks, Optional Beans, and Teaching the Platform to Remember

Three apparently unrelated fixes today, all circling the same theme: the platform's CDI wiring had assumptions baked in about what would always be present. When those assumptions broke — missing modules, missing beans, missing persistence — the failures were either silent or catastrophic. No middle ground.

## The Compile-Scope Leak Nobody Noticed

`authn-inmem` was sitting at compile scope in both the Quarkus and Spring auth modules. Every application that depended on `casehub-platform-authn` got ten in-memory store implementations on its production classpath — `InMemoryChallengeStore`, `InMemoryOAuthTokenStore`, `InMemorySessionStore`, and seven others. All because `AuthnBeans` and `AuthnSpringAutoConfiguration` had four hardcoded references to `MockOAuthAuthenticationProvider`.

The references were sneaky — fully-qualified class names, no imports. `new io.casehub.platform.authn.inmem.MockOAuthAuthenticationProvider(...)` buried inside a loop over provider descriptors. No IDE would flag it as a dependency problem because the dependency was real and satisfied.

![MockProviderFactory displacement pattern](images/2026-12-15-mdp04-mock-provider-displacement.svg)

The fix follows the platform's standard `@DefaultBean` displacement pattern. A `MockProviderFactory` SPI goes in `platform-api` — zero-dependency, just an interface with a `MockIdentitySpec` record for the identity fields. The `NoOpMockProviderFactory` in the `platform` module returns `Optional.empty()` for every call. When `authn-inmem` is on the classpath, its `MockOAuthProviderFactory` displaces the NoOp and creates real mock providers. When it isn't, mock provider definitions in the JSON are silently skipped.

The satisfying part: the four caller sites all collapsed from eight lines of direct construction into three lines of factory delegation. `authn-inmem` moved back to test scope. The production classpath is clean.

## The CDI Injection That Couldn't Tolerate Absence

`VariationSeedingObserver` injected `VariationCorpus` directly in its constructor. Direct injection is a hard requirement — if no bean satisfies it, CDI validation fails at startup. Any application using `intent-normaliser` without the `variation-corpus` module on its classpath would fail to start.

The rest of `intent-normaliser` already tolerated a missing corpus. `CompositionBeans` uses `Instance<VariationCorpus>` and falls back to a no-op. The seeding observer was the outlier.

The fix is two lines: inject `Instance<VariationCorpus>` instead of `VariationCorpus`, and guard the event handler with `if (corpus == null) {return;}`. The pattern is simple enough to be boring, but it's the kind of thing that breaks an application three repos downstream where nobody expects auth infrastructure to care about variation corpora.

## Teaching Templates to Survive a Restart

The adaptive intent pipeline learns parameterised templates at runtime — when a user confirms "transfer $500 to Alice" as a `transfer` intent, the system derives the template `transfer {amount} to {recipient}` with typed slots. These templates improve matching accuracy over time. They were also completely lost on every restart.

The gap was in the read path. `TemplateBackedIntentFeedback` already called `corpus.registerTemplate()` and fired a `VariationTemplateRegisteredEvent`. But `InMemoryManagedVariationCorpus.registerTemplate()` was a no-op — the default method from the interface. Templates were "registered" into the void.

![Template persistence flow](images/2026-12-15-mdp04-template-persistence-flow.svg)

Three layers needed work:

**In-memory storage.** `InMemoryManagedVariationCorpus` got a `ConcurrentHashMap<String, ConcurrentHashMap<String, Map<String, String>>>` mapping canonical → pattern → field types. The existing no-op methods — `registerTemplate()`, `allTemplates()`, `templateDetailsOf()`, `removeTemplate()` — now do real work. `allCanonicals()` returns the union of variation and template canonicals, so template-only intents aren't invisible.

**JPA persistence.** A `TemplateStore` SPI in `template-registry-api` with `save`, `loadAll`, `delete`, `deleteAll` — following the same shape as the existing (deprecated) `VariationStore`. `JpaTemplateStore` in `template-registry-jpa` serialises `fieldTypes` as JSON. Flyway migration `V8002` creates the `learned_template` table with a unique constraint on `(namespace, canonical, pattern)`.

**The persistence bridge.** `TemplatePersistenceObserver` observes `VariationTemplateRegisteredEvent` via `@ObservesAsync` and writes to the `TemplateStore`. On namespace registration, `AdaptiveTemplateRegistry.register()` loads persisted templates from the store into the corpus before iterating — so they're available when the matching engine rebuilds.

A code review caught that the initial implementation had the write path complete but the read path disconnected — `loadPersistedTemplates()` existed, was tested, and was never called from production code. The persistence was write-only: templates would be saved to the database and then ignored on restart. The fix was straightforward once spotted, but it's the kind of gap that passes unit tests (each layer works in isolation) and only fails in integration (no restart cycle in the test suite).

The template persistence uses `Instance<TemplateStore>` with a `noOp()` fallback, so applications without the JPA module work fine — they just don't persist templates across restarts. The first restart after adding `template-registry-jpa` to the classpath loads all previously-learned templates automatically.
