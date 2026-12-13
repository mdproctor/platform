package io.casehub.template.registry;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public record IntentStructure(
    List<ElementKind> elementKinds,
    List<String> verbLemmas,
    int slotCount
) {
    public IntentStructure {
        elementKinds = List.copyOf(elementKinds);
        verbLemmas = List.copyOf(verbLemmas);
    }

    public static IntentStructure of(TemplateSchema.StructuralSummary summary) {
        Objects.requireNonNull(summary, "summary");
        List<ElementKind> kinds = new ArrayList<>();
        List<String> verbs = new ArrayList<>();
        int slots = 0;
        for (var e : summary.elements()) {
            ElementKind kind = ElementKind.valueOf(e.kind());
            kinds.add(kind);
            if (e.pos() != null && e.pos().startsWith("VB") && e.lemma() != null) {
                verbs.add(e.lemma());
            }
            if (kind == ElementKind.CLAUSE || kind == ElementKind.VARIABLE) {
                slots++;
            }
        }
        return new IntentStructure(kinds, verbs, slots);
    }

    public boolean matches(IntentStructure other) {
        return elementKinds.equals(other.elementKinds)
            && verbLemmas.equals(other.verbLemmas)
            && slotCount == other.slotCount;
    }
}
