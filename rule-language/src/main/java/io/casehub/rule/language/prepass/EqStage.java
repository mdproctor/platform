package io.casehub.rule.language.prepass;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.api.ModelDescriptor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class EqStage implements PrePassStage {

    private static final Map<String, String> EQUIVALENCES = new LinkedHashMap<>();

    static {
        EQUIVALENCES.put("exceeds", "is over");
        EQUIVALENCES.put("is greater than", "is over");
        EQUIVALENCES.put("is more than", "is over");
        EQUIVALENCES.put("is above", "is over");
        EQUIVALENCES.put("is below", "is under");
        EQUIVALENCES.put("is less than", "is under");
        EQUIVALENCES.put("fewer than", "less than");
        EQUIVALENCES.put("does not exceed", "is at most");
        EQUIVALENCES.put("is no more than", "is at most");
        EQUIVALENCES.put("is no less than", "is at least");
        EQUIVALENCES.put("equals", "is");
        EQUIVALENCES.put("is equal to", "is");
        EQUIVALENCES.put("is not equal to", "is not");
        EQUIVALENCES.put("differs from", "is not");
    }

    @Override
    public String name() { return "EQ"; }

    @Override
    public List<String> rewrite(String input, Lexicon lexicon, ModelDescriptor model) {
        String lower = input.toLowerCase();
        for (var entry : EQUIVALENCES.entrySet()) {
            if (lower.contains(entry.getKey())) {
                String rewritten = replaceIgnoreCase(input, entry.getKey(), entry.getValue());
                if (!rewritten.equals(input)) {
                    return List.of(rewritten);
                }
            }
        }
        return List.of();
    }

    private static String replaceIgnoreCase(String text, String target, String replacement) {
        int idx = text.toLowerCase().indexOf(target.toLowerCase());
        if (idx < 0) return text;
        return text.substring(0, idx) + replacement + text.substring(idx + target.length());
    }

    public static Map<String, String> equivalences() {
        return Map.copyOf(EQUIVALENCES);
    }
}
