---
layout: post
title: "Multi-Turn Reflex Resolution"
date: 2026-12-13
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [intent-normaliser, reflex, multi-turn, parameter-resolution, trace-context]
---

# Multi-Turn Reflex Resolution

The reflex evaluator was stateless. Each utterance arrived with no memory of what came before — "check my balance" then "transfer half to savings" meant the second turn fell through to the LLM because "half" was just a word, not a computable reference to the balance returned thirty seconds earlier.

The trace data was already there. `ReflexAgentSession` injects a trace record after every reflex execution — intent name, namespace, extracted fields, outcome. It was being written and immediately forgotten.

## The generalisation that unlocked it

The first design instinct was to add a `List<TraceRecord>` parameter to the evaluator. But `TraceRecord` lived in `agent-api`, coupled to the agent execution model. Parameter resolution is a general NLP concept — governance act detection, case lifecycle, any pipeline that resolves then executes could benefit from prior-turn context.

So `TraceRecord` became `ResolutionTrace` in `platform-api`, with field names that dropped the intent coupling:

```java
public record ResolutionTrace(String action, String namespace,
                              Map<String, String> fields, String outcome) { }
```

`action` instead of `intentName`. `fields` instead of `parameters`. `outcome` instead of `resultSummary`. The type now describes what it actually is — a record of a resolved action — without implying it must be an intent.

## Two SPIs, each with one job

The separation that matters: `IntentNormaliser` resolves *which* intent ("transfer" maps to `transfer-funds`). `ParameterResolver` enriches *what values* the fields contain ("half" becomes 2115). Context doesn't change intent identity — it changes field content. Keeping them apart preserves `IntentNormaliser` as a `@FunctionalInterface` and makes each SPI independently replaceable.

The mechanical `ParameterResolver` default is a pass-through — returns fields unchanged. The `TraceParameterResolver` that displaces it runs three phases in sequence:

![Multi-turn resolution flow](images/2026-12-13-multi-turn-resolution-flow.svg)

**Fraction resolution** scans field values for keywords — "half", "double", "a third", "quarter" — and computes against the largest numeric value from the most recent trace. Integer division, truncated. The heuristic is simple: "half" after a balance check targets the balance. When there's ambiguity (multiple numeric fields), the largest wins. For harder cases, the LLM-backed resolver in agency takes over.

**Pronoun resolution** handles "the same account" and "that amount" — prefix matching on "same" and "that", then looking up the matching field name in prior traces. The field name is the key, not the stripped pronoun text.

**Field carryover** fills gaps. If the current intent requires `fromAccountId` but the normaliser didn't extract it, the resolver checks prior traces for an exact name match. When names don't align — `accountId` in the prior trace, `fromAccountId` in the current intent — a configurable alias map bridges them. The alias map is per-namespace and injectable via a module-internal `FieldAliasProvider` SPI.

## The flywheel extends

This follows the same architecture as the learning loop for intent matching. Today, the mechanical resolver handles the common patterns. The LLM resolver in agency handles the rest. Over time, observed LLM resolutions feed back — "half after check-balance always means balance/2" becomes a known pattern promoted to the mechanical tier. The alias map grows from observed field mappings. The enterprise view of this is what makes it interesting: aggregate enough sessions and the mechanical coverage expands without anyone writing rules.

The integration test tells the story concisely: turn 1 checks a balance and produces a trace with `{accountId: "123", balance: "4230"}`. Turn 2 says "transfer half to savings" — the resolver computes `amount: 2115` from the fraction, carries forward `fromAccountId: 123` via alias, and the evaluator has all three required fields. No LLM call. No round-trip. The reflex path handles it mechanically.
