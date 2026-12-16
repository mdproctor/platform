---
layout: post
title: "Rules That Speak MCP"
date: 2026-12-16
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [rule-language, mcp, intent-normaliser, reflex, action-resolution]
---

# Rules That Speak MCP

The rule language has had a `then:` section since the outline parser was first written. The parser dutifully captures the action lines. And then `RuleParser` throws them away — `actions = List.of()`. The action side of the language was structural scaffolding with no wiring underneath.

That changes here. We wired both paths: the standard compiled action forms that match against `ActionRegistry` patterns, and a new `mcp-normalised` mode that routes action text through the NLP reflex pipeline — the same `IntentNormaliser` → `ToolMappingRegistry` chain that powers the reflex evaluator.

## Why This Matters

Compiled action forms work well for a closed, pre-declared vocabulary. "Escalate the customer to collections" matches a registered pattern and resolves to an `ActionId`. But CEP rules — event sequences that fire when patterns emerge from a stream — need to call MCP tools that may not be known at model-build time, or that vary per deployment. Requiring every possible action to be pre-registered is too rigid.

The reflex pipeline already knows how to map free text to tool calls with confidence scoring. The question was: can we make that expressiveness available to rules without opening the default action path to ambiguity?

## The Design: Sealed Resolution, Parse-Time Guarantee

The core constraint: resolution at registration time, not fire time. If the system can't resolve the action text with high confidence when the rule is compiled, the rule is rejected with a diagnostic. No ambiguity survives to fire time.

This led to a sealed `ActionResolution` type with two variants:

```java
sealed interface ActionResolution {
    record Compiled(Action action) implements ActionResolution {}
    record McpNormalised(String toolName,
                         Map<String, String> parameterTemplate,
                         String sourceText) implements ActionResolution {}
}
```

The exhaustive switch means every consumer — `FiringAnalysis`, `DrlPlanner`, any future handler — must handle both paths. The compiler catches it if they don't.

![Action Resolution Pipeline](images/action-resolution-pipeline.svg)

A rule declares its action mode in the header:

```
Rule: motion-lights
action-mode: mcp-normalised
When all of the following hold:
- the room has motion detected
then:
- turn on the lights in the room
```

The `OutlineParser` reads `action-mode: mcp-normalised` as metadata. `RuleParser` routes the action text through an `ActionResolver` strategy — for the mcp-normalised path, that's `ReflexActionResolver`, which wraps `IntentNormaliser` + `ToolMappingRegistry`. The resolver requires `AUTO_EXECUTE` confidence band. Anything below that — CONFIRM, ESCALATE — rejects the rule. The resolved tool name, parameter template, and source text are immutable in the rule tree from that point forward.

## The Binding Problem

The interesting wrinkle was parameter binding. Rule conditions produce typed bindings — a `Customer` at ordinal 0, an `Invoice` at ordinal 1. The reflex pipeline's `ToolMapping` has field mappings. We needed to connect the two: at registration time, build a parameter template that maps tool parameter names to binding references (`$0`, `$0.roomId`), and at DRL fire time, substitute those references with actual values from the matched pattern variables.

The `DrlPlanner` now generates two shapes of consequence. Compiled actions get the existing `channels["actions"].send("action-id")`. McpNormalised actions get a structured JSON payload with the tool name, parameters (binding references resolved to DRL variables), and the original source text for audit.

## Backward Compatibility

One decision worth calling out: the default `RuleParser` constructor preserves the old behaviour — no action resolution. Only when you explicitly provide an `ActionRegistry` does the parser attempt to resolve `then:` lines. This was a ruling during implementation — 23 existing tests parsed rules with action lines that weren't registered, and they all broke when the parser started trying to resolve them. The fix was clean: a `resolveActions` boolean that defaults to false for the original constructor.

The other structural change: `CheckScope` and `ActionResolver` moved from `rule-language` to `rule-language-api`. The intent-normaliser module needs to implement `ActionResolver`, and having it depend on `rule-language` (the full parser/checker module) would be the wrong dependency direction. `rule-language-api` is zero-dep — the right home for the SPI.

## What This Opens Up

CEP rules can now express their consequences in natural language. An event sequence fires and the action calls an MCP tool that the rule author described in plain text, resolved at compile time against the registered intent vocabulary. The DRL channel mechanism is fire-and-forget, so there's no recursion risk from a rule-triggered MCP call that itself generates events.

The reflex pipeline's learning loop applies here too. As the mechanical tier grows — confirmed variations get promoted from LLM to regex matching — the confidence for action resolution improves over time. A rule that's rejected today because its action text only reaches CONFIRM band might resolve at AUTO_EXECUTE next month, once enough similar phrasings have been confirmed.
