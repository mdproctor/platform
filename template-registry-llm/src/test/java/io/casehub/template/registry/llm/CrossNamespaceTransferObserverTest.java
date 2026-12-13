package io.casehub.template.registry.llm;

import io.casehub.template.registry.VariationConfirmedEvent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class CrossNamespaceTransferObserverTest {

    @Test
    void reconstructPattern_replacesFieldValuesWithPlaceholders() {
        String result = CrossNamespaceTransferObserver.reconstructPattern(
                "cancel my dentist appointment",
                Map.of("appointmentId", "dentist appointment"));

        assertEquals("cancel my ${appointmentId}", result);
    }

    @Test
    void reconstructPattern_longestFirstReplacement() {
        String result = CrossNamespaceTransferObserver.reconstructPattern(
                "transfer my account balance to savings",
                Map.of("source", "account balance", "dest", "savings"));

        assertEquals("transfer my ${source} to ${dest}", result);
    }

    @Test
    void reconstructPattern_returnsNullWhenValueNotFound() {
        String result = CrossNamespaceTransferObserver.reconstructPattern(
                "cancel my appointment",
                Map.of("appointmentId", "nonexistent value"));

        assertNull(result);
    }

    @Test
    void reconstructPattern_returnsNullForEmptyFields() {
        assertNull(CrossNamespaceTransferObserver.reconstructPattern("hello", Map.of()));
    }

    @Test
    void remapVariables_mapsPositionally() {
        String result = CrossNamespaceTransferObserver.remapVariables(
                "cancel my ${appointmentId}",
                List.of("appointmentId"),
                List.of("subscriptionId"));

        assertEquals("cancel my ${subscriptionId}", result);
    }

    @Test
    void remapVariables_multipleVariables() {
        String result = CrossNamespaceTransferObserver.remapVariables(
                "transfer ${amount} from ${sourceAccount}",
                List.of("amount", "sourceAccount"),
                List.of("quantity", "targetAccount"));

        assertEquals("transfer ${quantity} from ${targetAccount}", result);
    }

    @Test
    void remapVariables_identicalNames() {
        String result = CrossNamespaceTransferObserver.remapVariables(
                "cancel my ${id}",
                List.of("id"),
                List.of("id"));

        assertEquals("cancel my ${id}", result);
    }

    @Test
    void remapVariables_returnsNullForMismatchedArity() {
        String result = CrossNamespaceTransferObserver.remapVariables(
                "cancel ${x}",
                List.of("x"),
                List.of("a", "b"));

        assertNull(result);
    }
}
