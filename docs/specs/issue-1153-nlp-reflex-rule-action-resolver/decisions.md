# Decisions — platform#1153: NLP Reflex Rule Action Resolver

## D1: Scope — wire both action modes

**Choice:** Wire both standard ActionForm-based resolution AND the new mcp-normalised mode in this issue
**Alternatives:**
- mcp-normalised only — cleaner scope but leaves the standard path disconnected
- Wire standard first, then mcp-normalised — two issues for a tightly coupled change
**Rationale:** The standard ActionRegistry path is a prerequisite for the mcp-normalised path — both need RuleParser to process thenLines. Doing them together avoids a half-wired intermediate state.
**Trade-offs:** Larger issue scope
**Sources:** RuleParser.java:47 (actions = List.of()), ActionRegistry.java, StructuralTree.Rule.thenLines
**Exploration:** quick
**Status:** captured

## D2: Resolution confidence — AUTO_EXECUTE required at registration time

**Choice:** mcp-normalised action resolution at registration time must achieve AUTO_EXECUTE confidence band
**Alternatives:**
- CONFIRM or higher — accept lower confidence but require runtime confirmation
- Any Resolved — defer confidence concerns to fire time
**Rationale:** Registration-time resolution is the core design principle. If the reflex pipeline can't resolve with high confidence, the rule should be rejected with a diagnostic — fail early, no ambiguity at fire time.
**Trade-offs:** Rules with action text that only reaches CONFIRM band are rejected; authors must rephrase or register variations first
**Sources:** Issue #1153 proposed design, ConfidenceScore.java, ReflexEvaluator.evaluateAutoExecute()
**Exploration:** quick
**Status:** captured

## D3: Parameter binding — direct binding mapper

**Choice:** New mapper that takes CheckScope bindings (typed things from rule conditions) and maps them to ToolMapping field slots by type/name
**Alternatives:**
- Reuse ParameterResolver SPI — convert bindings to ResolutionTrace, gets LLM-backed resolution for free
- Both layered — direct mapper first, ParameterResolver for unresolved slots
**Rationale:** Rule bindings are deterministic typed things from the condition side. A direct mapper is simpler, deterministic, and doesn't need LLM involvement. Rule actions should be fully resolved at registration time.
**Trade-offs:** No LLM-backed relative reference resolution (but that doesn't apply to rule bindings anyway — rules don't have conversational context)
**Sources:** CheckScope.java, ActionRegistry.findBinding(), ToolMapping.fieldMappings
**Exploration:** quick
**Status:** captured

## D4: Recursion guard — channel architecture is sufficient

**Choice:** No explicit recursion guard. The DRL channel.send() is fire-and-forget — the consequence completes before the MCP call runs.
**Alternatives:**
- Add recursion guard — track MCP-call depth
- Defer to future issue
**Rationale:** The DRL consequence execution model is inherently non-reentrant. channel.send() posts to a channel; the MCP call executes outside the rule engine's firing cycle. Document the boundary.
**Trade-offs:** If the execution model changes in the future, this assumption needs revisiting
**Sources:** DrlPlanner.java (channels["actions"].send()), DrlEmitter.java
**Exploration:** quick
**Status:** captured

## D5: Action mode declaration — in-rule metadata

**Choice:** Rules declare their own action mode as a metadata line in the rule text (e.g. `action-mode: mcp-normalised`)
**Alternatives:**
- Registration-time config — caller specifies mode when compiling
- Both with override — rule declares default, registrar can override
**Rationale:** Self-contained, portable, auditable. The action mode is a property of the rule's intent, not of its registration context.
**Trade-offs:** Slight increase in parser complexity
**Sources:** StructuralTree.Rule, OutlineParser.java
**Exploration:** quick
**Status:** captured

## D6: Architecture — sealed ActionResolution, parse-time resolution

**Choice:** Introduce sealed `ActionResolution` with `Compiled` and `McpNormalised` variants. Resolve at parse time. RuleTree.actions becomes List<ActionResolution>.
**Alternatives:**
- Thin wrapper (store intent name as ActionId, fire-time lookup) — minimal change but loses registration-time guarantee
- ActionMode enum on RuleTree with deferred resolution — violates registration-time principle
**Rationale:** Honours the issue's core principle of registration-time resolution. Sealed types give exhaustive handling in DrlCompiler. Rule tree is fully resolved — no runtime ambiguity.
**Trade-offs:** RuleParser gains dependency on IntentNormaliser/ToolMappingRegistry (confined to mcp-normalised path via strategy injection)
**Sources:** IntentResolution.java (sealed pattern), Action.java, RuleTree.java, ReflexEvaluator.java
**Exploration:** quick
**Status:** captured

## D7: Resolver injection — ActionResolver strategy interface

**Choice:** New `@FunctionalInterface ActionResolver` in rule-language-api. RuleParser takes `Optional<ActionResolver>`. Standard path uses ActionRegistry directly; mcp-normalised path delegates to an ActionResolver implementation that wraps IntentNormaliser+ToolMappingRegistry.
**Alternatives:**
- Constructor injection — RuleParser gets IntentNormaliser and ToolMappingRegistry as optional args. Couples rule-language to platform-api NLP types.
- Callback on RuleTree — RuleParser stores raw thenLines, resolution is a post-parse step. Loses parse-time validation.
**Rationale:** Keeps rule-language decoupled from platform-api NLP types. The strategy interface lives in rule-language-api (zero-dep). The implementation that wraps IntentNormaliser lives in a higher module.
**Trade-offs:** One more interface, but it's a natural seam
**Depends on:** D6 (sealed ActionResolution)
**Sources:** RuleParser.java, ActionRegistry.java, IntentNormaliser.java
**Exploration:** quick
**Status:** captured

## D8: DRL consequence — same channel, structured payload

**Choice:** Emit mcp-normalised actions to the same `channels["actions"]` channel but with a structured JSON payload containing toolName, parameterTemplate, and binding values. The channel consumer distinguishes compiled vs mcp-normalised by payload shape.
**Alternatives:**
- Separate mcp-actions channel — clear separation but requires a new channel listener
- Direct tool invocation in consequence — most direct but couples DRL to CDI
**Rationale:** Reuses the existing action channel infrastructure. The consumer already handles string payloads; enriching to JSON is backward-compatible if the consumer checks for JSON shape.
**Trade-offs:** Consumer must handle two payload shapes
**Depends on:** D6 (sealed ActionResolution)
**Sources:** DrlPlanner.java, DrlEmitter.java
**Exploration:** quick
**Status:** captured
