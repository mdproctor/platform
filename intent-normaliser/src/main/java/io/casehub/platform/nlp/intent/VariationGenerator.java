package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;
import java.util.*;

public class VariationGenerator {

    private static final List<String> SEQUENTIAL_CONNECTORS = List.of(" then ", " after that ", " followed by ");
    private static final List<String> UNORDERED_CONNECTORS = List.of(" and ", " plus ", " as well as ");

    public List<String> combinatorial(List<Set<String>> componentVariations, CompositionMode mode) {
        List<String> connectors = mode == CompositionMode.SEQUENTIAL
            ? SEQUENTIAL_CONNECTORS : UNORDERED_CONNECTORS;

        if (componentVariations.size() < 2) return List.of();

        List<String> results = new ArrayList<>();
        for (String left : componentVariations.get(0)) {
            for (String right : componentVariations.get(1)) {
                for (String connector : connectors) {
                    results.add(left + connector + right);
                }
            }
        }

        for (int i = 2; i < componentVariations.size(); i++) {
            List<String> extended = new ArrayList<>();
            for (String prefix : results) {
                for (String next : componentVariations.get(i)) {
                    extended.add(prefix + connectors.get(0) + next);
                }
            }
            results = extended;
        }

        return List.copyOf(results);
    }
}
