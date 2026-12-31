package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.ClauseResolution;
import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentResolution;
import jakarta.annotation.Priority;
import jakarta.decorator.Decorator;
import jakarta.decorator.Delegate;
import jakarta.inject.Inject;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

@Decorator
@Priority(jakarta.interceptor.Interceptor.Priority.APPLICATION + 200)
public class DecomposingIntentNormaliser implements IntentNormaliser {

    private static final Logger LOG = Logger.getLogger(
            DecomposingIntentNormaliser.class.getName());

    private final IntentNormaliser delegate;
    private final SyntacticClauseSplitter syntacticSplitter;
    private final LlmClauseDecomposer llmDecomposer;

    @Inject
    public DecomposingIntentNormaliser(
            @Delegate IntentNormaliser delegate,
            SyntacticClauseSplitter syntacticSplitter,
            LlmClauseDecomposer llmDecomposer) {
        this.delegate = delegate;
        this.syntacticSplitter = syntacticSplitter;
        this.llmDecomposer = llmDecomposer;
    }

    @Override
    public IntentResolution resolve(String text, String namespace) {
        IntentResolution initial = delegate.resolve(text, namespace);
        if (initial instanceof IntentResolution.Resolved
                || initial instanceof IntentResolution.Ambiguous) {
            return initial;
        }

        Optional<IntentResolution.Composed> syntactic = trySyntacticSplit(text, namespace);
        if (syntactic.isPresent()) return syntactic.get();

        Optional<IntentResolution.Composed> llm = tryLlmDecomposition(text, namespace);
        if (llm.isPresent()) return llm.get();

        return initial;
    }

    private Optional<IntentResolution.Composed> trySyntacticSplit(
            String text, String namespace) {
        Optional<SyntacticClauseSplitter.SplitResult> split = syntacticSplitter.split(text, "en");
        if (split.isEmpty()) return Optional.empty();

        SyntacticClauseSplitter.SplitResult result = split.get();
        List<ClauseResolution> clauses = new ArrayList<>();

        for (String clauseText : result.clauses()) {
            IntentResolution clauseRes = delegate.resolve(clauseText, namespace);
            if (clauseRes instanceof IntentResolution.Unresolved
                    || clauseRes instanceof IntentResolution.OutOfScope) {
                LOG.log(Level.FINE, "Syntactic split rejected — clause ''{0}'' "
                        + "did not resolve in namespace ''{1}''",
                        new Object[]{clauseText, namespace});
                return Optional.empty();
            }
            clauses.add(new ClauseResolution(clauseText, clauseRes));
        }

        return Optional.of(new IntentResolution.Composed(clauses, result.mode()));
    }

    private Optional<IntentResolution.Composed> tryLlmDecomposition(
            String text, String namespace) {
        if (llmDecomposer == null) return Optional.empty();
        return llmDecomposer.decompose(text).flatMap(decomposition -> {
            if (decomposition.clauses().size() < 2) {
                LOG.log(Level.FINE, "LLM returned fewer than 2 clauses for ''{0}''", text);
                return Optional.empty();
            }

            List<ClauseResolution> clauses = new ArrayList<>();
            boolean anyResolved = false;
            for (LlmClauseDecomposer.ReconstructedClause rc : decomposition.clauses()) {
                IntentResolution clauseRes = delegate.resolve(
                        rc.reconstructedText(), namespace);
                clauses.add(new ClauseResolution(rc.reconstructedText(), clauseRes));
                if (clauseRes instanceof IntentResolution.Resolved
                        || clauseRes instanceof IntentResolution.Ambiguous) {
                    anyResolved = true;
                }
            }

            if (!anyResolved) return Optional.empty();
            return Optional.of(new IntentResolution.Composed(
                    clauses, decomposition.mode()));
        });
    }
}
