package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.*;

class VariationGeneratorTest {

    private final VariationGenerator generator = new VariationGenerator();

    @Test
    void sequentialModeUsesSequentialConnectors() {
        var componentVariations = List.of(
            Set.of("check my balance"),
            Set.of("transfer funds"));

        List<String> variations = generator.combinatorial(componentVariations, CompositionMode.SEQUENTIAL);

        assertThat(variations).isNotEmpty();
        assertThat(variations).anyMatch(v -> v.contains(" then "));
        assertThat(variations).anyMatch(v -> v.contains(" after that "));
        assertThat(variations).anyMatch(v -> v.contains(" followed by "));
    }

    @Test
    void unorderedModeUsesUnorderedConnectors() {
        var componentVariations = List.of(
            Set.of("check balance"),
            Set.of("check credit"));

        List<String> variations = generator.combinatorial(componentVariations, CompositionMode.UNORDERED);

        assertThat(variations).isNotEmpty();
        assertThat(variations).anyMatch(v -> v.contains(" and "));
        assertThat(variations).anyMatch(v -> v.contains(" plus "));
    }

    @Test
    void multipleVariationsPerComponentProducesCartesianProduct() {
        var componentVariations = List.of(
            Set.of("check balance", "view balance"),
            Set.of("transfer", "send money"));

        List<String> variations = generator.combinatorial(componentVariations, CompositionMode.SEQUENTIAL);

        assertThat(variations).hasSize(2 * 2 * 3);
    }

    @Test
    void threeComponentsChainWithFirstConnector() {
        var componentVariations = List.of(
            Set.of("a"),
            Set.of("b"),
            Set.of("c"));

        List<String> variations = generator.combinatorial(componentVariations, CompositionMode.SEQUENTIAL);

        assertThat(variations).anyMatch(v -> v.equals("a then b then c"));
    }

    @Test
    void singleComponentReturnsEmpty() {
        var componentVariations = List.of(Set.of("check balance"));

        List<String> variations = generator.combinatorial(componentVariations, CompositionMode.SEQUENTIAL);

        assertThat(variations).isEmpty();
    }
}
