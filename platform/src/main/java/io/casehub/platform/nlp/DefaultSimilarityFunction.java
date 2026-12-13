package io.casehub.platform.nlp;

import io.casehub.platform.api.nlp.JaccardSimilarityFunction;
import io.casehub.platform.api.nlp.SimilarityFunction;
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;

@DefaultBean
@ApplicationScoped
public class DefaultSimilarityFunction implements SimilarityFunction {

    private final JaccardSimilarityFunction delegate = JaccardSimilarityFunction.wordLevel();

    @Override
    public double score(String a, String b) {
        return delegate.score(a, b);
    }
}
