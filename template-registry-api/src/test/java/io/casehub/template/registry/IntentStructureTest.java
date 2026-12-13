package io.casehub.template.registry;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntentStructureTest {

    @Test
    void of_extractsElementKindsVerbsAndSlotCount() {
        var summary = new TemplateSchema.StructuralSummary("cancel my ${appointmentId}", List.of(
            new TemplateSchema.ElementSummary("LITERAL", "cancel", "cancel", "VB", null),
            new TemplateSchema.ElementSummary("LITERAL", "my", "my", "PRP$", null),
            new TemplateSchema.ElementSummary("CLAUSE", "appointmentId", null, null, "appointmentId")
        ));

        IntentStructure structure = IntentStructure.of(summary);

        assertEquals(List.of(ElementKind.LITERAL, ElementKind.LITERAL, ElementKind.CLAUSE), structure.elementKinds());
        assertEquals(List.of("cancel"), structure.verbLemmas());
        assertEquals(1, structure.slotCount());
    }

    @Test
    void matches_returnsTrueForStructurallySimilar() {
        var source = IntentStructure.of(new TemplateSchema.StructuralSummary("cancel my ${appointmentId}", List.of(
            new TemplateSchema.ElementSummary("LITERAL", "cancel", "cancel", "VB", null),
            new TemplateSchema.ElementSummary("LITERAL", "my", "my", "PRP$", null),
            new TemplateSchema.ElementSummary("CLAUSE", "appointmentId", null, null, "appointmentId")
        )));
        var target = IntentStructure.of(new TemplateSchema.StructuralSummary("cancel my ${subscriptionId}", List.of(
            new TemplateSchema.ElementSummary("LITERAL", "cancel", "cancel", "VB", null),
            new TemplateSchema.ElementSummary("LITERAL", "my", "my", "PRP$", null),
            new TemplateSchema.ElementSummary("CLAUSE", "subscriptionId", null, null, "subscriptionId")
        )));

        assertTrue(source.matches(target));
    }

    @Test
    void matches_returnsFalseForDifferentVerb() {
        var cancel = IntentStructure.of(new TemplateSchema.StructuralSummary("cancel my ${x}", List.of(
            new TemplateSchema.ElementSummary("LITERAL", "cancel", "cancel", "VB", null),
            new TemplateSchema.ElementSummary("LITERAL", "my", "my", "PRP$", null),
            new TemplateSchema.ElementSummary("CLAUSE", "x", null, null, "x")
        )));
        var book = IntentStructure.of(new TemplateSchema.StructuralSummary("book my ${x}", List.of(
            new TemplateSchema.ElementSummary("LITERAL", "book", "book", "VB", null),
            new TemplateSchema.ElementSummary("LITERAL", "my", "my", "PRP$", null),
            new TemplateSchema.ElementSummary("CLAUSE", "x", null, null, "x")
        )));

        assertFalse(cancel.matches(book));
    }

    @Test
    void matches_returnsFalseForDifferentArity() {
        var oneSlot = IntentStructure.of(new TemplateSchema.StructuralSummary("cancel ${x}", List.of(
            new TemplateSchema.ElementSummary("LITERAL", "cancel", "cancel", "VB", null),
            new TemplateSchema.ElementSummary("CLAUSE", "x", null, null, "x")
        )));
        var twoSlot = IntentStructure.of(new TemplateSchema.StructuralSummary("cancel ${x} for ${y}", List.of(
            new TemplateSchema.ElementSummary("LITERAL", "cancel", "cancel", "VB", null),
            new TemplateSchema.ElementSummary("CLAUSE", "x", null, null, "x"),
            new TemplateSchema.ElementSummary("LITERAL", "for", "for", "IN", null),
            new TemplateSchema.ElementSummary("CLAUSE", "y", null, null, "y")
        )));

        assertFalse(oneSlot.matches(twoSlot));
    }

    @Test
    void matches_ignoresVariableNames() {
        var a = new IntentStructure(List.of(ElementKind.LITERAL, ElementKind.CLAUSE), List.of("check"), 1);
        var b = new IntentStructure(List.of(ElementKind.LITERAL, ElementKind.CLAUSE), List.of("check"), 1);

        assertTrue(a.matches(b));
    }

    @Test
    void of_handlesNoVerbs() {
        var summary = new TemplateSchema.StructuralSummary("${greeting}", List.of(
            new TemplateSchema.ElementSummary("CLAUSE", "greeting", null, "NN", "greeting")
        ));

        IntentStructure structure = IntentStructure.of(summary);

        assertEquals(List.of(), structure.verbLemmas());
        assertEquals(1, structure.slotCount());
    }
}
