package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

public class CorpusCoOccurrenceAnalyser {

    private final ResolutionEventStore eventStore;
    private final CompositionGraphStore graphStore;
    private final int sessionTimeoutSeconds;
    private final int minCoOccurrence;
    private final double npmiThreshold;

    public CorpusCoOccurrenceAnalyser(ResolutionEventStore eventStore,
                                       CompositionGraphStore graphStore,
                                       int sessionTimeoutSeconds,
                                       int minCoOccurrence,
                                       double npmiThreshold) {
        this.eventStore = Objects.requireNonNull(eventStore);
        this.graphStore = Objects.requireNonNull(graphStore);
        this.sessionTimeoutSeconds = sessionTimeoutSeconds;
        this.minCoOccurrence = minCoOccurrence;
        this.npmiThreshold = npmiThreshold;
    }

    public void analyse(String namespace, String tenancyId) {
        List<ResolutionEvent> events = eventStore.query(
            ResolutionEventQuery.builder()
                .namespace(namespace).tenancyId(tenancyId)
                .outcomes(Set.of(ResolutionOutcome.RESOLVED))
                .build());

        if (events.size() < 2) return;

        List<Set<String>> sessions = reconstructSessions(events);
        if (sessions.isEmpty()) return;

        int totalSessions = sessions.size();
        Map<String, Integer> intentCounts = new HashMap<>();
        Map<String, Integer> pairCounts = new HashMap<>();

        for (Set<String> session : sessions) {
            for (String intent : session) {
                intentCounts.merge(intent, 1, Integer::sum);
            }
            List<String> sorted = new ArrayList<>(session);
            Collections.sort(sorted);
            for (int i = 0; i < sorted.size(); i++) {
                for (int j = i + 1; j < sorted.size(); j++) {
                    String pairKey = sorted.get(i) + "|" + sorted.get(j);
                    pairCounts.merge(pairKey, 1, Integer::sum);
                }
            }
        }

        for (var entry : pairCounts.entrySet()) {
            if (entry.getValue() < minCoOccurrence) continue;

            String[] parts = entry.getKey().split("\\|", 2);
            String intentA = parts[0];
            String intentB = parts[1];

            double pA = (double) intentCounts.getOrDefault(intentA, 0) / totalSessions;
            double pB = (double) intentCounts.getOrDefault(intentB, 0) / totalSessions;
            double pAB = (double) entry.getValue() / totalSessions;

            if (pA == 0 || pB == 0 || pAB == 0) continue;

            double logPAB = Math.log(pAB) / Math.log(2);
            if (logPAB == 0) continue;
            double pmi = Math.log(pAB / (pA * pB)) / Math.log(2);
            double npmi = pmi / (-logPAB);

            if (npmi < npmiThreshold) continue;

            recordCandidate(namespace, tenancyId, intentA, intentB, npmi);
        }
    }

    List<Set<String>> reconstructSessions(List<ResolutionEvent> events) {
        Map<String, List<ResolutionEvent>> byPrincipal = events.stream()
            .collect(Collectors.groupingBy(ResolutionEvent::principalId));

        List<Set<String>> sessions = new ArrayList<>();

        for (List<ResolutionEvent> principalEvents : byPrincipal.values()) {
            principalEvents.sort(Comparator.comparing(ResolutionEvent::timestamp));
            Set<String> currentSession = new HashSet<>();

            for (int i = 0; i < principalEvents.size(); i++) {
                ResolutionEvent e = principalEvents.get(i);
                if (i > 0) {
                    Duration gap = Duration.between(
                        principalEvents.get(i - 1).timestamp(), e.timestamp());
                    if (gap.toSeconds() > sessionTimeoutSeconds) {
                        if (currentSession.size() >= 2) sessions.add(currentSession);
                        currentSession = new HashSet<>();
                    }
                }
                if (e.intentName() != null) currentSession.add(e.intentName());
            }
            if (currentSession.size() >= 2) sessions.add(currentSession);
        }
        return sessions;
    }

    private void recordCandidate(String namespace, String tenancyId,
                                 String intentA, String intentB, double npmi) {
        List<CompoundCandidate> existingA = graphStore.findByComponent(
                intentA, namespace, tenancyId);
        Optional<CompoundCandidate> match = existingA.stream()
                                                     .filter(c -> c.components().stream()
                                                                   .anyMatch(comp -> comp.intentName().equals(intentB)))
                                                     .findFirst();

        String candidateId;
        if (match.isPresent()) {
            CompoundCandidate existing = match.get();
            candidateId = graphStore.recordCorpusObservation(namespace, tenancyId,
                                                             existing.components(), existing.mode(),
                                                             ObservationSource.CORPUS_ANALYSED);
        } else {
            List<ComponentRef> components = List.of(
                    new ComponentRef(intentA, 0),
                    new ComponentRef(intentB, 1));
            candidateId = graphStore.recordCorpusObservation(namespace, tenancyId,
                                                             components, CompositionMode.UNORDERED,
                                                             ObservationSource.CORPUS_ANALYSED);
        }

        graphStore.findCandidate(candidateId).ifPresent(candidate -> {
            CandidateScores old = candidate.scores();
            CandidateScores updated = new CandidateScores(
                    old.frequency(), old.lastObserved(),
                    old.decayedFrequency(), old.complexity(),
                    old.parameterCompatibility(),
                    old.coherence(), old.distinctiveness(),
                    old.confirmationRate(), npmi, old.compositeScore());
            graphStore.updateScores(candidateId, updated);
        });
    }
}
