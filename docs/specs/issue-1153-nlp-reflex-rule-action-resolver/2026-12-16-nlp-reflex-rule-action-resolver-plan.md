# NLP Reflex Rule Action Resolver — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use
> subagent-driven-development (recommended) or executing-plans to
> implement this plan task-by-task. Each task follows TDD
> (test-driven-development) and uses ide-tooling for structural
> editing. Steps use checkbox (`- [ ]`) syntax for tracking.

**Spec:** `docs/specs/issue-1153-nlp-reflex-rule-action-resolver/2026-12-16-nlp-reflex-rule-action-resolver-design.md`
**Focal issue:** #1153 — rule-language: mcp-normalised action mode — NLP reflex pipeline as rule action resolver
**Issue group:** #1153

**Goal:** Wire rule `then:` lines through action resolution (compiled and mcp-normalised) so rules produce fully resolved actions at parse time, with mcp-normalised mode routing through the NLP reflex pipeline.

**Architecture:** New sealed `ActionResolution` type with `Compiled` and `McpNormalised` variants in `rule-language-api`. `RuleParser` processes `thenLines` via `ActionRegistry` (compiled) or an injected `ActionResolver` (mcp-normalised). `DrlPlanner` emits consequences for both variants to the existing `actions` channel — compiled sends action IDs, mcp-normalised sends structured JSON payloads. `FiringAnalysis` extracts binding references from both variants.

**Tech Stack:** Java 21, zero-dependency API types in rule-language-api, platform-api for NLP SPIs

## Global Constraints

- `rule-language-api` must remain zero-dependency (pure Java)
- `rule-language` has no CDI — no injection annotations
- `platform-api` must remain zero-dependency
- All new types use records with defensive copies
- All public API records validate non-null in compact constructors

---

## Batch 1: API types and OutlineParser extension

### Task 1: ActionResolution sealed type + ActionMode enum + ActionResolver SPI

**Files:**
- Create: `rule-language-api/src/main/java/io/casehub/rule/language/api/tree/ActionResolution.java`
- Create: `rule-language-api/src/main/java/io/casehub/rule/language/api/ActionMode.java`
- Create: `rule-language-api/src/main/java/io/casehub/rule/language/api/ActionResolver.java`
- Modify: `rule-language-api/src/main/java/io/casehub/rule/language/api/tree/RuleTree.java`
- Test: `rule-language-api/src/test/java/io/casehub/rule/language/api/tree/ActionResolutionTest.java`

**Interfaces:**
- Produces: `ActionResolution` (sealed: `Compiled(Action)`, `McpNormalised(toolName, parameterTemplate, sourceText)`), `ActionMode` (enum: `COMPILED`, `MCP_NORMALISED`), `ActionResolver` (functional interface: `resolve(String, CheckScope) → ActionResolution`), updated `RuleTree(name, conditions, actions: List<ActionResolution>, actionMode, sourceText)`

- [ ] **Step 1: Write failing test for ActionResolution sealed type**

```java
package io.casehub.rule.language.api.tree;

import io.casehub.rule.language.api.ActionId;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ActionResolutionTest {

    @Test
    void compiled_wraps_action() {
        var action = new Action(new ActionId("escalate"), Map.of());
        var resolution = new ActionResolution.Compiled(action);
        assertEquals(action, resolution.action());
    }

    @Test
    void mcp_normalised_stores_tool_mapping() {
        var resolution = new ActionResolution.McpNormalised(
                "household_toggleLight",
                Map.of("roomId", "$0", "state", "on"),
                "turn on the lights");
        assertEquals("household_toggleLight", resolution.toolName());
        assertEquals("$0", resolution.parameterTemplate().get("roomId"));
        assertEquals("turn on the lights", resolution.sourceText());
    }

    @Test
    void mcp_normalised_rejects_null_tool_name() {
        assertThrows(NullPointerException.class, () ->
                new ActionResolution.McpNormalised(null, Map.of(), "text"));
    }

    @Test
    void mcp_normalised_defensively_copies_template() {
        var mutable = new java.util.HashMap<String, String>();
        mutable.put("key", "val");
        var resolution = new ActionResolution.McpNormalised("tool", mutable, "text");
        mutable.put("extra", "val2");
        assertFalse(resolution.parameterTemplate().containsKey("extra"));
    }

    @Test
    void sealed_exhaustive_switch() {
        ActionResolution resolution = new ActionResolution.Compiled(
                new Action(new ActionId("test"), Map.of()));
        String result = switch (resolution) {
            case ActionResolution.Compiled c -> "compiled:" + c.action().id().id();
            case ActionResolution.McpNormalised m -> "mcp:" + m.toolName();
        };
        assertEquals("compiled:test", result);
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn test -pl rule-language-api -Dtest=ActionResolutionTest -DfailIfNoTests=false --batch-mode`
Expected: compilation failure — ActionResolution does not exist

- [ ] **Step 3: Create ActionResolution, ActionMode, ActionResolver**

Create `rule-language-api/src/main/java/io/casehub/rule/language/api/tree/ActionResolution.java`:
```java
package io.casehub.rule.language.api.tree;

import java.util.Map;
import java.util.Objects;

public sealed interface ActionResolution {

    record Compiled(Action action) implements ActionResolution {
        public Compiled { Objects.requireNonNull(action, "action"); }
    }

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

Create `rule-language-api/src/main/java/io/casehub/rule/language/api/ActionMode.java`:
```java
package io.casehub.rule.language.api;

public enum ActionMode {
    COMPILED,
    MCP_NORMALISED
}
```

Create `rule-language-api/src/main/java/io/casehub/rule/language/api/ActionResolver.java`:
```java
package io.casehub.rule.language.api;

import io.casehub.rule.language.api.tree.ActionResolution;
import io.casehub.rule.language.CheckScope;

@FunctionalInterface
public interface ActionResolver {
    ActionResolution resolve(String actionText, CheckScope scope);
}
```

Note: `CheckScope` is in `rule-language` (not API). The `ActionResolver` SPI needs to reference it. Check if `CheckScope` should be in `rule-language-api` instead. If not, use a simpler parameter type. Looking at the code: `CheckScope` is in `io.casehub.rule.language` (rule-language module). Since `rule-language-api` cannot depend on `rule-language`, we need to either: (a) move `CheckScope` to the API module, or (b) use `List<BindingEntry>` directly. Since `CheckScope` is a simple record with `List<ScopeEntry>`, and `ScopeEntry` uses `BindingId` and `TypeId` (both in API), moving `CheckScope` to `rule-language-api` is clean.

Move `CheckScope` to rule-language-api first (use `ide_move_file`), then create `ActionResolver`.

Actually — `ActionResolver` doesn't need to be in the API module. It can live in `rule-language` alongside `CheckScope`, since `RuleParser` (the consumer) is also in `rule-language`. The spec says "rule-language-api" for decoupling, but `ActionResolver` taking `CheckScope` (which is in `rule-language`) means it must also be in `rule-language`. This is fine — the `ActionResolver` interface is consumed by `RuleParser` (same module) and implemented externally (in `intent-normaliser`). The implementor depends on `rule-language` anyway (for `CheckScope`).

Revised: put `ActionResolver` in `rule-language` package `io.casehub.rule.language`:

```java
package io.casehub.rule.language;

import io.casehub.rule.language.api.tree.ActionResolution;

@FunctionalInterface
public interface ActionResolver {
    ActionResolution resolve(String actionText, CheckScope scope);
}
```

- [ ] **Step 4: Update RuleTree to use ActionResolution**

Modify `rule-language-api/src/main/java/io/casehub/rule/language/api/tree/RuleTree.java`:
```java
package io.casehub.rule.language.api.tree;

import io.casehub.rule.language.api.ActionMode;

import java.util.List;

public record RuleTree(String name, ConditionGroup conditions,
                       List<ActionResolution> actions, ActionMode actionMode,
                       String sourceText) {
    public RuleTree { actions = List.copyOf(actions); }
}
```

- [ ] **Step 5: Fix compilation errors from RuleTree change**

The `RuleTree` constructor now requires `ActionMode`. Update all callers:
- `RuleParser.java:49` — add `ActionMode.COMPILED` (or the parsed mode)
- `DrlPlannerTest` and other tests — add `ActionMode.COMPILED` to test RuleTree constructions
- `FiringAnalysis.java:23-24` — update action iteration (now `ActionResolution` not `Action`)

For `FiringAnalysis`, the loop `for (var action : rule.actions())` now iterates `ActionResolution`. Update to handle both variants — defer full implementation to Task 4; for now make it compile by handling `Compiled` only:

```java
for (var ar : rule.actions()) {
    if (ar instanceof ActionResolution.Compiled c) {
        for (var arg : c.action().args().values()) {
            if (arg instanceof ActionArg.ThingRef ref && ref.thing() instanceof Thing.Bound b) {
                forEachSet.add(b.binding());
            }
        }
    }
}
```

- [ ] **Step 6: Run tests to verify they pass**

Run: `mvn test -pl rule-language-api -Dtest=ActionResolutionTest --batch-mode`
Expected: PASS

Run: `mvn test -pl rule-language,rule-language-drl --batch-mode`
Expected: PASS (existing tests still work with the updated RuleTree)

- [ ] **Step 7: Commit**

```bash
git add rule-language-api/src/main/java/io/casehub/rule/language/api/tree/ActionResolution.java
git add rule-language-api/src/main/java/io/casehub/rule/language/api/ActionMode.java
git add rule-language/src/main/java/io/casehub/rule/language/ActionResolver.java
git add rule-language-api/src/main/java/io/casehub/rule/language/api/tree/RuleTree.java
git add rule-language-api/src/test/java/io/casehub/rule/language/api/tree/ActionResolutionTest.java
# also add any modified test files and FiringAnalysis.java
git commit -m "feat: add ActionResolution sealed type, ActionMode, ActionResolver SPI

Refs #1153"
```

### Task 2: OutlineParser — parse action-mode metadata and wire thenLines

**Files:**
- Modify: `rule-language/src/main/java/io/casehub/rule/language/OutlineParser.java`
- Modify: `rule-language/src/main/java/io/casehub/rule/language/StructuralTree.java`
- Modify: `rule-language/src/main/java/io/casehub/rule/language/RuleDiagnosticReason.java`
- Test: `rule-language/src/test/java/io/casehub/rule/language/OutlineParserPass1Test.java` (add cases)

**Interfaces:**
- Consumes: `ActionMode` enum from Task 1
- Produces: `StructuralTree.Rule` now carries `ActionMode actionMode`; new `RuleDiagnosticReason.UNKNOWN_ACTION_MODE`

- [ ] **Step 1: Write failing tests for action-mode parsing**

Add to `OutlineParserPass1Test.java`:

```java
@Test
void action_mode_mcp_normalised_parsed() {
    var result = OutlineParser.parseStructure("""
            Rule: smart-action
            action-mode: mcp-normalised
            When all of the following hold:
            - condition one
            then:
            - turn on the lights
            """);
    assertTrue(result.isOk(), "diagnostics: " + result.diagnostics());
    var rule = (StructuralTree.Rule) result.tree();
    assertEquals(ActionMode.MCP_NORMALISED, rule.actionMode());
    assertEquals(1, rule.thenLines().size());
    assertEquals("turn on the lights", rule.thenLines().get(0));
}

@Test
void action_mode_defaults_to_compiled() {
    var result = OutlineParser.parseStructure("""
            Rule: basic
            When all of the following hold:
            - condition one
            then:
            - escalate the customer
            """);
    assertTrue(result.isOk(), "diagnostics: " + result.diagnostics());
    var rule = (StructuralTree.Rule) result.tree();
    assertEquals(ActionMode.COMPILED, rule.actionMode());
}

@Test
void unknown_action_mode_produces_diagnostic() {
    var result = OutlineParser.parseStructure("""
            Rule: bad-mode
            action-mode: unknown-mode
            When all of the following hold:
            - condition one
            then:
            - action
            """);
    assertFalse(result.isOk());
    assertTrue(result.diagnostics().stream()
            .anyMatch(d -> d.reason() == RuleDiagnosticReason.UNKNOWN_ACTION_MODE));
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `mvn test -pl rule-language -Dtest=OutlineParserPass1Test#action_mode_mcp_normalised_parsed,OutlineParserPass1Test#action_mode_defaults_to_compiled,OutlineParserPass1Test#unknown_action_mode_produces_diagnostic --batch-mode`
Expected: compilation failure — `actionMode()` doesn't exist on Rule, `UNKNOWN_ACTION_MODE` doesn't exist

- [ ] **Step 3: Add UNKNOWN_ACTION_MODE and ACTION_NOT_RESOLVED to RuleDiagnosticReason**

Modify `RuleDiagnosticReason.java` — add after `CYCLIC_DEFINITION`:

```java
UNKNOWN_ACTION_MODE,
ACTION_NOT_RESOLVED,
MCP_RESOLUTION_LOW_CONFIDENCE
```

- [ ] **Step 4: Extend StructuralTree.Rule to carry ActionMode**

Modify `StructuralTree.java`:

```java
// Before:
record Rule(String name, StructuralGroup when, List<String> thenLines) implements StructuralTree {}

// After:
record Rule(String name, StructuralGroup when, List<String> thenLines,
            ActionMode actionMode) implements StructuralTree {}
```

Add import for `ActionMode`: `import io.casehub.rule.language.api.ActionMode;`

- [ ] **Step 5: Implement action-mode parsing in OutlineParser**

In `OutlineParser.java`, add a new pattern constant:

```java
private static final Pattern ACTION_MODE = Pattern.compile("^action-mode:\\s+(\\S+)$");
```

In `parseRule()`, after extracting the name and before the `When` matching, check for an `action-mode:` line:

```java
private static StructuralParseResult parseRule(String name, List<ParsedLine> lines,
                                               int start, List<RuleDiagnostic> diagnostics) {
    int             pos        = start;
    StructuralGroup whenGroup  = null;
    List<String>    thenLines  = new ArrayList<>();
    ActionMode      actionMode = ActionMode.COMPILED;

    // Check for action-mode metadata before When block
    if (pos < lines.size()) {
        Matcher modeMatcher = ACTION_MODE.matcher(lines.get(pos).text);
        if (modeMatcher.matches()) {
            String modeStr = modeMatcher.group(1);
            if ("mcp-normalised".equals(modeStr)) {
                actionMode = ActionMode.MCP_NORMALISED;
            } else {
                diagnostics.add(new RuleDiagnostic(
                        RuleDiagnosticReason.UNKNOWN_ACTION_MODE,
                        lines.get(pos).lineNumber,
                        "Unknown action-mode: " + modeStr));
                return new StructuralParseResult(null, diagnostics);
            }
            pos++;
        }
    }

    // ... rest of existing parsing (When block, then block) stays the same ...
```

Update the return at the end of `parseRule()` to pass `actionMode`:

```java
return new StructuralParseResult(
        new StructuralTree.Rule(name, whenGroup, List.copyOf(thenLines), actionMode),
        diagnostics);
```

- [ ] **Step 6: Fix compilation errors from StructuralTree.Rule change**

Update all existing `StructuralTree.Rule` constructions to pass `ActionMode.COMPILED`:
- The constructor call on line 129 of `OutlineParser.java` (now done in Step 5)
- Any test code that constructs `StructuralTree.Rule` directly

- [ ] **Step 7: Run all tests**

Run: `mvn test -pl rule-language --batch-mode`
Expected: PASS (all new and existing tests)

- [ ] **Step 8: Commit**

```bash
git add rule-language/src/main/java/io/casehub/rule/language/OutlineParser.java
git add rule-language/src/main/java/io/casehub/rule/language/StructuralTree.java
git add rule-language/src/main/java/io/casehub/rule/language/RuleDiagnosticReason.java
git add rule-language/src/test/java/io/casehub/rule/language/OutlineParserPass1Test.java
git commit -m "feat: parse action-mode metadata in OutlineParser

Refs #1153"
```

---

## Batch 2: RuleParser action resolution + DRL compilation

### Task 3: RuleParser — resolve thenLines through ActionRegistry and ActionResolver

**Files:**
- Modify: `rule-language/src/main/java/io/casehub/rule/language/RuleParser.java`
- Modify: `rule-language/src/main/java/io/casehub/rule/language/RuleParseResult.java` (if needed for diagnostics)
- Test: `rule-language/src/test/java/io/casehub/rule/language/RuleParserActionTest.java` (new)

**Interfaces:**
- Consumes: `ActionRegistry.resolve(text, scope)` → `Action`, `ActionResolver.resolve(text, scope)` → `ActionResolution`, `ActionMode`, `ActionResolution.Compiled`, `RuleDiagnosticReason.ACTION_NOT_RESOLVED`
- Produces: `RuleParser(ModelDescriptor, ActionRegistry)` and `RuleParser(ModelDescriptor, ActionRegistry, ActionResolver)` constructors. `parseRule()` now resolves thenLines and populates `RuleTree.actions`.

- [ ] **Step 1: Write failing tests**

Create `rule-language/src/test/java/io/casehub/rule/language/RuleParserActionTest.java`:

```java
package io.casehub.rule.language;

import io.casehub.rule.language.api.*;
import io.casehub.rule.language.api.tree.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RuleParserActionTest {

    static final TypeId CUSTOMER_TYPE = new TypeId("billing", "Customer");

    private ModelDescriptor billingModel() {
        return TestModels.billing();  // reuse existing test model if available
    }

    @Test
    void compiled_action_resolved_from_registry() {
        var actionRegistry = new ActionRegistry();
        actionRegistry.register(new ActionForm(
                new ActionId("flag"), "flag <Customer>",
                Map.of("target", CUSTOMER_TYPE)));

        var parser = new RuleParser(billingModel(), actionRegistry);
        var result = parser.parseRule("""
                Rule: flag-overdue
                When all of the following hold:
                - the customer's balance is greater than 1000
                then:
                - flag the customer
                """);

        assertInstanceOf(RuleParseResult.Accepted.class, result);
        var tree = ((RuleParseResult.Accepted) result).tree();
        assertEquals(1, tree.actions().size());
        assertInstanceOf(ActionResolution.Compiled.class, tree.actions().get(0));
        assertEquals(ActionMode.COMPILED, tree.actionMode());
    }

    @Test
    void unresolvable_compiled_action_produces_diagnostic() {
        var actionRegistry = new ActionRegistry();
        var parser = new RuleParser(billingModel(), actionRegistry);
        var result = parser.parseRule("""
                Rule: bad-action
                When all of the following hold:
                - the customer's balance is greater than 1000
                then:
                - do something unknown
                """);

        assertInstanceOf(RuleParseResult.Rejected.class, result);
        var rejected = (RuleParseResult.Rejected) result;
        assertTrue(rejected.diagnostics().stream()
                .anyMatch(d -> d.reason() == RuleDiagnosticReason.ACTION_NOT_RESOLVED));
    }

    @Test
    void mcp_normalised_resolves_through_action_resolver() {
        var resolver = (ActionResolver) (text, scope) ->
                new ActionResolution.McpNormalised("household_toggleLight",
                        Map.of("roomId", "$0"), text);

        var parser = new RuleParser(billingModel(), new ActionRegistry(), resolver);
        var result = parser.parseRule("""
                Rule: lights-on
                action-mode: mcp-normalised
                When all of the following hold:
                - the customer's balance is greater than 1000
                then:
                - turn on the lights in the room
                """);

        assertInstanceOf(RuleParseResult.Accepted.class, result);
        var tree = ((RuleParseResult.Accepted) result).tree();
        assertEquals(1, tree.actions().size());
        assertInstanceOf(ActionResolution.McpNormalised.class, tree.actions().get(0));
        assertEquals(ActionMode.MCP_NORMALISED, tree.actionMode());
        var mcp = (ActionResolution.McpNormalised) tree.actions().get(0);
        assertEquals("household_toggleLight", mcp.toolName());
    }

    @Test
    void mcp_normalised_without_resolver_rejects() {
        var parser = new RuleParser(billingModel(), new ActionRegistry());
        var result = parser.parseRule("""
                Rule: no-resolver
                action-mode: mcp-normalised
                When all of the following hold:
                - the customer's balance is greater than 1000
                then:
                - turn on the lights
                """);

        assertInstanceOf(RuleParseResult.Rejected.class, result);
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `mvn test -pl rule-language -Dtest=RuleParserActionTest --batch-mode`
Expected: compilation failure — `RuleParser(ModelDescriptor, ActionRegistry)` constructor doesn't exist

- [ ] **Step 3: Implement action resolution in RuleParser**

Modify `RuleParser.java`:

```java
public final class RuleParser {

    private final ModelDescriptor descriptor;
    private final ClauseChecker checker;
    private final DefinitionRegistry definitionRegistry = new DefinitionRegistry();
    private final ActionRegistry actionRegistry;
    private final ActionResolver mcpResolver;

    public RuleParser(ModelDescriptor descriptor) {
        this(descriptor, new ActionRegistry(), null);
    }

    public RuleParser(ModelDescriptor descriptor, ActionRegistry actionRegistry) {
        this(descriptor, actionRegistry, null);
    }

    public RuleParser(ModelDescriptor descriptor, ActionRegistry actionRegistry,
                      ActionResolver mcpResolver) {
        this.descriptor = descriptor;
        this.checker = ClauseChecker.forModel(descriptor);
        this.actionRegistry = actionRegistry;
        this.mcpResolver = mcpResolver;
    }

    // ... existing definitionRegistry() method ...

    public RuleParseResult parseRule(String ruleText) {
        var structural = OutlineParser.parseStructure(ruleText);

        if (!structural.diagnostics().isEmpty()) {
            return new RuleParseResult.Rejected(structural.diagnostics());
        }

        if (!(structural.tree() instanceof StructuralTree.Rule rule)) {
            return new RuleParseResult.Rejected(List.of(
                    new RuleDiagnostic(RuleDiagnosticReason.UNKNOWN_KEYWORD, 0,
                            "Expected a Rule, got " + (structural.tree() == null ? "null" : structural.tree().getClass().getSimpleName()))));
        }

        if (rule.when() == null) {
            return new RuleParseResult.Rejected(List.of(
                    new RuleDiagnostic(RuleDiagnosticReason.MISSING_WHEN, 0, "No When clause")));
        }

        var walker = new ScopeWalker(checker, descriptor);
        var conditions = walker.walk(rule.when());

        var walkerDiags = walker.diagnostics();
        if (!walkerDiags.isEmpty()) {
            return new RuleParseResult.Rejected(walkerDiags);
        }

        // Resolve actions
        var actionDiags = new ArrayList<RuleDiagnostic>();
        List<ActionResolution> actions = resolveActions(
                rule.thenLines(), rule.actionMode(), walker.currentScope(), actionDiags);
        if (!actionDiags.isEmpty()) {
            return new RuleParseResult.Rejected(actionDiags);
        }

        var tree = new RuleTree(rule.name(), conditions, actions, rule.actionMode(), ruleText);
        var validation = io.casehub.rule.language.verification.RuleValidation.validate(conditions, descriptor);
        if (!validation.passed()) {
            var diags = validation.errors().stream()
                    .map(f -> new RuleDiagnostic(RuleDiagnosticReason.CONSTRAINT_VIOLATION, 0, f.message()))
                    .toList();
            return new RuleParseResult.Rejected(diags);
        }
        return new RuleParseResult.Accepted(tree, validation);
    }

    private List<ActionResolution> resolveActions(List<String> thenLines, ActionMode mode,
                                                   CheckScope scope,
                                                   List<RuleDiagnostic> diagnostics) {
        if (thenLines.isEmpty()) return List.of();

        var actions = new ArrayList<ActionResolution>();
        for (String line : thenLines) {
            ActionResolution resolved = switch (mode) {
                case COMPILED -> {
                    var action = actionRegistry.resolve(line, scope);
                    yield action != null ? new ActionResolution.Compiled(action) : null;
                }
                case MCP_NORMALISED -> {
                    if (mcpResolver == null) {
                        diagnostics.add(new RuleDiagnostic(
                                RuleDiagnosticReason.ACTION_NOT_RESOLVED, 0,
                                "mcp-normalised mode requires an ActionResolver but none was provided"));
                        yield null;
                    }
                    yield mcpResolver.resolve(line, scope);
                }
            };
            if (resolved == null) {
                diagnostics.add(new RuleDiagnostic(
                        RuleDiagnosticReason.ACTION_NOT_RESOLVED, 0,
                        "Could not resolve action: " + line));
            } else {
                actions.add(resolved);
            }
        }
        return actions;
    }

    // ... rest of existing methods (parseDefinition, capitalize) unchanged ...
}
```

Note: `walker.currentScope()` — verify that `ScopeWalker` exposes the final scope. If not, extract the scope from the walked conditions. Check the `ScopeWalker` API and adapt accordingly.

- [ ] **Step 4: Run tests**

Run: `mvn test -pl rule-language -Dtest=RuleParserActionTest --batch-mode`
Expected: PASS

Run: `mvn test -pl rule-language --batch-mode`
Expected: PASS (all existing tests still work)

- [ ] **Step 5: Commit**

```bash
git add rule-language/src/main/java/io/casehub/rule/language/RuleParser.java
git add rule-language/src/main/java/io/casehub/rule/language/ActionResolver.java
git add rule-language/src/test/java/io/casehub/rule/language/RuleParserActionTest.java
git commit -m "feat: wire thenLines through ActionRegistry and ActionResolver in RuleParser

Refs #1153"
```

### Task 4: FiringAnalysis + DrlPlanner — handle both ActionResolution variants

**Files:**
- Modify: `rule-language/src/main/java/io/casehub/rule/language/FiringAnalysis.java`
- Modify: `rule-language-drl/src/main/java/io/casehub/rule/language/drl/DrlPlanner.java`
- Test: `rule-language/src/test/java/io/casehub/rule/language/FiringAnalysisTest.java` (add cases)
- Test: `rule-language-drl/src/test/java/io/casehub/rule/language/drl/DrlPlannerTest.java` (add cases)

**Interfaces:**
- Consumes: `ActionResolution.Compiled`, `ActionResolution.McpNormalised`, `RuleTree` (updated)
- Produces: `FiringAnalysis.of()` handles binding extraction from both variants; `DrlPlanner.plan()` emits structured JSON for McpNormalised

- [ ] **Step 1: Write failing tests for FiringAnalysis with McpNormalised**

Add to `FiringAnalysisTest.java` (or create if not existing):

```java
@Test
void mcp_normalised_binding_references_detected() {
    var conditions = new ConditionGroup(GroupKind.All.INSTANCE, List.of(
            new ConditionItem.Intro(new Introduction(
                    new BindingId(0), new TypeId("test", "Event"),
                    Introduction.Origin.Root.INSTANCE))));

    var mcpAction = new ActionResolution.McpNormalised(
            "tool_name", Map.of("eventId", "$0"), "do something with the event");
    var rule = new RuleTree("test-rule", conditions,
            List.of(mcpAction), ActionMode.MCP_NORMALISED, "source");

    var result = FiringAnalysis.of(rule);
    assertTrue(result.isForEach(new BindingId(0)));
}
```

- [ ] **Step 2: Run test to verify it fails**

Expected: fails because `FiringAnalysis.of()` doesn't handle `McpNormalised`

- [ ] **Step 3: Update FiringAnalysis to handle both variants**

```java
for (var ar : rule.actions()) {
    switch (ar) {
        case ActionResolution.Compiled c -> {
            for (var arg : c.action().args().values()) {
                if (arg instanceof ActionArg.ThingRef ref
                        && ref.thing() instanceof Thing.Bound b) {
                    forEachSet.add(b.binding());
                }
            }
        }
        case ActionResolution.McpNormalised m -> {
            for (var value : m.parameterTemplate().values()) {
                if (value.startsWith("$")) {
                    String indexStr = value.contains(".")
                            ? value.substring(1, value.indexOf('.'))
                            : value.substring(1);
                    try {
                        forEachSet.add(new BindingId(Integer.parseInt(indexStr)));
                    } catch (NumberFormatException ignored) {}
                }
            }
        }
    }
}
```

- [ ] **Step 4: Write failing test for DrlPlanner with McpNormalised**

Add to `DrlPlannerTest.java`:

```java
@Test
void mcp_normalised_emits_structured_json_consequence() {
    var conditions = /* minimal condition group */;
    var mcpAction = new ActionResolution.McpNormalised(
            "household_toggleLight",
            Map.of("roomId", "$0.roomId", "state", "on"),
            "turn on the lights");
    var rule = new RuleTree("lights-on", conditions,
            List.of(mcpAction), ActionMode.MCP_NORMALISED, "source");

    var firingResult = FiringAnalysis.of(rule);
    var target = new DroolsTarget("test.pkg", false);
    var plan = DrlPlanner.plan(rule, firingResult, target, descriptor);

    assertEquals(1, plan.consequences().size());
    String consequence = plan.consequences().get(0);
    assertTrue(consequence.contains("mcp-normalised"));
    assertTrue(consequence.contains("household_toggleLight"));
}
```

- [ ] **Step 5: Run test to verify it fails**

Expected: fails because DrlPlanner doesn't handle `McpNormalised`

- [ ] **Step 6: Update DrlPlanner to emit structured JSON for McpNormalised**

In `DrlPlanner.plan()`, replace the action loop:

```java
var consequences = new ArrayList<String>();
for (var ar : rule.actions()) {
    switch (ar) {
        case ActionResolution.Compiled c ->
            consequences.add("channels[\"actions\"].send(\"" + c.action().id().id() + "\");");
        case ActionResolution.McpNormalised m -> {
            var sb = new StringBuilder();
            sb.append("channels[\"actions\"].send(\"{\\\"type\\\":\\\"mcp-normalised\\\",");
            sb.append("\\\"tool\\\":\\\"").append(escapeJson(m.toolName())).append("\\\",");
            sb.append("\\\"params\\\":{");
            boolean first = true;
            for (var entry : m.parameterTemplate().entrySet()) {
                if (!first) sb.append(",");
                first = false;
                String value = entry.getValue();
                if (value.startsWith("$")) {
                    // Binding reference — generate DRL string concatenation
                    String bindRef = resolveBindingRef(value, firingResult);
                    sb.append("\\\"").append(escapeJson(entry.getKey())).append("\\\":\\\"\" + ")
                      .append(bindRef).append(" + \"");
                } else {
                    sb.append("\\\"").append(escapeJson(entry.getKey())).append("\\\":\\\"")
                      .append(escapeJson(value)).append("\\\"");
                }
            }
            sb.append("},");
            sb.append("\\\"source\\\":\\\"").append(escapeJson(m.sourceText())).append("\\\"");
            sb.append("}\");");
            consequences.add(sb.toString());
        }
    }
}
```

Add helper methods:
```java
private static String escapeJson(String s) {
    return s.replace("\\", "\\\\").replace("\"", "\\\"");
}

private static String resolveBindingRef(String ref, FiringAnalysis.FiringResult firingResult) {
    // "$0.roomId" → "$b0.getRoomId()"
    // "$0" → "$b0"
    if (ref.contains(".")) {
        String indexStr = ref.substring(1, ref.indexOf('.'));
        String field = ref.substring(ref.indexOf('.') + 1);
        String getter = "get" + Character.toUpperCase(field.charAt(0)) + field.substring(1) + "()";
        return "$b" + indexStr + "." + getter;
    }
    return "$b" + ref.substring(1);
}
```

- [ ] **Step 7: Run all tests**

Run: `mvn test -pl rule-language,rule-language-drl --batch-mode`
Expected: PASS

- [ ] **Step 8: Commit**

```bash
git add rule-language/src/main/java/io/casehub/rule/language/FiringAnalysis.java
git add rule-language-drl/src/main/java/io/casehub/rule/language/drl/DrlPlanner.java
# add test files
git commit -m "feat: handle ActionResolution variants in FiringAnalysis and DrlPlanner

Refs #1153"
```

---

## Batch 3: ReflexActionResolver + integration test

### Task 5: ReflexActionResolver implementation in intent-normaliser module

**Files:**
- Create: `intent-normaliser/src/main/java/io/casehub/platform/nlp/intent/ReflexActionResolver.java`
- Test: `intent-normaliser/src/test/java/io/casehub/platform/nlp/intent/ReflexActionResolverTest.java`

**Interfaces:**
- Consumes: `ActionResolver` (from rule-language), `IntentNormaliser`, `ToolMappingRegistry`, `IntentResolution.Resolved`, `ConfidenceBand`, `ToolMapping`, `CheckScope`
- Produces: `ReflexActionResolver(IntentNormaliser, ToolMappingRegistry, String namespace)` — returns `ActionResolution.McpNormalised` for AUTO_EXECUTE resolutions, null otherwise

- [ ] **Step 1: Write failing tests**

Create `intent-normaliser/src/test/java/io/casehub/platform/nlp/intent/ReflexActionResolverTest.java`:

```java
package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.*;
import io.casehub.rule.language.ActionResolver;
import io.casehub.rule.language.CheckScope;
import io.casehub.rule.language.api.TypeId;
import io.casehub.rule.language.api.tree.ActionResolution;
import io.casehub.rule.language.api.tree.BindingId;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ReflexActionResolverTest {

    private static final String NAMESPACE = "household";

    @Test
    void resolves_auto_execute_to_mcp_normalised() {
        var intent = new AtomicIntent("toggle-light", NAMESPACE, Set.of("roomId"));
        var normaliser = stubNormaliser(new IntentResolution.Resolved(
                intent,
                ConfidenceScore.of(0.99),
                Map.of("roomId", "living-room"), 0));
        var registry = stubRegistry(new ToolMapping(
                "toggle-light", NAMESPACE, "household_toggleLight",
                Map.of()));

        var resolver = new ReflexActionResolver(normaliser, registry, NAMESPACE);
        var scope = CheckScope.singleSubject(new TypeId("household", "Room"));

        var result = resolver.resolve("turn on the lights in the living room", scope);

        assertNotNull(result);
        assertInstanceOf(ActionResolution.McpNormalised.class, result);
        var mcp = (ActionResolution.McpNormalised) result;
        assertEquals("household_toggleLight", mcp.toolName());
        assertEquals("turn on the lights in the living room", mcp.sourceText());
    }

    @Test
    void rejects_confirm_band() {
        var intent = new AtomicIntent("toggle-light", NAMESPACE, Set.of("roomId"));
        var normaliser = stubNormaliser(new IntentResolution.Resolved(
                intent,
                ConfidenceScore.of(0.85), // CONFIRM band
                Map.of(), 0));
        var registry = stubRegistry(new ToolMapping(
                "toggle-light", NAMESPACE, "household_toggleLight", Map.of()));

        var resolver = new ReflexActionResolver(normaliser, registry, NAMESPACE);
        var result = resolver.resolve("turn on the lights", CheckScope.singleSubject(
                new TypeId("household", "Room")));

        assertNull(result);
    }

    @Test
    void rejects_unresolved() {
        IntentNormaliser normaliser = (text, ns) -> new IntentResolution.Unresolved(text);
        var resolver = new ReflexActionResolver(normaliser,
                (n, ns) -> Optional.empty(), NAMESPACE);
        var result = resolver.resolve("gibberish", CheckScope.singleSubject(
                new TypeId("test", "Thing")));

        assertNull(result);
    }

    @Test
    void rejects_no_tool_mapping() {
        var intent = new AtomicIntent("toggle-light", NAMESPACE, Set.of());
        var normaliser = stubNormaliser(new IntentResolution.Resolved(
                intent, ConfidenceScore.of(0.99), Map.of(), 0));
        ToolMappingRegistry registry = (n, ns) -> Optional.empty();

        var resolver = new ReflexActionResolver(normaliser, registry, NAMESPACE);
        var result = resolver.resolve("toggle lights", CheckScope.singleSubject(
                new TypeId("test", "Thing")));

        assertNull(result);
    }

    @Test
    void maps_scope_bindings_to_parameter_template() {
        var intent = new AtomicIntent("toggle-light", NAMESPACE, Set.of("roomId"));
        var normaliser = stubNormaliser(new IntentResolution.Resolved(
                intent, ConfidenceScore.of(0.99),
                Map.of("roomId", "Room"), 0));
        var registry = stubRegistry(new ToolMapping(
                "toggle-light", NAMESPACE, "household_toggleLight", Map.of()));

        var resolver = new ReflexActionResolver(normaliser, registry, NAMESPACE);
        var scope = new CheckScope(java.util.List.of(
                new CheckScope.ScopeEntry(
                        new BindingId(0), new TypeId("household", "Room"),
                        "room", false)));

        var result = resolver.resolve("turn on the lights in the room", scope);
        assertNotNull(result);
        var mcp = (ActionResolution.McpNormalised) result;
        assertEquals("$0", mcp.parameterTemplate().get("roomId"));
    }

    private IntentNormaliser stubNormaliser(IntentResolution resolution) {
        return (text, namespace) -> resolution;
    }

    private ToolMappingRegistry stubRegistry(ToolMapping mapping) {
        return new ToolMappingRegistry() {
            @Override public void register(ToolMapping m) {}
            @Override public Optional<ToolMapping> resolve(String intentName, String namespace) {
                return Optional.of(mapping);
            }
            @Override public Set<ToolMapping> allMappings(String namespace) {
                return Set.of(mapping);
            }
        };
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `mvn test -pl intent-normaliser -Dtest=ReflexActionResolverTest --batch-mode`
Expected: compilation failure — ReflexActionResolver does not exist

- [ ] **Step 3: Implement ReflexActionResolver**

Create `intent-normaliser/src/main/java/io/casehub/platform/nlp/intent/ReflexActionResolver.java`:

```java
package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand;
import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.ToolMapping;
import io.casehub.platform.api.nlp.ToolMappingRegistry;
import io.casehub.rule.language.ActionResolver;
import io.casehub.rule.language.CheckScope;
import io.casehub.rule.language.api.tree.ActionResolution;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class ReflexActionResolver implements ActionResolver {

    private final IntentNormaliser normaliser;
    private final ToolMappingRegistry toolMappingRegistry;
    private final String namespace;

    public ReflexActionResolver(IntentNormaliser normaliser,
                                ToolMappingRegistry toolMappingRegistry,
                                String namespace) {
        this.normaliser = Objects.requireNonNull(normaliser);
        this.toolMappingRegistry = Objects.requireNonNull(toolMappingRegistry);
        this.namespace = Objects.requireNonNull(namespace);
    }

    @Override
    public ActionResolution resolve(String actionText, CheckScope scope) {
        IntentResolution resolution = normaliser.resolve(actionText, namespace);

        if (!(resolution instanceof IntentResolution.Resolved resolved)) {
            return null;
        }

        if (resolved.confidence().band() != ConfidenceBand.AUTO_EXECUTE) {
            return null;
        }

        Optional<ToolMapping> mapping =
                toolMappingRegistry.resolve(resolved.intent().name(), namespace);
        if (mapping.isEmpty()) {
            return null;
        }

        Map<String, String> parameterTemplate =
                buildParameterTemplate(resolved, mapping.get(), scope);

        return new ActionResolution.McpNormalised(
                mapping.get().toolName(), parameterTemplate, actionText);
    }

    private Map<String, String> buildParameterTemplate(
            IntentResolution.Resolved resolved,
            ToolMapping mapping,
            CheckScope scope) {
        var template = new LinkedHashMap<String, String>();
        Map<String, String> mappedFields = mapping.mapFields(resolved.extractedFields());

        for (var entry : mappedFields.entrySet()) {
            String paramName = entry.getKey();
            String extractedValue = entry.getValue();

            Integer bindingIndex = findBindingByTypeName(extractedValue, scope);
            if (bindingIndex != null) {
                template.put(paramName, "$" + bindingIndex);
            } else {
                template.put(paramName, extractedValue);
            }
        }
        return template;
    }

    private Integer findBindingByTypeName(String typeName, CheckScope scope) {
        for (var binding : scope.bindings()) {
            if (binding.type().name().equals(typeName)) {
                return binding.id().ordinal();
            }
        }
        return null;
    }
}
```

- [ ] **Step 4: Verify intent-normaliser module depends on rule-language**

Check `intent-normaliser/pom.xml` for a dependency on `rule-language`. If missing, add:

```xml
<dependency>
    <groupId>io.casehub</groupId>
    <artifactId>casehub-platform-rule-language</artifactId>
</dependency>
```

- [ ] **Step 5: Run tests**

Run: `mvn test -pl intent-normaliser -Dtest=ReflexActionResolverTest --batch-mode`
Expected: PASS

- [ ] **Step 6: Commit**

```bash
git add intent-normaliser/src/main/java/io/casehub/platform/nlp/intent/ReflexActionResolver.java
git add intent-normaliser/src/test/java/io/casehub/platform/nlp/intent/ReflexActionResolverTest.java
# add pom.xml if modified
git commit -m "feat: implement ReflexActionResolver bridging reflex pipeline to rule actions

Refs #1153"
```

### Task 6: Integration test — end-to-end rule with mcp-normalised action

**Files:**
- Test: `intent-normaliser/src/test/java/io/casehub/platform/nlp/intent/McpNormalisedRuleIntegrationTest.java`

**Interfaces:**
- Consumes: All types from Tasks 1-5

- [ ] **Step 1: Write integration test**

```java
package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.*;
import io.casehub.rule.language.*;
import io.casehub.rule.language.api.*;
import io.casehub.rule.language.api.tree.*;
import io.casehub.rule.language.drl.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class McpNormalisedRuleIntegrationTest {

    @Test
    void rule_with_mcp_normalised_action_compiles_to_drl_with_tool_payload() {
        // Set up a model with a MotionEvent type
        var descriptor = buildMotionModel();

        // Set up reflex pipeline stubs
        var intent = new AtomicIntent("toggle-light", "household", Set.of("roomId"));
        IntentNormaliser normaliser = (text, ns) -> new IntentResolution.Resolved(
                intent, ConfidenceScore.of(0.99),
                Map.of("roomId", "Room"), 0);

        var toolMapping = new ToolMapping("toggle-light", "household",
                "household_toggleLight", Map.of());
        ToolMappingRegistry registry = new ToolMappingRegistry() {
            @Override public void register(ToolMapping m) {}
            @Override public Optional<ToolMapping> resolve(String n, String ns) {
                return Optional.of(toolMapping);
            }
            @Override public Set<ToolMapping> allMappings(String ns) { return Set.of(toolMapping); }
        };

        var reflexResolver = new ReflexActionResolver(normaliser, registry, "household");

        // Parse the rule
        var parser = new RuleParser(descriptor, new ActionRegistry(), reflexResolver);
        var result = parser.parseRule("""
                Rule: motion-lights
                action-mode: mcp-normalised
                When all of the following hold:
                - the room has motion detected
                then:
                - turn on the lights in the room
                """);

        assertInstanceOf(RuleParseResult.Accepted.class, result,
                "Parse failed: " + (result instanceof RuleParseResult.Rejected r
                        ? r.diagnostics() : ""));
        var tree = ((RuleParseResult.Accepted) result).tree();

        // Verify the action was resolved
        assertEquals(1, tree.actions().size());
        assertEquals(ActionMode.MCP_NORMALISED, tree.actionMode());
        var mcp = (ActionResolution.McpNormalised) tree.actions().get(0);
        assertEquals("household_toggleLight", mcp.toolName());

        // Compile to DRL
        var firingResult = FiringAnalysis.of(tree);
        var target = new DroolsTarget("test.pkg", false);
        var plan = DrlPlanner.plan(tree, firingResult, target, descriptor);

        // Verify DRL consequence contains the MCP tool call
        assertFalse(plan.consequences().isEmpty());
        String consequence = plan.consequences().get(0);
        assertTrue(consequence.contains("mcp-normalised"),
                "Expected mcp-normalised in: " + consequence);
        assertTrue(consequence.contains("household_toggleLight"),
                "Expected tool name in: " + consequence);
    }

    private ModelDescriptor buildMotionModel() {
        // Build a minimal model descriptor with a Room type that has a "motion detected" property
        // Adapt to the actual TestModels pattern used in this codebase
        return TestModels.simpleModel("household",
                new TypeDescriptor("Room", "io.casehub.household.Room",
                        List.of(), List.of(), List.of()));
    }
}
```

Note: `TestModels` and `TypeDescriptor` construction will need to be adapted to match the actual test infrastructure in the codebase. Examine existing tests for the pattern.

- [ ] **Step 2: Run integration test**

Run: `mvn test -pl intent-normaliser -Dtest=McpNormalisedRuleIntegrationTest --batch-mode`
Expected: PASS

- [ ] **Step 3: Commit**

```bash
git add intent-normaliser/src/test/java/io/casehub/platform/nlp/intent/McpNormalisedRuleIntegrationTest.java
git commit -m "test: end-to-end integration test for mcp-normalised rule action resolution

Refs #1153"
```

---

## References

- `docs/specs/issue-1153-nlp-reflex-rule-action-resolver/2026-12-16-nlp-reflex-rule-action-resolver-design.md` — design spec
- `rule-language-api/src/main/java/io/casehub/rule/language/api/tree/RuleTree.java` — rule tree record
- `rule-language-api/src/main/java/io/casehub/rule/language/api/tree/Action.java` — existing action type
- `rule-language/src/main/java/io/casehub/rule/language/RuleParser.java:47` — empty actions list
- `rule-language/src/main/java/io/casehub/rule/language/ActionRegistry.java` — pattern-based resolver
- `rule-language/src/main/java/io/casehub/rule/language/OutlineParser.java:76-131` — rule parsing
- `rule-language/src/main/java/io/casehub/rule/language/StructuralTree.java:7` — Rule record
- `rule-language/src/main/java/io/casehub/rule/language/FiringAnalysis.java` — binding analysis
- `rule-language-drl/src/main/java/io/casehub/rule/language/drl/DrlPlanner.java:35-37` — consequence generation
- `intent-normaliser/src/main/java/io/casehub/platform/nlp/intent/ReflexEvaluator.java` — reflex pipeline
- `platform-api/src/main/java/io/casehub/platform/api/nlp/IntentNormaliser.java` — NLP SPI
- `platform-api/src/main/java/io/casehub/platform/api/nlp/ToolMappingRegistry.java` — tool mapping SPI
- GitHub #1153 — focal issue
