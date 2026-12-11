---
entry_type: note
subtype: diary
date: 2026-12-11
title: "Agent Reflex — Teaching Agents to Stop Thinking About What They Already Know"
projects:
  - casehubio/platform
tags: [nlp, intents, agents, reflex, learning-loop, mcp]
refs: ["#1052", "#1087"]
publish: false
---

# Agent Reflex — Teaching Agents to Stop Thinking About What They Already Know

Every agent framework on the market sends every user message to an LLM. Every time. "Check my balance" — LLM call. "Pay the electricity" — LLM call. The same command, phrased the same way, by the same user, for the hundredth time — LLM call. The tokens add up. The latency adds up. And the irony is thick: the system *already knows* what this means. It resolved the same phrasing yesterday. It just can't remember.

The IntentNormaliser we built in Phases 1–3 solves text resolution — mechanical pattern matching with an LLM fallback, a learning loop that grows the mechanical tier from confirmed interactions, and composition promotion for compound patterns. But it sat inside platform, unconnected to the agents that actually process user text. Phase 4 wires it in.

## The Insight

The design started as "wire IntentNormaliser into three repos." Life's Avatar agent needs it for household commands. Qhorus governance needs it for speech act detection. Agency needs it as a framework capability. Three separate integrations.

But the conversation kept collapsing the distinctions. When a human says "check my balance" to their Avatar, that's a speech act — one entity directing another. When an agent commits to a task in a governance channel, that's also a speech act. Qhorus already models inter-entity communication as governance acts. Life's Avatar conversations are the same thing — we'd just never unified them.

And then the framing sharpened further: this isn't about "intent resolution" or "governance detection." It's about giving agents a *reflex* — a learned fast-path that bypasses LLM deliberation for known patterns. The agent is still the agent. It still owns its pipeline, its governance, its accountability. The reflex just accelerates one step: "what does this text mean?"

![Agent Reflex Model](images/2026-12-11-agent-reflex.svg)

## What Makes This Novel

LangChain4j, CrewAI, AutoGen — none of them have this. They all treat the LLM as a stateless oracle: ask it every time, pay every time. An agent with reflexes works differently:

- **Day 1:** Every message goes to the LLM. Cost is high.
- **Week 1:** Confirmed resolutions become mechanical patterns. Common commands stop hitting the LLM.
- **Month 1:** The mechanical tier handles the majority of known patterns. The LLM is reserved for genuinely novel input.

The cost curve drops over time as the agent's reflexes grow. The user can't tell the difference — whether the LLM or the mechanical tier handled their request is invisible.

The boundary is self-enforcing. If the mechanical tier can't resolve confidently, it returns `Unresolved` and the LLM handles it. The confidence calibration from Phase 2 keeps the thresholds honest. The reflex never attempts what it can't handle.

## The Unified Model

The design collapsed "three integrations" into one concept: agents get a reflex capability. The agent's pipeline is unchanged. Governance is unchanged. Routing is unchanged. The only substitution is at the LLM reasoning step — where the agent would ask the LLM "what does this text mean?", IntentNormaliser answers mechanically when it can.

What the agent *does* with the answer varies by domain. Life's Avatar dispatches MCP tool calls — `check-balance` maps to `get_balance`, `extractedFields` map to tool parameters. Governance records obligations and triggers workflows. But the recognition step is the same everywhere.

Qhorus's existing corpus matching was the prototype — a domain-specific fast-path for governance act detection using InMemoryTemplateRegistry. IntentNormaliser generalises it: same resolution engine, plus the learning loop that grows coverage, plus confidence bands that gate execution autonomy.

## The Context Problem

One tension surfaced that wasn't obvious: if the reflex handles a request mechanically, the LLM never sees it. User says "check my balance", reflex handles it, then user says "transfer half of that to savings" — the LLM has no idea what "that" refers to.

The solution is trace injection — a compact record of the reflex exchange injected into conversation history. `[reflex: check-balance → {balance: 4230}]`. Costs prompt tokens on subsequent turns but zero generation tokens. Whether traces are on or off is a runtime configuration: conversational sessions default to traces on, automated pipelines default off, individual requests can override.

## What's Next

Ten implementation issues filed across four repos. The dependency chain: platform's CalibrationStore wiring enables per-namespace thresholds → qhorus gets the IntentNormaliser extraction layer and migrates its corpus patterns → life unifies its Avatar into the governance act model → agency exposes namespace bindings as a framework capability.

The ChatModel integration — a transparent wrapper that intercepts user text and synthesises tool-call responses without hitting the LLM — is noted as future work. The reflex capability is valuable without it; agents can call IntentNormaliser directly and branch on the result. But the ChatModel wrapper is where this ultimately wants to live: the substitution at the exact layer where the LLM call happens, completely invisible to everything above and below.
