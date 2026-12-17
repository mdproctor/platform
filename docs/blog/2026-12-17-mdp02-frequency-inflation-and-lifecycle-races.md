---
layout: post
title: "Frequency Inflation and Lifecycle Races"
date: 2026-12-17
entry_type: note
subtype: diary
projects: [casehubio/platform, casehubio/agency]
tags: [intent-normaliser, co-occurrence, multiswarm, speech, lifecycle, scoring]
---

# Frequency Inflation and Lifecycle Races

Three bugs, two repos, one theme: implicit assumptions about ordering and identity that hold until they don't.

## The corpus analyser was gaming its own scores

The co-occurrence detection pipeline (#1091) landed last session. This session I hit a scoring distortion hiding in its daily analysis path.

`CorpusCoOccurrenceAnalyser.recordCandidate()` calls `graphStore.recordObservation()` for every significant pair on every analysis run. The problem: `recordObservation()` increments `CandidateScores.frequency` unconditionally. Session-reported candidates get one tick per real user session — that's correct. But corpus-discovered candidates get one tick per analysis run. Run the analyser daily for a month, and a pair that no user has ever explicitly triggered accumulates `frequency=30`, distorting `decayedFrequency` scoring against legitimately popular pairs.

The dual semantics were invisible because frequency and NPMI serve different roles. Frequency measures user demand. NPMI measures statistical co-occurrence strength. The corpus analyser was writing both through the same door, and frequency was counting footsteps instead of visitors.

The fix adds `recordCorpusObservation()` to `CompositionGraphStore`. It creates candidates with `frequency=0` (no user session triggered this — the analyser found it statistically) and updates existing candidates without touching frequency. The corpus signal flows through NPMI; the demand signal stays clean.

## A three-line ordering fix in MultiSwarmRuntime

Agency #608 is a subtler version of the same theme — implicit ordering that holds in practice but isn't enforced. `MultiSwarmTopology.configure()` creates a `MultiSwarmRuntime` and stores it by case ID. `onRegistered()` looks up the runtime to create a scorer for the new swarm. If a swarm registers before `configure()` runs for its case, the scorer is silently dropped.

The engine lifecycle happens to call configure before register. But the contract is implicit, and `MultiSwarmRegistry` already exposes `activeSwarms(caseId)` — it just wasn't being called at the right moment.

Three lines in `configure()`: after creating the runtime, scan the registry for existing swarms and backfill their scorers. The ordering dependency disappears because the runtime catches up regardless of what arrived first.

## Five findings from one code review

The speech-ws defects (#577) came from the branch review of #559. Five findings, one already fixed by #573, four addressed here.

The most interesting is the session registration race. `SpeechWebSocket.onOpen()` constructs a `SpeechSession`, wires up cognition, starts a proactive tick thread, configures attention policies and endpoint detection — then, as the final act, puts the session into the `sessions` map. If `onClose` fires during that setup window, it finds nothing to release. The session object, its proactive thread, and its attention policy all leak.

The fix is to register the session in the map immediately after construction, before the remaining setup. If `onClose` races in during cognition init or attention policy setup, it finds the session and closes it cleanly. The remaining setup on a closed session is harmless — the methods are null-safe and the proactive thread checks `isClosed()` on every tick. This same change also fixes the failed-open case: when `onOpen` throws after session construction, `releaseConnectionState` can now find and close the session instead of leaking it.

The speaker identity fix is a straightforward guard: `handleSpeakerIdentify` now checks `registeredSpeakers()` before allowing enrollment over an existing name. And both `handleStop` and `handleText` now send a generic error message to the client instead of `e.getMessage()`, which could expose JDBC connection strings, internal class names, or other details that belong in server logs, not on a WebSocket.

## What's left

Platform #809 — plugin generator parameter transformation — is next in the queue. It's M/High: generated plugin call chains compile (thanks to `var`) but fail at runtime because raw plugin parameters hit SPI methods that expect domain objects. A different kind of implicit contract — the compiler trusts that the types match, and they don't.
