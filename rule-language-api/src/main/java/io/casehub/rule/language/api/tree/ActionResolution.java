package io.casehub.rule.language.api.tree;

import java.util.Map;
import java.util.Objects;

public sealed interface ActionResolution {

    record Compiled(Action action) implements ActionResolution {
        public Compiled { Objects.requireNonNull(action, "action"); }
    }

    record McpNormalised(String toolName,
                         Map<String, String> parameterTemplate,
                         String sourceText) implements ActionResolution {
        public McpNormalised {
            Objects.requireNonNull(toolName, "toolName");
            parameterTemplate = parameterTemplate == null ? Map.of() : Map.copyOf(parameterTemplate);
            Objects.requireNonNull(sourceText, "sourceText");
        }
    }
}
