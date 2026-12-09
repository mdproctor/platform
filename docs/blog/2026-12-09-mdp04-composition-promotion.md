---
entry_type: note
subtype: diary
date: 2026-12-09
title: "Composition Promotion — Teaching the Normaliser to Learn Compound Intents"
projects:
  - casehubio/platform
tags: [nlp, intents, composition, learning-loop]
refs: ["#1052", "#1083", "#1084", "#1085", "#1086"]
publish: false
---

# Composition Promotion — Teaching the Normaliser to Learn Compound Intents

The IntentNormaliser resolves text to atomic intents — one input, one intent. But users don't think in atoms. They say "check my balance and then transfer fifty pounds." Two intents, one utterance. The normaliser handles each piece when the caller splits it, but until now there was no mechanism to notice that the *combination* keeps recurring, and that it might be worth treating as a first-class intent of its own.

That's what Phase 3 of the normalisation engine adds: a composition promotion pipeline. We designed and built the foundation in a single session — from spec through reviewed implementation.

## The Design Problem

The interesting question wasn't "how do you detect co-occurrences" — that's counting. The interesting question was *what data structure makes shared sub-sequences visible without a separate analysis pass.*

We explored formal DAWGs (Directed Acyclic Word Graphs) for shared prefix/suffix merging. The research was useful — ClauseCompose for compound utterance decomposition, CloSpan for closed sub-sequence mining — but the literature gap was revealing: existing multi-intent work models only *parallel* relationships between co-occurring intents. Nobody models sequential dependencies ("check balance *then* transfer"). That's exactly the gap this design fills.

The formal DAWG didn't survive the design review. Classical DAWGs need the complete word set upfront; incremental insertion degrades the sharing property. We landed on a simpler adjacency-list graph with a bidirectional index — O(1) edge insertion, shared component statistics emerging naturally from the reverse lookup.

![Composition Promotion Pipeline](images/2026-12-09-composition-pipeline.svg)

## Two-Tier Scoring

Every co-occurrence creates a compound candidate immediately — no frequency threshold to become a candidate. The scoring is what separates signal from noise.

**Mechanical dimensions** update on every session report: decayed frequency (exponential, 30-day half-life), complexity (inverse component count — simpler compounds score higher), and parameter compatibility (how cleanly component parameters compose without name conflicts).

**LLM dimensions** are computed on-demand when the mechanical composite crosses 0.5: coherence ("can this compound be expressed as a single utterance?") and distinctiveness ("does the combination mean something the parts don't?"). Cached with a 7-day TTL. When no LLM is available, the pipeline defers — it never guesses.

The key insight came from the user: *why gate on frequency at all?* Create the candidate immediately, let scoring and decay sort the wheat from the chaff. This shifts the architecture from a detection threshold to a continuous ranking system with natural eviction. Much cleaner.

## What's Built

Seven commits across `platform-api` and `intent-normaliser`:

- **SPI layer** (`IntentSessionReporter`, `ResolvedStep`, `CompositionMode`) — callers report ordered intent sessions. The normaliser stays stateless. `NoOpIntentSessionReporter` @DefaultBean discards sessions when the composition module isn't present.

- **Composition graph** (`InMemoryCompositionGraphStore`) — tenant-scoped adjacency list with SHA-256 candidate IDs. The reverse index (`findByComponent`) is what gives you corpus-wide statistics: component hub scores, shared membership detection.

- **Scoring + evaluation** — `MechanicalScorer` for the incremental path, `CompositionEvaluator` with a functional `LlmInvoker` interface for the on-demand LLM path. `EvaluationTrigger` manages the threshold-based state transition.

- **Validation** — `CompositionValidator` checks namespace scope, coherence gate (hard minimum 0.7), authority (all components registered), and collision detection via the existing `CollisionDetector`.

- **Variation generation** — `VariationGenerator` produces combinatorial phrasings using mode-aware connectors: "then/after/followed by" for sequential, "and/plus/as well as" for unordered.

- **Lifecycle** — `DecayScheduler` applies exponential decay and enforces per-namespace cardinality limits. `CompositionStartupRecovery` re-registers promoted intents on restart. `PromotedIntentSourceRegistry` closes the feedback loop back to candidate confirmation rates.

## What's Left

The building blocks are in place but not yet composed into an end-to-end promotion pipeline. CDI wiring, the approval gate, cascade collapse, and the LLM-assisted validation checks (parameter safety, boundedness) are follow-up work in #1086. Startup recovery needs `registerPromotedTemplate` on `AdaptiveTemplateRegistry` (#1093) — a cross-module change into `template-registry-llm`.

The composition model supports two modes — `SEQUENTIAL` and `UNORDERED` — but conditional dependencies ("transfer if balance sufficient") are deferred to #1092. The annotation-based extension path is designed but not needed yet.
