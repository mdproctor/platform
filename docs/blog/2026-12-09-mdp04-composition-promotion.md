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

That's what Phase 3 of the normalisation engine adds: a composition promotion pipeline. We designed it, built the observation and scoring foundation, then extended the validator with LLM-assisted safety checks and designed the promotion orchestrator.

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

The observation and scoring foundation spans `platform-api` and `intent-normaliser`:

- **SPI layer** (`IntentSessionReporter`, `ResolvedStep`, `CompositionMode`) — callers report ordered intent sessions. The normaliser stays stateless. `NoOpIntentSessionReporter` @DefaultBean discards sessions when the composition module isn't present.

- **Composition graph** (`InMemoryCompositionGraphStore`) — tenant-scoped adjacency list with SHA-256 candidate IDs. The reverse index (`findByComponent`) is what gives you corpus-wide statistics: component hub scores, shared membership detection.

- **Scoring + evaluation** — `MechanicalScorer` for the incremental path, `CompositionEvaluator` with a functional `LlmInvoker` interface for the on-demand LLM path. `EvaluationTrigger` manages the threshold-based state transition.

- **Validation** — `CompositionValidator` runs five checks before any candidate can be promoted: component registration (namespace scope + mechanical authority), coherence gate (hard minimum 0.7), collision detection via `CollisionDetector`, and two LLM-assisted checks — parameter safety (do the component parameters conflict or need dependency wiring?) and boundedness (does the composition create unbounded side effects like "transfer all then close account"?). When no LLM is available, the LLM checks fail explicitly rather than being skipped.

- **Variation generation** — `VariationGenerator` produces combinatorial phrasings using mode-aware connectors: "then/after/followed by" for sequential, "and/plus/as well as" for unordered.

- **Lifecycle** — `DecayScheduler` applies exponential decay and enforces per-namespace cardinality limits. `CompositionStartupRecovery` re-registers promoted intents on restart. `PromotedIntentSourceRegistry` closes the feedback loop back to candidate confirmation rates.

- **CDI wiring** — `CompositionBeans` produces all pipeline POJOs as CDI beans. `LlmInvoker` is resolved from optional `AgentProvider` — null when no LLM backend is on the classpath.

## The Promotion Orchestrator

With the building blocks in place, the remaining piece is the orchestrator — `PromotionPipeline` — that sequences the final steps from PROMOTABLE candidate to first-class AtomicIntent.

The pipeline does six things in order: loads the candidate's LLM evaluation (suggested name, boundary), generates variations via both LLM and combinatorial paths, validates via `CompositionValidator`, checks idempotency (another tenant may have already promoted the same compound), registers in `IntentRegistry` and `VariationCorpus`, then runs cascade collapse.

Cascade collapse is the graph maintenance step that makes the whole system self-consistent. When "check-balance + transfer" is promoted to "check-and-transfer", any parent compound containing that sub-sequence — say "check-balance + transfer + notify" — needs updating. The collapser finds these parents via the reverse index, replaces the promoted sub-sequence with the new atomic reference, and archives the original. The collapsed parent "check-and-transfer + notify" becomes a new candidate with inherited observation history. Depth-limited to 3 to prevent unbounded recursion.

![Cascade Collapse](images/2026-12-10-cascade-collapse.svg)

The approval gate defaults to human review — promotion is a namespace-level decision with cross-tenant impact. An MCP tool surfaces PROMOTABLE candidates for approve/reject. Per-namespace auto-promote is a config flag for namespaces that don't need human review.

The orchestrator is now implemented. `PromotionPipeline.promote()` sequences the full flow, returning a sealed `PromotionResult` — Success, ValidationFailed, AlreadyPromoted, NotFound, or NotPromotable. `CascadeCollapser` handles SEQUENTIAL (contiguous sub-sequence match via `Collections.indexOfSubList`) and UNORDERED (subset match) modes independently. `CompositionPromotionService` provides the approval gate: `listPromotable`, `approve`, `reject`. Everything is wired through CDI producers in `CompositionBeans`, with `VariationCorpus` as an optional dependency — a `NoOpVariationCorpus` fallback when no corpus bean is on the classpath.

One deliberate gap remains: template registration — making promoted intents matchable via `IntentNormaliser.resolve()` — is blocked on a cross-module change into `template-registry-llm`. The promoted intents exist in `IntentRegistry` and `VariationCorpus` but won't resolve from text until that wiring lands.
