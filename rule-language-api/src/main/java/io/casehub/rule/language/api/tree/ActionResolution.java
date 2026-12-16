package io.casehub.rule.language.api.tree;

import java.util.Collections;
import java.util.LinkedHashMap;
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
            parameterTemplate = parameterTemplate == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(parameterTemplate));
            Objects.requireNonNull(sourceText, "sourceText");
        }
    }
}
