---
layout: post
title: "Activating the Learning Loop"
date: 2026-12-12
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [intent-normaliser, calibration, spi, learning-loop, metrics]
---

# Activating the Learning Loop

The intent normaliser has had a learning loop since Phase 1 — confirm a resolution, register the phrase as a variation, resolve mechanically next time. All the pieces existed. None of them were wired together.

The `NoOpCalibrationStore` was returning defaults. `IntentFeedback` had no CDI bean when `intent-normaliser` wasn't on the classpath. `CalibrationStore` tracked precision per namespace, but `InMemoryCalibrationStore` lost everything on restart. The loop was structurally present and functionally inert.

## The SPI split

The interesting decision was what to do about `CalibrationStore` persistence. The store holds four counters per namespace — auto correct, auto incorrect, confirm correct, confirm incorrect — and derives thresholds from observed precision. The data is tiny and changes infrequently.

I split it into algorithm and storage. `AdaptiveCalibrationStore` keeps the threshold adjustment logic — the part that decides whether 60% precision on AUTO_EXECUTE means raising the threshold by two steps. `CalibrationCounterStore` is the new SPI underneath it, responsible only for persisting the raw counters.

![CalibrationStore SPI split — algorithm separated from storage](images/2026-12-12-calibration-spi-split.svg)

The in-memory implementation uses `ConcurrentHashMap.compute()` for atomic updates — the original `InMemoryCalibrationStore` used `AtomicLong` per counter, but once the counters became a record, the read-increment-save cycle needed CAS semantics at the map level instead. Claude caught the race condition in review; we added a `compute()` method to the SPI with an atomic override in the in-memory store.

The file-backed implementation writes YAML via Jackson. Reads are cached in memory after the first load; writes are synchronized. For four counters per namespace, this is more than sufficient. A JPA adapter could be added later if cross-instance consistency becomes important — the SPI is there, the algorithm doesn't care.

## The full loop

![Learning loop data flow](images/2026-12-12-learning-loop-flow.svg)

With the `@DefaultBean` stubs in place, any app that depends on `intent-normaliser` now gets working defaults for all four NLP SPIs — `IntentNormaliser`, `IntentFeedback`, `CalibrationStore`, `IntentRegistry`. The `TemplateBackedIntentFeedback` is `@ApplicationScoped` and displaces the no-op when `intent-normaliser` is on the classpath. CDI handles the rest.

The integration test validates the cycle end to end: resolve an intent, confirm it, verify the variation lands in the corpus, verify the corpus maps the phrase back to the canonical intent. Seven tests covering the happy path, namespace isolation, missing corpus handling, and the calibration feedback effect on thresholds.

## Metrics

`IntentMetrics` tracks four counters per namespace: mechanical resolves, LLM fallthroughs, promotions, and rejections. `TemplateBackedIntentFeedback` records promotions on successful variation registration and rejections when the collision detector blocks one. The counters are surfaced via `IntentNormaliserReportProvider`, a `DomainReportProvider` that makes per-namespace metrics available through MCP domain reports.

The mechanical-resolve and LLM-fallthrough counters are wired but not yet recorded — that instrumentation belongs in the normaliser itself, which is Phase 2 territory.

This is Phase 1 complete. The learning loop activates, persists, and reports. Phase 2 adds context-aware evaluation — trace-aware parameter resolution, session frequency tracking, and the LLM-backed implementations from agency that give the loop its intelligence.
