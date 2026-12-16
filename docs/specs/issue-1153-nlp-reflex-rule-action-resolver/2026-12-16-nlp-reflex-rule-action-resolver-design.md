# Design: NLP Reflex Rule Action Resolver

**Issue:** casehubio/platform#1153
**Branch:** feat/1153-nlp-reflex-rule-action-resolver
**Date:** 2026-12-16
**Scale:** M / Med
**Parent:** casehubio/platform#1015 (NL compositional layer)

---

## 1. Problem

Rules currently parse their `then:` lines into raw strings (`StructuralTree.Rule.thenLines`) but
`RuleParser` discards them — `RuleTree` is always constructed with an empty action list. The
`ActionRegistry` exists and resolves action text against pre-registered `ActionForm` patterns,
but it is not wired into the parsing pipeline.

For CEP rules and rules that need to call external MCP tools, requiring every possible action to
be pre-registered as an `ActionForm` is too rigid. The reflex pipeline (`IntentNormaliser` →
`ToolMappingRegistry`) already maps free text to tool calls with confidence scoring. Wiring it
to the action side of a rule makes that expressive power available without opening the default
action path to ambiguity.

This issue:
1. Wires the standard `ActionForm`-based resolution into `RuleParser` (the missing connection)
2. Adds a new `mcp-normalised` action mode that resolves through the NLP reflex pipeline

---

## 2. Design Principles

- **Registration-time resolution:** Both action modes resolve at parse/registration time, not
  fire time. If resolution fails, the rule is rejected with a diagnostic.
- **Sealed exhaustiveness:** A sealed `ActionResolution` type with `Compiled` and `McpNormalised`
  variants ensures every consumer handles both paths.
- **Strategy injection:** `RuleParser` stays decoupled from NLP types. An `ActionResolver`
  strategy interface in `rule-language-api` bridges the gap.
- **Fail early:** `mcp-normalised` requires `AUTO_EXECUTE` confidence band at registration
  time — no ambiguity survives to fire time.

---

## 3. New Types

### 3.1 ActionResolution (rule-language-api)

```java
package io.casehub.rule.language.api.tree;

public sealed interface ActionResolution {

    record Compiled(Action action) implements ActionResolution {}

    record McpNormalised(String toolName,
                         Map<String, String> parameterTemplate,
                         String sourceText) implements ActionResolution {
        public McpNormalised {
            Objects.requireNonNull(toolName, "toolName");
            parameterTemplate = parameterTemplate == null ? Map.of() : Map.copyOf(parameterTemplate);
            Objects.requireNonNull(sourceText, "sourceText");
        }
    }
}
```

| Field | Purpose |
|-------|---------|
| `toolName` | The resolved MCP tool name from `ToolMapping` |
| `parameterTemplate` | Map of tool parameter names → binding references (e.g. `"accountId" → "$0"` where `$0` is the first binding) |
| `sourceText` | The original action text — for diagnostics and audit |

### 3.2 ActionResolver (rule-language-api)

```java
package io.casehub.rule.language.api;

@FunctionalInterface
public interface ActionResolver {
    ActionResolution resolve(String actionText, CheckScope scope);
}
```

The strategy interface. Takes the raw action text and the rule's binding scope. Returns a
resolved `ActionResolution` or `null` if the text cannot be resolved (the caller emits a
diagnostic).

### 3.3 ActionMode (rule-language-api)

```java
package io.casehub.rule.language.api;

public enum ActionMode {
    COMPILED,
    MCP_NORMALISED
}
```

### 3.4 RuleTree change

```java
// Before:
public record RuleTree(String name, ConditionGroup conditions,
                       List<Action> actions, String sourceText) {}

// After:
public record RuleTree(String name, ConditionGroup conditions,
                       List<ActionResolution> actions, ActionMode actionMode,
                       String sourceText) {}
```

The `actionMode` field records the declared mode for the rule (default: `COMPILED`).

---

## 4. Structural Tree Changes

### 4.1 StructuralTree.Rule extension

```java
// Before:
record Rule(String name, StructuralGroup when, List<String> thenLines) implements StructuralTree {}

// After:
record Rule(String name, StructuralGroup when, List<String> thenLines,
            ActionMode actionMode) implements StructuralTree {}
```

`actionMode` defaults to `COMPILED` when no `action-mode:` metadata is present.

### 4.2 OutlineParser changes

Recognise a new metadata line in the rule header area:

```
action-mode: mcp-normalised
```

Parsed before the `When` block. Stored as `ActionMode.MCP_NORMALISED` on the
`StructuralTree.Rule`. Unknown action modes produce a `RuleDiagnostic` with reason
`UNKNOWN_ACTION_MODE`.

New `RuleDiagnosticReason` values:
- `UNKNOWN_ACTION_MODE` — unrecognised action-mode value
- `ACTION_NOT_RESOLVED` — a then-line could not be resolved by the active resolver
- `MCP_RESOLUTION_LOW_CONFIDENCE` — reflex pipeline resolved but below AUTO_EXECUTE band

---

## 5. RuleParser Changes

### 5.1 New constructor

```java
public RuleParser(ModelDescriptor descriptor) { ... }                    // existing
public RuleParser(ModelDescriptor descriptor, ActionResolver mcpResolver) { ... }  // new
```

The `mcpResolver` is used when a rule declares `action-mode: mcp-normalised`. When null
or absent, mcp-normalised rules are rejected with `UNKNOWN_ACTION_MODE`.

### 5.2 Action resolution in parseRule()

After conditions are validated, `RuleParser` processes `thenLines`:

```java
List<ActionResolution> actions = new ArrayList<>();
for (String line : rule.thenLines()) {
    ActionResolution resolved = switch (rule.actionMode()) {
        case COMPILED -> {
            Action action = actionRegistry.resolve(line, currentScope);
            yield action != null ? new ActionResolution.Compiled(action)
                                 : null; // diagnostic
        }
        case MCP_NORMALISED -> {
            if (mcpResolver == null) yield null; // diagnostic
            yield mcpResolver.resolve(line, currentScope);
        }
    };
    if (resolved == null) {
        diagnostics.add(new RuleDiagnostic(
            RuleDiagnosticReason.ACTION_NOT_RESOLVED, lineNumber,
            "Could not resolve action: " + line));
    } else {
        actions.add(resolved);
    }
}
```

Unresolved actions produce diagnostics. If any action fails to resolve, the rule is rejected.

---

## 6. ReflexActionResolver (intent-normaliser module)

The `ActionResolver` implementation that wraps the NLP reflex pipeline:

```java
package io.casehub.platform.nlp.intent;

public final class ReflexActionResolver implements ActionResolver {

    private final IntentNormaliser normaliser;
    private final ToolMappingRegistry toolMappingRegistry;
    private final String namespace;

    public ReflexActionResolver(IntentNormaliser normaliser,
                                ToolMappingRegistry toolMappingRegistry,
                                String namespace) { ... }

    @Override
    public ActionResolution resolve(String actionText, CheckScope scope) {
        IntentResolution resolution = normaliser.resolve(actionText, namespace);

        if (!(resolution instanceof IntentResolution.Resolved resolved)) {
            return null; // caller emits ACTION_NOT_RESOLVED
        }

        if (resolved.confidence().band() != ConfidenceBand.AUTO_EXECUTE) {
            return null; // caller emits MCP_RESOLUTION_LOW_CONFIDENCE
        }

        Optional<ToolMapping> mapping =
            toolMappingRegistry.resolve(resolved.intent().name(), namespace);
        if (mapping.isEmpty()) {
            return null; // no tool mapping for resolved intent
        }

        Map<String, String> parameterTemplate =
            buildParameterTemplate(resolved, mapping.get(), scope);

        return new ActionResolution.McpNormalised(
            mapping.get().toolName(), parameterTemplate, actionText);
    }
}
```

### 6.1 Parameter template building

The `buildParameterTemplate` method maps resolved intent fields to rule scope bindings:

```java
private Map<String, String> buildParameterTemplate(
        IntentResolution.Resolved resolved,
        ToolMapping mapping,
        CheckScope scope) {

    Map<String, String> template = new LinkedHashMap<>();
    Map<String, String> mappedFields = mapping.mapFields(resolved.extractedFields());

    for (var entry : mappedFields.entrySet()) {
        String paramName = entry.getKey();
        String extractedValue = entry.getValue();

        // Try to find a matching binding in scope by type name
        BindingId binding = findBindingByTypeName(extractedValue, scope);
        if (binding != null) {
            template.put(paramName, "$" + binding.index());
        } else {
            // Literal value from the intent extraction
            template.put(paramName, extractedValue);
        }
    }
    return template;
}
```

At fire time, `$N` references are replaced with the actual bound values from the DRL
pattern match.

---

## 7. DRL Compilation Changes

### 7.1 DrlPlanner changes

`DrlPlanner.plan()` handles both `ActionResolution` variants:

```java
for (ActionResolution ar : rule.actions()) {
    switch (ar) {
        case ActionResolution.Compiled c -> {
            consequences.add("channels[\"actions\"].send(\"" + c.action().id().id() + "\");");
        }
        case ActionResolution.McpNormalised m -> {
            String payload = buildMcpPayload(m, firingResult);
            consequences.add("channels[\"actions\"].send('" + payload + "');");
        }
    }
}
```

### 7.2 MCP payload format

The JSON payload sent through the actions channel for mcp-normalised actions:

```json
{
  "type": "mcp-normalised",
  "tool": "household_toggleLight",
  "params": {
    "roomId": "$0.roomId",
    "state": "on"
  },
  "source": "turn on the lights in the room"
}
```

Where `$0.roomId` is a binding reference resolved at DRL fire time. The DRL consequence
builds the JSON by substituting binding references with actual values from the matched
pattern variables.

### 7.3 DRL consequence generation

For binding references in the parameter template, the emitter generates DRL code that
reads from pattern variables:

```drl
rule "motion-detected-lights-on"
when
    $0 : MotionEvent()
then
    channels["actions"].send("{\"type\":\"mcp-normalised\","
        + "\"tool\":\"household_toggleLight\","
        + "\"params\":{\"roomId\":\"" + $0.getRoomId() + "\",\"state\":\"on\"},"
        + "\"source\":\"turn on the lights in the room\"}");
end
```

The `DrlEmitter` generates string concatenation for binding references and literal values
for non-binding parameters.

---

## 8. FiringAnalysis Changes

`FiringAnalysis.of(RuleTree)` currently inspects `Action.args()` for binding references.
Updated to handle both variants:

- `Compiled` — same as current: scan `ActionArg.ThingRef` for `BindingId` references
- `McpNormalised` — scan `parameterTemplate` values for `$N` patterns, extract binding
  indices

---

## 9. Audit and Observability

The resolved tool call + binding values are part of the rule's consequence record:
- `sourceText` on `McpNormalised` preserves the original natural-language action text
- The DRL consequence JSON includes `"source"` for traceability
- The `actions` channel consumer logs the full payload

This satisfies the accountable AI requirement from the issue: the resolved tool call is
auditable from the rule definition through to execution.

---

## 10. What This Design Does NOT Cover

| Item | Why excluded |
|------|-------------|
| Offline MCP server at registration time | The reflex pipeline resolves against registered intents and tool mappings, not live MCP connections. If the intent/tool isn't registered, the rule is rejected. |
| Fire-time tool execution | The DRL consequence sends to a channel. The channel consumer that actually invokes the MCP tool is existing infrastructure — not changed here. |
| Recursive rule evaluation | The DRL channel is fire-and-forget (D4). No guard needed. |
| Rule evaluator support | `RuleEvaluator` evaluates conditions only — it does not execute actions. No change needed. |

---

## 11. Tests

### 11.1 OutlineParser — action-mode parsing

- Rule with `action-mode: mcp-normalised` parses to `ActionMode.MCP_NORMALISED`
- Rule without action-mode defaults to `ActionMode.COMPILED`
- Unknown action-mode produces `UNKNOWN_ACTION_MODE` diagnostic

### 11.2 RuleParser — compiled action resolution

- Rule with `then:` lines resolves through `ActionRegistry` to `ActionResolution.Compiled`
- Unresolvable action text produces `ACTION_NOT_RESOLVED` diagnostic
- Multiple then-lines all resolve to their respective actions

### 11.3 RuleParser — mcp-normalised action resolution

- Rule with `action-mode: mcp-normalised` resolves through `ActionResolver` to
  `ActionResolution.McpNormalised`
- Resolution below AUTO_EXECUTE confidence produces diagnostic
- Resolution returning Ambiguous/Unresolved/OutOfScope produces diagnostic
- Missing tool mapping produces diagnostic
- Parameter template correctly maps scope bindings

### 11.4 ReflexActionResolver

- Resolves action text via IntentNormaliser → ToolMappingRegistry
- Requires AUTO_EXECUTE confidence (rejects CONFIRM, ESCALATE)
- Builds parameter template with binding references from CheckScope
- Returns null for unresolvable text

### 11.5 DrlPlanner — consequence generation

- Compiled actions emit `channels["actions"].send("action-id")`
- McpNormalised actions emit structured JSON payload with tool name and params
- Binding references in parameter template generate DRL string concatenation
- FiringAnalysis correctly identifies bindings from both action types

### 11.6 Integration test

- End-to-end: rule with `action-mode: mcp-normalised` parses, compiles to DRL,
  fires with matched events, and sends the correct MCP tool call payload to the
  actions channel

---

## 12. References

- `RuleParser.java:47` — current empty actions list
- `ActionRegistry.java` — existing pattern-based action resolution
- `ActionForm.java` — compiled action form record
- `StructuralTree.Rule` — structural tree with thenLines
- `IntentNormaliser.java` — NLP text → intent resolution SPI
- `ToolMappingRegistry.java` — intent → tool call mapping SPI
- `ToolMapping.java` — tool name + field mappings record
- `ReflexEvaluator.java` — reflex pipeline orchestrator
- `ConfidenceScore.java` — confidence band enum (AUTO_EXECUTE/CONFIRM/ESCALATE)
- `DrlPlanner.java` — DRL consequence generation
- `DrlEmitter.java` — DRL text emission
- `FiringAnalysis.java` — binding reference analysis
- Issue #1153 — original issue with open questions
- Issue #1024 — event sequences design (CEP context)
- `2026-12-08-intent-normaliser-design.md` — IntentNormaliser design spec
- `2026-12-12-context-enriched-reflex-evaluator-design.md` — ReflexEvaluator design spec
