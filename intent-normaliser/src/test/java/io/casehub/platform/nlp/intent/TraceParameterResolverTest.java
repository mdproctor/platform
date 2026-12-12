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

    // --- Pronoun resolution tests ---

    @Test
    void sameResolvesFromPriorTraceByFieldName() {
        var context = List.of(new ResolutionTrace("check-balance", "banking",
                Map.of("accountId", "savings-001"), null));

        Map<String, String> result = resolver.resolve(
                Map.of("accountId", "the same account"), context);

        assertThat(result.get("accountId")).isEqualTo("savings-001");
    }

    @Test
    void thatResolvesFromPriorTraceByFieldName() {
        var context = List.of(new ResolutionTrace("check-balance", "banking",
                Map.of("amount", "500"), null));

        Map<String, String> result = resolver.resolve(
                Map.of("amount", "that amount"), context);

        assertThat(result.get("amount")).isEqualTo("500");
    }

    @Test
    void pronounUsesMostRecentTrace() {
        var context = List.of(
                new ResolutionTrace("old", "banking",
                        Map.of("accountId", "old-account"), null),
                new ResolutionTrace("recent", "banking",
                        Map.of("accountId", "new-account"), null));

        Map<String, String> result = resolver.resolve(
                Map.of("accountId", "same"), context);

        assertThat(result.get("accountId")).isEqualTo("new-account");
    }

    @Test
    void pronounWithNoMatchLeavesValueUnchanged() {
        var context = List.of(new ResolutionTrace("greet", "banking",
                Map.of("name", "Alice"), null));

        Map<String, String> result = resolver.resolve(
                Map.of("accountId", "the same account"), context);

        assertThat(result.get("accountId")).isEqualTo("the same account");
    }

    // --- Field carryover tests ---

    @Test
    void missingFieldCarriedForwardByExactName() {
        var context = List.of(new ResolutionTrace("check-balance", "banking",
                Map.of("accountId", "123", "balance", "4230"), null));

        Map<String, String> result = resolver.resolve(
                Map.of("toAccountId", "savings"), context);

        assertThat(result.get("toAccountId")).isEqualTo("savings");
        assertThat(result.get("accountId")).isEqualTo("123");
        assertThat(result.get("balance")).isEqualTo("4230");
    }

    @Test
    void missingFieldCarriedForwardByAlias() {
        var aliasResolver = new TraceParameterResolver(
                namespace -> Map.of("accountId", "fromAccountId"));

        var context = List.of(new ResolutionTrace("check-balance", "banking",
                Map.of("accountId", "123"), null));

        Map<String, String> result = aliasResolver.resolve(
                Map.of("toAccountId", "savings"), context);

        assertThat(result.get("toAccountId")).isEqualTo("savings");
        assertThat(result.get("fromAccountId")).isEqualTo("123");
    }

    @Test
    void existingFieldNotOverwrittenByCarryover() {
        var context = List.of(new ResolutionTrace("check-balance", "banking",
                Map.of("accountId", "old-value"), null));

        Map<String, String> result = resolver.resolve(
                Map.of("accountId", "new-value"), context);

        assertThat(result.get("accountId")).isEqualTo("new-value");
    }

    @Test
    void carryoverUsesMostRecentTrace() {
        var context = List.of(
                new ResolutionTrace("old", "banking",
                        Map.of("accountId", "old-id"), null),
                new ResolutionTrace("recent", "banking",
                        Map.of("accountId", "recent-id"), null));

        Map<String, String> result = resolver.resolve(Map.of(), context);

        assertThat(result.get("accountId")).isEqualTo("recent-id");
    }

    // --- Empty context ---

    @Test
    void emptyContextReturnsFieldsUnchanged() {
        var fields = Map.of("amount", "half", "toAccountId", "savings");

        Map<String, String> result = resolver.resolve(fields, List.of());

        assertThat(result).isEqualTo(fields);
    }
}
