---
layout: post
title: "Matching What Agents Actually Say"
date: 2026-12-03
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [rule-language, nlp, design, matching, verification]
series: issue-1015-nl-compositional-layer
---

# Matching What Agents Actually Say

Previous entries covered the foundation: typed clauses from schema-like English, then outlines and forward rules compiled to DRL. Both assumed cooperative writers — an author model given the schema, writing one line at a time. Sub-project 3 drops that assumption. Agents exchange statements at run time. They might follow the schema. They might not. The matcher has to handle both cases without a language model in the loop.

Eleven rounds of experimentation already established the core finding: the schema given to the writing agent is the largest single factor. Writers with the schema reach 83–92% coverage on unseen conditions. Writers without it reach 20–36%, and the number doesn't converge — every new set brings new phrasing in dozens of categories. No amount of deterministic rule-stacking closes that gap.

## Three tiers, each additive

The design organises matching into three strictness tiers, each adding capability on top of the previous:

![Statement matching tiers with verification](images/statement-matching-tiers.svg)

**Strict** is the canonical checker — the same `ClauseChecker.check()` that sub-project 1 built. It matches exact shapes with word-class normalisation. This is the only tier proven safe where a wrong reading has consequences.

**Schema** adds a structural pre-pass: seven composable text→text transforms that handle the gap between how schema-aware writers actually phrase things and what the canonical checker expects. Sentence splitting, equivalent wordings, reference rewrites, coordination splitting. Each stage is a function `String → List<String>` — composable, independently testable, with a hard cap of 64 total candidates to prevent combinatorial explosion from adversarial input.

**Flexible** adds a type-driven assembler. Classify every word (MODEL, LITERAL, CRITICAL, GLUE, or UNKNOWN), reject on any unknown, generate every well-typed tree by exhaustive enumeration, accept if exactly one survives normalisation. The experiments showed 40–60% first-choice coverage for writers without the schema, but a 24% wrong-accept rate under attack. It stays behind a release gate until the safety checks are built and re-attacked.

The tiers short-circuit: if strict matches with one tree, schema and flexible don't run. This isn't just an optimisation — the spec review found that running all tiers produces false ambiguity. Schema's rewrites on text that strict already matched can generate structurally different candidates that resolve to different trees, even though the wordings are equivalent. The EQ invariant (every equivalence pair must produce the same normalised tree) prevents this, but only if strict's match stops the pipeline from testing it.

## Independent verification closes the safety gap

The key insight from round 11 was that "exactly one reading" is necessary but not sufficient. Every wrong accept found across all rounds was a unique reading — the check catches disagreeing readings but not a single wrong reading with no rival.

Four independent verifiers run on every accepted reading, regardless of which tier produced it:

**Conservation** checks that every meaning-carrying word in the original text appears in the tree with the same count and polarity. This is a new `TreeConservationCheck` — not the existing string-comparison `ConservationCheck`, which compares two texts for critical-word preservation. The new implementation maps tree nodes back to words and checks the mapping against the original. It removed wrong accepts from three different layers in the experiments.

**Construction rules** check structural validity: relation direction, modifier attachment, no self-comparison, indefinite inside negation. Ported from round 11's FIX rules. One known wrong accept under attack (the possessive+kind rule) — the new blind attack set will decide whether the rule needs tightening.

**"No invented things"** closes the leading residual cause. A definite reference (`the customer`) with no prior introduction must resolve through exactly one model relation from an already-bound thing. Zero → reject. Two or more → reject. This catches the case where `the customer` with no antecedent gets assigned an unrelated thing — 4 of 5 fresh wrong accepts in round 11.

**Consistency** catches contradictory single-valued property assertions on the same thing. Implemented as a standalone function, not an interface — the spec review correctly identified that designing an interface for a future rule validation system would be premature. The integration point is the typed tree representation itself; both the NLP verifier and a future rule validator operate on `Clause` trees from the same API module.

## The miss path and what it defers

Statements that no tier matches follow the miss path: structured diagnostics flow to an external normaliser, which produces a canonical text and tree. That becomes an exact-statement entry — keyed by canonical text with literal value placeholders, admitted automatically for future occurrences.

I designed `AdmissionStore` as an SPI in `rule-language-api` with an in-memory default. The hard persistence questions — tenant scoping, model-version migration, what happens to entries when the model changes — depend on how often run-time statements repeat, which hasn't been measured. The SPI lets the mechanism work end-to-end while keeping those decisions open.

The spec review surfaced a subtle cycle: an admission hit gets re-verified against the current verification pipeline (because verification rules may have been strengthened since admission). If re-verification fails, the entry is invalidated — but the miss path might then produce the same tree again, re-admit it, and loop. The anti-cycling guard is simple: re-admission with the same normalised tree is a no-op. A re-admission is accepted only if the tree differs or the verification pipeline has changed.

## What this opens up

The 14-task implementation plan is written. The interesting question is what the experiment harness reveals when the full pipeline runs against the existing sentence and attack sets from rounds 8–11 — those sets have never been run through the tier orchestrator, only through the individual experimental stages that the tiers formalise. The numbers will be different, and the direction of the difference will tell us whether the composition of stages helps or hurts.

The flexible tier's release gate is the real test. Building "no invented things" and the consistency check doesn't just serve run-time matching — it establishes the verification infrastructure that a future rule validation system can call. The spec review pushed back on designing that system's interface now, and rightly so. But the pieces are landing in the right place.
