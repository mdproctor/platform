---
layout: post
title: "Session Frequency and the LLM Resolver"
date: 2026-12-13
entry_type: note
subtype: diary
projects: [casehubio/platform, casehubio/agency]
tags: [intent-normaliser, reflex, disambiguation, namespace, llm, parameter-resolver, agency]
series: issue-1084-co-occurrence-detection
---

# Session Frequency and the LLM Resolver

The reflex evaluator iterates namespaces in list order and returns the first match. That ordering comes from configuration — static, identical for every turn in a session. If a user has been doing banking for the last five turns and types something that matches both banking and household namespaces, the winner is whichever namespace the config file listed first.

That is a solvable problem. The session already has the data: `ReflexAgentSession` accumulates a `ResolutionTrace` after every reflex execution, and each trace records its namespace.

## Decay, not counting

The obvious approach is a frequency counter — count traces per namespace, prefer the highest. But a raw count has a blind spot. If a user worked in banking for ten turns early in the session, then switched to household for the last two, banking still wins 10-to-2. The user clearly switched context, and the system is still pointing at the old one.

Exponential decay solves this. Each trace's contribution to its namespace score decays by position from the end of the list:

```
score(namespace) = Σ  0.5^(n - i - 1)
```

The most recent trace contributes 1.0, the previous 0.5, then 0.25. Five early banking traces score 0.484. Two recent household traces score 1.5. Recency dominates without discarding history entirely.

![Decay-weighted namespace scoring after a context switch](images/namespace-frequency-decay.svg)

The implementation is one private method in `ReflexEvaluator` — compute scores from the trace list, sort namespaces by score, feed the sorted list into the existing first-match loop. Empty context returns the original order unchanged. Java's `List.sort()` is stable, so namespaces with no traces preserve their configured positions.

No new types. No new fields in `ReflexAgentSession`. The traces already carry the data; this just reads it.

## Crossing into agency

The companion piece is in a different repo entirely. Platform defines the `ParameterResolver` SPI and provides `TraceParameterResolver` — the mechanical resolver that handles fractions ("half" → divide by 2), pronouns ("the same account" → lookup from traces), and field carryover. These heuristics work for the patterns they recognise and return the input unchanged for everything else.

`LlmParameterResolver` in agency displaces the mechanical resolver via `@Alternative @Priority(200)` when agency is on classpath. It feeds the trace context and current fields to the LLM as a JSON prompt and parses the response back into a field map. The LLM can handle arithmetic, pronouns, and implicit context — inferring a source account after a balance check, for instance — without hardcoded keyword tables.

The CDI priority chain means apps choose their resolver by classpath composition:

| Priority | Resolver | Needs |
|----------|----------|-------|
| `@DefaultBean` | No-op | Nothing |
| `@Priority(100)` | Mechanical (heuristics) | intent-normaliser |
| `@Priority(200)` | LLM-backed | agency |

On transient LLM failure — timeout, parse error, provider unavailable — the resolver returns fields unchanged and the evaluator's existing fallthrough path handles incomplete parameters. The user's utterance reaches the LLM chat path instead of executing mechanically, which is the right degradation behaviour: better to ask the LLM to handle the whole turn than to execute with unresolved "half" as a literal string.

The agency resolver follows the same invocation pattern as `LlmReflectionSynthesizer` — `Instance<AgentProvider>` with an `isUnsatisfied()` guard, `StructuredAgentInvoker.invokeText()` for the LLM call, Jackson for response parsing. One class, one test file with levelled tutorial themes across arithmetic, pronoun, implicit context, and degradation scenarios.

## What this opens up

The frequency signal and the LLM resolver are independent features, but they compose. A session where the user has been in the banking namespace gets banking tried first (frequency), and if the utterance contains "transfer half to savings", the LLM resolver enriches "half" to a computed value from the prior balance trace. Neither feature knows about the other; they stack through the evaluator's existing pipeline.

The mechanical resolver doesn't disappear — it continues to serve every platform deployment that doesn't include agency. The LLM resolver is a strict superset that handles the patterns the heuristics can't reach.
