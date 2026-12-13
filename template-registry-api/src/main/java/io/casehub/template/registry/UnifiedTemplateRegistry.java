package io.casehub.template.registry;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public interface UnifiedTemplateRegistry {

    void register(TemplateNamespace namespace);

    void deregister(String namespaceName);

    TemplateMatch match(String input);

    TemplateMatch match(String namespaceName, String input);

    MatchTraceResult matchWithTrace(String input);

    MatchTraceResult matchWithTrace(String namespaceName, String input);


    String generate(String namespaceName, String templateName,
                    Map<String, String> values);

    Optional<TemplateSchema> schema(String namespaceName,
                                     String templateName);

    List<TemplateSchema> schemas(String namespaceName);

    Set<String> namespaces();

    default void replaceOrRegister(TemplateNamespace namespace) {
        deregister(namespace.name());
        register(namespace);
    }

    default TemplateMatch matchStructural(String input) {
        return match(input);
    }

    default TemplateMatch matchStructural(String namespaceName, String input) {
        return match(namespaceName, input);
    }


    default TemplateMatch match(String namespaceName, String input, long version) {
        return match(namespaceName, input);
    }

    default java.util.Optional<NamespaceMatchConfig> namespaceConfig(String namespaceName) {
        return java.util.Optional.empty();
    }
}
