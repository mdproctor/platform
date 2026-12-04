package io.casehub.rule.language.matching;

import java.util.Map;

public record TierConfig(Map<String, Tier> namespaceTiers) {
    public enum Tier { STRICT, SCHEMA, FLEXIBLE }

    public TierConfig {
        namespaceTiers = namespaceTiers == null ? Map.of() : Map.copyOf(namespaceTiers);
    }

    public Tier tierFor(String namespace) {
        return namespaceTiers.getOrDefault(namespace, Tier.STRICT);
    }

    public static TierConfig strictOnly() {
        return new TierConfig(Map.of());
    }
}
