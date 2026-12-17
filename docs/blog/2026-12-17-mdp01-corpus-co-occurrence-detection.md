---
layout: post
title: "Population-Level Intent Patterns"
date: 2026-12-17
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [nlp, composition, npmi, intent-normaliser]
---

# Population-Level Intent Patterns

The composition promotion pipeline we built in Phase 3 watches for compound intent patterns — users who resolve "check balance" then "transfer funds" in the same session. The observer reports these explicitly, the graph store tracks them, and eventually the system promotes frequently co-occurring intents into new atomic compounds. It works, but it has a blind spot: it only sees what individual callers report.

A pattern that shows up across dozens of users — each triggering it once or twice — never reaches the promotion threshold in any single session. The session-scoped observer misses it entirely.

Corpus-wide co-occurrence detection fills that gap. Instead of waiting for callers to report sessions, we record every `IntentNormaliser.resolve()` call and mine the population for patterns that no individual session reveals.

## The statistical foundation

The core insight is treating the problem like collocation detection in corpus linguistics. We reconstruct "sessions" from the event log — grouping each principal's resolve() calls by inactivity gaps — and then compute NPMI (Normalized Pointwise Mutual Information) across the full population of sessions.

NPMI answers a precise question: do intents A and B appear together in user sessions more often than chance predicts? The normalisation bounds the score to [-1, 1] and eliminates the rare-pair overweighting that makes raw PMI unreliable. A pair that co-occurs in 5 out of 8 sessions while each intent appears individually in 5 out of 8 sessions gets NPMI = 1.0 — perfect co-occurrence. A pair where one intent appears in every session gets NPMI = 0.0 — the co-occurrence is exactly what chance predicts.

The sessions are the sampling unit, not the analysis scope. Each principal's resolve() calls are grouped by a 300-second inactivity timeout. But the NPMI computation spans all sessions in a namespace and tenant — P(A) is the fraction of *all* sessions containing A, not any single user's frequency.

## Three layers, one pipeline

![Corpus co-occurrence detection pipeline](images/corpus-co-occurrence-pipeline.svg)

The implementation has three layers, each with a clean boundary:

**Event recording.** A CDI decorator on `IntentNormaliser` at priority APPLICATION+300 — after `DecomposingIntentNormaliser`, so it sees the final pipeline output including clause decomposition. All outcomes (Resolved, Ambiguous, Unresolved, OutOfScope) go to the `ResolutionEventStore`. For Composed results, each resolved clause becomes its own event. The decorator is wrapped in a try-catch — recording failures must never disrupt the resolve() path.

**Corpus analysis.** A batch job queries RESOLVED events, reconstructs sessions per principal, and computes NPMI for every intent pair. Pairs below a minimum co-occurrence count (default 3) or NPMI threshold (default 0.3) are discarded. What survives goes to the graph store.

**Score integration.** A new `corpusNpmi` dimension in `CandidateScores` sits alongside the existing mechanical and LLM-scored dimensions. The rebalanced weights give it 0.15 — enough to surface corpus-discovered candidates for LLM evaluation, not enough to override strong session-frequency signals.

## Mode-aware merging

The design review caught the sharpest problem before it shipped. The composition graph store's `computeId()` hashes include the composition mode — SEQUENTIAL vs UNORDERED. Session-reported candidates often carry SEQUENTIAL (the caller knows the ordering matters). Corpus analysis can only infer co-occurrence, not ordering, so it defaults to UNORDERED. Same intent pair, different mode, different hash, different candidate — a duplicate the system can't reconcile.

The fix: before creating any candidate, the analyser queries `findByComponent()` for the intent pair. If a session-reported candidate already exists — in any mode — the analyser reinforces that candidate rather than creating a parallel UNORDERED one. New candidates (never seen by session reporting) get UNORDERED as the safe default.

## What it opens up

The feature is gated by `casehub.intent.composition.corpus.enabled` (default false). Turning it on starts recording; the first analysis run surfaces patterns that have been invisible to the session-scoped observer. In namespaces with enough traffic, intent pairs that consistently co-occur across the population will start appearing as composition candidates — without any caller needing to wire `IntentSessionReporter`.

The event store itself has value beyond composition. It's the first per-event record of intent resolution outcomes — debugging, audit, and future metrics enrichment all become possible once the data exists. The in-memory implementation is the starting point; persistent backends can displace the `@DefaultBean` when the data needs to survive restarts.
