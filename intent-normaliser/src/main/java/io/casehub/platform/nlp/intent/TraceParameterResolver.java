package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.ParameterResolver;
import io.casehub.platform.api.nlp.ResolutionTrace;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;

@Alternative
@Priority(100)
@ApplicationScoped
public class TraceParameterResolver implements ParameterResolver {

    private static final Map<String, Long> FRACTION_DIVISORS = Map.of(
            "half", 2L,
            "double", -2L,
            "twice", -2L,
            "third", 3L,
            "a third", 3L,
            "quarter", 4L,
            "a quarter", 4L
    );

    private final FieldAliasProvider aliasProvider;

    @Inject
    TraceParameterResolver(Instance<FieldAliasProvider> aliasProviderInstance) {
        this.aliasProvider = aliasProviderInstance.isResolvable()
                ? aliasProviderInstance.get()
                : namespace -> Map.of();
    }

    TraceParameterResolver(FieldAliasProvider aliasProvider) {
        this.aliasProvider = aliasProvider;
    }

    @Override
    public Map<String, String> resolve(Map<String, String> extractedFields,
                                       List<ResolutionTrace> context) {
        if (context.isEmpty()) return extractedFields;

        var result = new HashMap<>(extractedFields);
        resolveFractions(result, context);
        return Map.copyOf(result);
    }

    private void resolveFractions(Map<String, String> fields, List<ResolutionTrace> context) {
        for (var entry : new HashMap<>(fields).entrySet()) {
            String value = entry.getValue().strip().toLowerCase();
            Long divisor = FRACTION_DIVISORS.get(value);
            if (divisor == null) continue;

            OptionalLong numericValue = findLargestNumericValue(context);
            if (numericValue.isEmpty()) continue;

            long computed;
            if (divisor < 0) {
                computed = numericValue.getAsLong() * Math.abs(divisor);
            } else {
                computed = numericValue.getAsLong() / divisor;
            }
            fields.put(entry.getKey(), String.valueOf(computed));
        }
    }

    private OptionalLong findLargestNumericValue(List<ResolutionTrace> context) {
        for (int i = context.size() - 1; i >= 0; i--) {
            OptionalLong largest = context.get(i).fields().values().stream()
                    .mapToLong(v -> {
                        try { return Long.parseLong(v); }
                        catch (NumberFormatException e) { return Long.MIN_VALUE; }
                    })
                    .filter(v -> v != Long.MIN_VALUE)
                    .max();
            if (largest.isPresent()) return largest;
        }
        return OptionalLong.empty();
    }
}
