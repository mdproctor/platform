package io.casehub.platform.api.nlp;

/**
 * Scores the similarity between two text strings.
 *
 * <p>Implementations define the similarity metric: Jaccard shingling,
 * cosine similarity over embeddings, edit distance, or any domain-specific
 * measure. The contract is:
 *
 * <ul>
 *   <li>The return value is in {@code [0.0, 1.0]}.
 *   <li>{@code 1.0} means the inputs are identical under this metric.
 *   <li>{@code 0.0} means no similarity was detected.
 * </ul>
 *
 * <p>Implementations must be stateless and thread-safe.
 */
@FunctionalInterface
public interface SimilarityFunction {

    double score(String a, String b);
}
