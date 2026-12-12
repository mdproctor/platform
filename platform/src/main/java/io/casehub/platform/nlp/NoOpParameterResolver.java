package io.casehub.platform.nlp;

import io.casehub.platform.api.nlp.ParameterResolver;
import io.casehub.platform.api.nlp.ResolutionTrace;
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.Map;

@DefaultBean
@ApplicationScoped
public class NoOpParameterResolver implements ParameterResolver {

    @Override
    public Map<String, String> resolve(Map<String, String> extractedFields,
                                       List<ResolutionTrace> context) {
        return extractedFields;
    }
}
