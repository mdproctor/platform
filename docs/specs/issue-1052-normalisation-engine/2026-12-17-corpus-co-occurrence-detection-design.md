# Corpus-wide Co-occurrence Detection — Design Spec

**Issue:** casehubio/platform#1091
**Parent:** casehubio/platform#1052 (Normalisation Engine)
**Depends on:** #1084 (CompositionObserver and graph store)

## 1. Overview

Corpus-wide co-occurrence detection is a complementary observation source for the composition promotion pipeline. While session-scoped observation (`IntentSessionReporter` → `CompositionObserver`) captures patterns that individual callers explicitly report, corpus-wide detection discovers patterns that emerge across the population — intent pairs that co-occur in many users' interactions but that no single session reports frequently enough to trigger Phase 3 promotion.

The system has three parts:

1. **Event recording** — a decorator on `IntentNormaliser` that logs every resolve() outcome to a `ResolutionEventStore`
2. **Corpus analysis** — a periodic batch job that reconstructs sessions from the event log, computes NPMI for intent pairs, and feeds significant co-occurrences into the existing `CompositionGraphStore`
3. **Score integration** — a new `corpusNpmi` dimension in `CandidateScores` that captures population-level co-occurrence strength alongside existing session-frequency scoring

## 2. Event Recording Layer

### 2.1 ResolutionEvent

```java
record ResolutionEvent(String id, String namespace, String tenancyId,
                       String principalId, String text, ResolutionOutcome outcome,
                       String intentName, Instant timestamp) {}
```

All fields in `io.casehub.platform.nlp.intent`.

- `outcome` — enum `ResolutionOutcome`: `RESOLVED`, `AMBIGUOUS`, `UNRESOLVED`, `OUT_OF_SCOPE`
- `intentName` — populated for RESOLVED (the matched intent); null for others
- For `Composed` results from `DecomposingIntentNormaliser`, the recorder stores one event per clause resolution (same principalId, same timestamp group) so NPMI operates on atomic intent pairs
- All outcomes are recorded for observability and audit. The corpus analyser filters to RESOLVED outcomes only when computing NPMI — OutOfScope events have no AtomicIntent to reference, and Ambiguous events would incorrectly credit all candidate intents

### 2.2 ResolutionEventStore

```java
interface ResolutionEventStore {
    void append(ResolutionEvent event);
    void appendBatch(List<ResolutionEvent> events);
    List<ResolutionEvent> query(ResolutionEventQuery query);
    Optional<Instant> watermark();
    void updateWatermark(Instant timestamp);
}
```

`ResolutionEventQuery` supports filtering by:
- `namespace` — required
- `tenancyId` — required
- `outcomeFilter` — optional set of `ResolutionOutcome` values
- `after` / `before` — optional time range (inclusive/exclusive)
- `limit` — optional result cap

The watermark tracks the last-processed event timestamp for checkpoint recovery after restart.

Lives in `intent-normaliser` module (not platform-api — single consumer). `InMemoryResolutionEventStore` as `@DefaultBean`. Promote to platform-api only if a second consumer appears.

### 2.3 ResolutionEventRecorder

CDI decorator on `IntentNormaliser`, priority `APPLICATION + 300` (after `DecomposingIntentNormaliser` at `APPLICATION + 200`). Sees the final pipeline output including decomposition results.

The decorator buffers events in a bounded in-memory queue (configurable capacity, default 1000). A background timer flushes the buffer to the event store periodically (configurable interval, default 5s). The resolve() hot path does only `queue.add()` — microsecond overhead.

Gated by `casehub.intent.composition.corpus.enabled` (default `false`). When disabled, the decorator is a no-op passthrough.

## 3. Corpus Analysis Engine

### 3.1 Session Reconstruction

The `CorpusCoOccurrenceAnalyser` queries the event store for all RESOLVED events since the last watermark, partitioned by (namespace, tenancyId). Within each partition, events are grouped by principalId and sorted by timestamp. An inactivity gap exceeding the configurable timeout (`casehub.intent.composition.corpus.session-timeout`, default 300s) splits events into separate sessions.

Sessions with fewer than 2 Resolved events are discarded — single-intent sessions contribute nothing to co-occurrence.

The analyser recomputes NPMI from the full event log on each run (querying all RESOLVED events, not just those since the last watermark). The watermark serves as a progress marker for incremental session reconstruction — new events are appended to the reconstructed session set. This avoids the need for a separate persistent count store while keeping the analysis correct. For large event volumes, the event store's time-range filtering keeps query cost proportional to the analysis window.

### 3.2 NPMI Computation

For each (namespace, tenancyId) partition, compute Normalized Pointwise Mutual Information across all reconstructed sessions:

- **Corpus** = set of all sessions in this partition (accumulated across analysis runs)
- **P(A)** = fraction of sessions containing at least one Resolved event for intent A
- **P(A,B)** = fraction of sessions containing Resolved events for both A and B
- **NPMI(A,B)** = log₂(P(A,B) / (P(A) × P(B))) / −log₂(P(A,B))

Result is bounded [-1, 1]. Values near 1 indicate strong co-occurrence; near 0 indicates independence; negative indicates avoidance.

**Filtering before computation:**
- Intent pairs with co-occurrence count below minimum threshold (`casehub.intent.composition.corpus.min-cooccurrence`, default 3) are excluded
- Only RESOLVED events contribute to NPMI — the event store records all outcomes for observability, but the analyser filters by outcome

### 3.3 Candidate Recording

For each intent pair with NPMI above the significance threshold (`casehub.intent.composition.corpus.npmi-threshold`, default 0.3):

1. **Mode-aware lookup:** query `CompositionGraphStore.findByComponent()` for both intents in the pair. If a session-reported candidate exists for this intent pair (any mode), reinforce that candidate via `recordObservation()` with its existing mode — no duplicate UNORDERED candidate is created. This avoids the mode-mismatch ID collision where `computeId()` includes mode in the hash.

2. **New candidate:** if no existing candidate matches, create a new UNORDERED candidate via `recordObservation()`. UNORDERED is the safe default because corpus analysis can observe co-occurrence but cannot determine whether ordering matters.

3. **Score update:** set the `corpusNpmi` dimension on the candidate's `CandidateScores`.

4. **Provenance:** mark the candidate's observation sources to include `CORPUS_ANALYSED`.

### 3.4 Scheduling

`@Scheduled` with configurable cron expression (`casehub.intent.composition.corpus.schedule`, default daily at 02:00). Runs BEFORE `DecayScheduler` to ensure newly discovered candidates aren't immediately archived by decay.

After completion, the watermark is updated to the latest processed event timestamp. On restart, the watermark is recovered from the event store and analysis resumes from that point — no full event replay.

## 4. Score Integration

### 4.1 CandidateScores Extension

```java
record CandidateScores(
    int frequency, Instant lastObserved,
    double decayedFrequency, double complexity, double parameterCompatibility,
    Double coherence, Double distinctiveness, Double confirmationRate,
    Double corpusNpmi,
    double compositeScore) {}
```

`corpusNpmi` is nullable, following the same pattern as `coherence` and `distinctiveness`. When null, excluded from the weighted average rather than treated as zero.

### 4.2 Composite Score Weights

| Dimension | Old Weight | New Weight | Rationale |
|-----------|-----------|-----------|-----------|
| decayedFrequency | 0.30 | 0.25 | Reduced to make room for corpus signal |
| complexity | 0.10 | 0.10 | Unchanged |
| parameterCompatibility | 0.15 | 0.10 | Slight reduction — less decisive than co-occurrence |
| coherence (LLM) | 0.25 | 0.20 | Slight reduction |
| distinctiveness (LLM) | 0.20 | 0.15 | Slight reduction |
| corpusNpmi | — | 0.15 | Population-level co-occurrence signal |

All configurable via `casehub.intent.composition.weights.*`. Weights are normalised across available (non-null) dimensions, same as existing behaviour in `MechanicalScorer`.

### 4.3 MechanicalScorer Update

`MechanicalScorer.updateScores()` preserves the existing `corpusNpmi` value when recomputing mechanical scores on session observation. Corpus analysis sets `corpusNpmi` independently via the analyser. The composite score formula includes `corpusNpmi` when non-null, using the same null-exclusion normalisation as `coherence` and `distinctiveness`.

## 5. Provenance Tracking

### 5.1 ObservationSource

```java
enum ObservationSource { SESSION_REPORTED, CORPUS_ANALYSED }
```

### 5.2 CompoundCandidate Extension

```java
record CompoundCandidate(String id, String namespace, String tenancyId,
                         List<ComponentRef> components, CompositionMode mode,
                         CandidateScores scores, CandidateState state,
                         int evaluationAttempts,
                         Set<ObservationSource> observationSources,
                         Instant firstObserved, Instant lastObserved) {}
```

`InMemoryCompositionGraphStore.recordObservation()` accepts an `ObservationSource` parameter and adds it to the candidate's set. A candidate observed by both sources has `{SESSION_REPORTED, CORPUS_ANALYSED}`. Existing callers (`CompositionObserver`) pass `SESSION_REPORTED`; the corpus analyser passes `CORPUS_ANALYSED`.

Visible in the corpus health dashboard (`CompoundCandidateStats` can report source distribution).

## 6. Multi-tenancy and Namespace Boundaries

**Multi-tenancy:** NPMI is computed per-tenant per-namespace, matching the existing system's unconditional tenancy filtering. All `CompositionGraphStore` queries and `computeId()` hashing include `tenancyId`. Small tenants with insufficient data simply won't generate statistically significant NPMI scores — the minimum co-occurrence threshold naturally gates this.

**Namespace boundaries:** The analyser operates within namespace boundaries only. Composition validation (Phase 3 spec §5.4 step 3) requires all components in the same namespace. Cross-namespace intent pairs cannot be promoted and are not analysed. The event store records namespace per event; the analyser partitions by namespace before computing NPMI.

## 7. Configuration

| Property | Default | Description |
|----------|---------|-------------|
| `casehub.intent.composition.corpus.enabled` | `false` | Master toggle for event recording and analysis |
| `casehub.intent.composition.corpus.session-timeout` | `300` | Inactivity gap (seconds) for session reconstruction |
| `casehub.intent.composition.corpus.min-cooccurrence` | `3` | Minimum co-occurrence count before NPMI computation |
| `casehub.intent.composition.corpus.npmi-threshold` | `0.3` | Minimum NPMI to record a candidate |
| `casehub.intent.composition.corpus.schedule` | `0 0 2 * * ?` | Analysis cron expression |
| `casehub.intent.composition.corpus.buffer-capacity` | `1000` | Event buffer size before flush |
| `casehub.intent.composition.corpus.flush-interval` | `5s` | Buffer flush period |
| `casehub.intent.composition.weights.corpusNpmi` | `0.15` | Composite score weight for corpus NPMI |

## 8. Interaction with Existing Components

| Component | Interaction |
|-----------|-------------|
| `IntentNormaliser` | ResolutionEventRecorder wraps it as a decorator at priority APPLICATION + 300 |
| `DecomposingIntentNormaliser` | Recorder sees its output — Composed results are split into per-clause events |
| `AutoPromotingIntentNormaliser` | Recorder sees its output — auto-promoted confirmations are recorded as RESOLVED |
| `CompositionObserver` | Unchanged. Session-reported candidates continue to flow through the existing path. Corpus analysis reinforces or supplements these candidates |
| `CompositionGraphStore` | Shared store. Corpus analyser calls `recordObservation()` and `updateScores()` |
| `MechanicalScorer` | Updated to include `corpusNpmi` in composite score calculation |
| `CompositionEvaluator` | Unchanged. Candidates from both sources enter LLM evaluation through the same threshold |
| `DecayScheduler` | Corpus analyser runs before decay to prevent immediate archival of newly discovered candidates |
| `IntentMetrics` | Unchanged. IntentMetrics continues to track aggregate counters; the event store tracks individual events |

## 9. Not In Scope

- **Sequence mining (CloSpan/BIDE)** — NPMI on pair-wise co-occurrence covers the primary use case. Multi-step patterns (3+ intents in order) are a future extension.
- **Cross-namespace co-occurrence** — composition validation requires same namespace. Cross-namespace patterns are a recommendation signal, not a composition signal.
- **JPA-backed event store** — the in-memory `@DefaultBean` is sufficient. A persistent implementation can be provided by a persistence module when needed.
- **Event store eviction/TTL** — events accumulate in-memory. Retention policy deferred to operational tuning.
- **Mode inference from ordering** — corpus candidates default to UNORDERED. Mode-aware lookup ensures session-reported SEQUENTIAL candidates are reinforced rather than duplicated.

## 10. Implementation Issues

| # | Title | Scale | Complexity |
|---|-------|-------|------------|
| platform#1091 | Corpus co-occurrence detection (this spec) | M | Med |

Decomposition into implementation tasks deferred to the implementation plan.

## References

- D1–D12 in `specs/feat-1091-corpus-co-occurrence-detection/decisions.md`
- Phase 3 spec: `docs/specs/issue-1052-normalisation-engine/2026-12-09-composition-promotion-design.md` (§11, §12)
- `CompositionObserver.java` — session-scoped observation (complement)
- `CompositionGraphStore.java`, `InMemoryCompositionGraphStore.java` — shared candidate store
- `CompoundCandidate.java`, `CandidateScores.java` — extended data model
- `MechanicalScorer.java` — composite score calculation (updated)
- `DecayScheduler.java` — scheduling coordination
- `IntentNormaliser.java` — decorated SPI
- `AutoPromotingIntentNormaliser.java` (APPLICATION + 100), `DecomposingIntentNormaliser.java` (APPLICATION + 200) — decorator chain
- `IntentResolution.java` — sealed outcome hierarchy
- Bouma 2009 — "Normalized (Pointwise) Mutual Information in Collocation Extraction"
- casehubio/platform#1052 — parent epic
- casehubio/platform#1084 — dependency (graph store and observer)
