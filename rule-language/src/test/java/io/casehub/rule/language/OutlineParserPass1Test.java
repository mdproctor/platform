package io.casehub.rule.language;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutlineParserPass1Test {

    @Test
    void well_formed_rule_parses() {
        var result = OutlineParser.parseStructure("""
                Rule: test rule
                When all of the following hold:
                - line one
                - any of:
                  - line two
                  - line three
                then:
                - action line
                """);
        assertTrue(result.isOk(), "diagnostics: " + result.diagnostics());
        assertEquals("test rule", result.name());
        assertEquals(2, result.whenItems().size());
    }

    @Test
    void all_group_types_recognised() {
        var result = OutlineParser.parseStructure("""
                Rule: group types
                When all of the following hold:
                - line one
                - any of:
                  - line two
                - none of:
                  - line three
                - exactly one of:
                  - line four
                  - line five
                then:
                - do something
                """);
        assertTrue(result.isOk(), "diagnostics: " + result.diagnostics());
        assertEquals(4, result.whenItems().size());
    }

    @Test
    void tab_rejected() {
        var result = OutlineParser.parseStructure(
                "Rule: x\nWhen all of the following hold:\n\t- tabbed\nthen:\n- action");
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.reason() == RuleDiagnosticReason.TAB_CHARACTER));
    }

    @Test
    void missing_when_reported() {
        var result = OutlineParser.parseStructure("""
                Rule: no when
                - line one
                then:
                - action
                """);
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.reason() == RuleDiagnosticReason.MISSING_WHEN));
    }

    @Test
    void missing_then_reported() {
        var result = OutlineParser.parseStructure("""
                Rule: no then
                When all of the following hold:
                - line one
                """);
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.reason() == RuleDiagnosticReason.MISSING_THEN));
    }

    @Test
    void empty_group_reported() {
        var result = OutlineParser.parseStructure("""
                Rule: empty group
                When all of the following hold:
                - any of:
                then:
                - action
                """);
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.reason() == RuleDiagnosticReason.EMPTY_GROUP));
    }

    @Test
    void multiple_condition_lines() {
        var result = OutlineParser.parseStructure("""
                Rule: multi
                When all of the following hold:
                - condition alpha
                - condition beta
                - condition gamma
                then:
                - action one
                - action two
                """);
        assertTrue(result.isOk(), "diagnostics: " + result.diagnostics());
        assertEquals(3, result.whenItems().size());
        var rule = (StructuralTree.Rule) result.tree();
        assertEquals(2, rule.thenLines().size());
    }

    @Test
    void nested_groups() {
        var result = OutlineParser.parseStructure("""
                Rule: nested
                When all of the following hold:
                - any of:
                  - all of:
                    - deep line one
                    - deep line two
                  - shallow line
                then:
                - action
                """);
        assertTrue(result.isOk(), "diagnostics: " + result.diagnostics());
        assertEquals(1, result.whenItems().size());
        var anyOf = (StructuralTree.StructuralItem.Group) result.whenItems().get(0);
        assertEquals(2, anyOf.group().items().size());
    }

    @Test
    void definition_parses() {
        var result = OutlineParser.parseStructure("""
                Definition: an order is large if all of the following hold:
                - the order amount is over $5,000
                """);
        assertTrue(result.isOk(), "diagnostics: " + result.diagnostics());
        assertInstanceOf(StructuralTree.Definition.class, result.tree());
        var def = (StructuralTree.Definition) result.tree();
        assertEquals("large", def.adjective());
        assertEquals("order", def.typeName());
    }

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
        assertEquals(io.casehub.rule.language.api.ActionMode.MCP_NORMALISED, rule.actionMode());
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
        assertEquals(io.casehub.rule.language.api.ActionMode.COMPILED, rule.actionMode());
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
}
