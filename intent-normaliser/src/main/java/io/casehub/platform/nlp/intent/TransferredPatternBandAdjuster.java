package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.BandAdjustmentContext;
import io.casehub.platform.api.nlp.BandAdjuster;
import io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand;
import io.casehub.platform.api.nlp.VariationCorpusRegistry;
import io.casehub.template.registry.UnifiedTemplateRegistry;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.Objects;

@ApplicationScoped
public class TransferredPatternBandAdjuster implements BandAdjuster {

    private final UnifiedTemplateRegistry templateRegistry;
    private final VariationCorpusRegistry corpusRegistry;

    @Inject
    public TransferredPatternBandAdjuster(UnifiedTemplateRegistry templateRegistry,
                                           VariationCorpusRegistry corpusRegistry) {
        this.templateRegistry = Objects.requireNonNull(templateRegistry, "templateRegistry");
        this.corpusRegistry = Objects.requireNonNull(corpusRegistry, "corpusRegistry");
    }

    @Override
    public ConfidenceBand adjust(ConfidenceBand baseBand, BandAdjustmentContext context) {
        if (context.patternIndex() < 0) return baseBand;
        if (baseBand != ConfidenceBand.AUTO_EXECUTE) return baseBand;

        return corpusRegistry.resolve(context.namespace() + ":transferred")
            .flatMap(corpus ->
                templateRegistry.schema(context.namespace(), context.intentName())
                    .filter(schema -> context.patternIndex() < schema.patterns().size())
                    .map(schema -> schema.patterns().get(context.patternIndex()))
                    .filter(pattern -> corpus.variationsOf(context.intentName()).contains(pattern)))
            .map(found -> ConfidenceBand.CONFIRM)
            .orElse(baseBand);
    }
}
