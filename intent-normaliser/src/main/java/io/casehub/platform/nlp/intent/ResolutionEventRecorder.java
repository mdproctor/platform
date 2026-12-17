package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.identity.CurrentPrincipal;
import io.casehub.platform.api.nlp.ClauseResolution;
import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentResolution;
import jakarta.annotation.Priority;
import jakarta.decorator.Decorator;
import jakarta.decorator.Delegate;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.time.Instant;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

@Decorator
@Priority(jakarta.interceptor.Interceptor.Priority.APPLICATION + 300)
public class ResolutionEventRecorder implements IntentNormaliser {

    private static final Logger LOG = Logger.getLogger(ResolutionEventRecorder.class.getName());

    private final IntentNormaliser delegate;
    private final ResolutionEventStore store;
    private final CurrentPrincipal principal;
    private final boolean enabled;

    @Inject
    public ResolutionEventRecorder(
            @Delegate IntentNormaliser delegate,
            ResolutionEventStore store,
            CurrentPrincipal principal,
            @ConfigProperty(name = "casehub.intent.composition.corpus.enabled",
                    defaultValue = "false") boolean enabled) {
        this.delegate = delegate;
        this.store = store;
        this.principal = principal;
        this.enabled = enabled;
    }

    @Override
    public IntentResolution resolve(String text, String namespace) {
        IntentResolution result = delegate.resolve(text, namespace);
        if (!enabled) return result;

        try {
            Instant now = Instant.now();
            String tenancyId = principal.tenancyId();
            String principalId = principal.actorId();

            switch (result) {
                case IntentResolution.Resolved r ->
                    store.append(toEvent(namespace, tenancyId, principalId, text,
                        ResolutionOutcome.RESOLVED, r.intent().name(), now));
                case IntentResolution.Ambiguous a ->
                    store.append(toEvent(namespace, tenancyId, principalId, text,
                        ResolutionOutcome.AMBIGUOUS, null, now));
                case IntentResolution.Unresolved u ->
                    store.append(toEvent(namespace, tenancyId, principalId, text,
                        ResolutionOutcome.UNRESOLVED, null, now));
                case IntentResolution.OutOfScope o ->
                    store.append(toEvent(namespace, tenancyId, principalId, text,
                        ResolutionOutcome.OUT_OF_SCOPE, null, now));
                case IntentResolution.Composed c -> {
                    for (ClauseResolution clause : c.clauses()) {
                        if (clause.resolution() instanceof IntentResolution.Resolved r) {
                            store.append(toEvent(namespace, tenancyId, principalId,
                                clause.clauseText(), ResolutionOutcome.RESOLVED,
                                r.intent().name(), now));
                        }
                    }
                }
            }
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Event recording failed — resolution returned normally", e);
        }
        return result;
    }

    private static ResolutionEvent toEvent(String namespace, String tenancyId,
            String principalId, String text, ResolutionOutcome outcome,
            String intentName, Instant timestamp) {
        return new ResolutionEvent(UUID.randomUUID().toString(), namespace,
            tenancyId, principalId, text, outcome, intentName, timestamp);
    }
}
