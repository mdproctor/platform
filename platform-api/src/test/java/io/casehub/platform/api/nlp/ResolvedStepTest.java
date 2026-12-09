package io.casehub.platform.api.nlp;

import org.junit.jupiter.api.Test;
import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.*;

class ResolvedStepTest {

    @Test
    void nullIntentThrows() {
        assertThatNullPointerException()
            .isThrownBy(() -> new ResolvedStep(null, "hello", Map.of()));
    }

    @Test
    void nullOriginalTextThrows() {
        var intent = new AtomicIntent("check-balance", "banking", Set.of());
        assertThatNullPointerException()
            .isThrownBy(() -> new ResolvedStep(intent, null, Map.of()));
    }

    @Test
    void nullExtractedFieldsDefaultsToEmptyMap() {
        var intent = new AtomicIntent("check-balance", "banking", Set.of());
        var step = new ResolvedStep(intent, "check my balance", null);
        assertThat(step.extractedFields()).isEmpty();
    }

    @Test
    void extractedFieldsAreImmutable() {
        var intent = new AtomicIntent("transfer", "banking", Set.of("amount"));
        var step = new ResolvedStep(intent, "transfer fifty", Map.of("amount", "50"));
        assertThatExceptionOfType(UnsupportedOperationException.class)
            .isThrownBy(() -> step.extractedFields().put("extra", "value"));
    }
}
