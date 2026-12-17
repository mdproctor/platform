package io.casehub.platform.nlp.intent;

import java.time.Instant;
import java.util.Set;

public record ResolutionEventQuery(String namespace, String tenancyId,
                                    Set<ResolutionOutcome> outcomes,
                                    Instant after, Instant before,
                                    int limit) {

    public static Builder builder() { return new Builder(); }

    public static final class Builder {
        private String namespace;
        private String tenancyId;
        private Set<ResolutionOutcome> outcomes;
        private Instant after;
        private Instant before;
        private int limit = Integer.MAX_VALUE;

        public Builder namespace(String v) { this.namespace = v; return this; }
        public Builder tenancyId(String v) { this.tenancyId = v; return this; }
        public Builder outcomes(Set<ResolutionOutcome> v) { this.outcomes = v; return this; }
        public Builder after(Instant v) { this.after = v; return this; }
        public Builder before(Instant v) { this.before = v; return this; }
        public Builder limit(int v) { this.limit = v; return this; }

        public ResolutionEventQuery build() {
            return new ResolutionEventQuery(namespace, tenancyId, outcomes,
                after, before, limit);
        }
    }
}
