package io.casehub.template.registry;

import java.time.Instant;
import java.util.List;

public interface VariationStore {

    void save(String namespace, String templateName, String pattern);

    List<LearnedVariation> loadAll(String namespace);

    void delete(String namespace, String templateName, String pattern);

    void deleteAll(String namespace);

    record LearnedVariation(String namespace, String templateName,
                            String pattern, Instant learnedAt) {}

    static VariationStore noOp() {
        return NoOpVariationStore.INSTANCE;
    }
}
