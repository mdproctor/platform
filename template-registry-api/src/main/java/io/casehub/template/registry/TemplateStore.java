package io.casehub.template.registry;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public interface TemplateStore {

    void save(String namespace, String canonical, String templatePattern,
              Map<String, String> fieldTypes);

    List<LearnedTemplate> loadAll(String namespace);

    void delete(String namespace, String canonical, String templatePattern);

    void deleteAll(String namespace);

    record LearnedTemplate(String namespace, String canonical,
                           String templatePattern, Map<String, String> fieldTypes,
                           Instant learnedAt) {}
}
