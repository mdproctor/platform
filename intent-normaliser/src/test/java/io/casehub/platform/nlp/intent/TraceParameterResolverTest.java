package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.ResolutionTrace;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TraceParameterResolverTest {

    private TraceParameterResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new TraceParameterResolver(namespace -> Map.of());
    }

    @Test
    void halfComputesFromLargestPriorNumericField() {
        var context = List.of(new ResolutionTrace("check-balance", "banking",
                Map.of("balance", "4230", "accountId", "123"), "Balance: $4,230"));

        var fields = new HashMap<String, String>();
        fields.put("amount", "half");
        fields.put("toAccountId", "savings");

        Map<String, String> result = resolver.resolve(fields, context);

        assertThat(result.get("amount")).isEqualTo("2115");
        assertThat(result.get("toAccountId")).isEqualTo("savings");
    }

    @Test
    void doubleComputesFromPriorNumericField() {
        var context = List.of(new ResolutionTrace("check-balance", "banking",
                Map.of("amount", "500"), null));

        Map<String, String> result = resolver.resolve(Map.of("amount", "double"), context);

        assertThat(result.get("amount")).isEqualTo("1000");
    }

    @Test
    void twiceComputesFromPriorNumericField() {
        var context = List.of(new ResolutionTrace("check-balance", "banking",
                Map.of("amount", "300"), null));

        Map<String, String> result = resolver.resolve(Map.of("amount", "twice"), context);

        assertThat(result.get("amount")).isEqualTo("600");
    }

    @Test
    void thirdComputesFromPriorNumericField() {
        var context = List.of(new ResolutionTrace("check-balance", "banking",
                Map.of("balance", "900"), null));

        Map<String, String> result = resolver.resolve(Map.of("amount", "a third"), context);

        assertThat(result.get("amount")).isEqualTo("300");
    }

    @Test
    void quarterComputesFromPriorNumericField() {
        var context = List.of(new ResolutionTrace("check-balance", "banking",
                Map.of("balance", "1000"), null));

        Map<String, String> result = resolver.resolve(Map.of("amount", "a quarter"), context);

        assertThat(result.get("amount")).isEqualTo("250");
    }

    @Test
    void fractionUsesLargestNumericFieldFromMostRecentTrace() {
        var context = List.of(
                new ResolutionTrace("old-action", "banking",
                        Map.of("balance", "100"), null),
                new ResolutionTrace("check-balance", "banking",
                        Map.of("balance", "4230", "count", "15"), null));

        Map<String, String> result = resolver.resolve(Map.of("amount", "half"), context);

        assertThat(result.get("amount")).isEqualTo("2115");
    }

    @Test
    void fractionWithNoPriorNumericFieldLeavesValueUnchanged() {
        var context = List.of(new ResolutionTrace("greet", "banking",
                Map.of("name", "Alice"), null));

        Map<String, String> result = resolver.resolve(Map.of("amount", "half"), context);

        assertThat(result.get("amount")).isEqualTo("half");
    }

    @Test
    void nonFractionFieldLeftUnchanged() {
        var context = List.of(new ResolutionTrace("check-balance", "banking",
                Map.of("balance", "1000"), null));

        Map<String, String> result = resolver.resolve(
                Map.of("amount", "500", "toAccountId", "savings"), context);

        assertThat(result.get("amount")).isEqualTo("500");
        assertThat(result.get("toAccountId")).isEqualTo("savings");
    }

    @Test
    void emptyContextReturnsFieldsUnchanged() {
        var fields = Map.of("amount", "half", "toAccountId", "savings");

        Map<String, String> result = resolver.resolve(fields, List.of());

        assertThat(result).isEqualTo(fields);
    }
}
