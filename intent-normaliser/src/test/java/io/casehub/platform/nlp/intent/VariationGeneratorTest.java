package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class VariationGeneratorTest {

    private final VariationGenerator generator = new VariationGenerator();

    @Test
    void llmGenerateReturnsVariations() {
        io.casehub.platform.api.nlp.LlmInvoker stubLlm = (sys, usr, timeout) ->
                                                          "[\"check my balance and transfer\", \"balance check then transfer\"]";
        var gen = new VariationGenerator(stubLlm);

        var candidate = testCandidate("check-balance", "transfer");
        var result    = gen.llmGenerate(candidate, "check-and-transfer");

        assertThat(result).containsExactly("check my balance and transfer", "balance check then transfer");
    }

    @Test
    void llmGenerateReturnsEmptyWhenNoLlm() {
        var gen       = new VariationGenerator(null);
        var candidate = testCandidate("a", "b");
        assertThat(gen.llmGenerate(candidate, "ab")).isEmpty();
    }

    @Test
    void llmGenerateReturnsEmptyOnMalformedResponse() {
        io.casehub.platform.api.nlp.LlmInvoker broken    = (sys, usr, timeout) -> "not json";
        var                             gen       = new VariationGenerator(broken);
        var                             candidate = testCandidate("a", "b");
        assertThat(gen.llmGenerate(candidate, "ab")).isEmpty();
    }

    private static CompoundCandidate testCandidate(String... names) {
        var components = new ArrayList<ComponentRef>();
        for (int i = 0; i < names.length; i++) {components.add(new ComponentRef(names[i], i));}
        return new CompoundCandidate("id-1", "banking", "t1", components,
                                     CompositionMode.SEQUENTIAL, CandidateScores.initial(names.length, Instant.now()),
                                     CandidateState.PROMOTABLE, 0, java.util.Set.of(), Instant.now(), Instant.now());
    }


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
