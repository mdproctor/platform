package io.casehub.platform.api.nlp;

import java.util.List;
import java.util.Map;

@FunctionalInterface
public interface ParameterResolver {
    Map<String, String> resolve(Map<String, String> extractedFields,
                                List<ResolutionTrace> context);
}
