package io.casehub.template.registry;

import java.util.List;
import java.util.Map;

final class NoOpTemplateStore implements TemplateStore {

    static final NoOpTemplateStore INSTANCE = new NoOpTemplateStore();

    private NoOpTemplateStore() {}

    @Override
    public void save(String namespace, String canonical, String pattern, Map<String, String> fieldTypes) {}

    @Override
    public List<LearnedTemplate> loadAll(String namespace) {
        return List.of();
    }

    @Override
    public void delete(String namespace, String canonical, String pattern) {}

    @Override
    public void deleteAll(String namespace) {}
}
