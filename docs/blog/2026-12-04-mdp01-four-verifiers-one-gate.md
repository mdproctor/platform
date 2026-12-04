---
layout: post
title: "Four Verifiers, One Gate"
date: 2026-12-04
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [rule-language, nlp, verification, matching]
series: issue-1015-nl-compositional-layer
---

# Four Verifiers, One Gate

The design spec for run-time statement matching described four independent verifiers that gate every accepted reading. Building them exposed a defect in the existing checker that had been invisible for months, and forced a decision about what "independent" actually means when verifiers share the same tree representation.

## The slot ambiguity bug

Before any verification work, we hit a bug in `ClauseChecker` that the spec's slot enumeration requirement surfaced. The checker resolves each slot in a template match — the `{property}` in `the {property} is over {value}` — by calling `PhraseResolver.resolve()`. That resolver can return multiple valid parses when a phrase is genuinely ambiguous. The checker was taking `parses.get(0)` and moving on.

The comment in the code said exactly this: "For now, take the first parse. A full implementation would enumerate all combinations."

We replaced it with a Cartesian product across all slots, capped at 256 combinations. The test model that exposed it: a `Household` with two `List<Person>` relations (`members` and `neighbors`). "The person age is over 18" resolves "person" through both relations, producing two distinct `Thing.Nav` paths. The old code silently picked the first. The new code reports `Ambiguous` with both readings.

This matters because the verification pipeline trusts the checker's output. If the checker silently drops a valid reading, verification runs on the surviving reading only. A wrong-accept hidden by first-parse-only is invisible to every downstream check.

## Tree-to-word conservation

The existing `ConservationCheck` compares two strings — original text and rewritten text — for critical word preservation. It doesn't read trees. The new `TreeConservationCheck` works differently: it maps every tree node type to its meaning-carrying words, then verifies every critical word in the original text has a counterpart in the tree.

The mapping table covers all nine `Clause` variants and three `Thing` variants:

![Verification pipeline — four verifiers compose as a batch gate](images/verification-pipeline-flow.svg)

The word-to-tree mapping catches a class of wrong accept that string comparison misses. When a pre-pass rewrite changes "exceeds" to "is over", string conservation sees both critical words are present. But if the tree was built from a parse that dropped a negation — "is not over" became `Op.GT` instead of `Clause.Not(Clause.Compare(..., Op.GT, ...))` — string conservation doesn't notice. The tree mapping does, because `Op.GT` maps to "over" and "not" has no tree counterpart.

## What "independent" means in practice

The spec says all four verifiers run on every reading — batch, not short-circuit. I implemented this literally: `VerificationPipeline.verify()` calls all four, collects all failures, and returns the union. Any failure rejects the reading.

The interesting consequence: `ConsistencyCheck` operates on the full item context (all trees in a multi-line item), not just the current tree. It needs to see all assertions about the same thing to detect contradictions. This means the pipeline's signature carries both the current tree and the item context — and the consistency check runs on the union. A verifier that is "independent" of the other verifiers still depends on the broader matching context.

`NoInventedThingsCheck` has a similar dependency. A definite reference ("the customer") is valid only if the type is reachable through a model relation from an already-bound thing. The set of already-bound things grows as the item context grows. The check's correctness depends on the order lines were processed — which is fine for a single-pass item checker, but would need care if verification were ever parallelised across lines.

## Three batches landed

The API types went in first: `Thing.Named` and `Clause.NameType` as new sealed variants, `StatementKind` for condition/fact/name-type classification, `MatchResult` as the top-level sealed interface, `AdmissionStore` as the SPI. Every exhaustive switch across `ClauseRenderer`, `MvelFilterCompiler`, and `TreeNormaliser` was updated. The backward-compatible constructors for `ClauseResult.Accepted` and `PropertyDescriptor` meant zero downstream breakage.

Then the slot fix and the `generateExamples` parameter — the latter exposing that the existing `generatingExamples` mutable field is not thread-safe. Claude caught the naming mismatch in review: the test was called `ClauseCheckerThreadSafetyTest` but the method only gives caller control over example generation. It doesn't remove the race. We renamed the test.

The verification pipeline itself is four classes, each a static utility with no shared state. `TreeConservationCheck` owns the word mapping. `ConstructionRules` checks structural validity — currently self-comparison and same-thing-same-binding, with the remaining round 11 rules tracked as a follow-up. `NoInventedThingsCheck` validates definite references against the model graph. `ConsistencyCheck` detects contradictory single-valued enum assertions. `VerificationPipeline` composes them.

The next session picks up at Batch 4: the seven-stage pre-pass pipeline that the schema tier needs.
