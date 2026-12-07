package io.casehub.template.registry.nlp.svo;

import io.casehub.platform.api.nlp.NormalisedText;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class LemmatisedKeywordFilterTest {

    private final        LemmaTextNormaliser normaliser    = new LemmaTextNormaliser(new OpenNlpTokenizer());
    private static final Set<String>         EN_STOP_WORDS = SvoStopWords.forLanguage("en");

    @Test
    void extractsContentLemmas() {
        var keywords = LemmatisedKeywordFilter.extract(
                "Escalating quickly to ${target}", normaliser, EN_STOP_WORDS);
        assertThat(keywords).isNotEmpty();
        assertThat(keywords).doesNotContain("to");
    }

    @Test
    void stripsVariablesAndBrackets() {
        var keywords = LemmatisedKeywordFilter.extract(
                "Escalating to ${target}[ due to ${reason}]", normaliser, EN_STOP_WORDS);
        assertThat(keywords).doesNotContain("${target}", "${reason}");
    }

    @Test
    void morphologicalAffinity() {
        var keywords = LemmatisedKeywordFilter.extract(
                "Escalating to ${target}", normaliser, EN_STOP_WORDS);
        NormalisedText normalised = normaliser.normalise("I escalated to the manager");
        double         affinity   = LemmatisedKeywordFilter.affinity(keywords, normalised);
        assertThat(affinity).isGreaterThan(0.0);
    }

    @Test
    void noAffinityForUnrelatedInput() {
        var keywords = LemmatisedKeywordFilter.extract(
                "Escalating to ${target}", normaliser, EN_STOP_WORDS);
        NormalisedText normalised = normaliser.normalise("The weather is nice today");
        double         affinity   = LemmatisedKeywordFilter.affinity(keywords, normalised);
        assertThat(affinity).isEqualTo(0.0);
    }

    @Test
    void emptyTemplateReturnsEmptyKeywords() {
        var keywords = LemmatisedKeywordFilter.extract("${x}", normaliser, EN_STOP_WORDS);
        assertThat(keywords).isEmpty();
    }

    @Test
    void emptyKeywordsGiveZeroAffinity() {
        NormalisedText normalised = normaliser.normalise("Some input text");
        double         affinity   = LemmatisedKeywordFilter.affinity(Set.of(), normalised);
        assertThat(affinity).isEqualTo(0.0);
    }

    @Test
    void affinityWithSynonyms_expandsMatchSet() {
        var keywords = LemmatisedKeywordFilter.extract(
                "Raising ${target} to ${level}", normaliser, EN_STOP_WORDS);
        NormalisedText normalised = normaliser.normalise("I escalated the manager");
        var            synonyms   = Map.of("raise", Set.of("escalate"));

        double affinity = LemmatisedKeywordFilter.affinity(keywords, normalised, synonyms);
        assertThat(affinity).isGreaterThan(0.0);
    }

    @Test
    void affinityWithSynonyms_emptySynonymsBehavesLikeOriginal() {
        var keywords = LemmatisedKeywordFilter.extract(
                "Raising ${target} to ${level}", normaliser, EN_STOP_WORDS);
        NormalisedText normalised = normaliser.normalise("I escalated the manager");

        double withoutSynonyms   = LemmatisedKeywordFilter.affinity(keywords, normalised);
        double withEmptySynonyms = LemmatisedKeywordFilter.affinity(keywords, normalised, Map.of());
        assertThat(withEmptySynonyms).isEqualTo(withoutSynonyms);
    }

    @Test
    void affinityWithSynonyms_multipleSynonymsForSameKeyword() {
        var            keywords   = Set.of("raise");
        NormalisedText normalised = normaliser.normalise("I promoted someone");
        var            synonyms   = Map.of("raise", Set.of("escalate", "promote"));

        double affinity = LemmatisedKeywordFilter.affinity(keywords, normalised, synonyms);
        assertThat(affinity).isEqualTo(1.0);
    }
}
