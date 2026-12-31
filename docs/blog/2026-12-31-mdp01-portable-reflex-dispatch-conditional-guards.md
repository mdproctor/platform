---
layout: post
title: "Portable Reflex Dispatch and Conditional Guards"
date: 2026-12-31
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [intent-normaliser, composition, reflex-dispatch, module-extraction]
---

# Portable Reflex Dispatch and Conditional Guards

The intent normaliser has been a monolith since it was written. Sixty classes in one module — the core pattern matching engine tangled with CDI decorators, Quarkus scheduler, LLM decomposition, and MCP reporting. If you wanted the matching engine without the container framework, you couldn't have it.

That matters now because devtown needs reflex dispatch as a standalone utility — a GitHub Action that skips LLM calls for recognised review commands. It needs `TemplateBackedIntentNormaliser` and `ReflexEvaluator` without pulling in Quarkus, langchain4j, or any CDI wiring. The extraction was overdue.

## Cutting the core loose

We created `intent-normaliser-core` following the same pattern as `governance-core`/`governance` — pure Java in the core module, CDI wiring in the wrapper.

![Module extraction — before and after](images/intent-normaliser-extraction.svg)

Five classes moved: `TemplateBackedIntentNormaliser`, `ReflexEvaluator`, `ReflexDecision`, `IntentMetrics`, and `InMemoryToolMappingRegistry`. The first two are the matching engine. `ReflexDecision` is the sealed decision hierarchy. The other two are supporting types that make standalone instantiation possible without users having to write their own implementations.

The interesting part was the CDI constructor on `TemplateBackedIntentNormaliser`. It used `Instance<PolitenessTextNormaliser>` — a CDI type that can't exist in a zero-dep module. The solution: strip the `@ApplicationScoped` and `@Inject` annotations, make the plain-Java constructors public, and add an `IntentNormaliserBeans` CDI producer in the wrapper module that does exactly what the old `@Inject` constructor did. The wrapper depends on core; existing consumers see no change because core classes come through as transitive dependencies.

One thing caught us: other test classes in `intent-normaliser` referenced `ReflexEvaluatorTest.StubNormaliser` — inner test helper classes that moved to core. We added a `ReflexTestFixtures` class in the wrapper's test directory with the same stubs. A test-jar dependency would have been cleaner but wasn't worth the build config overhead for two small classes.

## Conditional composition guards

With the core extracted, we turned to the composition model. Currently it supports SEQUENTIAL ("and then") and UNORDERED ("and"). "Transfer if balance sufficient" needs something new — a clause whose execution depends on a predicate evaluated against a prior clause's result.

The design decision review changed my initial approach in several important ways. I'd proposed putting guards on `ClauseResolution` in `platform-api` and extending `ConjunctionVocabulary` with guard patterns. The review caught both mistakes.

`ClauseResolution` lives in `platform-api` — the zero-dep L1 tier. Guard semantics (what guard text means, what evaluates it) are evaluator-layer concerns. Putting them on a platform-api type would violate the layering rule that keeps that tier clean. Guards belong on `ClauseDecision` in `intent-normaliser-core` instead.

And guard detection is structurally different from conjunction splitting. Conjunctions split text *between* clauses ("check balance **and then** transfer"). Guard patterns modify text *within* an already-split clause ("transfer $500 **if** balance >= 500"). If "if" were added to the conjunction vocabulary, the splitter would try to split at "if" before "and then", producing wrong clause boundaries. A separate `GuardVocabulary` and `ClauseGuardDetector` handle this correctly as a post-split pass.

## The data flow problem

The trickiest part was threading guard information from the normaliser layer to the evaluator layer without adding fields to `ClauseResolution` (which we'd just ruled out).

![Guard detection data flow](images/guard-data-flow.svg)

The normaliser *must* strip guard prefixes before resolution — `trySyntacticSplit()` rejects the entire split if any clause is `Unresolved`, and "transfer $500 if balance >= 500" won't match any intent pattern with the guard suffix attached. But `ClauseResolution` carries the *original* text. So the evaluator can re-detect the guard prefix cheaply (it's a regex match) and extract the condition text to annotate `ClauseDecision`.

The `ClauseGuardDetector` runs twice — once in `DecomposingIntentNormaliser` to strip before resolution, once in `ReflexEvaluator` to annotate. Both are lightweight regex prefix matches.

A `GuardAnnotator` functional interface bridges the gap between the CDI-free core (`ReflexEvaluator`) and the CDI-dependent detector (`ClauseGuardDetector`). The evaluator takes a `GuardAnnotator` via constructor injection; the CDI module wires it to the detector.

## Guard evaluation logic

![Guard evaluation at the evaluator layer](images/guard-evaluation-logic.svg)

The evaluator's guard logic is conservative. If a guarded clause's dependency resolved to ESCALATE (confidence too low for autonomous action), the entire composition aborts — you can't evaluate a guard against something the system wasn't confident enough to execute. If the dependency needs CONFIRM, the whole composition needs confirmation.

Guard *failure* — the predicate evaluating to false at runtime — is an engine-tier concern. The platform produces the composition plan with guard annotations; the engine consumes it and orchestrates the actual tool calls. `GuardFailed` is an engine execution outcome, not a `ReflexDecision` variant. The sealed hierarchy stays unchanged.

## What this opens up

The core extraction makes reflex dispatch usable anywhere Java runs — GitHub Actions, CLI tools, edge workers — without the full Quarkus stack. Conditional guards make the composition model expressive enough for the common "check then act" pattern that shows up constantly in real usage. Both are scoped deliberately: two-clause SEQUENTIAL compositions only for guards, explicit structured conditions only (no implicit "if sufficient" without a comparison operator).

The engine-side guard execution — actually evaluating `{balance} >= 500` against a tool call result — is the natural next step, but it lives in a different repo.
