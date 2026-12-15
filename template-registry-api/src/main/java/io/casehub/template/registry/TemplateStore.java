package io.casehub.template.registry;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public interface TemplateStore {

    void save(String namespace, String canonical, String pattern, Map<String, String> fieldTypes);

    List<LearnedTemplate> loadAll(String namespace);

    void delete(String namespace, String canonical, String pattern);

    void deleteAll(String namespace);

    record LearnedTemplate(String namespace, String canonical,
                           String pattern, Map<String, String> fieldTypes,
                           Instant learnedAt) {}

    static TemplateStore noOp() {
        return NoOpTemplateStore.INSTANCE;
    }
}
