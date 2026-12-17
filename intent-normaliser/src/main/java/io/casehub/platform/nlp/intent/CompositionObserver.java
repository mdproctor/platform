package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.*;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.IntStream;

public class CompositionObserver implements IntentSessionReporter {

    private final CompositionGraphStore graphStore;
    private final Supplier<String> tenancyIdSupplier;

    public CompositionObserver(CompositionGraphStore graphStore,
                                Supplier<String> tenancyIdSupplier) {
        this.graphStore = Objects.requireNonNull(graphStore);
        this.tenancyIdSupplier = Objects.requireNonNull(tenancyIdSupplier);
    }

    @Override
    public void reportSession(String namespace, List<ResolvedStep> steps,
                               CompositionMode mode) {
        if (steps == null || steps.size() < 2) return;
        String tenancyId = tenancyIdSupplier.get();
        List<ComponentRef> components = toComponentRefs(steps);
        List<AtomicIntent> intents = steps.stream()
            .map(ResolvedStep::intent).toList();
        String candidateId = graphStore.recordObservation(namespace, tenancyId, components, mode, ObservationSource.SESSION_REPORTED);
        new MechanicalScorer(graphStore).updateScores(candidateId, intents);
    }

    private static List<ComponentRef> toComponentRefs(List<ResolvedStep> steps) {
        return IntStream.range(0, steps.size())
            .mapToObj(i -> new ComponentRef(steps.get(i).intent().name(), i))
            .toList();
    }
}
