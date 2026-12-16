package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand;
import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.ToolMapping;
import io.casehub.platform.api.nlp.ToolMappingRegistry;
import io.casehub.rule.language.api.ActionResolver;
import io.casehub.rule.language.api.CheckScope;
import io.casehub.rule.language.api.tree.ActionResolution;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class ReflexActionResolver implements ActionResolver {

    private final IntentNormaliser normaliser;
    private final ToolMappingRegistry toolMappingRegistry;
    private final String namespace;

    public ReflexActionResolver(IntentNormaliser normaliser,
                                ToolMappingRegistry toolMappingRegistry,
                                String namespace) {
        this.normaliser = Objects.requireNonNull(normaliser);
        this.toolMappingRegistry = Objects.requireNonNull(toolMappingRegistry);
        this.namespace = Objects.requireNonNull(namespace);
    }

    @Override
    public ActionResolution resolve(String actionText, CheckScope scope) {
        IntentResolution resolution = normaliser.resolve(actionText, namespace);

        if (!(resolution instanceof IntentResolution.Resolved resolved)) {
            return null;
        }

        if (resolved.confidence().band() != ConfidenceBand.AUTO_EXECUTE) {
            return null;
        }

        Optional<ToolMapping> mapping =
                toolMappingRegistry.resolve(resolved.intent().name(), namespace);
        if (mapping.isEmpty()) {
            return null;
        }

        Map<String, String> parameterTemplate =
                buildParameterTemplate(resolved, mapping.get(), scope);

        return new ActionResolution.McpNormalised(
                mapping.get().toolName(), parameterTemplate, actionText);
    }

    private Map<String, String> buildParameterTemplate(
            IntentResolution.Resolved resolved,
            ToolMapping mapping,
            CheckScope scope) {
        var template = new LinkedHashMap<String, String>();
        Map<String, String> mappedFields = mapping.mapFields(resolved.extractedFields());

        for (var entry : mappedFields.entrySet()) {
            String paramName = entry.getKey();
            String extractedValue = entry.getValue();

            Integer bindingIndex = findBindingByTypeName(extractedValue, scope);
            if (bindingIndex != null) {
                template.put(paramName, "$" + bindingIndex);
            } else {
                template.put(paramName, extractedValue);
            }
        }
        return template;
    }

    private Integer findBindingByTypeName(String typeName, CheckScope scope) {
        for (var binding : scope.bindings()) {
            if (binding.type().name().equals(typeName)) {
                return binding.id().ordinal();
            }
        }
        return null;
    }
}
